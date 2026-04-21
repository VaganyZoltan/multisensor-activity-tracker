/*
 * Blinking LEDs sample using interrupts and timers.
 */

#include <zephyr/logging/log.h>
#include <zephyr/logging/log_ctrl.h>

#include <hal/nrf_gpio.h>

#include <board-config.h>

#include <bm/bm_timer.h>

LOG_MODULE_REGISTER(app, CONFIG_APP_LEDS_LOG_LEVEL);

static void led_init(void)
{
	nrf_gpio_cfg_output(BOARD_PIN_LED_0);
}

static void led_on(void)
{
	nrf_gpio_pin_write(BOARD_PIN_LED_0, BOARD_LED_ACTIVE_STATE);
}

static void led_off(void)
{
	nrf_gpio_pin_write(BOARD_PIN_LED_0, !BOARD_LED_ACTIVE_STATE);
}

static struct bm_timer blink_timer;

static void blink_timeout_handler(void *context)
{
	static bool led_state = false;
    led_state = !led_state;
    
    if (led_state) {
        led_on();
    } else {
        led_off();
    }
    
    LOG_INF("Timer interrupt! LED is %s", led_state ? "ON" : "OFF");
}

int main(void)
{
	int err;

	LOG_INF("LEDs sample started");

	/* Initialize the LED */
	led_init();

	err = bm_timer_init(&blink_timer, BM_TIMER_MODE_REPEATED, blink_timeout_handler);
    if (err) {
        LOG_ERR("Timer init failed: %d", err);
        return err;
    }

	err = bm_timer_start(&blink_timer, BM_TIMER_MS_TO_TICKS(500), NULL);
    if (err) {
        LOG_ERR("Timer start failed: %d", err);
        return err;
    }

    LOG_INF("Blinker started with interrupts.");

	while (true) {
		while (LOG_PROCESS()) {
		}

		__WFE();
		__SEV();
		__WFE();
	}

	return 0;
}
