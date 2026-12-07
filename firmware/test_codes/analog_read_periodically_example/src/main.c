/*
 * SAADC olvasás példa timerrel.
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
static nrf_saadc_value_t sample_val;
static volatile bool trigger_adc_sample = false;

void adc_init(void)
{
    nrfx_err_t err;

    // 1. SAADC Driver inicializálása
    err = nrfx_saadc_init(NRFX_SAADC_DEFAULT_CONFIG_IRQ_PRIORITY);
    if (err != NRFX_SUCCESS) {
        LOG_ERR("nrfx_saadc_init hiba: %08x", err);
    }

    // 2. Csatorna struktúra létrehozása a 0-s csatornára (sorszám: 0!)
    // A DEFAULT_CHANNEL_SE makró automatikusan beállítja az 54L15-höz érvényes referenciát és gain-t
    nrfx_saadc_channel_t channel = NRFX_SAADC_DEFAULT_CHANNEL_SE(NRFX_ANALOG_EXTERNAL_AIN1, 0);

    // 3. Csatorna átadása a drivernek
    err = nrfx_saadc_channel_config(&channel);
    if (err != NRFX_SUCCESS) {
        LOG_ERR("nrfx_saadc_channel_config hiba: %08x", err);
    }

    // 4. Simple mode aktiválása (itt kell a bitmaszk: 1UL << 0)
    err = nrfx_saadc_simple_mode_set((1UL << 0),
                                     NRF_SAADC_RESOLUTION_12BIT,
                                     NRF_SAADC_OVERSAMPLE_DISABLED,
                                     NULL);
    if (err != NRFX_SUCCESS) {
        LOG_ERR("nrfx_saadc_simple_mode_set hiba: %08x", err);
    }
}

uint16_t adc_read(void)
{
    // Buffer megadása (1 darab minta)
    nrfx_saadc_buffer_set(&sample_val, 1);

    // Mérés elindítása és bevárása
    nrfx_saadc_mode_trigger();

    // Negatív zaj kiszűrése
    if (sample_val < 0) {
        return 0;
    }
    return (uint16_t)sample_val;
}

static void sample_timeout_handler(void)
{
    // A megszakításban csak jelezzük, hogy ideje mérni, és felébresztjük a CPU-t
    trigger_adc_sample = true;
}

int main(void)
{
    int err;

    LOG_INF("SAADC sample started");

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

    LOG_INF("Sampling started.");

    while (true) {
        // Ha lejárt az 500 ms, a főciklusban olvasunk
        if (trigger_adc_sample) {
            trigger_adc_sample = false;
            uint16_t val = adc_read();
            LOG_INF("Mert ADC ertek: %d", val);
        }

        while (LOG_PROCESS()) {
        }

        __WFE();
        __SEV();
        __WFE();
    }

    return 0;
}
