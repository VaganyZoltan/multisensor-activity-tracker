/*
 * Reads 4 analog inputs and sends the data through BLE GATT service with the identification of the shoe (L or R)
 *
 * Packet size (matching the previously written client software requirements): 9 bytes
 * (1 byte: ID of the shoe, 2 bytes / analog channel data)
 */

#include <ble_gap.h>
#include <ble_gatts.h>
#include <ble_types.h>
#include <nrf_soc.h>
#include <bm/softdevice_handler/nrf_sdh.h>
#include <bm/softdevice_handler/nrf_sdh_ble.h>
#include <bm/bluetooth/ble_adv.h>
#include <bm/bluetooth/services/ble_bas.h>
#include <bm/bluetooth/services/ble_dis.h>

#include <zephyr/logging/log.h>
#include <zephyr/logging/log_ctrl.h>

#include <hal/nrf_gpio.h>
#include <nrfx_saadc.h>
#include <hal/nrf_saadc.h>

#include <zephyr/irq.h>
#include <bm/bm_timer.h>
#include <bm/bm_buttons.h> // For future use if the buttons are used
#include <board-config.h>


// Shoe side ID (L or R)
#define SIDE 'R'

// 3 real sensors are implemented, 1 data field is a placeholder for the older software's needs
// The new client software will only need 3 pressure values
// +1 channel for battery measurement
#define CHANNELS 4
#define SAMPLES_IN_BUFFER CHANNELS

// "ADC finished reading" interrupt priority
// BLE soft device related calls must be higher priority (4 is the BLE GATT update and notif functions)
#define ADC_IRQ_PRIORITY 5

// Define maximum battery percentage for BAS config
#define CONFIG_APP_BATTERY_LEVEL_MAX 100

// Buffer for the ADC channels
static nrf_saadc_value_t adc_buffer[SAMPLES_IN_BUFFER];

// Battery measurement enabling flag
static volatile bool battery_measurement_active = true;

// Timer instances: ADC sampling and enabling battery measurement
static struct bm_timer sample_timer;
static struct bm_timer battery_timer;

// BLE data structure definition
// __attribute__((packed)) for the 9 byte data length (else it would be 10 bytes because auto padding)
typedef struct __attribute__((packed)) send_data {
	char side; // Shoe ID (L or R).
	uint16_t sens_val[4]; // Sensor values (4 ch - 3 real and 1 placeholder for client)
} send_data;

// Initialize radio enable and antenna select pins on board
// Default init values: internal antenna selected, antenna enabled
void rf_init(void)
{
	nrf_gpio_cfg_output(RF_SEL);
	nrf_gpio_cfg_output(RF_EN);

	nrf_gpio_pin_write(RF_SEL, RF_INT);
	nrf_gpio_pin_write(RF_EN, RF_ENABLE);
}

// Initialize battery measurement enabling pin
// Default init value: measurement enabled (for instant battery feedback after boot)
void battery_meas_init(void)
{
	nrf_gpio_cfg_output(VBAT_EN);

	nrf_gpio_pin_write(VBAT_EN, BAT_READ_EN);
}

// Required instances for BLE
LOG_MODULE_REGISTER(app, CONFIG_APP_BLE_LBS_LOG_LEVEL); // Configure logging
BLE_ADV_DEF(ble_adv); // BLE advertising instance
// BLE_BAS is a predefined GATT service in the Bluetooth standard
BLE_BAS_DEF(ble_bas); // BLE battery service instance

// Custom UUIDs

// Service
const ble_uuid_t serv_uuid = {
	.uuid = 0x1523,
	.type = BLE_UUID_TYPE_BLE,
};

// Sensor characteristic
const ble_uuid_t sens_uuid = {
	.uuid = 0x1524,
	.type = BLE_UUID_TYPE_BLE,
};

// Service and Characteristic handles
static uint16_t serv_handle;
static ble_gatts_char_handles_t sens_handle;

// Init user data
const send_data sens_init = {
	.side = SIDE,
	.sens_val[0] = 0,
	.sens_val[1] = 0,
	.sens_val[2] = 0,
	.sens_val[3] = 0,
};

// Sensor characteristic and descriptor attributes
const ble_gatts_attr_md_t char_atr = {
	.read_perm = { // Read permission, no security needed
		.sm = 1,
		.lv = 1,
	},
	.vloc = BLE_GATTS_VLOC_STACK, // User data location
};

// Sensor characteristic parameters
static ble_gatts_attr_t sens_data = {
	.p_uuid = &sens_uuid,
	.p_attr_md = &char_atr,
	.init_len = sizeof(sens_init), // 9 byte data length
	.max_len = sizeof(sens_init),
	.p_value = (uint8_t*) &sens_init, // init user data
};

// Sensor descriptor value
const uint8_t sens_char_name[] = "Sensor Status";

// CCCD attributes (for notifications), should be writeable (client subscribing for notification)
const ble_gatts_attr_md_t cccd_atr = {
	.read_perm = {
		.sm = 1,
		.lv = 1,
	},
	.write_perm = {
		.sm = 1,
		.lv = 1,
	},
	.vloc = BLE_GATTS_VLOC_STACK,
};

// Sens characteristic metadata including descriptor
const ble_gatts_char_md_t sens_md = {
	.char_props = { // Enable read and notify operations
		.read = 1,
		.notify = 1,
	},
	.p_char_user_desc = sens_char_name,
    .char_user_desc_size = sizeof(sens_char_name) - 1, // -1 : no \0 char
    .char_user_desc_max_size = sizeof(sens_char_name) - 1,
    .p_user_desc_md = &char_atr,
	.p_cccd_md = &cccd_atr,
};

// Init custom GATT service and characteristic using data structures above
uint32_t custom_gatt_init(void)
{
	uint32_t err = sd_ble_gatts_service_add(BLE_GATTS_SRVC_TYPE_PRIMARY, &serv_uuid, &serv_handle);
	if (err) {
		return err;
	}

	err = sd_ble_gatts_characteristic_add(serv_handle, &sens_md, &sens_data, &sens_handle);
	if (err) {
		return err;
	}

	return 0;
}

// BLE connection handle
static uint16_t conn_handle = BLE_CONN_HANDLE_INVALID;

// BLE event manager
static void on_ble_evt(const ble_evt_t *evt, void *ctx)
{
	uint32_t nrf_err;

	switch (evt->header.evt_id) {
	case BLE_GAP_EVT_CONNECTED:
		LOG_INF("Peer connected");
		conn_handle = evt->evt.gap_evt.conn_handle;
		nrf_err = sd_ble_gatts_sys_attr_set(conn_handle, NULL, 0, 0);
		if (nrf_err) {
			LOG_ERR("Failed to set system attributes, nrf_error %#x", nrf_err);
		}
		break;

	case BLE_GAP_EVT_DISCONNECTED:
		LOG_INF("Peer disconnected");
		if (conn_handle == evt->evt.gap_evt.conn_handle) {
			conn_handle = BLE_CONN_HANDLE_INVALID;
		}
		break;

	case BLE_GAP_EVT_AUTH_STATUS:
		LOG_INF("Authentication status: %#x",
		       evt->evt.gap_evt.params.auth_status.auth_status);
		break;

	case BLE_GAP_EVT_SEC_PARAMS_REQUEST:
		// Pairing not supported
		nrf_err = sd_ble_gap_sec_params_reply(evt->evt.gap_evt.conn_handle,
						      BLE_GAP_SEC_STATUS_PAIRING_NOT_SUPP, NULL,
						      NULL);
		if (nrf_err) {
			LOG_ERR("Failed to reply with Security params, nrf_error %#x", nrf_err);
		}
		break;

	case BLE_GATTS_EVT_SYS_ATTR_MISSING:
		LOG_INF("BLE_GATTS_EVT_SYS_ATTR_MISSING");
		// No system attributes have been stored
		nrf_err = sd_ble_gatts_sys_attr_set(conn_handle, NULL, 0, 0);
		if (nrf_err) {
			LOG_ERR("Failed to set system attributes, nrf_error %#x", nrf_err);
		}
		break;
	}
}

// BLE macro
NRF_SDH_BLE_OBSERVER(sdh_ble, on_ble_evt, NULL, USER_LOW);

// BLE adv event error handler
static void ble_adv_evt_handler(struct ble_adv *adv, const struct ble_adv_evt *adv_evt)
{
	switch (adv_evt->evt_type) {
	case BLE_ADV_EVT_ERROR:
		LOG_ERR("Advertising error %#x", adv_evt->error.reason);
		break;
	default:
		break;
	}
}

// BLE BAS (Battery Service) event handler
static void ble_bas_evt_handler(struct ble_bas *bas, const struct ble_bas_evt *evt)
{
	switch (evt->evt_type) {
	case BLE_BAS_EVT_NOTIFICATION_ENABLED:
		// ignore
		break;

	case BLE_BAS_EVT_NOTIFICATION_DISABLED:
		// ignore
		break;

	default:
		break;
	}
}

// Update BLE data
void data_update(nrfx_saadc_evt_t const *p_event)
{
	// If data is ready from ADC
    if (p_event->type == NRFX_SAADC_EVT_DONE) {
		uint32_t err;

		// Read buffer
        nrf_saadc_value_t *p_data = p_event->data.done.p_buffer;
            
		// Subtract measured value from the maximum 12 bit value available (4095) to get the correct pressure value
		//correction for DC offset in the ADC, as the sensor outputs a voltage that is not 4095 when no pressure is applied

		send_data new_values = {
			.side = SIDE,
			.sens_val[0] = 4092 - (uint16_t)p_data[0],
			.sens_val[1] = 4092 - (uint16_t)p_data[1],
			.sens_val[2] = 4092 - (uint16_t)p_data[2],
			.sens_val[3] = 42,
		};

		// Logging new data directly for development - can be turned off later
		LOG_INF("Values: %d, %d, %d", new_values.sens_val[0], new_values.sens_val[1], new_values.sens_val[2]);

        // BLE GATT data structure encapsulating the new measurement values
        ble_gatts_value_t new_data = {
            .len     = sizeof(new_values),
            .offset  = 0,
            .p_value = (uint8_t*) &new_values,
        };

		// Send data structure to GATT server for read operations
        err = sd_ble_gatts_value_set(BLE_CONN_HANDLE_INVALID, sens_handle.value_handle, &new_data);
		if (err) {
			LOG_ERR("GATT value set error: %#x", err);
		}

		// If connection is valid, prepare data for notification
        if (conn_handle != BLE_CONN_HANDLE_INVALID) {
            uint16_t notif_len = sizeof(new_values);

			// Notification data structure with the new measurement values
            ble_gatts_hvx_params_t new_notif = {
                .handle = sens_handle.value_handle,
                .type   = BLE_GATT_HVX_NOTIFICATION,
                .offset = 0,
                .p_len  = &notif_len,
                .p_data = (uint8_t*) &new_values,
            };

			// Send notification
            err = sd_ble_gatts_hvx(conn_handle, &new_notif);
			if (err) {
				LOG_ERR("GATT notification error: %#x", err);
			}
        }

		// Calculates and pushes the battery percentage to BAS if measurement is active
		if (battery_measurement_active) {
			uint32_t batt_level = 0;

            if (p_data[3] >= 3000) {
                batt_level = 100;
            } else if (p_data[3] <= 2200) {
                batt_level = 0;
            } else {
                batt_level = (uint32_t)(((p_data[3] - 2200) * 100) / (3000 - 2200));
            }

			err = ble_bas_battery_level_update(&ble_bas, conn_handle, batt_level);
			if (err) {
			// Ignore if not in a connection or notifications disabled in CCCD
				if (err != NRF_ERROR_NOT_FOUND && err != NRF_ERROR_INVALID_STATE) {
					LOG_ERR("Failed to update battery level, nrf_error %#x", err);
				}
			}

			// Disable battery measurement
			nrf_gpio_pin_write(VBAT_EN, BAT_READ_DIS);
			battery_measurement_active = false;
		}
    }
}

// ADC configuration function (SAADC: Successive Approximation ADC)
uint32_t adc_init(void)
{
    uint32_t err;

	// Configuring hardware interrupt for SAADC
    IRQ_DIRECT_CONNECT(NRFX_IRQ_NUMBER_GET(NRF_SAADC), ADC_IRQ_PRIORITY, nrfx_saadc_irq_handler, 0);

    // SAADC init with SAADC interrupt priority
    err = nrfx_saadc_init(ADC_IRQ_PRIORITY);
    if (err) {
        return err;
	}

	// Channel parameter data structure
	// Channel parameter macro for quick setup (pin, channel id)
    nrfx_saadc_channel_t channel0 = NRFX_SAADC_DEFAULT_CHANNEL_SE(NRFX_ANALOG_EXTERNAL_AIN0, 0);
	nrfx_saadc_channel_t channel1 = NRFX_SAADC_DEFAULT_CHANNEL_SE(NRFX_ANALOG_EXTERNAL_AIN1, 1);
	nrfx_saadc_channel_t channel2 = NRFX_SAADC_DEFAULT_CHANNEL_SE(NRFX_ANALOG_EXTERNAL_AIN2, 2);
	// Battery voltage measurement
	nrfx_saadc_channel_t channel3 = NRFX_SAADC_DEFAULT_CHANNEL_SE(NRFX_ANALOG_EXTERNAL_AIN7, 3);

    // Channel configs
    err = nrfx_saadc_channel_config(&channel0);
    if (err) {
        return err;
	}

	err = nrfx_saadc_channel_config(&channel1);
    if (err) {
        return err;
	}

	err = nrfx_saadc_channel_config(&channel2);
    if (err) {
        return err;
	}

	err = nrfx_saadc_channel_config(&channel3);
    if (err) {
        return err;
	}

	// Bitmask for used channels (0, 1, 2, 3)
	uint32_t channel_mask = (1UL << 0) | (1UL << 1) | (1UL << 2) | (1UL << 3);

	// Activating simple mode in non-blocking manner (this requires the handler function)
	// 12bit resolution, 16x oversampling
	err = nrfx_saadc_simple_mode_set(channel_mask, NRF_SAADC_RESOLUTION_12BIT, NRF_SAADC_OVERSAMPLE_16X, data_update);
    if (err) {
        return err;
    }

	return 0;
}

// Sets up and triggers ADC sampling
void sample_timer_handler(void *context)
{
	uint32_t err;
	ARG_UNUSED(context);

    // Set buffer and its length
    err = nrfx_saadc_buffer_set(adc_buffer, SAMPLES_IN_BUFFER);
    if (err) {
		LOG_ERR("Buffer set error: %#x", err);
	}

	// Trigger sampling for all channels
    err = nrfx_saadc_mode_trigger();
	if (err) {
		LOG_ERR("ADC triggering error: %#x", err);
	}
}

// Enables battery measurement
void battery_timer_handler(void *context)
{
	ARG_UNUSED(context);

	battery_measurement_active = true;
	nrf_gpio_pin_write(VBAT_EN, BAT_READ_EN);
}

int main(void)
{
	int err;
	uint32_t nrf_err;

	// Initialize radio enable and antenna select pins on board, enabling the internal antenna
	rf_init();

	// Initialize battery measurement with normally on state
	battery_meas_init();

	// BLE advertisement config
	struct ble_adv_config ble_adv_cfg = {
		.conn_cfg_tag = CONFIG_NRF_SDH_BLE_CONN_TAG,
		.evt_handler = ble_adv_evt_handler,
		.adv_data = {
			.name_type = BLE_ADV_DATA_FULL_NAME,
			.flags = BLE_GAP_ADV_FLAGS_LE_ONLY_GENERAL_DISC_MODE,
		},
	};

	// BLE Device Information Service config
	struct ble_dis_config ble_dis_cfg = {
		.sec_mode = BLE_DIS_CONFIG_SEC_MODE_DEFAULT,
	};

	// BLE Battery Service config
	struct ble_bas_config ble_bas_cfg = {
		.evt_handler = ble_bas_evt_handler,
		.can_notify = true,
		.battery_level = CONFIG_APP_BATTERY_LEVEL_MAX,
		.sec_mode = BLE_BAS_CONFIG_SEC_MODE_DEFAULT,
	};

	LOG_INF("BLE app started");

	// Enabling softdevice
	err = nrf_sdh_enable_request();
	if (err) {
		LOG_ERR("Failed to enable SoftDevice, err %d", err);
	}

	LOG_INF("SoftDevice enabled");

	// Enabling bluetooth
	err = nrf_sdh_ble_enable(CONFIG_NRF_SDH_BLE_CONN_TAG);
	if (err) {
		LOG_ERR("Failed to enable BLE, err %d", err);
	}

	LOG_INF("Bluetooth enabled");

	// Initialize ADC
	nrf_err = adc_init();
	if (nrf_err) {
		LOG_ERR("Failed to initialize ADC: %#x", nrf_err);
	}

	// Initialize custom GATT service and characteristic
	nrf_err = custom_gatt_init();
	if (nrf_err) {
		LOG_ERR("Failed to initialize custom GATT services: %#x", nrf_err);
	}

	// DIS init (device information)
	nrf_err = ble_dis_init(&ble_dis_cfg);
	if (nrf_err) {
		LOG_ERR("Failed to initialize device information service, nrf_error %#x", nrf_err);
	}

	// BAS init (battery)
	nrf_err = ble_bas_init(&ble_bas, &ble_bas_cfg);
	if (nrf_err) {
		LOG_ERR("Failed to initialize battery service, nrf_error %#x", nrf_err);
	}

	LOG_INF("Services initialized");

	// Initialize and start advertisement
	nrf_err = ble_adv_init(&ble_adv, &ble_adv_cfg);
	if (nrf_err) {
		LOG_ERR("Failed to initialize BLE advertising, nrf_error %#x", nrf_err);
	}

	nrf_err = ble_adv_start(&ble_adv, BLE_ADV_MODE_FAST);
	if (nrf_err) {
		LOG_ERR("Failed to start advertising, nrf_error %#x", nrf_err);
	}

	LOG_INF("Advertising as %s", CONFIG_BLE_ADV_NAME);

	// Initialize and start timer
	err = bm_timer_init(&sample_timer, BM_TIMER_MODE_REPEATED, sample_timer_handler);
    if (err) {
        LOG_ERR("Timer init failed: %d", err);
        return err;
    }

	err = bm_timer_init(&battery_timer, BM_TIMER_MODE_REPEATED, battery_timer_handler);
    if (err) {
        LOG_ERR("Timer init failed: %d", err);
        return err;
    }

	// Fast timer for ADC measurement triggering
    err = bm_timer_start(&sample_timer, BM_TIMER_MS_TO_TICKS(500), NULL);
    if (err) {
        LOG_ERR("Timer start failed: %d", err);
        return err;
    }

	// Slow timer for enabling battery measurement
	err = bm_timer_start(&battery_timer, BM_TIMER_MS_TO_TICKS(60000), NULL);
    if (err) {
        LOG_ERR("Timer start failed: %d", err);
        return err;
    }

	// Main cycle (mostly sleep state, wakes up only for events)
	while (true) {
		while (LOG_PROCESS()) {
		}

		// Wait for an event
		__WFE();

		// Clear Event Register
		__SEV();
		__WFE();
	}

	return 0;
}
