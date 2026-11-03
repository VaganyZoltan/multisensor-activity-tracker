/*
 * Toggle LEDs using buttons and transfer the state of the LEDs to the connected device using GATT services.
 */

#include <ble_gap.h>
#include <ble_gatts.h>
#include <ble_types.h>
#include <nrf_soc.h>
#include <bm/softdevice_handler/nrf_sdh.h>
#include <bm/softdevice_handler/nrf_sdh_ble.h>
#include <bm/bluetooth/ble_adv.h>
#include <bm/bluetooth/services/ble_lbs.h>
#include <bm/bluetooth/services/ble_dis.h>
#include <bm/bm_buttons.h>

#include <zephyr/logging/log.h>
#include <zephyr/logging/log_ctrl.h>

#include <hal/nrf_gpio.h>
#include <nrfx_saadc.h>
#include <hal/nrf_saadc.h>

#include <zephyr/irq.h>

#include <bm/bm_timer.h>

#include <board-config.h>


#define CHANNELS 3
#define SAMPLES_IN_BUFFER CHANNELS
#define ADC_IRQ_PRIORITY 4


static nrf_saadc_value_t m_buffer[SAMPLES_IN_BUFFER];
static struct bm_timer sample_timer;

typedef struct __attribute__((packed)) send_data{
				char side;
				uint16_t sens_new[4];
			} send_data;


LOG_MODULE_REGISTER(app, CONFIG_APP_BLE_LBS_LOG_LEVEL);

BLE_ADV_DEF(ble_adv); /* BLE advertising instance */

// Custom UUIDs

// Service
const ble_uuid_t serv_uuid = {
	.uuid = 0x1523,
	.type = BLE_UUID_TYPE_BLE,
};

// LED characteristic
const ble_uuid_t sens_uuid = {
	.uuid = 0x1524,
	.type = BLE_UUID_TYPE_BLE,
};

// Service and Characteristic handles
static uint16_t serv_handle;
static ble_gatts_char_handles_t sens_handle;

// Init user data
const send_data sens_state = {
	.side = 'R',
	.sens_new[0] = 0,
	.sens_new[1] = 0,
	.sens_new[2] = 0,
	.sens_new[3] = 0,
};

// LED characteristic and descpriptor attributes
const ble_gatts_attr_md_t char_atr = {
		.read_perm = { // Read permission, no security needed
			.sm = 1,
			.lv = 1,
		},
		.vloc = BLE_GATTS_VLOC_STACK, // User data location
	};

// LED charcteristic parameters
static ble_gatts_attr_t sens_data = {
	.p_uuid = &sens_uuid,
	.p_attr_md = &char_atr,
	.init_len = 9,
	.max_len = 9,
	.p_value = &sens_state, // init user data
};

// LED descriptor value
const uint8_t sens_char_name[] = "Sensor Status";

// CCCD attributes (for notifications), should be writeable (client subscibing for notification)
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

// LED characteristic metadata including descriptor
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
uint32_t custom_gatt_init(void){
	uint32_t err = sd_ble_gatts_service_add(BLE_GATTS_SRVC_TYPE_PRIMARY, &serv_uuid, &serv_handle);
	if(err)
		return err;

	err = sd_ble_gatts_characteristic_add(serv_handle, &sens_md, &sens_data, &sens_handle);

	return err;
}


static uint16_t conn_handle = BLE_CONN_HANDLE_INVALID;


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
		/* Pairing not supported */
		nrf_err = sd_ble_gap_sec_params_reply(evt->evt.gap_evt.conn_handle,
						      BLE_GAP_SEC_STATUS_PAIRING_NOT_SUPP, NULL,
						      NULL);
		if (nrf_err) {
			LOG_ERR("Failed to reply with Security params, nrf_error %#x", nrf_err);
		}
		break;

	case BLE_GATTS_EVT_SYS_ATTR_MISSING:
		LOG_INF("BLE_GATTS_EVT_SYS_ATTR_MISSING");
		/* No system attributes have been stored */
		nrf_err = sd_ble_gatts_sys_attr_set(conn_handle, NULL, 0, 0);
		if (nrf_err) {
			LOG_ERR("Failed to set system attributes, nrf_error %#x", nrf_err);
		}
		break;
	}
}

NRF_SDH_BLE_OBSERVER(sdh_ble, on_ble_evt, NULL, USER_LOW);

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

void data_update(nrfx_saadc_evt_t const *p_event)
{
    if(p_event->type == NRFX_SAADC_EVT_DONE)
    {
            nrf_saadc_value_t *p_data = p_event->data.done.p_buffer;

            uint16_t val_ain1 = (p_data[0] < 0) ? 0 : (uint16_t)p_data[0];
        	uint16_t val_ain2 = (p_data[1] < 0) ? 0 : (uint16_t)p_data[1];
        	uint16_t val_ain3 = (p_data[2] < 0) ? 0 : (uint16_t)p_data[2];

            LOG_INF("Values: %d, %d, %d", val_ain1, val_ain2, val_ain3);
			

			send_data galambposta = {
				.side = 'R',
				.sens_new[0] = val_ain1,
				.sens_new[1] = val_ain2,
				.sens_new[2] = val_ain3,
				.sens_new[3] = 42,
			};

            // BLE adat frissítése és küldése
            ble_gatts_value_t new_data = {
                .len     = sizeof(galambposta),
                .offset  = 0,
                .p_value = &galambposta,
            };
            sd_ble_gatts_value_set(BLE_CONN_HANDLE_INVALID, sens_handle.value_handle, &new_data);

            if (conn_handle != BLE_CONN_HANDLE_INVALID) {
                uint16_t notif_len = sizeof(galambposta);
                ble_gatts_hvx_params_t new_notif = {
                    .handle = sens_handle.value_handle,
                    .type   = BLE_GATT_HVX_NOTIFICATION,
                    .offset = 0,
                    .p_len  = &notif_len,
                    .p_data = &galambposta,
                };
                sd_ble_gatts_hvx(conn_handle, &new_notif);
            }
        }
}


void adc_init(void)
{
    nrfx_err_t err;

	// A SAADC hardveres megszakítás közvetlen bekötése szoftveres tábla (SW ISR TABLE) nélkül:
    IRQ_DIRECT_CONNECT(NRFX_IRQ_NUMBER_GET(NRF_SAADC), ADC_IRQ_PRIORITY, nrfx_saadc_irq_handler, 0);

    // Innentől jön a saját kódod:
    // FONTOS: az init-nek számot (pl. 7-et vagy NRFX_SAADC_DEFAULT_CONFIG_IRQ_PRIORITY-t) adj át!
    err = nrfx_saadc_init(ADC_IRQ_PRIORITY);
    if (err != 0) {
        LOG_ERR("nrfx_saadc_init error: %08x", err);
    }

	// Channel parameter data structure
    // Only using the 0. channel
	// Channel parameter macro for quick setup
    nrfx_saadc_channel_t channel0 = NRFX_SAADC_DEFAULT_CHANNEL_SE(NRFX_ANALOG_EXTERNAL_AIN1, 0);
	nrfx_saadc_channel_t channel1 = NRFX_SAADC_DEFAULT_CHANNEL_SE(NRFX_ANALOG_EXTERNAL_AIN2, 1);
	nrfx_saadc_channel_t channel2 = NRFX_SAADC_DEFAULT_CHANNEL_SE(NRFX_ANALOG_EXTERNAL_AIN3, 2);

    // Channel config
    err = nrfx_saadc_channel_config(&channel0);
    if (err != 0) {
        LOG_ERR("nrfx_saadc_channel0_config error: %08x", err);
    }
	err = nrfx_saadc_channel_config(&channel1);
    if (err != 0) {
        LOG_ERR("nrfx_saadc_channel1_config error: %08x", err);
    }
	err = nrfx_saadc_channel_config(&channel2);
    if (err != 0) {
        LOG_ERR("nrfx_saadc_channel2_config error: %08x", err);
    }

	uint32_t channel_mask = (1UL << 0) | (1UL << 1) | (1UL << 2);

	// aCTIVATING SIMPLE MODE
	err = nrfx_saadc_simple_mode_set(channel_mask,
                                     NRF_SAADC_RESOLUTION_12BIT,
                                     NRF_SAADC_OVERSAMPLE_16X ,
                                     data_update);	
    if (err != 0) {
        LOG_ERR("nrfx_saadc_advanced_mode_set error: %08x", err);
    }


}

void sample_timer_handler(void)
{
	nrfx_err_t err;

    // 1. Puffer átadása
    err = nrfx_saadc_buffer_set(m_buffer, SAMPLES_IN_BUFFER);
    if (err != 0) LOG_ERR("Buffer set error: %08x", err);

    nrfx_saadc_mode_trigger();
};


int main(void)
{
	int err;
	uint32_t nrf_err;
	struct ble_adv_config ble_adv_config = {
		.conn_cfg_tag = CONFIG_NRF_SDH_BLE_CONN_TAG,
		.evt_handler = ble_adv_evt_handler,
		.adv_data = {
			.name_type = BLE_ADV_DATA_FULL_NAME,
			.flags = BLE_GAP_ADV_FLAGS_LE_ONLY_GENERAL_DISC_MODE,
		},
	};

	struct ble_dis_config dis_config = {
		.sec_mode = BLE_DIS_CONFIG_SEC_MODE_DEFAULT,
	};

	LOG_INF("BLE GATT sample started");

	err = nrf_sdh_enable_request();
	if (err) {
		LOG_ERR("Failed to enable SoftDevice, err %d", err);
	}

	LOG_INF("SoftDevice enabled");

	err = nrf_sdh_ble_enable(CONFIG_NRF_SDH_BLE_CONN_TAG);
	if (err) {
		LOG_ERR("Failed to enable BLE, err %d", err);
	}

	LOG_INF("Bluetooth enabled");

	adc_init();

	// Initialize custom GATT service and characteristic
	nrf_err = custom_gatt_init();
	if (nrf_err) {
		LOG_ERR("Failed to initialize custom GATT services: %#x", nrf_err);
	}

	// DIS init (device informations)
	nrf_err = ble_dis_init(&dis_config);
	if (nrf_err) {
		LOG_ERR("Failed to initialize device information service, nrf_error %#x", nrf_err);
	}

	LOG_INF("Services initialized");

	nrf_err = ble_adv_init(&ble_adv, &ble_adv_config);
	if (nrf_err) {
		LOG_ERR("Failed to initialize BLE advertising, nrf_error %#x", nrf_err);
	}

	nrf_err = ble_adv_start(&ble_adv, BLE_ADV_MODE_FAST);
	if (nrf_err) {
		LOG_ERR("Failed to start advertising, nrf_error %#x", nrf_err);
	}

	LOG_INF("Advertising as %s", CONFIG_BLE_ADV_NAME);

	err = bm_timer_init(&sample_timer, BM_TIMER_MODE_REPEATED, sample_timer_handler);
    if (err) {
        LOG_ERR("Timer init failed: %d", err);
        return err;
    }

    err = bm_timer_start(&sample_timer, BM_TIMER_MS_TO_TICKS(500), NULL);
    if (err) {
        LOG_ERR("Timer start failed: %d", err);
        return err;
    }

	while (true) {
		while (LOG_PROCESS()) {
		}

		/* Wait for an event. */
		__WFE();

		/* Clear Event Register */
		__SEV();
		__WFE();
	}

	return 0;
}
