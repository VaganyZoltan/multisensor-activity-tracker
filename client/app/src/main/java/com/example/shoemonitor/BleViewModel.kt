package com.example.shoemonitor

import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val SCAN_DURATION_MS = 15_000L

data class BleDevice(
    val device: BluetoothDevice,
    val name: String?,
    val rssi: Int,
    val isConnectable: Boolean,
) {
    val address: String get() = device.address
}

enum class ConnectionStatus { CONNECTING, DISCOVERING, CONNECTED, DISCONNECTED }

data class GattCharacteristicInfo(val uuid: String, val properties: String)

data class GattServiceInfo(val uuid: String, val characteristics: List<GattCharacteristicInfo>)

data class Connection(
    val name: String?,
    val address: String,
    val status: ConnectionStatus,
    val services: List<GattServiceInfo> = emptyList(),
    val batteryLevel: Int? = null,
    val sensor: SensorReading? = null,
    val error: String? = null,
)

data class BleUiState(
    val isScanning: Boolean = false,
    val devices: List<BleDevice> = emptyList(),
    val connection: Connection? = null,
    val message: String? = null,
)

/** The caller must make sure the Bluetooth permissions are granted before scanning or connecting. */
@SuppressLint("MissingPermission")
class BleViewModel(application: Application) : AndroidViewModel(application) {

    private val adapter = application.getSystemService(BluetoothManager::class.java)?.adapter
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _uiState = MutableStateFlow(BleUiState())
    val uiState = _uiState.asStateFlow()

    private val foundDevices = LinkedHashMap<String, BleDevice>()
    private var scanTimeoutJob: Job? = null
    private var gatt: BluetoothGatt? = null
    private var isDiscoveryStarted = false

    // Android allows only one pending GATT operation at a time, the rest has to wait here
    private val pendingOperations = ArrayDeque<() -> Boolean>()

    val isBluetoothEnabled: Boolean get() = adapter?.isEnabled == true

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val address = result.device.address
            foundDevices[address] = BleDevice(
                device = result.device,
                // Not every advertising packet contains the name, so keep the last known one
                name = result.scanRecord?.deviceName
                    ?: result.device.name
                    ?: foundDevices[address]?.name,
                rssi = result.rssi,
                isConnectable = result.isConnectable,
            )
            _uiState.update { it.copy(devices = foundDevices.values.toList()) }
        }

        override fun onScanFailed(errorCode: Int) {
            scanTimeoutJob?.cancel()
            _uiState.update { it.copy(isScanning = false, message = "A keresés sikertelen (hibakód: $errorCode)") }
        }
    }

    fun startScan() {
        if (_uiState.value.isScanning) return
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            showMessage("A Bluetooth nem elérhető")
            return
        }

        foundDevices.clear()
        _uiState.update { it.copy(isScanning = true, devices = emptyList(), message = null) }

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(null, settings, scanCallback)

        scanTimeoutJob = viewModelScope.launch {
            delay(SCAN_DURATION_MS)
            stopScan()
        }
    }

    fun stopScan() {
        if (!_uiState.value.isScanning) return
        scanTimeoutJob?.cancel()
        // The scanner is null if Bluetooth has been turned off in the meantime
        adapter?.bluetoothLeScanner?.stopScan(scanCallback)
        _uiState.update { it.copy(isScanning = false) }
    }

    fun showMessage(message: String) {
        _uiState.update { it.copy(message = message) }
    }

    fun connect(device: BleDevice) {
        stopScan()
        closeGatt()
        _uiState.update {
            it.copy(connection = Connection(device.name, device.address, ConnectionStatus.CONNECTING))
        }
        // Passing the main handler makes every GATT callback arrive on the main thread
        gatt = device.device.connectGatt(
            getApplication(),
            false,
            gattCallback,
            BluetoothDevice.TRANSPORT_LE,
            BluetoothDevice.PHY_LE_1M_MASK,
            mainHandler,
        )
    }

    fun disconnect() {
        closeGatt()
        _uiState.update { it.copy(connection = null) }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (gatt !== this@BleViewModel.gatt) return

            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                updateConnection { it.copy(status = ConnectionStatus.DISCOVERING) }
                // The sensor packets don't fit into the default 23 byte MTU
                if (!gatt.requestMtu(ShoeProtocol.REQUESTED_MTU)) startDiscovery(gatt)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                closeGatt()
                updateConnection {
                    it.copy(
                        status = ConnectionStatus.DISCONNECTED,
                        error = if (status == BluetoothGatt.GATT_SUCCESS) null else "GATT hiba: $status",
                    )
                }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (gatt !== this@BleViewModel.gatt) return
            startDiscovery(gatt)
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (gatt !== this@BleViewModel.gatt) return

            val services = gatt.services.map { service ->
                GattServiceInfo(
                    uuid = service.uuid.toString(),
                    characteristics = service.characteristics.map { characteristic ->
                        GattCharacteristicInfo(
                            uuid = characteristic.uuid.toString(),
                            properties = describeProperties(characteristic.properties),
                        )
                    },
                )
            }
            updateConnection {
                it.copy(
                    status = ConnectionStatus.CONNECTED,
                    services = services,
                    error = if (status == BluetoothGatt.GATT_SUCCESS) null else "Szolgáltatás-felderítési hiba: $status",
                )
            }
            if (status == BluetoothGatt.GATT_SUCCESS) subscribeToShoeData(gatt)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (gatt !== this@BleViewModel.gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS) showConnectionError("Feliratkozási hiba: $status")
            runNextOperation()
        }

        // Android 13 and newer
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            onRead(gatt, characteristic, value, status)
        }

        // Android 12 and older
        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            onRead(gatt, characteristic, characteristic.value ?: byteArrayOf(), status)
        }

        // Android 13 and newer
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (gatt !== this@BleViewModel.gatt) return
            onValue(characteristic, value)
        }

        // Android 12 and older
        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (gatt !== this@BleViewModel.gatt) return
            onValue(characteristic, characteristic.value ?: return)
        }
    }

    private fun startDiscovery(gatt: BluetoothGatt) {
        if (isDiscoveryStarted) return
        isDiscoveryStarted = true
        if (!gatt.discoverServices()) showConnectionError("A szolgáltatások felderítése nem indult el")
    }

    private fun subscribeToShoeData(gatt: BluetoothGatt) {
        val sensor = gatt.getService(ShoeProtocol.SENSOR_SERVICE)
            ?.getCharacteristic(ShoeProtocol.SENSOR_CHARACTERISTIC)
        val battery = gatt.getService(ShoeProtocol.BATTERY_SERVICE)
            ?.getCharacteristic(ShoeProtocol.BATTERY_LEVEL_CHARACTERISTIC)

        if (sensor != null) {
            pendingOperations.add { enableNotifications(gatt, sensor) }
        }
        if (battery != null) {
            // Read the current level right away, because notifications are only sent once a minute
            pendingOperations.add { gatt.readCharacteristic(battery) }
            pendingOperations.add { enableNotifications(gatt, battery) }
        }
        runNextOperation()
    }

    private fun runNextOperation() {
        while (pendingOperations.isNotEmpty()) {
            // A successfully started operation continues the queue from its callback
            if (pendingOperations.removeFirst().invoke()) return
            showConnectionError("Egy GATT művelet nem indult el")
        }
    }

    private fun enableNotifications(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic): Boolean {
        if (!gatt.setCharacteristicNotification(characteristic, true)) return false
        val descriptor = characteristic.getDescriptor(ShoeProtocol.CLIENT_CONFIG_DESCRIPTOR) ?: return false
        val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            descriptor.setValue(value) && gatt.writeDescriptor(descriptor)
        }
    }

    private fun onRead(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
        status: Int,
    ) {
        if (gatt !== this.gatt) return
        if (status == BluetoothGatt.GATT_SUCCESS) {
            onValue(characteristic, value)
        } else {
            showConnectionError("Olvasási hiba: $status")
        }
        runNextOperation()
    }

    private fun onValue(characteristic: BluetoothGattCharacteristic, value: ByteArray) {
        when (characteristic.uuid) {
            ShoeProtocol.BATTERY_LEVEL_CHARACTERISTIC -> {
                val level = value.firstOrNull()?.toInt()?.and(0xFF) ?: return
                updateConnection { it.copy(batteryLevel = level) }
            }

            ShoeProtocol.SENSOR_CHARACTERISTIC -> {
                val packet = ShoeProtocol.parsePacket(value)
                if (packet == null) {
                    showConnectionError("Hibás csomagméret: ${value.size} bájt")
                } else {
                    updateConnection { it.copy(sensor = SensorReading.next(it.sensor, packet)) }
                }
            }
        }
    }

    private fun showConnectionError(message: String) {
        updateConnection { it.copy(error = message) }
    }

    private fun updateConnection(transform: (Connection) -> Connection) {
        _uiState.update { state -> state.copy(connection = state.connection?.let(transform)) }
    }

    private fun closeGatt() {
        gatt?.disconnect()
        gatt?.close()
        gatt = null
        isDiscoveryStarted = false
        pendingOperations.clear()
    }

    private fun describeProperties(properties: Int): String = listOf(
        BluetoothGattCharacteristic.PROPERTY_READ to "Read",
        BluetoothGattCharacteristic.PROPERTY_WRITE to "Write",
        BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE to "Write no response",
        BluetoothGattCharacteristic.PROPERTY_NOTIFY to "Notify",
        BluetoothGattCharacteristic.PROPERTY_INDICATE to "Indicate",
    ).filter { (flag, _) -> properties and flag != 0 }
        .joinToString { (_, label) -> label }

    override fun onCleared() {
        stopScan()
        closeGatt()
    }
}
