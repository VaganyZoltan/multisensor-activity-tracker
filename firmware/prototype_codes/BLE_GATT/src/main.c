/*
 * Toggle LEDs using buttons and transfer the state of the LEDs to the connected device using GATT services.
 */

#include <ble_gap.h>
#include <ble_gatts.h>
#include <ble_types.h>
#include <nrf_soc.h>
#include <bm/softdevice_handler/nrf_sdh.h>
#include <bm/softdevice_handler/nrf_sdh_ble.h>
#include <bm/bluetooth/ble_adv.h>
#include <bm/bluetooth/services/ble_lbs.h>
#include <bm/bluetooth/services/ble_dis.h>
#include <bm/bm_buttons.h>

#include <zephyr/logging/log.h>
#include <zephyr/logging/log_ctrl.h>

#include <board-config.h>

#define btn_0 45
#define btn_1 41
#define btn_2 40
#define btn_3 4

LOG_MODULE_REGISTER(app, CONFIG_APP_BLE_LBS_LOG_LEVEL);

BLE_ADV_DEF(ble_adv); /* BLE advertising instance */


// Custom UUIDs

// Service
const ble_uuid_t serv_uuid = {
	.uuid = 0x1523,
	.type = BLE_UUID_TYPE_BLE,
};

// LED characteristic
const ble_uuid_t led_uuid = {
	.uuid = 0x1524,
	.type = BLE_UUID_TYPE_BLE,
};

// Service and Characteristic handles
static uint16_t serv_handle;
static ble_gatts_char_handles_t led_handle;

// Init user data
const uint8_t led_state [] = {0,0,0,0}; // LEDs are initially off

// LED characteristic and descpriptor attributes
const ble_gatts_attr_md_t char_atr = {
		.read_perm = { // Read permission, no security needed
			.sm = 1,
			.lv = 1,
		},
		.vloc = BLE_GATTS_VLOC_STACK, // User data location
	};

// LED charcteristic parameters
static ble_gatts_attr_t led_data = {
	.p_uuid = &led_uuid,
	.p_attr_md = &char_atr,
	.init_len = 4,
	.max_len = 4,
	.p_value = led_state, // init user data
};

// LED descriptor value
const uint8_t led_char_name[] = "LED Status";

// CCCD attributes (for notifications), should be writeable (client subscibing for notification)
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

// LED characteristic metadata including descriptor
const ble_gatts_char_md_t led_md = {
	.char_props = { // Enable read and notify operations
		.read = 1,
		.notify = 1,
	},
	.p_char_user_desc = led_char_name,
    .char_user_desc_size = sizeof(led_char_name) - 1, // -1 : no \0 char
    .char_user_desc_max_size = sizeof(led_char_name) - 1,
    .p_user_desc_md = &char_atr,
	.p_cccd_md = &cccd_atr,
};

// Init custom GATT service and characteristic using data structures above
uint32_t custom_gatt_init(void){
	uint32_t err = sd_ble_gatts_service_add(BLE_GATTS_SRVC_TYPE_PRIMARY, &serv_uuid, &serv_handle);
	if(err)
		return err;

	err = sd_ble_gatts_characteristic_add(serv_handle, &led_md, &led_data, &led_handle);

	return err;
}

static void led_init(void)
{
	nrf_gpio_cfg_output(BOARD_PIN_LED_0);
	nrf_gpio_cfg_output(BOARD_PIN_LED_1);
	nrf_gpio_cfg_output(BOARD_PIN_LED_2);
	nrf_gpio_cfg_output(BOARD_PIN_LED_3);
}

static void led_handler(uint8_t* ledstate)
{
	static const uint32_t leds[] = {BOARD_PIN_LED_0, BOARD_PIN_LED_1, BOARD_PIN_LED_2, BOARD_PIN_LED_3};

	for(int i=0; i<4; i++)
	{
		nrf_gpio_pin_write(leds[i], ledstate[i] ? BOARD_LED_ACTIVE_STATE : !BOARD_LED_ACTIVE_STATE);
	}
}

static uint16_t conn_handle = BLE_CONN_HANDLE_INVALID;

static void button_handler(uint8_t pin, uint8_t action)
{
	int lednum;
	static uint8_t leds[4] = {0, 0, 0, 0};

	if(action)
	{	
		// LED array update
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
		LOG_INF("LED %d is %s", lednum, leds[lednum] ? "on" : "off");

		// Data structure for updating GATT characteristic data
		ble_gatts_value_t new_data = {
			.len = sizeof(leds),
			.p_value = leds,
		};

		uint16_t notif_len = sizeof(leds);

		// Data structure for sending a notification
		ble_gatts_hvx_params_t new_notif = {
			.handle = led_handle.value_handle,
			.type = BLE_GATT_HVX_NOTIFICATION,
			.p_len = &notif_len,
			.p_data = leds,
		};
		
		// Update GATT data (for read operation)
		sd_ble_gatts_value_set(BLE_CONN_HANDLE_INVALID, led_handle.value_handle, &new_data);

		// Notify if connection is alive
		if(conn_handle != BLE_CONN_HANDLE_INVALID)
			sd_ble_gatts_hvx(conn_handle, &new_notif);
	}
}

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
		/* Pairing not supported */
		nrf_err = sd_ble_gap_sec_params_reply(evt->evt.gap_evt.conn_handle,
						      BLE_GAP_SEC_STATUS_PAIRING_NOT_SUPP, NULL,
						      NULL);
		if (nrf_err) {
			LOG_ERR("Failed to reply with Security params, nrf_error %#x", nrf_err);
		}
		break;

	case BLE_GATTS_EVT_SYS_ATTR_MISSING:
		LOG_INF("BLE_GATTS_EVT_SYS_ATTR_MISSING");
		/* No system attributes have been stored */
		nrf_err = sd_ble_gatts_sys_attr_set(conn_handle, NULL, 0, 0);
		if (nrf_err) {
			LOG_ERR("Failed to set system attributes, nrf_error %#x", nrf_err);
		}
		break;
	}
}
NRF_SDH_BLE_OBSERVER(sdh_ble, on_ble_evt, NULL, USER_LOW);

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

int main(void)
{
	int err;
	uint32_t nrf_err;
	struct ble_adv_config ble_adv_config = {
		.conn_cfg_tag = CONFIG_NRF_SDH_BLE_CONN_TAG,
		.evt_handler = ble_adv_evt_handler,
		.adv_data = {
			.name_type = BLE_ADV_DATA_FULL_NAME,
			.flags = BLE_GAP_ADV_FLAGS_LE_ONLY_GENERAL_DISC_MODE,
		},
	};

	struct ble_dis_config dis_config = {
		.sec_mode = BLE_DIS_CONFIG_SEC_MODE_DEFAULT,
	};

	LOG_INF("BLE GATT sample started");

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
	else
		LOG_INF("Buttons initialized, press any button to toggle the matching LED");

	// Initialize custom GATT service and characteristic
	nrf_err = custom_gatt_init();
	if (nrf_err) {
		LOG_ERR("Failed to initialize custom GATT services: %#x", nrf_err);
	}

	// DIS init (device informations)
	nrf_err = ble_dis_init(&dis_config);
	if (nrf_err) {
		LOG_ERR("Failed to initialize device information service, nrf_error %#x", nrf_err);
	}

	LOG_INF("Services initialized");

	nrf_err = ble_adv_init(&ble_adv, &ble_adv_config);
	if (nrf_err) {
		LOG_ERR("Failed to initialize BLE advertising, nrf_error %#x", nrf_err);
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
