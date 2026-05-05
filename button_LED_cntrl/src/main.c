/*
 * Control LEDs using buttons and interrupts.
 */

#include <bm/bm_buttons.h>
#include <zephyr/logging/log.h>
#include <zephyr/logging/log_ctrl.h>
#include <board-config.h>
#include <hal/nrf_gpio.h>

LOG_MODULE_REGISTER(app, CONFIG_APP_BUTTONS_LOG_LEVEL);

static void led_init(void)
{
	nrf_gpio_cfg_output(BOARD_PIN_LED_0);
	nrf_gpio_cfg_output(BOARD_PIN_LED_1);
	nrf_gpio_cfg_output(BOARD_PIN_LED_2);
	nrf_gpio_cfg_output(BOARD_PIN_LED_3);
}

static void led_handler(uint8_t lednum, uint8_t ledstate)
{
	static const uint32_t leds[] = {BOARD_PIN_LED_0, BOARD_PIN_LED_1, BOARD_PIN_LED_2, BOARD_PIN_LED_3};
	nrf_gpio_pin_write(leds[lednum], ledstate ? BOARD_LED_ACTIVE_STATE : !BOARD_LED_ACTIVE_STATE);
}

static void button_handler(uint8_t pin, uint8_t action)
{
	LOG_INF("Button event callback: %d, %d", pin, action);

	int lednum;

	switch (pin) //todo: #define
	{
	case 45: //todo: use define
		lednum=0;
		break;
	case 41:
		lednum=1;
		break;
	case 40:
		lednum=2;
		break;
	case 4:
		lednum=3;
		break;
	default:
		break;
	}

	led_handler(lednum, action);
}

int main(void)
{
	int err;

	LOG_INF("Button LED control sample started");

	led_init();

	struct bm_buttons_config configs[4] = {
		{
			.pin_number = BOARD_PIN_BTN_0,
			.active_state = BM_BUTTONS_ACTIVE_LOW,
			.pull_config = BM_BUTTONS_PIN_PULLUP,
			.handler = button_handler,
		},
		{
			.pin_number = BOARD_PIN_BTN_1,
			.active_state = BM_BUTTONS_ACTIVE_LOW,
			.pull_config = BM_BUTTONS_PIN_PULLUP,
			.handler = button_handler,
		},
		{
			.pin_number = BOARD_PIN_BTN_2,
			.active_state = BM_BUTTONS_ACTIVE_LOW,
			.pull_config = BM_BUTTONS_PIN_PULLUP,
			.handler = button_handler,
		},
		{
			.pin_number = BOARD_PIN_BTN_3,
			.active_state = BM_BUTTONS_ACTIVE_LOW,
			.pull_config = BM_BUTTONS_PIN_PULLUP,
			.handler = button_handler,
		},
	};

	err = bm_buttons_init(configs, ARRAY_SIZE(configs), BM_BUTTONS_DETECTION_DELAY_MIN_US);
	if (err) {
		LOG_ERR("Failed to initialize buttons, err: %d", err);
	}

	err = bm_buttons_enable();
	if (err) {
		LOG_ERR("Failed to enable buttons, err: %d", err);
	}

	LOG_INF("Buttons initialized, press any button to turn on the matching LED");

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
