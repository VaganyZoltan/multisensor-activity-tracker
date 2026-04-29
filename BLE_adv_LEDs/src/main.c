/*
 * Toggle LEDs using buttons and interrupts.
 */

#include <bm/softdevice_handler/nrf_sdh.h>
#include <bm/softdevice_handler/nrf_sdh_ble.h>
#include <bm/bluetooth/ble_adv.h>
#include <bm/bluetooth/ble_conn_params.h>
#include <bm/bluetooth/ble_radio_notification.h>
#include <bm/bm_buttons.h>
#include <zephyr/logging/log.h>
#include <zephyr/logging/log_ctrl.h>
#include <board-config.h>
#include <hal/nrf_gpio.h>

#define btn_0 45
#define btn_1 41
#define btn_2 40
#define btn_3 4

LOG_MODULE_REGISTER(app, CONFIG_APP_BLE_RADIO_NOTIFICATION_LOG_LEVEL);

/* BLE advertising instance */
BLE_ADV_DEF(ble_adv);

static void led_init(void)
{
	nrf_gpio_cfg_output(BOARD_PIN_LED_0);
	nrf_gpio_cfg_output(BOARD_PIN_LED_1);
	nrf_gpio_cfg_output(BOARD_PIN_LED_2);
	nrf_gpio_cfg_output(BOARD_PIN_LED_3);
}

static void led_handler(bool* ledstate)
{
	static const uint32_t leds[] = {BOARD_PIN_LED_0, BOARD_PIN_LED_1, BOARD_PIN_LED_2, BOARD_PIN_LED_3};

	for(int i=0; i<4; i++)
	{
		nrf_gpio_pin_write(leds[i], ledstate[i] ? BOARD_LED_ACTIVE_STATE : !BOARD_LED_ACTIVE_STATE);
	}
}

static void ble_adv_evt_handler(struct ble_adv *adv, const struct ble_adv_evt *adv_evt)
{
	switch (adv_evt->evt_type) {
	case BLE_ADV_EVT_ERROR:
		LOG_ERR("Advertising error %d", adv_evt->error.reason);
		break;
	default:
		break;
	}
}

static void on_conn_params_evt(const struct ble_conn_params_evt *evt)
{
	uint32_t nrf_err;

	switch (evt->evt_type) {
	case BLE_CONN_PARAMS_EVT_REJECTED:
		nrf_err = sd_ble_gap_disconnect(evt->conn_handle,
						BLE_HCI_CONN_INTERVAL_UNACCEPTABLE);
		if (nrf_err) {
			LOG_ERR("Disconnect failed on conn params update rejection, nrf_error %#x",
				nrf_err);
		} else {
			LOG_INF("Disconnected from peer, unacceptable conn params");
		}
		break;

	default:
		break;
	}
}

	// 1. Definiáljuk a saját adatunkat
	static uint8_t my_custom_data[] = { 'H', 'a', 'l', 'o' }; // 4 bájtos példa adat

	// 2. Létrehozzuk a gyártói adat struktúrát
	static struct ble_adv_data_manufacturer manuf_data = {
		.company_identifier = 0x0059, // Nordic Semiconductor ID
		.data = my_custom_data,
		.len    = sizeof(my_custom_data)
	};

	static struct ble_adv_config ble_adv_cfg = {
		.conn_cfg_tag = CONFIG_NRF_SDH_BLE_CONN_TAG,
		.evt_handler = ble_adv_evt_handler,
		.adv_data = {
			.name_type = BLE_ADV_DATA_NO_NAME,
			.flags = BLE_GAP_ADV_FLAGS_LE_ONLY_GENERAL_DISC_MODE,
			.manufacturer_data = & manuf_data
		},

	};

static uint8_t m_custom_data_buffer[24];

void update_advertising_data(uint8_t *new_data, uint8_t len)
{
    // 1. Megállítjuk a hirdetést (opcionális, de ajánlott)
	uint32_t nrf_err = sd_ble_gap_adv_stop(ble_adv.adv_handle);

	if (nrf_err == NRF_SUCCESS) {
		LOG_INF("Advertising stopped successfully");
	} else {
		LOG_ERR("Failed to stop advertising, error: 0x%x", nrf_err);
	}

	// B. Másoljuk az adatot a FIX pufferbe (nem csak a pointert!)
    if (len > sizeof(m_custom_data_buffer)) len = sizeof(m_custom_data_buffer);
    memcpy(m_custom_data_buffer, new_data, len);

    // C. Frissítsük a konfigurációs struktúrát
    // Feltételezve, hogy a manuf_data struktúra globálisan elérhető
    ble_adv_cfg.adv_data.manufacturer_data->data = m_custom_data_buffer;
    ble_adv_cfg.adv_data.manufacturer_data->len  = len;

    // D. EZ A KULCS: Szólunk a stacknek, hogy változott az adat
    // Ez a függvény újrakódolja a csomagot és beküldi a rádiónak
    nrf_err = ble_adv_init(&ble_adv, &ble_adv_cfg);
    if (nrf_err != NRF_SUCCESS) {
        LOG_ERR("Adat frissítése sikertelen: 0x%x", nrf_err);
        return; 
    }

    // E. Újraindítás
    nrf_err = ble_adv_start(&ble_adv, BLE_ADV_MODE_FAST);
    if (nrf_err != NRF_SUCCESS) {
        LOG_ERR("Újraindítás sikertelen: 0x%x", nrf_err);
    }
}

static void button_handler(uint8_t pin, uint8_t action)
{
	int lednum;
	static bool leds[4] = {false, false, false, false};

	if(action)
	{	
		switch (pin)
		{
		case btn_0:
			leds[0] = !leds[0];
			lednum = 0;
			break;
		case btn_1:
			leds[1] = !leds[1];
			lednum = 1;
			break;
		case btn_2:
			leds[2] = !leds[2];
			lednum = 2;
			break;
		case btn_3:
			leds[3] = !leds[3];
			lednum = 3;
			break;
		default:
			break;
		}

		led_handler(leds);
		LOG_INF("LED: %d, is: %d", lednum, leds[lednum]);

		static uint8_t data[] = {'c'};
		update_advertising_data(data, sizeof(data));
	}
}

int main(void)
{
	int err;
	uint32_t nrf_err;

	LOG_INF("Button LED toggle sample started");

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

	LOG_INF("Buttons initialized, press any button to toggle the matching LED");

	LOG_INF("App Started");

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

	nrf_err = ble_conn_params_evt_handler_set(on_conn_params_evt);
	if (nrf_err) {
		LOG_ERR("Failed to setup conn param event handler, nrf_error %#x", nrf_err);
	}

	nrf_err = ble_adv_init(&ble_adv, &ble_adv_cfg);
	if (nrf_err) {
		LOG_ERR("Failed to initialize advertising, nrf_error %#x", nrf_err);
	}

	nrf_err = ble_adv_start(&ble_adv, BLE_ADV_MODE_FAST);
	if (nrf_err) {
		LOG_ERR("Failed to start advertising, nrf_error %#x", nrf_err);
	}

	LOG_INF("Advertising as %s", CONFIG_BLE_ADV_NAME);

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
