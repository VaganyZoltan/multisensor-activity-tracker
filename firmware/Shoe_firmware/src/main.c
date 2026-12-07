/*
 * Firmware for the multisensor sports tracking shoe project.
 * Reads data from 3 pressure sensors and a 3-axis accelerometer, and sends it via BLE GATT notifications.
 * Event structure: timer interrupt triggers ADC sampling, ADC interrupt triggers I2C read, I2C interrupt triggers BLE notification.
 * Written by: Zoltán Vágány
 * Copyright of example code snippets: (c) 2024 Nordic Semiconductor ASA
*/



/* ======= Includes ======= */

// BLE and SoftDevice includes
#include <ble_gap.h>
#include <ble_gatts.h>
#include <ble_types.h>
#include <bm/softdevice_handler/nrf_sdh.h>
#include <bm/softdevice_handler/nrf_sdh_ble.h>
#include <bm/bluetooth/ble_adv.h>
#include <bm/bluetooth/services/ble_bas.h>
#include <bm/bluetooth/services/ble_dis.h>

// Logging includes
#include <zephyr/logging/log.h>
#include <zephyr/logging/log_ctrl.h>

// Blocking wait function includes
#include <zephyr/kernel.h> /* k_busy_wait() */
#include <zephyr/sys_clock.h> /* USEC_PER_MSEC */

// Basic includes
#include <nrf_soc.h>
#include <hal/nrf_gpio.h>
#include <board-config.h>
#include <zephyr/irq.h>
#include <bm/bm_timer.h>
#include <bm/bm_buttons.h> // For future use if the buttons are used

// ADC driver
#include <nrfx_saadc.h>
#include <hal/nrf_saadc.h>

// I2C driver
#include <nrfx_twim.h>



/* ======= Defines ======= */

// Shoe side ID (L or R)
#define SIDE 'L'

// 3 pressure sensors and a battery voltage measurement, so 4 channels in total
#define CHANNELS 4
#define SAMPLES_IN_BUFFER CHANNELS

// "ADC finished reading" and I2C interrupt priority
// BLE soft device related calls must be higher priority (lesser number, higher priority)
// Priority 4 is the BLE GATT update and notif functions
#define IRQ_PRIORITY 5

// Define maximum battery percentage for BAS config
#define CONFIG_APP_BATTERY_LEVEL_MAX 100


/* === LIS2DUXS12 sensor defines === */

// LIS2DUXS12 I2C address
#define LIS_ADR 0x18 

// WHO_AM_I register address
#define WHO_AM_I_ADR 0x0F

// WHO_AM_I register expected value
#define WHO_AM_I_VAL 0x47

// CTRL4 register address
#define CTRL4_ADR 0x13 // CTRL5 is at the next address 0x14, so we will use auto increment to read it

// CTRL4 and CTRL5 configuration values
#define CTRL4_CFG 0x20 // BDU
#define CTRL5_CFG 0x97 // ODR = 200 Hz, BW = ODR/4, Sensitivity = +-16g

// First data output register address, auto increment will be used to read all 6 data registers
#define DATA_ADR 0x28 



/* ======= Logging ======= */

// Configure logging
LOG_MODULE_REGISTER(app, CONFIG_APP_BLE_LBS_LOG_LEVEL); 



/*======= Flags ======= */

// Battery measurement enabling flag
static volatile bool battery_measurement_active = 0;



/* ======= Timer instances ======= */

// ADC sampling trigger timer
static struct bm_timer sample_timer;

// Battery measurement enabling and settling timer for the battery voltage measurement
static struct bm_timer battery_timer;
static struct bm_timer battery_settle_timer;

// Status LED timer for turning off the LED after boot
static struct bm_timer led_timer;



/* ======= I2C and LIS2DUXS12 configuration ======= */

// I2C event handler function prototype
void twim_handler(nrfx_twim_event_t const *p_event, void *p_context);

// Data ready flag
// Set by twim_handler when any I2C transfer completes
static volatile bool dready = 0;

// Data buffer for I2C read
static uint8_t i2c_check_data_buffer = 0;
static uint8_t i2c_acc_data_buffer[6];

// Register addresses for I2C read
static uint8_t check_reg_address = WHO_AM_I_ADR;
static uint8_t data_reg_address = DATA_ADR;

// Bulk write to CTRL4 and CTRL5 registers with auto increment
static uint8_t ctrl_reg_set [] = {CTRL4_ADR, CTRL4_CFG, CTRL5_CFG}; 

// Transfer parameters for I2C to wake up the sensor by reading WHO_AM_I
static nrfx_twim_xfer_desc_t i2c_wake_desc = {
	.type = NRFX_TWIM_XFER_TXRX,
	.address = LIS_ADR,
	.primary_length = sizeof(check_reg_address),
	.secondary_length = sizeof(i2c_check_data_buffer),
	.p_primary_buf = &check_reg_address,
	.p_secondary_buf = &i2c_check_data_buffer
};

// Transfer parameters for I2C to configure the sensor
static nrfx_twim_xfer_desc_t i2c_config_desc = {
	.type = NRFX_TWIM_XFER_TX,
	.address = LIS_ADR,
	.primary_length = sizeof(ctrl_reg_set),
	.secondary_length = 0,
	.p_primary_buf = ctrl_reg_set,
	.p_secondary_buf = NULL
};

// Transfer parameters for I2C to read data from the sensor
static nrfx_twim_xfer_desc_t i2c_data_desc = {
	.type = NRFX_TWIM_XFER_TXRX,
	.address = LIS_ADR,
	.primary_length = sizeof(data_reg_address),
	.secondary_length = sizeof(i2c_acc_data_buffer),
	.p_primary_buf = &data_reg_address,
	.p_secondary_buf = i2c_acc_data_buffer
};

// TWIM instance
static nrfx_twim_t i2c_inst = NRFX_TWIM_INSTANCE(BOARD_APP_TWIM_INST);

// TWIM interrupt handler definition
ISR_DIRECT_DECLARE(twim_direct_isr)
{
	nrfx_twim_irq_handler(&i2c_inst);
	return 0;
}

// TWIM init and start
int twim_start(void)
{
	int err;

	// I2C configuration with the actual physical pins and the predefined priority
	nrfx_twim_config_t twim_config = NRFX_TWIM_DEFAULT_CONFIG(I2C_SCL, I2C_SDA);
	twim_config.interrupt_priority = IRQ_PRIORITY;
	twim_config.frequency = NRF_TWIM_FREQ_400K; // I2C fast mode (400 kHz)

	// We need to connect the IRQ manually
	IRQ_DIRECT_CONNECT(NRFX_IRQ_NUMBER_GET(BOARD_APP_TWIM_INST),
			   IRQ_PRIORITY,
			   twim_direct_isr, 0);

	irq_enable(NRFX_IRQ_NUMBER_GET(BOARD_APP_TWIM_INST));

	// Initialize the TWIM instance
	err = nrfx_twim_init(&i2c_inst, &twim_config, twim_handler, NULL);
	if (err) {
		return err;
	}

	LOG_INF("TWIM init was successful.");

	// Enable the TWIM instance
	nrfx_twim_enable(&i2c_inst);

	LOG_INF("TWIM enabled.");

	return 0;
}

// LIS2DUXS12 sensor wake up and check configuration
int lisdux_wake(void)
{
	int err;

	dready = 0;
	i2c_check_data_buffer = 0;

	// To wake up the sensor
	err = nrfx_twim_xfer(&i2c_inst, &i2c_wake_desc, 0);
	if (err) {
		LOG_ERR("Failed to reach the sensor: %d", err);
		return err;
	}
	
	// Wait for the sensor to wake up and respond (max 25 ms)
	k_busy_wait(25 * USEC_PER_MSEC);

	// Check if the sensor is awake and responding
	err = nrfx_twim_xfer(&i2c_inst, &i2c_wake_desc, 0);
	if (err) {
		LOG_ERR("Failed to reach the sensor: %d", err);
		return err;
	}

	// Wait 1 ms before the next check
	k_busy_wait(1 * USEC_PER_MSEC);

	int timeout_ms = 1000; // 1 second timeout

	// If the sensor is not responding, keep trying until it does
	while (!dready) {
		err = nrfx_twim_xfer(&i2c_inst, &i2c_wake_desc, 0);
		if (err) {
			LOG_ERR("Failed to reach the sensor: %d", err);
			return err;
		}

		// Timeout mechanism to avoid infinite loop (max 1 second)
		if (timeout_ms == 0) {
			return -2; // Timeout
		}

		// Repeat the check every 1 ms until the sensor responds or timeout occurs
		k_busy_wait(1 * USEC_PER_MSEC);
		timeout_ms -= 1;
	}

	// Check if the sensor is responding with the correct WHO_AM_I value
	if (i2c_check_data_buffer == WHO_AM_I_VAL) {
		return 0;
	}
	else {
		LOG_ERR("Sensor is not responding with the correct WHO_AM_I value.");
		return -1;
	}
}

// LIS2DUXS12 sensor configuration
int lisdux_config(void)
{
	int err;
	dready = 0;

	// Configure the sensor with the predefined CTRL4 and CTRL5 values
	err = nrfx_twim_xfer(&i2c_inst, &i2c_config_desc, 0);
	if (err) {
		return err;
	}

	int timeout_ms = 1000; // 1 second timeout

	// Wait for the configuration to complete
	while (!dready) {
		
		// Timeout mechanism to avoid infinite loop (max 1 second)
		if (timeout_ms == 0) {
			return -2; // Timeout
		}

		k_busy_wait(1 * USEC_PER_MSEC);
		timeout_ms -= 1;
	}

	return 0;
}



/* ======= Data structures and variables ======= */

// Counter for the rows in the bulk data structure
static uint8_t row_counter = 0;

// Packet counter for each bulk data structure sent via BLE notifications
static uint8_t packet_counter = 0;

// Buffer for the ADC channels
static nrf_saadc_value_t adc_buffer[SAMPLES_IN_BUFFER];

// One row of the bulk data structure definition for 3 pressure sensors and 3 accelerometer values
typedef struct send_data {
	uint16_t sens_val[3]; // Sensor values
	int16_t accel_values[3]; // Accelerometer values
} send_data;

// Bulk data structure definition for 10 rows of sensor and accelerometer values
typedef struct send_data_bulk {
	char side; // Shoe ID (L or R).
	uint8_t packet_num; // Packet number (0-255)
	send_data data[10]; // 10 rows of sensor and accelerometer values
} send_data_bulk;

// Variable to hold the new values to be sent via BLE notifications
static send_data_bulk new_values_bulk;



/* ======= BLE configuration and base functions ======= */

// BLE advertising instance
BLE_ADV_DEF(ble_adv); 

// BLE_BAS is a predefined GATT service in the Bluetooth standard
BLE_BAS_DEF(ble_bas);


/* === Custom UUID === */

// Service
const ble_uuid_t serv_uuid = {
	.uuid = 0x1523,
	.type = BLE_UUID_TYPE_BLE,
};

// Sensor data characteristic
const ble_uuid_t sens_uuid = {
	.uuid = 0x1524,
	.type = BLE_UUID_TYPE_BLE,
};

// Service and Characteristic handles
static uint16_t serv_handle;
static ble_gatts_char_handles_t sens_handle;

// One row of initial user data
const send_data sens_init = {
	.sens_val[0] = 0,
	.sens_val[1] = 0,
	.sens_val[2] = 0,
	.accel_values[0] = 0,
	.accel_values[1] = 0,
	.accel_values[2] = 0,
};

// Bulk data structure with 10 rows of initial user data
const send_data_bulk sens_init_bulk = {
	.side = SIDE,
	.packet_num = 0,
	.data[0] = sens_init,
	.data[1] = sens_init,
	.data[2] = sens_init,
	.data[3] = sens_init,
	.data[4] = sens_init,
	.data[5] = sens_init,
	.data[6] = sens_init,
	.data[7] = sens_init,
	.data[8] = sens_init,
	.data[9] = sens_init
};

// Sensor data characteristic and descriptor attributes
const ble_gatts_attr_md_t char_atr = {
	.read_perm = { // Read permission, no security needed
		.sm = 1,
		.lv = 1,
	},
	.vloc = BLE_GATTS_VLOC_STACK, // User data location
};

// Sensor data characteristic parameters
static ble_gatts_attr_t sens_data = {
	.p_uuid = &sens_uuid,
	.p_attr_md = &char_atr,
	.init_len = sizeof(sens_init_bulk), // 122 byte data length, needs DLE and MTU configuration
	.max_len = sizeof(sens_init_bulk),
	.p_value = (uint8_t*) &sens_init_bulk, // init user data
};

// Sensor data characteristic descriptor value
const uint8_t sens_char_name[] = "Sensor Data";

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

// Sensor data characteristic metadata including descriptor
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

// Initialize custom GATT service and characteristic using data structures above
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



/* ========= Data Update and BLE sending functions ========= */

// Callback function for ADC data ready event, triggered by the ADC interrupt
// Update pressure sensor data and battery level
// Trigger I2C read for accelerometer data, and send battery status via BLE notifications if connected
void data_update(nrfx_saadc_evt_t const *p_event)
{
	// If data is ready from ADC
    if (p_event->type == NRFX_SAADC_EVT_DONE) {
		int err;

		// Read buffer
        nrf_saadc_value_t *p_data = p_event->data.done.p_buffer;
            
		// Subtract measured value from the maximum value available for the pressure sensors (0-3755) to get the actual sensor value
		// The pressure sensors are connected in a way that the higher the pressure, the lower the voltage, so we need to invert the value
		// Because of the ADC gain, the voltage range is 0-3.6V, but the maximum sensor output is 3.3V, so the maximum ADC value is 3755 (3.3V * 4096 / 3.6V)
		
		// If the measured value is greater than 3755, set the sensor value to 0 to avoid negative values
		int16_t ses_val1 = ((3755 - p_data[0]) < 0) ? 0 : 3755 - p_data[0]; 
		int16_t ses_val2 = ((3755 - p_data[1]) < 0) ? 0 : 3755 - p_data[1];
		int16_t ses_val3 = ((3755 - p_data[2]) < 0) ? 0 : 3755 - p_data[2];

		// Store the sensor values and shoe side ID in the bulk data structure
		new_values_bulk.side = SIDE;
		new_values_bulk.data[row_counter].sens_val[0] = (uint16_t)ses_val1;
		new_values_bulk.data[row_counter].sens_val[1] = (uint16_t)ses_val2;
		new_values_bulk.data[row_counter].sens_val[2] = (uint16_t)ses_val3;

		// Start reading the accelerometer data from the sensor
		err = nrfx_twim_xfer(&i2c_inst, &i2c_data_desc, 0);
		if (err) {
			LOG_ERR("Failed to start I2C transfer: %d", err);
		}

		// Calculates and pushes the battery percentage to BAS if measurement is active
		if (battery_measurement_active) {
			uint32_t battery_level = 0;

			// Calculate the battery voltage from the ADC reading
			// The battery voltage is measured with a voltage divider, so the actual battery voltage is twice the measured voltage
			// The measured voltage is calculated as: (ADC value / 4096) * 2700mV * 2
			// 2700 * 2 = 5400, and we can use a bit shift to divide by 4096 (2^12) to get the battery voltage in mV

			uint32_t measured_voltage = ((uint32_t)p_data[3] * 5400) >> 12;

			// Battery level lookup table for voltage to percentage conversion
			typedef struct {
				uint16_t battery_voltage;
				uint16_t battery_percentage;
			} battery_level_t;

			// 14 voltage levels with corresponding battery percentages
			const battery_level_t battery_levels[] = {
				{ 4200, 100 },
				{ 4150, 95 },
				{ 4100, 90 },
				{ 4050, 85 },
				{ 4000, 80 },
				{ 3950, 75 },
				{ 3900, 70 },
				{ 3850, 60 },
				{ 3800, 50 },
				{ 3750, 40 },
				{ 3700, 30 },
				{ 3650, 20 },
				{ 3500, 10 },
				{ 3400, 5 }
			};

			// Find the first threshold reached (table is sorted descending)
			for (int i = 0; i < 14; i++) {
				if (measured_voltage >= battery_levels[i].battery_voltage) {
					battery_level = battery_levels[i].battery_percentage;
					break;
				}
			}

			// If the measured voltage is below the lowest threshold, set battery level to 0%
			if (measured_voltage < battery_levels[13].battery_voltage) {
				battery_level = 0;
			}

			err = ble_bas_battery_level_update(&ble_bas, conn_handle, battery_level);
			if (err) {
			// Ignore if not in a connection or notifications disabled in CCCD
				if (err != NRF_ERROR_NOT_FOUND && err != NRF_ERROR_INVALID_STATE) {
					LOG_ERR("Failed to update battery level, nrf_error %#x", err);
				}
			}

			// Disable battery measurement
			nrf_gpio_pin_write(VBAT_EN, BAT_READ_DIS);
			battery_measurement_active = 0;
		}
    }
}

// Function to send the data via BLE notifications after the I2C transfer is done and the accelerometer data is ready
void data_send(void)
{
	int err;

	// Convert the raw data to signed 16-bit integers
	int16_t acc_data_x = (int16_t)((i2c_acc_data_buffer[1] << 8) | (i2c_acc_data_buffer[0]));
	int16_t acc_data_y = (int16_t)((i2c_acc_data_buffer[3] << 8) | (i2c_acc_data_buffer[2]));
	int16_t acc_data_z = (int16_t)((i2c_acc_data_buffer[5] << 8) | (i2c_acc_data_buffer[4]));

	// Store the accelerometer values in the bulk data structure
	new_values_bulk.data[row_counter].accel_values[0] = acc_data_x;
	new_values_bulk.data[row_counter].accel_values[1] = acc_data_y;
	new_values_bulk.data[row_counter].accel_values[2] = acc_data_z;

	// Increment the row counter for the bulk data structure
	row_counter++;

	// If 10 rows of data are collected, send the bulk data structure via BLE notifications
	if (row_counter >= 10) {

		// Reset the row counter for the next bulk data structure
		row_counter = 0;

		// Write the packet number to the bulk data structure
		new_values_bulk.packet_num = packet_counter;

		// Increment the packet counter for the sent bulk data structure
		packet_counter++;

		// BLE GATT data structure encapsulating the new measurement values
		ble_gatts_value_t new_data = {
			.len     = sizeof(new_values_bulk),
			.offset  = 0,
			.p_value = (uint8_t*) &new_values_bulk,
		};

		// Send data structure to GATT server for read operations
		err = sd_ble_gatts_value_set(BLE_CONN_HANDLE_INVALID, sens_handle.value_handle, &new_data);
		if (err) {
			LOG_ERR("GATT value set error: %#x", err);
		}

		// If connection is valid, prepare data for notification
		if (conn_handle != BLE_CONN_HANDLE_INVALID) {

			uint8_t cccd[2] = {0};
			ble_gatts_value_t val = {
				.len     = sizeof(cccd),
				.offset  = 0,
				.p_value = cccd,
			};

			// Get the CCCD value
			err = sd_ble_gatts_value_get(conn_handle, sens_handle.cccd_handle, &val);
			if (err) {
				LOG_ERR("Checking CCCD for notifications error: %#x", err);
			}

			// Check if notifications are enabled in the CCCD
			bool notif_enabled = (err == NRF_SUCCESS) && (cccd[0] & BLE_GATT_HVX_NOTIFICATION);

			// Only send notification if notifications are enabled
			if (notif_enabled) {
				uint16_t notif_len = sizeof(new_values_bulk);

				// Notification data structure with the new measurement values
				ble_gatts_hvx_params_t new_notif = {
					.handle = sens_handle.value_handle,
					.type   = BLE_GATT_HVX_NOTIFICATION,
					.offset = 0,
					.p_len  = &notif_len,
					.p_data = (uint8_t*) &new_values_bulk,
				};

				// Send notification
				err = sd_ble_gatts_hvx(conn_handle, &new_notif);
				if (err) {
					LOG_ERR("GATT notification error: %#x", err);
				}
			}
		}
	}
}



/* ========= I2C Handler ========= */

// Handles all I2C events
void twim_handler (nrfx_twim_event_t const *p_event, void *p_context)
{
	switch (p_event->type) {
	case NRFX_TWIM_EVT_DONE:
		dready = 1;
		data_send(); // Send the data after the I2C transfer is done
		break;
	case NRFX_TWIM_EVT_ADDRESS_NACK:
		LOG_ERR("I2C transfer failed: NACK received after sending the address.");
		break;
	case NRFX_TWIM_EVT_DATA_NACK:
		LOG_ERR("I2C transfer failed: NACK received after sending a data byte.");
		break;
	case NRFX_TWIM_EVT_OVERRUN:
		LOG_ERR("I2C transfer failed: The unread data is replaced by new data.");
		break;
	case NRFX_TWIM_EVT_BUS_ERROR:
		LOG_ERR("I2C transfer failed: Bus error occurred.");
		break;
	default:
		LOG_ERR("I2C transfer failed: Unknown error occurred.");
	}
}



/* ========= ADC Configuration ========= */

// ADC configuration function (SAADC: Successive Approximation ADC)
uint32_t adc_init(void)
{
    uint32_t err;

	// Configuring hardware interrupt for SAADC
    IRQ_DIRECT_CONNECT(NRFX_IRQ_NUMBER_GET(NRF_SAADC), IRQ_PRIORITY, nrfx_saadc_irq_handler, 0);

    // SAADC init with SAADC interrupt priority
    err = nrfx_saadc_init(IRQ_PRIORITY);
    if (err) {
        return err;
	}

	// Pressure sensor channels configuration
    nrfx_saadc_channel_t channel0 = NRFX_SAADC_DEFAULT_CHANNEL_SE(NRFX_ANALOG_EXTERNAL_AIN0, 0); // Channel parameter macro for quick setup (pin, channel id)
	channel0.channel_config.gain = NRF_SAADC_GAIN1_4; // Reference voltage: 0.9V, Gain: 1/4, Max input voltage: 3.6V
	nrfx_saadc_channel_t channel1 = NRFX_SAADC_DEFAULT_CHANNEL_SE(NRFX_ANALOG_EXTERNAL_AIN1, 1);
	channel1.channel_config.gain = NRF_SAADC_GAIN1_4; // Reference voltage: 0.9V, Gain: 1/4, Max input voltage: 3.6V
	nrfx_saadc_channel_t channel2 = NRFX_SAADC_DEFAULT_CHANNEL_SE(NRFX_ANALOG_EXTERNAL_AIN2, 2);
	channel2.channel_config.gain = NRF_SAADC_GAIN1_4; // Reference voltage: 0.9V, Gain: 1/4, Max input voltage: 3.6V

	// Battery voltage measurement
	nrfx_saadc_channel_t channel3 = NRFX_SAADC_DEFAULT_CHANNEL_SE(NRFX_ANALOG_EXTERNAL_AIN7, 3);
	channel3.channel_config.gain = NRF_SAADC_GAIN1_3; // Reference voltage: 0.9V, Gain: 1/3, Max input voltage: 2.7V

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
	err = nrfx_saadc_simple_mode_set(channel_mask, NRF_SAADC_RESOLUTION_12BIT, NRF_SAADC_OVERSAMPLE_16X, data_update); // 12bit resolution, 16x oversampling
    if (err) {
        return err;
    }

	return 0;
}



/* ======= Custom initialization functions ======= */

// Initialize radio enable and antenna select pins on board
void rf_init(void)
{
	nrf_gpio_cfg_output(RF_SEL);
	nrf_gpio_cfg_output(RF_EN);

	nrf_gpio_pin_write(RF_SEL, RF_INT); // Internal antenna selected
	nrf_gpio_pin_write(RF_EN, RF_ENABLE); // Antenna enabled
}

// Initialize battery measurement enabling pin
int battery_meas_init(void)
{
	int err;
	nrf_gpio_cfg_output(VBAT_EN);

	nrf_gpio_pin_write(VBAT_EN, BAT_READ_EN); // Measurement enabled (for instant battery feedback after boot)

	// Start a single-shot timer to allow the battery measurement to settle before reading
	err = bm_timer_start(&battery_settle_timer, BM_TIMER_MS_TO_TICKS(10), NULL);
    if (err) {
        LOG_ERR("Timer start failed: %d", err);
		return err;
    }

	return 0;
}

// Initialize the status LED pin
static void led_init(void)
{
	nrf_gpio_cfg_output(USER_LED);
}



/* ========= Timer Handlers ========= */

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

// Enables battery measurement and starts a timer to allow the measurement to settle before reading
void battery_timer_handler(void *context)
{
	int err;
	ARG_UNUSED(context);

	// Enable battery measurement
	nrf_gpio_pin_write(VBAT_EN, BAT_READ_EN);

	// Start a single-shot timer to allow the battery measurement to settle before reading
	err = bm_timer_start(&battery_settle_timer, BM_TIMER_MS_TO_TICKS(10), NULL);
    if (err) {
        LOG_ERR("Timer start failed: %d", err);
    }

}

// Sets the battery measurement active flag after the settling time has passed
void battery_settle_timer_handler(void *context)
{
	ARG_UNUSED(context);

	battery_measurement_active = 1;
}

// Turns off the status LED after a timer expires
void status_led_off(void *context)
{
	ARG_UNUSED(context);
	
	nrf_gpio_pin_write(USER_LED, !BOARD_LED_ACTIVE_STATE);
}



/* ======= User functions ======= */

// Turns on the status LED
void status_led_on(void)
{
	nrf_gpio_pin_write(USER_LED, BOARD_LED_ACTIVE_STATE);
}



/* ========= Main Function ========= */

int main(void)
{
	int err;
	uint32_t nrf_err;


	/* ===== Initializations ===== */

	LOG_INF("Starting Sports tracking Device application.");

	// Initialize the status LED pin and turn it on to indicate that the application has started
	led_init();
	status_led_on();

	// Initialize radio enable and antenna select pins on board, enabling the internal antenna
	rf_init();


	/* == I2C Initializations == */

	// Start the TWIM instance
	err = twim_start();
	if (err) {
		LOG_ERR("Failed to start TWIM: %d", err);
	}
	
	// Flush the log buffer to ensure that all log messages are printed before proceeding
	while (LOG_PROCESS()) {
	}

	err = lisdux_wake();
	if (err == -2) {
		LOG_ERR("Timeout while waiting for the sensor to wake up.");
	}
	else if (err) {
		LOG_ERR("Failed to wake up the sensor: %d", err);
	}
	else {
		LOG_INF("Sensor woke up successfully, answering correctly.");
	}
	
	// Flush the log buffer to ensure that all log messages are printed before proceeding
	while (LOG_PROCESS()) {
	}

	err = lisdux_config();
	if (err == -2) {
		LOG_ERR("Timeout while waiting for the sensor to configure.");
	}
	else if (err) {
		LOG_ERR("Failed to configure the sensor: %d", err);
	}

	// Flush the log buffer to ensure that all log messages are printed before proceeding
	while (LOG_PROCESS()) {
	}


	/* == BLE Initializations == */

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

	// Enabling softdevice
	err = nrf_sdh_enable_request();
	if (err) {
		LOG_ERR("Failed to enable SoftDevice, err %d", err);
	}

	// Enabling bluetooth
	err = nrf_sdh_ble_enable(CONFIG_NRF_SDH_BLE_CONN_TAG);
	if (err) {
		LOG_ERR("Failed to enable BLE, err %d", err);
	}
	else {
		LOG_INF("BLE enabled");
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


	/* == ADC Initializations == */

	// Initialize ADC
	nrf_err = adc_init();
	if (nrf_err) {
		LOG_ERR("Failed to initialize ADC: %#x", nrf_err);
	}

	
	/* == Start BLE advertising == */

	nrf_err = ble_adv_init(&ble_adv, &ble_adv_cfg);
	if (nrf_err) {
		LOG_ERR("Failed to initialize BLE advertising, nrf_error %#x", nrf_err);
	}

	nrf_err = ble_adv_start(&ble_adv, BLE_ADV_MODE_FAST);
	if (nrf_err) {
		LOG_ERR("Failed to start advertising, nrf_error %#x", nrf_err);
	}

	LOG_INF("Advertising as %s", CONFIG_BLE_ADV_NAME);


	/* == Initialize timers == */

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

	err = bm_timer_init(&battery_settle_timer, BM_TIMER_MODE_SINGLE_SHOT, battery_settle_timer_handler);
	if (err) {
		LOG_ERR("Timer init failed: %d", err);
		return err;
	}

	err = bm_timer_init(&led_timer, BM_TIMER_MODE_SINGLE_SHOT, status_led_off);
	if (err) {
		LOG_ERR("Timer init failed: %d", err);
		return err;
	}


	/* == Start timers == */

	// Fast timer for ADC measurement triggering
	// 10 ms = 100 Hz sampling rate
    err = bm_timer_start(&sample_timer, BM_TIMER_MS_TO_TICKS(10), NULL);
    if (err) {
        LOG_ERR("Timer start failed: %d", err);
        return err;
    }

	// Slow timer for enabling battery measurement
	// 60 second measurement interval
	err = bm_timer_start(&battery_timer, BM_TIMER_MS_TO_TICKS(60000), NULL);
    if (err) {
        LOG_ERR("Timer start failed: %d", err);
        return err;
    }

	// Timer for turning off the status LED after 5 seconds
	err = bm_timer_start(&led_timer, BM_TIMER_MS_TO_TICKS(5000), NULL);
    if (err) {
        LOG_ERR("Timer start failed: %d", err);
        return err;
    }


	// Initialize battery measurement and start the first battery measurement after boot
	battery_meas_init();


	/* ===== Main cycle (mostly sleep state, wakes up only for events) ===== */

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
