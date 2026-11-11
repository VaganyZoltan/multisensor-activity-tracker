# Sensor-Fusion Based Sports Tracking System

*Author: Zoltán Vágány | Consultant: Dr. Balázs Matolcsy*

This repository contains the complete hardware design files, firmware, and client applications developed for my bachelor thesis project of the same name. 

The system is designed to collect, wirelessly transmit, and process sensor data to monitor and analyze sports activities.

## Project Structure

The repository is divided into three main components:

* **Hardware:** 
  Includes the complete schematic, PCB layout, and 3D design files for the custom board.
* **Firmware:** 
  Source code for the microcontrollers (MCUs) responsible for real-time data collection, preprocessing, and transmission.
* **Client Software:** 
  * **Android Application (New):** The primary mobile client for convenient real-time monitoring. It logs raw data and displays calculated metrics (e.g., foot pressure distribution) on the go.
  * **Web Client (Legacy):** An older web-based dashboard created for the previous prototype version.

## About the Project

The primary design goal for the embedded device is to achieve ultra-low power consumption while maintaining reliable data transmission. The system is built around the nRF54L15 SoC, paired with three piezoresistive force sensors positioned at diagnostically significant points under the foot. Additionally, it integrates a LIS2DUXS12 accelerometer to capture detailed kinematic data, enabling advanced sensor fusion.
