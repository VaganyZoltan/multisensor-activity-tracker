# Sensor-Fusion Based Sportstracking System

![BME VIK](https://img.shields.io/badge/BME-VIK-9D1C26?style=flat-square)
![BSc Thesis](https://img.shields.io/badge/BSc_Thesis-2026-blue?style=flat-square)

*Author: Zoltán Vágány | Advisor: Dr. Balázs Matolcsy*

This repository contains the hardware design, board configuration files, firmware and client application developed for my bachelor's thesis of the same name.

The system is designed to collect, wirelessly transmit, and process sensor data to monitor and analyze sports activities.

## Project Structure

The repository is divided into four main components:

* **hardware/:** 
  KiCad project of the custom board: schematic, PCB layout and the 3D models of the components (downloaded from the manufacturers), plus the manufacturing files (Gerber, drill, BOM).
* **board_config/:** 
  Header files and other dependencies for the Seeed Studio XIAO nRF54L15, adapted for the bare-metal firmware.
* **firmware/:**
  * **Shoe_firmware/:** the main firmware for the nRF54L15. It handles real-time data collection, preprocessing and BLE transmission, and contains the configuration of the LIS2DUXS12 accelerometer.
  * **test_codes/:** test code used during development: bringing up the LIS2DUXS12 over I2C and testing the data exchange before it was integrated into the main firmware.
* **client/:** 
  Android client application for convenient real-time monitoring. It logs raw data and displays calculated metrics (e.g., foot pressure distribution).

## Installing the Android app

A ready-to-install APK is published on the [Releases page](../../releases/latest), there is no need to build the app.

* **Requirements:** Android 8.0 (API 26) or newer with Bluetooth Low Energy, works up to Android 17.
* **Installation:** download `shoe-monitor-<version>.apk` to the phone and open it. Allow installing from unknown sources if asked. If Play Protect shows a warning, choose "Install anyway", because the app doesn't come from the Play Store and is signed with the debug key. It can also be installed over USB with `adb install -r shoe-monitor-<version>.apk`.
* **First start:** grant the Bluetooth and notification permissions. The app looks for the BLE devices named `Shoe_R` and `Shoe_L`, as advertised by the firmware.
* **Updating:** a new build installs over the previous one with the same key, and the saved logs are kept. A build signed with a different key has to be uninstalled first, which deletes its saved logs, so export them before.

The source code of the app is in [`client/`](client).

## Development Environment

* **KiCad:** 10.0
* **nRF Connect SDK:** v3.2.0, Bare Metal option v1.0.0
* **Android Studio:** Rabbit 2 (2026.2.2 Patch 1)

## About the Project

The primary design goal for the embedded device is to achieve ultra-low power consumption while maintaining reliable data transmission. The system is built around the nRF54L15 SoC, paired with three piezoresistive force sensors positioned at diagnostically significant points under the foot. Additionally, it integrates a LIS2DUXS12 accelerometer to capture detailed kinematic data, enabling advanced sensor fusion.
