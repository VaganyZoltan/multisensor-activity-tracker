/*
 * Blinking LEDs sample using interrupts and timers.
 */

#include <zephyr/logging/log.h>
#include <zephyr/logging/log_ctrl.h>

#include <hal/nrf_gpio.h>
#include <nrfx_saadc.h>
#include <hal/nrf_saadc.h>

#include <board-config.h>

#include <bm/bm_timer.h>


LOG_MODULE_REGISTER(app, CONFIG_APP_LEDS_LOG_LEVEL);

static struct bm_timer sample_timer;

// Ide teszi majd a driver a mért értéket
static nrf_saadc_value_t sample_val;

void adc_init(void)
{
    // 1. Létrehozzuk a csatornát a gyári makróval (ez hibátlanul kitölti a belső mezőket a háttérben)
    nrfx_saadc_channel_t channel = NRFX_SAADC_DEFAULT_CHANNEL_SE(NRFX_ANALOG_EXTERNAL_AIN1, 0);

    // 2. Csak azokat írjuk felül, amik a 3.3V-os potihoz kellenek:
    channel.channel_config.gain      = NRF_SAADC_GAIN1_4;
    channel.channel_config.reference = NRF_SAADC_HAS_REFERENCE_VDD4;

}

uint16_t adc_read(void)
{
    // 4. Buffer megadása (1 darab minta)
    nrfx_saadc_buffer_set(&sample_val, 1);

    // 5. Mérés elindítása és bevárása
    nrfx_saadc_mode_trigger();

    // Negatív zaj kiszűrése
    if (sample_val < 0) {
        return 0;
    }
    return (uint16_t)sample_val;
}

static void sample_timeout_handler(void)
{
	static uint16_t led_state = 0;
    
    led_state = adc_read();
    
    LOG_INF("ADC interrupt! LED is %d", led_state);
}

int main(void)
{
	int err;

	LOG_INF("LEDs sample started");


	err = bm_timer_init(&sample_timer, BM_TIMER_MODE_REPEATED, sample_timeout_handler);
    if (err) {
        LOG_ERR("Timer init failed: %d", err);
        return err;
    }
	
	adc_init();

	err = bm_timer_start(&sample_timer, BM_TIMER_MS_TO_TICKS(500), NULL);
    if (err) {
        LOG_ERR("Timer start failed: %d", err);
        return err;
    }

    LOG_INF("Sampling started with interrupts.");

	while (true) {
		while (LOG_PROCESS()) {
		}
		
		__WFE();
		__SEV();
		__WFE();
	}

	return 0;
}
