#include "driver/i2c_master.h"
// -----------------GENERAL--------------------
//LIS2DUX12 Accelerometer I2C Address
#define ACCEL_I2C_ADDR 0x18 //0x19 if SA0 is high

// Temperature register conversion factor
#define ACCEL_TEMP_CONVERSION_FACTOR 0.045
#define ACCEL_STEP_COUNT_MAX 65535

// Register types
#define ACCEL_REG_TYPE_MAIN 0x01
#define ACCEL_REG_TYPE_EFR 0x02
#define ACCEL_REG_TYPE_EFR_PAGED 0x03

// -----------------Main Register Addresses--------------------

#define ACCEL_WHO_AM_I 0x0F
#define ACCEL_PIN_CTRL_ADDR 0x0C
#define ACCEL_CTRL1_ADDR 0x10
#define ACCEL_CTRL2_ADDR 0x11
#define ACCEL_CTRL3_ADDR 0x12
#define ACCEL_CTRL4_ADDR 0x13
#define ACCEL_CTRL5_ADDR 0x14
#define ACCEL_FIFO_CTRL_ADDR 0x15
#define ACCEL_FIFO_WTM_ADDR 0x16
#define ACCEL_INTERRUPT_CFG_ADDR 0x17
#define ACCEL_SIXD_ADDR 0x18
#define ACCEL_WAKE_UP_THS_ADDR 0x1C
#define ACCEL_WAKE_UP_DUR_ADDR 0x1D
#define ACCEL_FREE_FALL_ADDR 0x1E
#define ACCEL_MD1_CFG_ADDR 0x1F
#define ACCEL_MD2_CFG_ADDR 0x20
#define ACCEL_WAKE_UP_SRC_ADDR 0x21
#define ACCEL_TAP_SRC_ADDR 0x22
#define ACCEL_SIXD_SRC_ADDR 0x23
#define ACCEL_ALL_INT_SRC_ADDR 0x24
#define ACCEL_STATUS_ADDR 0x25
#define ACCEL_FIFO_STATUS1_ADDR 0x26
#define ACCEL_FIFO_STATUS2_ADDR 0x27
#define ACCEL_OUT_X_L_ADDR 0x28
#define ACCEL_OUT_X_H_ADDR 0x29
#define ACCEL_OUT_Y_L_ADDR 0x2A
#define ACCEL_OUT_Y_H_ADDR 0x2B
#define ACCEL_OUT_Z_L_ADDR 0x2C
#define ACCEL_OUT_Z_H_ADDR 0x2D
#define ACCEL_TEMP_LOWER_REGISTER_ADDR 0x2E
#define ACCEL_TEMP_UPPER_REGISTER_ADDR 0x2F
#define ACCEL_SELF_TEST_ADDR 0x32
#define ACCEL_I3C_IF_CTRL_ADDR 0x33
#define ACCEL_EMB_FUNC_STATUS_MAINPAGE_ADDR 0x34
#define ACCEL_FSM_STATUS_MAINPAGE_ADDR 0x35 
#define ACCEL_MLC_STATUS_MAINPAGE_ADDR 0x36 
#define ACCEL_SLEEP_ADDR 0x3D 
#define ACCEL_EN_DEVICE_CONFIG_ADDR 0x3E
#define ACCEL_FUNC_CFG_ACCESS_ADDR 0x3F 	// Function configuration access register
#define ACCEL_FIFO_DATA_OUT_TAG_ADDR 0x40	// FIFO data output tag register
#define ACCEL_FIFO_DATA_OUT_X_L_ADDR 0x41	// FIFO data output X low register
#define ACCEL_FIFO_DATA_OUT_X_H_ADDR 0x42	// FIFO data output X high register
#define ACCEL_FIFO_DATA_OUT_Y_L_ADDR 0x43	// FIFO data output Y low register
#define ACCEL_FIFO_DATA_OUT_Y_H_ADDR 0x44	// FIFO data output Y high register
#define ACCEL_FIFO_DATA_OUT_Z_L_ADDR 0x45	// FIFO data output Z low register
#define ACCEL_FIFO_DATA_OUT_Z_H_ADDR 0x46	// FIFO data output Z high register
#define ACCEL_FIFO_BATCH_DEC_ADDR 0x47	    // FIFO batch decimation register
#define ACCEL_TAP_CFG0_ADDR 0x6F	        // Tap configuration 0 register
#define ACCEL_TAP_CFG1_ADDR 0x70	        // Tap configuration 1 register
#define ACCEL_TAP_CFG2_ADDR 0x71	        // Tap configuration 2 register
#define ACCEL_TAP_CFG3_ADDR 0x72	        // Tap configuration 3 register
#define ACCEL_TAP_CFG4_ADDR 0x73	        // Tap configuration 4 register
#define ACCEL_TAP_CFG5_ADDR 0x74	        // Tap configuration 5 register
#define ACCEL_TAP_CFG6_ADDR 0x75	        // Tap configuration 6 register
#define ACCEL_TIMESTAMP_0_ADDR 0x7A	        // TIMESTAMP_3 register
#define ACCEL_TIMESTAMP_1_ADDR 0x7B	        // TIMESTAMP_4 register
#define ACCEL_TIMESTAMP_2_ADDR 0x7C	        // TIMESTAMP_5 register
#define ACCEL_TIMESTAMP_3_ADDR 0x7D	        // TIMESTAMP_5 register

// CTRL1 - Register Masks and Mappings
#define ACCEL_CTRL1_WU_Z_EN 0x01
#define ACCEL_CTRL1_WU_Y_EN 0x02
#define ACCEL_CTRL1_WU_X_EN 0x04
#define ACCEL_CTRL1_DRDY_PULSED 0x08
#define ACCEL_CTRL1_IF_ADD_INC 0x10
#define ACCEL_CTRL1_SW_RESET 0x20
#define ACCEL_CTRL1_INT1_ON_RESET 0x40
#define ACCEL_CTRL1_SMART_POWER_EN 0x80

// CTRL2 - Register Masks and Mappings
#define ACCEL_CTRL2_INT1_DRDY 0x08
#define ACCEL_CTRL2_INT1_FIFO_OVR 0x10
#define ACCEL_CTRL2_INT1_FIFO_TH 0x20
#define ACCEL_CTRL2_INT1_FIFO_FULL 0x40
#define ACCEL_CTRL2_INT1_BOOT 0x80

// CTRL3 - Register Masks and Mappings
#define ACCEL_CTRL3_ST_SIGN_X 0x01
#define ACCEL_CTRL3_ST_SIGN_Y 0x02
#define ACCEL_CTRL3_HP_EN 0x04
#define ACCEL_CTRL3_INT2_DRDY 0x08
#define ACCEL_CTRL3_INT2_FIFO_OVR 0x10
#define ACCEL_CTRL3_INT2_FIFO_TH 0x20
#define ACCEL_CTRL3_INT2_FIFO_FULL 0x40
#define ACCEL_CTRL3_INT2_BOOT 0x80

// CTRL4 - Register Masks and Mappings
#define ACCEL_CTRL4_BOOT 0x01
#define ACCEL_CTRL4_SOC 0x02
#define ACCEL_CTRL4_FIFO_EN 0x08
#define ACCEL_CTRL4_EMB_FUNC_EN 0x10
#define ACCEL_CTRL4_BDU 0x20
#define ACCEL_CTRL4_INACT_ODR0 0x40
#define ACCEL_CTRL4_INACT_ODR1 0x80

// CTRL5 - Register Masks and Mappings
#define ACCEL_CTRL5_ODR_MASK 0xF0
#define ACCEL_CTRL5_ODR_ULTRALOWPOWER_1_6HZ 0x10
#define ACCEL_CTRL5_ODR_ULTRALOWPOWER_3HZ 0x20
#define ACCEL_CTRL5_ODR_ULTRALOWPOWER_25HZ 0x30
#define ACCEL_CTRL5_ODR_6HZ 0x40
#define ACCEL_CTRL5_ODR_12_5HZ 0x50
#define ACCEL_CTRL5_ODR_25HZ 0x60
#define ACCEL_CTRL5_ODR_50HZ 0x70
#define ACCEL_CTRL5_ODR_100HZ 0x80
#define ACCEL_CTRL5_ODR_200HZ 0x90
#define ACCEL_CTRL5_ODR_400HZ 0xA0
#define ACCEL_CTRL5_ODR_800HZ 0xB0
#define ACCEL_CTRL5_ODR_ONESHOT_INT2 0xE0
#define ACCEL_CTRL5_ODR_ONESHOT_INTERFACE 0xF0

#define ACCEL_CTRL5_BW_ODR_MASK 0x0C
#define ACCEL_CTRL5_BW_ODR_DIV_2 0x00
#define ACCEL_CTRL5_BW_ODR_DIV_4 0x01
#define ACCEL_CTRL5_BW_ODR_DIV_8 0x02
#define ACCEL_CTRL5_BW_ODR_DIV_16 0x03

#define ACCEL_CTRL5_FS_MASK 0x03
#define ACCEL_CTRL5_FS_2G 0x00
#define ACCEL_CTRL5_FS_4G 0x01
#define ACCEL_CTRL5_FS_8G 0x02
#define ACCEL_CTRL5_FS_16G 0x03

//SLEEP Register Bit Masks and Settings
#define ACCEL_SLEEP_DEEP_PD 0x01

// -----------------Embedded Function Register Addresses--------------------

#define ACCEL_EFR_PAGE_SEL 0x02
#define ACCEL_EFR_EMB_FUNC_EN_A 0x04
#define ACCEL_EFR_EMB_FUNC_EN_B 0x05
#define ACCEL_EFR_EMB_FUNC_EXEC_STATUS 0x07
#define ACCEL_EFR_PAGE_ADDRESS 0x08
#define ACCEL_EFR_PAGE_VALUE 0x09
#define ACCEL_EFR_EMB_FUNC_INT1 0x0A
#define ACCEL_EFR_FSM_INT1 0x0B
#define ACCEL_EFR_MLC_INT1 0x0D
#define ACCEL_EFR_EMB_FUNC_INT2 0x0E
#define ACCEL_EFR_FSM_INT2 0x0F
#define ACCEL_EFR_MLC_INT2 0x11
#define ACCEL_EFR_EMB_FUNC_STATUS 0x12
#define ACCEL_EFR_FSM_STATUS 0x13
#define ACCEL_EFR_MLC_STATUS 0x15
#define ACCEL_EFR_PAGE_RW 0x17
#define ACCEL_EFR_EMB_FUNC_FIFO_EN 0x18
#define ACCEL_EFR_FSM_ENABLE 0x1A
#define ACCEL_EFR_FSM_LONG_COUNTER_L 0x1C
#define ACCEL_EFR_FSM_LONG_COUNTER_H 0x1D
#define ACCEL_EFR_INT_ACK_MASK 0x1F
#define ACCEL_EFR_FSM_OUTS1 0x20
#define ACCEL_EFR_FSM_OUTS2 0x21
#define ACCEL_EFR_FSM_OUTS3 0x22
#define ACCEL_EFR_FSM_OUTS4 0x23
#define ACCEL_EFR_FSM_OUTS5 0x24
#define ACCEL_EFR_FSM_OUTS6 0x25
#define ACCEL_EFR_FSM_OUTS7 0x26
#define ACCEL_EFR_FSM_OUTS8 0x27
#define ACCEL_EFR_STEP_COUNTER_L 0x28
#define ACCEL_EFR_STEP_COUNTER_H 0x29
#define ACCEL_EFR_EMB_FUNC_SRC 0x2A
#define ACCEL_EFR_EMB_FUNC_INIT_A 0x2C
#define ACCEL_EFR_EMB_FUNC_INIT_B 0x2D
#define ACCEL_EFR_MLC1_SRC 0x34
#define ACCEL_EFR_MLC2_SRC 0x35
#define ACCEL_EFR_MLC3_SRC 0x36
#define ACCEL_EFR_MLC4_SRC 0x37
#define ACCEL_EFR_FSM_ODR 0x39
#define ACCEL_EFR_MLC_ODR 0x3A
#define ACCEL_EFR_PEDO_CMD_REG 0x5D
#define ACCEL_EFR_PEDO_DEB_STEPS_CONF 0x5E
#define ACCEL_EFR_PEDO_SC_DELTAT_L 0xAA
#define ACCEL_EFR_PEDO_SC_DELTAT_H 0xAB

// EMB_FUNC_EN_A Register Map
#define ACCEL_EFR_EMB_FUNC_EN_A_MLC_BEFORE_FSM_EN 0x80
#define ACCEL_EFR_EMB_FUNC_EN_A_SIGN_MOTION_EN 0x20
#define ACCEL_EFR_EMB_FUNC_EN_A_TILT_EN 0x10
#define ACCEL_EFR_EMB_FUNC_EN_A_PEDO_EN 0x08

// EMB_FUNC_EN_B Register Map
#define ACCEL_EFR_EMB_FUNC_EN_B_MLC_EN 0x10
#define ACCEL_EFR_EMB_FUNC_EN_B_FSM_EN 0x01

// EMB_FUNC_INT1 Register Map
#define ACCEL_EFR_EMB_FUNC_INT1_FSM_LC 0x80
#define ACCEL_EFR_EMB_FUNC_INT1_SIG_MOT 0x20
#define ACCEL_EFR_EMB_FUNC_INT1_TILT 0x10
#define ACCEL_EFR_EMB_FUNC_INT1_STEP_DET 0x08
// EMB_FUNC_INT2 Register Map
#define ACCEL_EFR_EMB_FUNC_INT2_FSM_LC 0x80
#define ACCEL_EFR_EMB_FUNC_INT2_SIG_MOT 0x20
#define ACCEL_EFR_EMB_FUNC_INT2_TILT 0x10
#define ACCEL_EFR_EMB_FUNC_INT2_STEP_DET 0x08

// EMB_FUNC_SRC Register Map
#define ACCEL_EFR_EMB_FUNC_SRC_PEDO_RST_STEP 0x80
#define ACCEL_EFR_EMB_FUNC_SRC_STEP_DETECTED 0x20
#define ACCEL_EFR_EMB_FUNC_SRC_PEDO_STEP_COUNT_DELTA_IA 0x10
#define ACCEL_EFR_EMB_FUNC_SRC_PEDO_STEP_OVERFLOW 0x08
#define ACCEL_EFR_EMB_FUNC_SRC_PEDO_STEPCOUNTER_BIT_SET 0x04

// EMB_FUNC_INIT_A Register Map
#define ACCEL_EFR_EMB_FUNC_INIT_A 0x2C
#define ACCEL_EFR_EMB_FUNC_INIT_A_MLC_BEFORE_FSM_INIT 0x80
#define ACCEL_EFR_EMB_FUNC_INIT_A_SIG_MOT_INIT 0x20
#define ACCEL_EFR_EMB_FUNC_INIT_A_TILT_INIT 0x10
#define ACCEL_EFR_EMB_FUNC_INIT_A_STEP_DET_INIT 0x08


// -----------------Paged Embedded Function Registers - Page 0----------------------
#define ACCEL_EFRP_FSM_LC_TIMEOUT_L 0x54
#define ACCEL_EFRP_FSM_LC_TIMEOUT_H 0x55
#define ACCEL_EFRP_FSM_PROGRAMS 0x56
#define ACCEL_EFRP_FSM_START_ADD_L 0x58
#define ACCEL_EFRP_FSM_START_ADD_H 0x59
#define ACCEL_EFRP_PEDO_CMD_REG 0x5D
#define ACCEL_EFRP_PEDO_DEB_STEPS_CONF 0x5E
#define ACCEL_EFRP_PEDO_SC_DELTAT_L 0xAA
#define ACCEL_EFRP_PEDO_SC_DELTAT_H 0xAB
#define ACCEL_EFRP_T_SENSITIVITY_L 0xB6
#define ACCEL_EFRP_T_SENSITIVITY_H 0xB7
#define ACCEL_EFRP_SMART_POWER_CTRL 0xD2

// ACCEL_EFRP_PEDO_CMD_REG Register Map
#define ACCEL_EFRP_PEDO_CMD_REG_CARRY_COUNT_EN 0x08
#define ACCEL_EFRP_PEDO_CMD_REG_FP_REJECTION_EN 0x04


// Structs

struct lis2dux12Configuration 
{
    char* name;
    uint8_t * regAddresses;
    uint8_t * regTypes;
    uint8_t * regValues; 
    uint8_t * regMasks;  
    uint8_t regNum;
};


// -----------------Function Prototypes----------------------

i2c_master_dev_handle_t lis2dux12attachDevice2Bus(i2c_master_bus_handle_t i2cBusHandle, const uint8_t dev_addr);
esp_err_t lis2dux12detachDeviceFromBus(i2c_master_dev_handle_t i2cDevHandle);

uint8_t lis2dux12ReadRegister(i2c_master_dev_handle_t i2cDevHandle, uint8_t regType, uint8_t registerAddress);
bool lis2dux12WriteRegister(i2c_master_dev_handle_t i2cDevHandle, uint8_t regType, uint8_t registerAddress, uint8_t byteMask, uint8_t registerValue);
float lis2dux12TemperatureRawToCelsius(uint16_t rawTemp);
void lis2dux12ResetAndSoftPowerdown(i2c_master_dev_handle_t i2cDevHandle);
void lis2dux12InitStepCounter(i2c_master_dev_handle_t i2cDevHandle);
void lis2dux12DeepSleep(i2c_master_dev_handle_t i2cDevHandle);
bool lis2dux12UploadConfiguration(i2c_master_dev_handle_t i2cDevHandle, struct lis2dux12Configuration config);


