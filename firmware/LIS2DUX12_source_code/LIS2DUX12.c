#include <stdio.h>
#include "LIS2DUX12.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "esp_log.h"

//#define MYDEBUGMODE

i2c_master_dev_handle_t lis2dux12attachDevice2Bus(i2c_master_bus_handle_t i2cBusHandle, const uint8_t i2cDevAddress)
{
    // Function log tag
    const char * fcnLogTag= "lis2dux12attachDevice2Bus";
    
    // Add I2C device to the bus
    i2c_device_config_t i2cDeviceConfig = {
        .dev_addr_length = I2C_ADDR_BIT_LEN_7,
        .device_address = i2cDevAddress,
        .scl_speed_hz = 100000
    };

    // Add accelerometer device to I2C bus
    i2c_master_dev_handle_t i2cDevHandle;
    ESP_ERROR_CHECK(i2c_master_bus_add_device(i2cBusHandle, &i2cDeviceConfig, &i2cDevHandle));
    
    // Probe the device to ensure it's connected
    if(i2c_master_probe(i2cBusHandle, i2cDevAddress, -1)==ESP_OK) 
    {
        #ifdef MYDEBUGMODE
            ESP_LOGI(fcnLogTag, "LIS2DUX12 device attached at address 0x%.2X", i2cDevAddress);
        #endif
        return i2cDevHandle;
    }
    
    else 
    {
        #ifdef MYDEBUGMODE
            ESP_LOGE(fcnLogTag, "Failed to attach LIS2DUX12 to I2C bus. Restarting...");
        #endif
        esp_restart();
        return NULL;
    }
    
}

esp_err_t lis2dux12detachDeviceFromBus(i2c_master_dev_handle_t i2cDevHandle)
{
    return i2c_master_bus_rm_device(i2cDevHandle);
}

// Write register to the accelerometer over I2C
bool lis2dux12WriteRegister(i2c_master_dev_handle_t i2cDevHandle, uint8_t regType, uint8_t registerAddress, uint8_t byteMask, uint8_t registerValue)
{
    // Function log tag
    const char * fcnLogTag= "lis2dux12WriteRegister";
    // Variables for EFR registers
    uint8_t ACCEL_FUNC_CFG_ACCESSEN[2] = {ACCEL_FUNC_CFG_ACCESS_ADDR,0x80};
    uint8_t ACCEL_FUNC_CFG_ACCESSDIS[2] = {ACCEL_FUNC_CFG_ACCESS_ADDR,0x00};
    // Variables for paged EFR registers
    uint8_t pageRWEN[2] = {0x17, 0x40}; // PAGE_R/W register address
    uint8_t pageRWDIS[2] = {0x17, 0x00}; // PAGE_R/W register address
    uint8_t pageSEL[2] = {0x02, 0x01}; // PAGE_SEL register address (lowest byte is always set to 1)
    uint8_t pageADDRESS[2] = {0x08, registerAddress}; // PAGE_ADDRESS register address
    uint8_t pageVALUE[2] = {0x09, registerValue}; // PAGE_VALUE register address

    // Depending on the register type, perform the write operation
    switch(regType)
    {
    case ACCEL_REG_TYPE_MAIN:
    {
        // Get the current main register data value
        uint8_t currentRegisterData = 0x00;
        ESP_ERROR_CHECK(i2c_master_transmit_receive(i2cDevHandle, &registerAddress, 1, &currentRegisterData, 1, -1));
        // Must have a small delay between read and write operations
        vTaskDelay(10 / portTICK_PERIOD_MS);
        #ifdef MYDEBUGMODE
            ESP_LOGI(fcnLogTag, "Main Register 0x%02X contains 0x%02X.", registerAddress, currentRegisterData);
        #endif
        // Clear the bits specified by the bytemask
        currentRegisterData &= ~byteMask;
        // Set the new bits to be written
        currentRegisterData |= (registerValue & byteMask);
        #ifdef MYDEBUGMODE
            ESP_LOGI(fcnLogTag, "Updating main register 0x%02X with mask 0x%02X and new byte 0x%02X", registerAddress, byteMask, registerValue);
        #endif
        // Write back the updated register value
        uint8_t writeData[2] = {registerAddress, currentRegisterData};
        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, writeData, 2, -1));
        #ifdef MYDEBUGMODE
            ESP_LOGI(fcnLogTag, "Updated main register 0x%02X with new byte 0x%02X", writeData[0], writeData[1]);
        #endif
        // Verification if needed
        #ifdef I2C_VERIFY
        uint8_t verifiedValue;
        ESP_ERROR_CHECK(i2c_master_transmit_receive(i2cDevHandle, &registerAddress, 1, &verifiedValue, 1, -1));
        if (verifiedValue != currentRegisterData) 
        {
            #ifdef MYDEBUGMODE
                ESP_LOGE(fcnLogTag, "Verification failed for register address: 0x%02X. Expected: 0x%02X, Read: 0x%02X", registerAddress, currentRegisterData, verifiedValue);
            #endif
            return false;
        }
        else
        {
            return true;
        }
        #endif
    }break;
    case ACCEL_REG_TYPE_EFR:
    {
        // ------------------CTRL4 Register Update Start---------------------
        uint8_t ctrl4RegisterData;
        uint8_t ctrl4RegAddress = ACCEL_CTRL4_ADDR;

        // Check the CTRL4 register current value
        ESP_ERROR_CHECK(i2c_master_transmit_receive(i2cDevHandle, &ctrl4RegAddress, 1, &ctrl4RegisterData, 1, -1));
        // Must have a small delay between read and write operations
        vTaskDelay(10 / portTICK_PERIOD_MS);
        #ifdef MYDEBUGMODE
            ESP_LOGI(fcnLogTag,"CTRL4 register value is: 0x%02X",ctrl4RegisterData);
        #endif
        
        // Clear the bits specified by the bytemask
        ctrl4RegisterData |= ACCEL_CTRL4_EMB_FUNC_EN;
        
        // Prepare the write buffer for writing
        uint8_t ctrl4Buffer[2] = {ACCEL_CTRL4_ADDR, ctrl4RegisterData};
        
        // Write EMB_FUNC_EN 
        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, ctrl4Buffer, 2, -1));
        #ifdef MYDEBUGMODE
            ESP_LOGI(fcnLogTag,"CTRL4 register 0x%02Xh is now written to: 0x%02X", ctrl4Buffer[0], ctrl4Buffer[1]);
        #endif
        // ------------------CTRL4 Register Update End---------------------

        // Enable access to EFR Registers
        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, ACCEL_FUNC_CFG_ACCESSEN, 2, -1));
        vTaskDelay(10 / portTICK_PERIOD_MS);

        // ------------------EFR Register Update Sequence Start---------------------
        
        // Get the current EFR register data value
        uint8_t currentEFRRegisterData = 0x00;
        ESP_ERROR_CHECK(i2c_master_transmit_receive(i2cDevHandle, &registerAddress, 1, &currentEFRRegisterData, 1, -1));
        #ifdef MYDEBUGMODE
            ESP_LOGI(fcnLogTag, "EFR Register 0x%02X contains 0x%02X.", registerAddress, currentEFRRegisterData);
        #endif
        
        // Clear the bits specified by the bytemask
        currentEFRRegisterData &= ~byteMask;
        
        // Set the new bits to be written
        currentEFRRegisterData |= (registerValue & byteMask);
        #ifdef MYDEBUGMODE
            ESP_LOGI(fcnLogTag, "Updating EFR register 0x%02X with mask 0x%02X and new byte 0x%02X", registerAddress, byteMask, registerValue);
        #endif
        
        // Write back the updated register value
        uint8_t writeData[2] = {registerAddress, currentEFRRegisterData};
        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, writeData, 2, -1));
        #ifdef MYDEBUGMODE
            ESP_LOGI(fcnLogTag, "Updated EFR register 0x%02X with mask 0x%02X and new byte 0x%02X", registerAddress, byteMask, registerValue);
        #endif
        // ------------------EFR Register Update Sequence End---------------------

        // ------------------Verification Start---------------------
        #ifdef I2C_VERIFY
        uint8_t verifiedValue;
        ESP_ERROR_CHECK(i2c_master_transmit_receive(i2cDevHandle, &registerAddress, 1, &verifiedValue, 1, -1));
        if (verifiedValue != currentRegisterData) 
        {
            #ifdef MYDEBUGMODE
                ESP_LOGE(fcnLogTag, "Verification failed for register address: 0x%02X. Expected: 0x%02X, Read: 0x%02X", registerAddress, currentRegisterData, verifiedValue);
            #endif
            return false;
        }
        else
        {
            return true;
        }
        #endif
        // ------------------Verification End---------------------
        // Disable access to EFR registers
        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, ACCEL_FUNC_CFG_ACCESSDIS, 2, -1));
    }break;

    case ACCEL_REG_TYPE_EFR_PAGED:
    {
        // ------------------CTRL4 Register Update Start---------------------
        uint8_t ctrl4RegisterData;
        uint8_t ctrl4RegAddress = ACCEL_CTRL4_ADDR;

        // Check the CTRL4 register current value
        ESP_ERROR_CHECK(i2c_master_transmit_receive(i2cDevHandle, &ctrl4RegAddress, 1, &ctrl4RegisterData, 1, -1));
        // Must have a small delay between read and write operations
        vTaskDelay(10 / portTICK_PERIOD_MS);
        #ifdef MYDEBUGMODE
            ESP_LOGI(fcnLogTag,"CTRL4 register value is: 0x%02X",ctrl4RegisterData);
        #endif
        
        // Clear the bits specified by the bytemask
        ctrl4RegisterData |= ACCEL_CTRL4_EMB_FUNC_EN;
        
        // Prepare the write buffer for writing
        uint8_t ctrl4Buffer[2] = {ACCEL_CTRL4_ADDR, ctrl4RegisterData};
        
        // Write EMB_FUNC_EN 
        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, ctrl4Buffer, 2, -1));
        #ifdef MYDEBUGMODE
            ESP_LOGI(fcnLogTag,"CTRL4 register 0x%02X is now written to: 0x%02X",ctrl4Buffer[0],ctrl4Buffer[1]);
        #endif
        // ------------------CTRL4 Register Update End---------------------     

        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, ACCEL_FUNC_CFG_ACCESSEN, 2, -1));
        vTaskDelay(10 / portTICK_PERIOD_MS);
        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, pageRWEN, 2, -1));
        // Set PAGE SELECTOR
        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, pageSEL, 2, -1));
        // Set PAGE ADDRESS
        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, pageADDRESS, 2, -1));
        // Get PAGE VALUE
        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, pageVALUE, 1, -1));
        #ifdef MYDEBUGMODE
            ESP_LOGI(fcnLogTag, "Written 0x%02X to Paged Embedded Function Register 0x%02X", pageVALUE[1], pageADDRESS[1]);
        #endif
        // ------------------Verification Start---------------------
        // Disable page R/W
        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, pageRWDIS, 2, -1));
        // Disable embedded function access
        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, ACCEL_FUNC_CFG_ACCESSDIS, 2, -1));
    }break;
        default:break;
    }
    return true;
}

// Read multiple registers from the accelerometer over I2C
uint8_t lis2dux12ReadRegister(i2c_master_dev_handle_t i2cDevHandle, uint8_t regType, uint8_t registerAddress)
{
    // Function log tag
    const char * fcnLogTag= "lis2dux12readRegister";
    // Variables for EFR registers
    uint8_t ACCEL_FUNC_CFG_ACCESSEN[2] = {ACCEL_FUNC_CFG_ACCESS_ADDR,0x80};
    uint8_t ACCEL_FUNC_CFG_ACCESSDIS[2] = {ACCEL_FUNC_CFG_ACCESS_ADDR,0x00};
    // Variables for paged EFR registers
    uint8_t pageRWEN[2] = {0x17, 0x20}; // PAGE_R/W register address
    uint8_t pageRWDIS[2] = {0x17, 0x00}; // PAGE_R/W register address
    uint8_t pageSEL[2] = {0x02, 0x01}; // PAGE_SEL register address (lowest byte is always set to 1)
    uint8_t pageADDRESS[2] = {0x08, registerAddress}; // PAGE_ADDRESS register address
    uint8_t pageVALUE[1] = {0x09}; // PAGE_VALUE register address
    // return buffer
    uint8_t buffer = 0x00;
    switch(regType)
    {
    case ACCEL_REG_TYPE_MAIN:
    {
        ESP_ERROR_CHECK(i2c_master_transmit_receive(i2cDevHandle, &registerAddress, 1, &buffer, 1, -1));
    }break;
    case ACCEL_REG_TYPE_EFR:
    {
        // ------------------CTRL4 Register Update Start---------------------
        uint8_t ctrl4RegisterData;
        uint8_t ctrl4RegAddress = ACCEL_CTRL4_ADDR;

        // Check the CTRL4 register current value
        ESP_ERROR_CHECK(i2c_master_transmit_receive(i2cDevHandle, &ctrl4RegAddress, 1, &ctrl4RegisterData, 1, -1));
        #ifdef MYDEBUGMODE
            ESP_LOGI(fcnLogTag,"CTRL4 register value is: 0x%02X",ctrl4RegisterData);
        #endif
        
        // Clear the bits specified by the bytemask
        ctrl4RegisterData |= ACCEL_CTRL4_EMB_FUNC_EN;
        
        // Prepare the write buffer for writing
        uint8_t ctrl4Buffer[2] = {ACCEL_CTRL4_ADDR, ctrl4RegisterData};
        
        // Write EMB_FUNC_EN 
        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, ctrl4Buffer, 2, -1));
        #ifdef MYDEBUGMODE
            ESP_LOGI(fcnLogTag,"CTRL4 register 0x%02Xh is now written to: 0x%02X", ctrl4Buffer[0], ctrl4Buffer[1]);
        #endif
        // ------------------CTRL4 Register Update End---------------------

        // Enable access to EFR Registers
        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, ACCEL_FUNC_CFG_ACCESSEN, 2, -1));
        vTaskDelay(10 / portTICK_PERIOD_MS);
        // Read the EFR register directly
        ESP_ERROR_CHECK(i2c_master_transmit_receive(i2cDevHandle, &registerAddress, 1, &buffer, 1, -1));
        // Disable access to EFR registers
        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, ACCEL_FUNC_CFG_ACCESSDIS, 2, -1));
        vTaskDelay(10 / portTICK_PERIOD_MS);
    }break;
    case ACCEL_REG_TYPE_EFR_PAGED:
    {
        // ------------------CTRL4 Register Update Start---------------------
        uint8_t ctrl4RegisterData;
        uint8_t ctrl4RegAddress = ACCEL_CTRL4_ADDR;

        // Check the CTRL4 register current value
        ESP_ERROR_CHECK(i2c_master_transmit_receive(i2cDevHandle, &ctrl4RegAddress, 1, &ctrl4RegisterData, 1, -1));
        #ifdef MYDEBUGMODE
            ESP_LOGI(fcnLogTag,"CTRL4 register value is: 0x%02X",ctrl4RegisterData);
        #endif
        
        // Clear the bits specified by the bytemask
        ctrl4RegisterData |= ACCEL_CTRL4_EMB_FUNC_EN;
        
        // Prepare the write buffer for writing
        uint8_t ctrl4Buffer[2] = {ACCEL_CTRL4_ADDR, ctrl4RegisterData};
        
        // Write EMB_FUNC_EN 
        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, ctrl4Buffer, 2, -1));
        #ifdef MYDEBUGMODE
            ESP_LOGI(fcnLogTag,"CTRL4 register 0x%02Xh is now written to: 0x%02X", ctrl4Buffer[0], ctrl4Buffer[1]);
        #endif
        // ------------------CTRL4 Register Update End---------------------

        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, ACCEL_FUNC_CFG_ACCESSEN, 2, -1));
        vTaskDelay(10 / portTICK_PERIOD_MS);
        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, pageRWEN, 2, -1));
        // Set PAGE SELECTOR
        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, pageSEL, 2, -1));
        // Set PAGE ADDRESS
        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, pageADDRESS, 2, -1));
        // Get PAGE VALUE
        ESP_ERROR_CHECK(i2c_master_transmit_receive(i2cDevHandle, pageVALUE, 1, &buffer, 1, -1));
        #ifdef MYDEBUGMODE
            ESP_LOGI(fcnLogTag, "Read 0x%02X from Paged Embedded Function Register: Page Selector 0x%02X, Page Address 0x%02X", buffer, 0x00, registerAddress);
        #endif
            // Disable page R/W
        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, pageRWDIS, 2, -1));
        // Disable embedded function access
        ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, ACCEL_FUNC_CFG_ACCESSDIS, 2, -1));
    }break;
        default:break;
    }
    return buffer;
}

/* Convert raw temperature value to Celsius from the accelerometer*/
float lis2dux12TemperatureRawToCelsius(uint16_t rawTemp)
{
    // Example conversion formula, actual formula may vary based on accelerometer datasheet
    // rawTemp is given in a 12-bit 2s complement format, therefore should check for sign
    if (rawTemp & 0x0800) { // negative temperature
        rawTemp = (~rawTemp + 1) & 0x0FFF; // convert to positive value
        return -((rawTemp) * ACCEL_TEMP_CONVERSION_FACTOR) + 25.0; // Offset from datasheet
    }
    return (rawTemp) * ACCEL_TEMP_CONVERSION_FACTOR + 25.0; // Offset from datasheet
}

// Reset accelerometer and set CTRL5 register value
void lis2dux12ResetAndSoftPowerdown(i2c_master_dev_handle_t i2cDevHandle)
{
    const char* fcnTag = "lis2dux12ResetAndSoftPowerdown";
    uint8_t ctrl1Address = ACCEL_CTRL1_ADDR;
    uint8_t ctrl4Address = ACCEL_CTRL4_ADDR;
    uint8_t ctrl1Value = 0;
    uint8_t ctrl4Value = 0;

    // Set the device in powerDown Mode
    lis2dux12WriteRegister(i2cDevHandle, ACCEL_REG_TYPE_MAIN,ACCEL_CTRL5_ADDR, 0xFF, 0x00);
    // Set SW_RESET bit in CTRL1
    lis2dux12WriteRegister(i2cDevHandle, ACCEL_REG_TYPE_MAIN,ACCEL_CTRL1_ADDR, ACCEL_CTRL1_SW_RESET, ACCEL_CTRL1_SW_RESET);
    // Wait for 10 ms
    vTaskDelay(10 / portTICK_PERIOD_MS);
    // Check CTRL1 value
    ESP_ERROR_CHECK(i2c_master_transmit_receive(i2cDevHandle, &ctrl1Address, 1, &ctrl1Value, 1, -1));
    // Wait until ACCEL_CTRL1_SW_RESET goes to 0
    while((ctrl1Value & ACCEL_CTRL1_SW_RESET)==ACCEL_CTRL1_SW_RESET)
    {
        ESP_ERROR_CHECK(i2c_master_transmit_receive(i2cDevHandle, &ctrl1Address, 1, &ctrl1Value, 1, -1));
        #ifdef MYDEBUGMODE
            ESP_LOGI(fcnTag, "Waiting for reset to complete...");
        #endif
    }
    #ifdef MYDEBUGMODE
        ESP_LOGI(fcnTag, "Reset Finished!");
    #endif
    // Set device working mode
    lis2dux12WriteRegister(i2cDevHandle, ACCEL_REG_TYPE_MAIN,ACCEL_CTRL5_ADDR, 0xFF, 0x90);
    // Set BOOT bit in CTRL4 register to boot
    lis2dux12WriteRegister(i2cDevHandle, ACCEL_REG_TYPE_MAIN,ACCEL_CTRL4_ADDR, ACCEL_CTRL4_BOOT, ACCEL_CTRL4_BOOT);
    // Wait 25 ms
    vTaskDelay(25 / portTICK_PERIOD_MS);
    // Get CTRL4 Register Value
    ESP_ERROR_CHECK(i2c_master_transmit_receive(i2cDevHandle, &ctrl4Address, 1, &ctrl4Value, 1, -1));
    while((ctrl4Value & ACCEL_CTRL4_BOOT)==ACCEL_CTRL4_BOOT)
    {
        ESP_ERROR_CHECK(i2c_master_transmit_receive(i2cDevHandle, &ctrl4Address, 1, &ctrl4Value, 1, -1));
        #ifdef MYDEBUGMODE
            ESP_LOGI(fcnTag, "Waiting for boot to complete...");
        #endif
    }
    #ifdef MYDEBUGMODE
        ESP_LOGI(fcnTag, "Boot/Register Reset, Soft Powerdown finished!");
    #endif
}

// Initialize step counter functionality
void lis2dux12InitStepCounter(i2c_master_dev_handle_t i2cDevHandle)
{
    // Configure CTRL5 Register for low power 25Hz ODR, 4g FS, BW ODR/2
    uint8_t ctrl5Register = ACCEL_CTRL5_FS_2G|ACCEL_CTRL5_BW_ODR_DIV_2|ACCEL_CTRL5_ODR_25HZ;
    // Set registers based on AN5909A step counter init sequence
    lis2dux12WriteRegister(i2cDevHandle,ACCEL_REG_TYPE_MAIN,ACCEL_PIN_CTRL_ADDR,0x40,0x40);
    lis2dux12WriteRegister(i2cDevHandle,ACCEL_REG_TYPE_EFR_PAGED,ACCEL_EFR_PEDO_CMD_REG,ACCEL_EFRP_PEDO_CMD_REG_FP_REJECTION_EN,ACCEL_EFRP_PEDO_CMD_REG_FP_REJECTION_EN);
    lis2dux12WriteRegister(i2cDevHandle,ACCEL_REG_TYPE_EFR,ACCEL_EFR_EMB_FUNC_EN_A,ACCEL_EFR_EMB_FUNC_EN_A_PEDO_EN,ACCEL_EFR_EMB_FUNC_EN_A_PEDO_EN);
    lis2dux12WriteRegister(i2cDevHandle,ACCEL_REG_TYPE_EFR,ACCEL_EFR_EMB_FUNC_EN_B,ACCEL_EFR_EMB_FUNC_EN_B_MLC_EN,ACCEL_EFR_EMB_FUNC_EN_B_MLC_EN);
    lis2dux12WriteRegister(i2cDevHandle,ACCEL_REG_TYPE_MAIN,ACCEL_CTRL1_ADDR,ACCEL_CTRL1_SMART_POWER_EN,ACCEL_CTRL1_SMART_POWER_EN);
    lis2dux12WriteRegister(i2cDevHandle,ACCEL_REG_TYPE_MAIN,ACCEL_CTRL5_ADDR,0xFF,ctrl5Register);
}

// Set accelerometer to deep sleep mode
void lis2dux12DeepSleep(i2c_master_dev_handle_t i2cDevHandle)
{
    // Log tag for this function
    const char *fcnLogTag = "lis2dux12DeepSleep";
    //uint8_t sleepWrite[2] = {ACCEL_SLEEP_ADDR,ACCEL_SLEEP_DEEP_PD};
    uint8_t ctrl5Write[2] = {ACCEL_CTRL5_ADDR,0x00};
    // Write the CTRL5 register to disable accelerometer
    ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, ctrl5Write, 2, -1));
    // Write to the SLEEP register to enter deep power-down mode
    //ESP_ERROR_CHECK(i2c_master_transmit(i2cDevHandle, sleepWrite, 2, -1));
    #ifdef MYDEBUGMODE
        ESP_LOGI(fcnLogTag, "Set to deep sleep mode.");
    #endif
}

bool lis2dux12UploadConfiguration(i2c_master_dev_handle_t i2cDevHandle, struct lis2dux12Configuration config)
{
    int i = 0;
    int ret = 0;
    for(i=0;i<config.regNum;i++)
    {
        if(!lis2dux12WriteRegister(i2cDevHandle,config.regTypes[i],config.regAddresses[i],config.regMasks[i],config.regValues[i]))
        {
            return false;
        }
        uint8_t check = lis2dux12ReadRegister(i2cDevHandle,config.regTypes[i],config.regAddresses[i]);
        if((check & config.regMasks[i]) != (config.regMasks[i] & config.regValues[i]))
            return false;
    }
    ESP_LOGI("lis2dux12UploadConfiguration", "ret: %d",0);
    if(ret == 0)
        return true;
    else    
        return false;
}
