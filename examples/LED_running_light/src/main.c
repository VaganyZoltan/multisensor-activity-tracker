/*
 * Sample application to test button interrupts and controlling LEDs.
 */

#include <zephyr/kernel.h> /* k_busy_wait() */
#include <zephyr/sys_clock.h> /* USEC_PER_MSEC */
#include <zephyr/logging/log.h>
#include <zephyr/logging/log_ctrl.h>

#include <hal/nrf_gpio.h>

#include <board-config.h>

LOG_MODULE_REGISTER(app, CONFIG_APP_LEDS_LOG_LEVEL);

static void led_init(void)
{
	nrf_gpio_cfg_output(BOARD_PIN_LED_0);
	nrf_gpio_cfg_output(BOARD_PIN_LED_1);
	nrf_gpio_cfg_output(BOARD_PIN_LED_2);
	nrf_gpio_cfg_output(BOARD_PIN_LED_3);
}

static void led_on(uint32_t led_pin)
{
	nrf_gpio_pin_write(led_pin, BOARD_LED_ACTIVE_STATE);
}

static void led_off(uint32_t led_pin)
{
	nrf_gpio_pin_write(led_pin, !BOARD_LED_ACTIVE_STATE);
}

static void led_handler(uint32_t lednum, bool ledstate)
{
	switch (lednum)
	{
	case 0:
		if(ledstate)
		{
			led_on(BOARD_PIN_LED_0);
		}
		else
		{
			led_off(BOARD_PIN_LED_0);
		}
		break;
	case 1:
		if(ledstate)
		{
			led_on(BOARD_PIN_LED_1);
		}
		else
		{
			led_off(BOARD_PIN_LED_1);
		}
		break;
	case 2:
		if(ledstate)
		{
			led_on(BOARD_PIN_LED_2);
		}
		else
		{
			led_off(BOARD_PIN_LED_2);
		}
		break;
	case 3:
		if(ledstate)
		{
			led_on(BOARD_PIN_LED_3);
		}
		else
		{
			led_off(BOARD_PIN_LED_3);
		}
		break;
	
	default:
		break;
	}
}

int main(void)
{
	LOG_INF("LED running lights sample sarted. Enjoy! ;)");

	/* Initialize the LED */
	led_init();

	bool dir = 1;
	led_handler(0, true);
	k_busy_wait(500 * USEC_PER_MSEC);

	while (true) {
		while (LOG_PROCESS()) {
		}

		if(dir)
		{
			for(int i=1; i<=3; i++)
			{
				led_handler(i, true);
				led_handler(i-1, false);
					
				if(i==3)
				{
					dir = 0;
				}

				k_busy_wait(500 * USEC_PER_MSEC);
			}
		}
		
		else
		{
			for(int i=2; i>=0; i--)
			{
				led_handler(i, true);
				led_handler(i+1, false);

				if(i==0)
				{
					dir = 1;
				}

				k_busy_wait(500 * USEC_PER_MSEC);
			}
		}
	}

	return 0;
}
