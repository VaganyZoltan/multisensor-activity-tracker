# Sensor-Fusion Based Sportstracking System

![BME VIK](https://img.shields.io/badge/BME-VIK-9D1C26?style=flat-square)
![BSc Thesis](https://img.shields.io/badge/BSc_Thesis-2026-blue?style=flat-square)

*Author: Zoltán Vágány | Advisor: Dr. Balázs Matolcsy*

This repository contains the hardware design, board configuration files, firmware and client application developed for my bachelor's thesis of the same name.

The system is designed to collect, wirelessly transmit, and process sensor data to monitor and analyze sports activities.

## Project Structure

The repository is divided into four main components:

* **hardware/:** 
  Complete schematic, PCB layout, 3D models and manufacturing files (Gerber, drill, BOM) for the custom board.
* **board_config/:** 
  Header files and other dependencies for the Seeed Studio XIAO nRF54L15, adapted for the bare-metal firmware.
* **firmware/:** 
  Source code for the nRF54-based microcontrollers responsible for real-time data collection, preprocessing and transmission. It also contains the configuration of the LIS2DUXS12 accelerometer.
* **client/:** 
  Android client application for convenient real-time monitoring. It logs raw data and displays calculated metrics (e.g., foot pressure distribution).


## About the Project

The primary design goal for the embedded device is to achieve ultra-low power consumption while maintaining reliable data transmission. The system is built around the nRF54L15 SoC, paired with three piezoresistive force sensors positioned at diagnostically significant points under the foot. Additionally, it integrates a LIS2DUXS12 accelerometer to capture detailed kinematic data, enabling advanced sensor fusion.
