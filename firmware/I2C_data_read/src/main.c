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


// I2C
#include <nrfx_twim.h>

#define WHO_AM_I_REG 0x0F

#define IRQ_PRIORITY 5

LOG_MODULE_REGISTER(app, CONFIG_APP_BLE_LBS_LOG_LEVEL); // Configure logging

//Data ready flag
static volatile bool dready = 0;

//Data buffer for I2C read
static uint8_t i2c_check_data_buffer = 0;
static uint8_t i2c_acc_data_buffer[6];

static uint8_t check_reg_address = WHO_AM_I_REG;
static uint8_t ctrl4_reg_address = 0x13;
static uint8_t ctrl5_reg_address = 0x14;

static uint8_t ctrl4_reg_data = 0x20;
static uint8_t ctrl5_reg_data = 0x83;

static uint8_t data_reg_address = 0x28;

static uint8_t ctrl_reg_set [] = {0x13, 0x20, 0x83};



//Transfer parameters for I2C read
static nrfx_twim_xfer_desc_t i2c_wake_desc = {
	.type = NRFX_TWIM_XFER_TXRX,
	.address = 0x18,
	.primary_length = sizeof(check_reg_address),
	.secondary_length = sizeof(i2c_check_data_buffer),
	.p_primary_buf = &check_reg_address,
	.p_secondary_buf = &i2c_check_data_buffer
};

static nrfx_twim_xfer_desc_t i2c_config_desc = {
	.type = NRFX_TWIM_XFER_TX,
	.address = 0x18,
	.primary_length = sizeof(ctrl_reg_set),
	.secondary_length = 0,
	.p_primary_buf = ctrl_reg_set,
	.p_secondary_buf = NULL
};

static nrfx_twim_xfer_desc_t i2c_data_desc = {
	.type = NRFX_TWIM_XFER_TXRX,
	.address = 0x18,
	.primary_length = sizeof(data_reg_address),
	.secondary_length = sizeof(i2c_acc_data_buffer),
	.p_primary_buf = &data_reg_address,
	.p_secondary_buf = i2c_acc_data_buffer
};

//TWIM instance
static nrfx_twim_t i2c_inst = NRFX_TWIM_INSTANCE(BOARD_APP_TWIM_INST);

ISR_DIRECT_DECLARE(twim_direct_isr)
{
	nrfx_twim_irq_handler(&i2c_inst);
	return 0;
}

//TWim handler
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
	nrfx_twim_config_t twim_config = NRFX_TWIM_DEFAULT_CONFIG(I2C_SCL, I2C_SDA);
	twim_config.interrupt_priority = IRQ_PRIORITY;

	/* We need to connect the IRQ ourselves. */
	IRQ_DIRECT_CONNECT(NRFX_IRQ_NUMBER_GET(BOARD_APP_TWIM_INST),
			   IRQ_PRIORITY,
			   twim_direct_isr, 0);

	irq_enable(NRFX_IRQ_NUMBER_GET(BOARD_APP_TWIM_INST));

	int err = nrfx_twim_init(&i2c_inst, &twim_config, twim_handler, NULL);
	if (err != 0) {
		LOG_ERR("Failed to initialize I2C: %d", err);
		return;
	}

	LOG_INF("TWIM init was successful.");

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


int lisdux_wake(void)
{
	int err;

	dready = 0;
	i2c_check_data_buffer = 0;

	err = nrfx_twim_xfer(&i2c_inst, &i2c_wake_desc, 0);

	k_busy_wait(25 * USEC_PER_MSEC);

	err = nrfx_twim_xfer(&i2c_inst, &i2c_wake_desc, 0);

	while (!dready) {
		
		err = nrfx_twim_xfer(&i2c_inst, &i2c_wake_desc, 0);
		
	}

	if (i2c_check_data_buffer == 0x47) {
		LOG_INF("Szoba allt velem a lisdux.");
		return 0;
	} else {
		LOG_ERR("Megsertodott a lisdux.");
		return -1;
	}

}

int lisdux_config(void)
{
	int err;
	dready = 0;

	err = nrfx_twim_xfer(&i2c_inst, &i2c_config_desc, 0);


	while (!dready) {
		
	}

	LOG_INF("Celba ert a galambposta.");

	while (LOG_PROCESS()) {
		}

	return err;
}

int lisdux_read_data(void)
{
	int err;
	dready = 0;
	err = nrfx_twim_xfer(&i2c_inst, &i2c_data_desc, 0);

	while (!dready) {
		
	}

	int16_t acc_data_x = (int16_t)((i2c_acc_data_buffer[1] << 8) | (i2c_acc_data_buffer[0]));
	int16_t acc_data_y = (int16_t)((i2c_acc_data_buffer[3] << 8) | (i2c_acc_data_buffer[2]));
	int16_t acc_data_z = (int16_t)((i2c_acc_data_buffer[5] << 8) | (i2c_acc_data_buffer[4]));

	LOG_INF("Megjöttek a szavazas eredmenyei: X=%d, Y=%d, Z=%d", acc_data_x, acc_data_y, acc_data_z);

	while (LOG_PROCESS()) {
		}


	return err;
}

int main(void)
{
	int err;

	// Initialize radio enable and antenna select pins on board, enabling the internal antenna
	rf_init();

	LOG_INF("Na lassuk a medvet");

	while (LOG_PROCESS()) {
		}

	k_busy_wait(2000 * USEC_PER_MSEC);

	twim_start();

	while (LOG_PROCESS()) {
		}

	LOG_INF("Na szolitsuk meg");

	err = lisdux_wake();
	
	while (LOG_PROCESS()) {
		}

	err = lisdux_config();

	while (1)
	{
		while (LOG_PROCESS()) {
		}

		err = lisdux_read_data();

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
