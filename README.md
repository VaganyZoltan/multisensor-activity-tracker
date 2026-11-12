# Sensor-Fusion Based Sports Tracking System

*Author: Zoltán Vágány | Advisor: Dr. Balázs Matolcsy*

This repository contains the complete hardware design and custom board config files, the firmware and also the client application developed for my bachelor thesis project of the same name.

The system is designed to collect, wirelessly transmit, and process sensor data to monitor and analyze sports activities.

## Project Structure

The repository is divided into four main components:

* **Hardware:** 
  Includes the complete schematic, PCB layout, and 3D design files for the custom board.
* **Board configuration:** 
  Header files and other dependencies for the Seed Studio Xiao nRF54L15, reworked for the bare metal firmware.
* **Firmware:** 
  Source code for the nRF54 based microcontrollers responsible for real-time data collection, preprocessing, and transmission. This also contains the configuration of the LIS2DUXS12 IMU.
* **Client Software:** 
  Android application for convenient real-time monitoring. It logs raw data and displays calculated metrics (e.g., foot pressure distribution) on the go.


## About the Project

The primary design goal for the embedded device is to achieve ultra-low power consumption while maintaining reliable data transmission. The system is built around the nRF54L15 SoC, paired with three piezoresistive force sensors positioned at diagnostically significant points under the foot. Additionally, it integrates a LIS2DUXS12 accelerometer to capture detailed kinematic data, enabling advanced sensor fusion.
