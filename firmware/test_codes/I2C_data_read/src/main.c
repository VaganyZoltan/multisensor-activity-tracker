/*
 * Test application for I2C data read from LIS2DUXS12 sensor.
 * This application initializes the I2C interface and reads data from the LIS2DUXS12 sensor.
 */

#include <zephyr/logging/log.h>
#include <zephyr/logging/log_ctrl.h>

#include <hal/nrf_gpio.h>

#include <zephyr/kernel.h> /* k_busy_wait() */
#include <zephyr/sys_clock.h> /* USEC_PER_MSEC */

#include <zephyr/irq.h>
#include <board-config.h>

// I2C driver
#include <nrfx_twim.h>

// I2C interrupt priority
#define IRQ_PRIORITY 5

// ===== LIS2DUXS12 sensor adresses =====

// LIS2DUXS12 I2C address
#define LIS_ADR 0x18 

// WHO_AM_I register address
#define WHO_AM_I_ADR 0x0F

// WHO_AM_I register expected value
#define WHO_AM_I_VAL 0x47

// CTRL4 register address
#define CTRL4_ADR 0x13 // CTRL5 is at the text adress 0x14, so we will use auto increment to read it

// CTRl4 and CTRL5 configuration values
#define CTRL4_CFG 0x20 // BDU
#define CTRL5_CFG 0x83 // ODR = 100 Hz, BW = ODR/2, Sensitivity = +-16g

// First data output register address, auto increment will be used to read all 6 data registers
#define DATA_ADR 0x28 


LOG_MODULE_REGISTER(app, CONFIG_APP_BLE_LBS_LOG_LEVEL); // Configure logging

// Data ready flag
static volatile bool dready = 0;

// Data buffer for I2C read
static uint8_t i2c_check_data_buffer = 0;
static uint8_t i2c_acc_data_buffer[6];

// Register addresses for I2C read
static uint8_t check_reg_address = WHO_AM_I_ADR;
static uint8_t data_reg_address = DATA_ADR;

// Bulk write to CTRL4 and CTRL5 registers with auto increment
static uint8_t ctrl_reg_set [] = {CTRL4_ADR, CTRL4_CFG, CTRL5_CFG}; 


// Transfer parameters for I2C to wake up the sensor and check the configuration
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

// TWIM interrupt handler declaration
ISR_DIRECT_DECLARE(twim_direct_isr)
{
	nrfx_twim_irq_handler(&i2c_inst);
	return 0;
}

// TWIM handler
void twim_handler (nrfx_twim_event_t const *p_event, void *p_context)
{
	switch (p_event->type) {
	case NRFX_TWIM_EVT_DONE:
		dready = 1;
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


// Initialize radio enable and antenna select pins on board
// Default init values: internal antenna selected, antenna enabled
void rf_init(void)
{
	nrf_gpio_cfg_output(RF_SEL);
	nrf_gpio_cfg_output(RF_EN);

	nrf_gpio_pin_write(RF_SEL, RF_INT);
	nrf_gpio_pin_write(RF_EN, RF_ENABLE);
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

int lisdux_read_data(void)
{
	int err;
	dready = 0;

	// Read the accelerometer data from the sensor
	err = nrfx_twim_xfer(&i2c_inst, &i2c_data_desc, 0);

	if (err) {
		return err;
	}

	// Wait for the trasfer to complete
	while (!dready) {
		// Do nothing, just wait
		// This is a blocking call, but the final version will be event-driven, so this is just for testing
		// For this reason, timeout is not implemented here

	}

	// Convert the raw data to signed 16-bit integers
	int16_t acc_data_x = (int16_t)((i2c_acc_data_buffer[1] << 8) | (i2c_acc_data_buffer[0]));
	int16_t acc_data_y = (int16_t)((i2c_acc_data_buffer[3] << 8) | (i2c_acc_data_buffer[2]));
	int16_t acc_data_z = (int16_t)((i2c_acc_data_buffer[5] << 8) | (i2c_acc_data_buffer[4]));

	LOG_INF("Accelerometer values: X=%d, Y=%d, Z=%d", acc_data_x, acc_data_y, acc_data_z);

	return 0;
}

int main(void)
{
	int err;

	// Initialize radio enable and antenna select pins on board, enabling the internal antenna
	rf_init();

	// Wait for the logging system to process any pending log messages
	while (LOG_PROCESS()) {
		}

	// Wait for 2 seconds to allow the UART to initialize and the logging even after a hard reset
	k_busy_wait(2000 * USEC_PER_MSEC);

	LOG_INF("Na lassuk a medvet");

	// Start the TWIM instance
	err = twim_start();

	if (err) {
		LOG_ERR("Failed to start TWIM: %d", err);
	}
	else {
		LOG_INF("TWIM started successfully.");
	}

	// Wait for the TWIM instance to start
	while (LOG_PROCESS()) {
		}

	LOG_INF("Wake up the sensor and check if it is responding correctly.");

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
	
	while (LOG_PROCESS()) {
		}

	err = lisdux_config();

	if (err == -2) {
		LOG_ERR("Timeout while waiting for the sensor to configure.");
	}
	else if (err) {
		LOG_ERR("Failed to configure the sensor: %d", err);
	}
	else {
		LOG_INF("Sensor configured successfully.");
	}

	while (1)
	{
		while (LOG_PROCESS()) {
		}

		err = lisdux_read_data();

		if (err) {
			LOG_ERR("Failed to read data from the sensor: %d", err);
		}

		while (LOG_PROCESS()) {
		}

		k_busy_wait(250 * USEC_PER_MSEC);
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
