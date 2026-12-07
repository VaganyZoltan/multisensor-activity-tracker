/*
 * Copyright (c) 2025 Nordic Semiconductor ASA
 * Modified for Seeed Studio XIAO nRF54L15
 *
 * SPDX-License-Identifier: LicenseRef-Nordic-5-Clause
 */

/** @file
 *
 * @defgroup Bare Metal Seeed XIAO nRF54L15 Board Configuration
 * @{
 */

#ifndef __BM_XIAO_NRF54L15_BOARD_CONFIG
#define __BM_XIAO_NRF54L15_BOARD_CONFIG

#include <hal/nrf_gpio.h>

#ifdef __cplusplus
extern "C" {
#endif

#define GPIO_ACTIVE_HIGH 1
#define GPIO_ACTIVE_LOW  0
#define RF_ENABLE        1
#define RF_DISABLE       0
#define RF_INT           0
#define RF_EXT           1
#define BAT_READ_EN      1
#define BAT_READ_DIS     0

/* Button and LED pin definitions */
#ifndef USER_BUTTON
#define USER_BUTTON NRF_PIN_PORT_TO_PIN_NUMBER(0, 0)
#endif
#ifndef USER_LED
#define USER_LED NRF_PIN_PORT_TO_PIN_NUMBER(0, 2)
#endif
#ifndef BOARD_LED_ACTIVE_STATE
#define BOARD_LED_ACTIVE_STATE GPIO_ACTIVE_LOW
#endif

/* Pin definitions for the SPI interface */
#ifndef SPI_MOSI
#define SPI_MOSI NRF_PIN_PORT_TO_PIN_NUMBER(2, 2)
#endif
#ifndef SPI_MISO
#define SPI_MISO NRF_PIN_PORT_TO_PIN_NUMBER(4, 2)
#endif
#ifndef SPI_CLK
#define SPI_CLK NRF_PIN_PORT_TO_PIN_NUMBER(1, 2)
#endif

/* Pin definitions for the UART interface */
#ifndef UART_RX
#define UART_RX NRF_PIN_PORT_TO_PIN_NUMBER(7, 2)
#endif
#ifndef UART_TX
#define UART_TX NRF_PIN_PORT_TO_PIN_NUMBER(8, 2)
#endif

/* RF enable and select pins */
#ifndef RF_EN
#define RF_EN NRF_PIN_PORT_TO_PIN_NUMBER(3, 2)
#endif
#ifndef RF_SEL
#define RF_SEL NRF_PIN_PORT_TO_PIN_NUMBER(5, 2)
#endif

/* I2C pin definitions */
#ifndef I2C_SDA
#define I2C_SDA NRF_PIN_PORT_TO_PIN_NUMBER(10, 1)
#endif
#ifndef I2C_SCL
#define I2C_SCL NRF_PIN_PORT_TO_PIN_NUMBER(11, 1)
#endif

/* I2C instance for the application */
#ifndef BOARD_APP_TWIM_INST
#define BOARD_APP_TWIM_INST NRF_TWIM22
#endif

/* I2C1 pin definitions (for the integrated IMU, not used) */
#ifndef I2C1_SDA
#define I2C1_SDA NRF_PIN_PORT_TO_PIN_NUMBER(4, 0)
#endif
#ifndef I2C1_SCL
#define I2C1_SCL NRF_PIN_PORT_TO_PIN_NUMBER(3, 0)
#endif

/* Battery voltage measurement pin definitions */
#ifndef AIN7_VBAT
#define AIN7_VBAT NRF_PIN_PORT_TO_PIN_NUMBER(14, 1)
#endif
#ifndef VBAT_EN
#define VBAT_EN NRF_PIN_PORT_TO_PIN_NUMBER(15, 1) 
#endif

/* Analog input pin definitions */
#ifndef AIN0
#define AIN0 NRF_PIN_PORT_TO_PIN_NUMBER(4, 1)
#endif
#ifndef AIN1
#define AIN1 NRF_PIN_PORT_TO_PIN_NUMBER(5, 1)
#endif
#ifndef AIN2
#define AIN2 NRF_PIN_PORT_TO_PIN_NUMBER(6, 1)
#endif
#ifndef AIN3
#define AIN3 NRF_PIN_PORT_TO_PIN_NUMBER(7, 1)
#endif

/* Digital GPIO pin definitions */
#ifndef D13
#define D13 NRF_PIN_PORT_TO_PIN_NUMBER(10, 2)
#endif
#ifndef D14
#define D14 NRF_PIN_PORT_TO_PIN_NUMBER(9, 2)
#endif
#ifndef D15
#define D15 NRF_PIN_PORT_TO_PIN_NUMBER(6, 2)
#endif

/* NFC pin definitions */
#ifndef NFC1
#define NFC1 NRF_PIN_PORT_TO_PIN_NUMBER(2, 1)
#endif
#ifndef NFC2
#define NFC2 NRF_PIN_PORT_TO_PIN_NUMBER(3, 1)
#endif

/* UART Logger configuration */
#ifndef BOARD_CONSOLE_UARTE_INST
#define BOARD_CONSOLE_UARTE_INST NRF_UARTE20
#endif

/* Console UART configuration */
#ifndef BOARD_CONSOLE_UARTE_PIN_TX
#define BOARD_CONSOLE_UARTE_PIN_TX NRF_PIN_PORT_TO_PIN_NUMBER(9, 1)
#endif
#ifndef BOARD_CONSOLE_UARTE_PIN_RX
#define BOARD_CONSOLE_UARTE_PIN_RX NRF_PIN_PORT_TO_PIN_NUMBER(8, 1)
#endif
#ifndef BOARD_CONSOLE_UARTE_PIN_CTS
#define BOARD_CONSOLE_UARTE_PIN_CTS NRF_UARTE_PSEL_DISCONNECTED
#endif
#ifndef BOARD_CONSOLE_UARTE_PIN_RTS
#define BOARD_CONSOLE_UARTE_PIN_RTS NRF_UARTE_PSEL_DISCONNECTED
#endif

/* Application UART configuration */
#ifndef BOARD_APP_UARTE_INST
#define BOARD_APP_UARTE_INST NRF_UARTE30
#endif
#ifndef BOARD_APP_UARTE_PIN_TX
#define BOARD_APP_UARTE_PIN_TX NRF_PIN_PORT_TO_PIN_NUMBER(8, 2)
#endif
#ifndef BOARD_APP_UARTE_PIN_RX
#define BOARD_APP_UARTE_PIN_RX NRF_PIN_PORT_TO_PIN_NUMBER(7, 2)
#endif
#ifndef BOARD_APP_UARTE_PIN_CTS
#define BOARD_APP_UARTE_PIN_CTS NRF_UARTE_PSEL_DISCONNECTED
#endif
#ifndef BOARD_APP_UARTE_PIN_RTS
#define BOARD_APP_UARTE_PIN_RTS NRF_UARTE_PSEL_DISCONNECTED
#endif

/* Application LPUART configuration */
#ifndef BOARD_APP_LPUARTE_INST
#define BOARD_APP_LPUARTE_INST NRF_UARTE21
#endif
#ifndef BOARD_APP_LPUARTE_PIN_TX
#define BOARD_APP_LPUARTE_PIN_TX UART_TX
#endif
#ifndef BOARD_APP_LPUARTE_PIN_RX
#define BOARD_APP_LPUARTE_PIN_RX UART_RX
#endif
#ifndef BOARD_APP_LPUARTE_PIN_CTS
#define BOARD_APP_LPUARTE_PIN_CTS NRF_UARTE_PSEL_DISCONNECTED
#endif
#ifndef BOARD_APP_LPUARTE_PIN_RTS
#define BOARD_APP_LPUARTE_PIN_RTS NRF_UARTE_PSEL_DISCONNECTED
#endif

#ifdef __cplusplus
}

#endif

#endif /* __BM_XIAO_NRF54L15_BOARD_CONFIG */

/** @} */
