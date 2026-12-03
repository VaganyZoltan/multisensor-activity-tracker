/*
 * Reads 4 analog inputs and sends the data through BLE GATT service with the identification of the shoe (L or R)
 *
 * Packet size (matching the previously written client software requirements): 9 bytes
 * (1 byte: ID of the shoe, 2 bytes / analog channel data)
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

// I2C definitions
#define WHO_AM_I_REG 0x0F
#define IRQ_PRIORITY 5

// Logging
LOG_MODULE_REGISTER(app, CONFIG_APP_BLE_LBS_LOG_LEVEL); // Configure logging

// Data ready flag
static volatile bool dready = 0;

// Data buffer for I2C read
static uint8_t i2c_data_buffer = 0;

// Register address for I2C read
static uint8_t reg_address = WHO_AM_I_REG;

//Transfer parameters for I2C read
static nrfx_twim_xfer_desc_t i2c_xfer_desc = {
	.type = NRFX_TWIM_XFER_TXRX,
	.address = 0x18,
	.primary_length = sizeof(reg_address),
	.secondary_length = sizeof(i2c_data_buffer),
	.p_primary_buf = &reg_address,
	.p_secondary_buf = &i2c_data_buffer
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
		LOG_INF("I2C transfer completed successfully.");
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

//TWIM init and start
void twim_start(void)
{
	// I2C configuration with the actual physical pins and the predefined priority, and the default frequency (100 kHz)
	nrfx_twim_config_t twim_config = NRFX_TWIM_DEFAULT_CONFIG(I2C_SCL, I2C_SDA);
	twim_config.interrupt_priority = IRQ_PRIORITY;

	// We need to connect the IRQ manually
	IRQ_DIRECT_CONNECT(NRFX_IRQ_NUMBER_GET(BOARD_APP_TWIM_INST),
			   IRQ_PRIORITY,
			   twim_direct_isr, 0);

	irq_enable(NRFX_IRQ_NUMBER_GET(BOARD_APP_TWIM_INST));

	// Initialize the TWIM instance
	int err = nrfx_twim_init(&i2c_inst, &twim_config, twim_handler, NULL);
	if (err != 0) {
		LOG_ERR("Failed to initialize I2C: %d", err);
		return;
	}

	LOG_INF("TWIM init was successful.");

	// Enable the TWIM instance
	nrfx_twim_enable(&i2c_inst);

	LOG_INF("TWIM enabled.");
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


int main(void)
{
	int err;

	// Initialize radio enable and antenna select pins on board, enabling the internal antenna
	rf_init();

	// Waiting for UaRT to initialize and the logging even after a hard reset
	k_busy_wait(2000 * USEC_PER_MSEC);

	LOG_INF("Na lassuk a medvet!");

	// Flush Log messages
	while (LOG_PROCESS()) {
		}

	// Start the TWIM instance
	twim_start();

	while (LOG_PROCESS()) {
		}

	// Wake up the sensor and check if it is responding, trying until it responds or timeout occurs
	while (1)
	{
		while (LOG_PROCESS()) {
		}

		LOG_INF("Starting communication with the sensor.");

		dready = 0;
		i2c_data_buffer = 0;

		// Start the I2C transfer to read the WHO_AM_I register
		err = nrfx_twim_xfer(&i2c_inst, &i2c_xfer_desc, 0);

		if(err != 0) {
			LOG_ERR("Failed to start I2C transfer: %d", err);
			return err;
		}

		LOG_INF("Waiting for response from the sensor...");

		int i = 0;

		while (LOG_PROCESS()) {
		}

		// Wait for the I2C transfer to complete, with a timeout
		while (!dready) {
		
			while (LOG_PROCESS()) {
			}

			k_busy_wait(50 * USEC_PER_MSEC);
			i++;
			if (i >= 10) {
				LOG_ERR("I2C transfer timeout.");
				break;
			}

			LOG_INF("Waiting for I2C transfer to complete...");
		}

		// Check if the I2C transfer completed successfully
		if (dready) {
			LOG_INF("I2C transfer completed successfully.");
			break;
		} else {
			LOG_ERR("I2C transfer failed to complete, retrying.");
		}
	}

	// Check if the sensor is responding with the correct WHO_AM_I value
	LOG_INF("Value: 0x%02X.", i2c_data_buffer);
	
	while (LOG_PROCESS()) {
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
