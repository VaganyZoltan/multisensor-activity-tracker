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
import android.bluetooth.le.ScanFilter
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
import java.io.IOException
import java.time.LocalDateTime

private const val SCAN_DURATION_MS = 15_000L
private const val RECONNECT_DELAY_MS = 2_000L
private const val CONNECTION_LOST_MESSAGE = "Kapcsolat megszakadt"

/** GATT status reported when the connection supervision timeout expires */
private const val STATUS_CONNECTION_TIMEOUT = 8

data class BleDevice(
    val device: BluetoothDevice,
    val name: String?,
    val rssi: Int,
    val isConnectable: Boolean,
) {
    val address: String get() = device.address
}

enum class ConnectionStatus { SEARCHING, CONNECTING, DISCOVERING, CONNECTED, RECONNECTING, DISCONNECTED }

data class Connection(
    val name: String?,
    val address: String,
    val status: ConnectionStatus,
    val hasSensorService: Boolean = false,
    /** Device Information Service values by their display names */
    val deviceInfo: Map<String, String> = emptyMap(),
    val batteryLevel: Int? = null,
    val sensor: SensorReading? = null,
    /** File name of the running recording */
    val recordingName: String? = null,
    /** Number of samples in the current or in the last finished recording */
    val recordedSamples: Int = 0,
    /** True if the sensor packets have stopped arriving */
    val isSignalStalled: Boolean = false,
    val error: String? = null,
) {
    val isRecording: Boolean
        get() = recordingName != null

    val isWeak: Boolean
        get() = status == ConnectionStatus.CONNECTED && (isSignalStalled || sensor?.isLossy == true)
}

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

    // The app starts on the device screen of the default shoe, not on the device list
    private val _uiState = MutableStateFlow(
        BleUiState(
            connection = Connection(ShoeProtocol.DEFAULT_DEVICE_NAME, "", ConnectionStatus.DISCONNECTED),
        )
    )
    val uiState = _uiState.asStateFlow()

    private val foundDevices = LinkedHashMap<String, BleDevice>()
    private var scanTimeoutJob: Job? = null
    private var gatt: BluetoothGatt? = null
    private var isDiscoveryStarted = false
    private var lastDevice: BleDevice? = null
    private var searchJob: Job? = null
    private var isSearching = false
    private var isAutoConnectPending = true
    private var recorder: CsvRecorder? = null
    private val recordingStore = RecordingStore(application)
    private var reconnectJob: Job? = null
    private var silenceJob: Job? = null

    /** Set once a connection has been established, until the user closes it */
    private var isAutoReconnectEnabled = false

    /** True until the first packet of the current link, because losses can't be counted across links */
    private var isNewLink = true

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

    /** Shows the message on whichever screen is visible. */
    fun showMessage(message: String) {
        _uiState.update { it.copy(message = message, connection = it.connection?.copy(error = message)) }
    }

    /** Returns true only once, so that a configuration change doesn't restart the automatic connection. */
    fun consumeAutoConnect(): Boolean = isAutoConnectPending.also { isAutoConnectPending = false }

    private val searchCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            // Results can still arrive shortly after stopping the scan
            if (!isSearching) return
            stopSearch()
            connect(
                BleDevice(result.device, ShoeProtocol.DEFAULT_DEVICE_NAME, result.rssi, result.isConnectable)
            )
        }

        override fun onScanFailed(errorCode: Int) {
            stopSearch()
            onSearchFailed("A keresés sikertelen (hibakód: $errorCode)")
        }
    }

    /** Scans for the default shoe and connects to it as soon as it is found. */
    private fun searchAndConnect() {
        stopScan()
        closeGatt()
        _uiState.update {
            it.copy(
                connection = Connection(ShoeProtocol.DEFAULT_DEVICE_NAME, "", ConnectionStatus.SEARCHING),
            )
        }
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            onSearchFailed("A Bluetooth nem elérhető")
            return
        }

        isSearching = true
        val filter = ScanFilter.Builder()
            .setDeviceName(ShoeProtocol.DEFAULT_DEVICE_NAME)
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(listOf(filter), settings, searchCallback)

        searchJob = viewModelScope.launch {
            delay(SCAN_DURATION_MS)
            stopSearch()
            onSearchFailed("A ${ShoeProtocol.DEFAULT_DEVICE_NAME} eszköz nem található")
        }
    }

    private fun stopSearch() {
        if (!isSearching) return
        isSearching = false
        searchJob?.cancel()
        adapter?.bluetoothLeScanner?.stopScan(searchCallback)
    }

    private fun onSearchFailed(message: String) {
        updateConnection { it.copy(status = ConnectionStatus.DISCONNECTED, error = message) }
    }

    fun connect(device: BleDevice) {
        stopScan()
        closeGatt()
        lastDevice = device
        _uiState.update {
            it.copy(connection = Connection(device.name, device.address, ConnectionStatus.CONNECTING))
        }
        openGatt(device)
    }

    private fun openGatt(device: BleDevice) {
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

    /** Keeps the received data and a running recording, and tries to connect again. */
    private fun onConnectionLost() {
        releaseGatt()
        updateConnection {
            it.copy(
                status = ConnectionStatus.RECONNECTING,
                isSignalStalled = false,
                error = CONNECTION_LOST_MESSAGE,
            )
        }
        scheduleReconnect()
    }

    private fun scheduleReconnect() {
        val device = lastDevice ?: return
        reconnectJob?.cancel()
        reconnectJob = viewModelScope.launch {
            do {
                delay(RECONNECT_DELAY_MS)
            } while (!isBluetoothEnabled)
            // A failed attempt arrives as a disconnection, which schedules the next one
            openGatt(device)
            if (gatt == null) scheduleReconnect()
        }
    }

    /** Leaves the device list and returns to the screen of the last used device. */
    fun showDeviceScreen() {
        stopScan()
        _uiState.update {
            it.copy(
                connection = Connection(
                    name = lastDevice?.name ?: ShoeProtocol.DEFAULT_DEVICE_NAME,
                    address = lastDevice?.address.orEmpty(),
                    status = ConnectionStatus.DISCONNECTED,
                ),
            )
        }
    }

    /** Closes the connection and returns to the device list. */
    fun disconnect() {
        closeGatt()
        _uiState.update { it.copy(connection = null) }
    }

    /** Closes the connection, but stays on the device screen so that it can be reconnected. */
    fun closeConnection() {
        closeGatt()
        // No callback arrives after closing, so the state has to be updated here
        updateConnection { it.copy(status = ConnectionStatus.DISCONNECTED, error = null) }
    }

    /** Connects to the last used device, or searches for the default shoe if there was none yet. */
    fun reconnect() {
        val device = lastDevice
        if (device != null) connect(device) else searchAndConnect()
    }

    /** Starts recording into a new file in the storage of the app. */
    fun startRecording() {
        if (_uiState.value.connection?.status != ConnectionStatus.CONNECTED) {
            showConnectionError("A felvétel nem indult el, mert nincs kapcsolat")
            return
        }
        stopRecording()
        val file = try {
            recordingStore.createFile(_uiState.value.connection?.name)
        } catch (e: IOException) {
            showConnectionError("CSV mentési hiba: ${e.message}")
            return
        }
        var newRecorder: CsvRecorder? = null
        newRecorder = CsvRecorder(
            openOutput = { file.outputStream() },
            onError = { error ->
                mainHandler.post {
                    if (recorder === newRecorder) stopRecording()
                    showConnectionError("CSV mentési hiba: ${error.message}")
                }
            },
        )
        recorder = newRecorder
        updateConnection { it.copy(recordingName = file.name, recordedSamples = 0, error = null) }
    }

    fun stopRecording() {
        recorder?.stop() ?: return
        recorder = null
        updateConnection { it.copy(recordingName = null) }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (gatt !== this@BleViewModel.gatt) return

            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                isAutoReconnectEnabled = true
                updateConnection { it.copy(status = ConnectionStatus.DISCOVERING) }
                // The sensor packets don't fit into the default 23 byte MTU
                if (!gatt.requestMtu(ShoeProtocol.REQUESTED_MTU)) startDiscovery(gatt)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                // Closing on our side produces no callback, so this disconnection is unexpected
                if (isAutoReconnectEnabled) {
                    onConnectionLost()
                } else {
                    closeGatt()
                    val message = if (status == STATUS_CONNECTION_TIMEOUT) {
                        CONNECTION_LOST_MESSAGE
                    } else {
                        "Nem sikerült csatlakozni (hibakód: $status)"
                    }
                    updateConnection { it.copy(status = ConnectionStatus.DISCONNECTED, error = message) }
                }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (gatt !== this@BleViewModel.gatt) return
            startDiscovery(gatt)
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (gatt !== this@BleViewModel.gatt) return

            updateConnection {
                it.copy(
                    status = ConnectionStatus.CONNECTED,
                    hasSensorService = gatt.getService(ShoeProtocol.SENSOR_SERVICE) != null,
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
            // Read the current level right away, because the firmware only measures it once a minute
            pendingOperations.add { gatt.readCharacteristic(battery) }
            pendingOperations.add { enableNotifications(gatt, battery) }
        }
        gatt.getService(ShoeProtocol.DEVICE_INFORMATION_SERVICE)?.let { service ->
            ShoeProtocol.DEVICE_INFO_FIELDS.keys
                .mapNotNull { service.getCharacteristic(it) }
                .forEach { field -> pendingOperations.add { gatt.readCharacteristic(field) } }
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
                    addSensorPacket(packet)
                }
            }

            else -> {
                val label = ShoeProtocol.DEVICE_INFO_FIELDS[characteristic.uuid] ?: return
                val text = value.decodeToString().trimEnd('\u0000')
                updateConnection { it.copy(deviceInfo = it.deviceInfo + (label to text)) }
            }
        }
    }

    private fun addSensorPacket(packet: SensorPacket) {
        val previous = if (isNewLink) null else _uiState.value.connection?.sensor
        isNewLink = false
        restartSilenceTimer()
        val reading = SensorReading.next(previous, packet)
        // This runs directly in the notification callback, so now is the arrival time of the packet
        recorder?.add(packet, receivedAt = LocalDateTime.now())
        val addedSamples = if (recorder != null) packet.samples.size else 0
        updateConnection {
            it.copy(
                sensor = reading,
                recordedSamples = it.recordedSamples + addedSamples,
                isSignalStalled = false,
            )
        }
    }

    private fun restartSilenceTimer() {
        silenceJob?.cancel()
        silenceJob = viewModelScope.launch {
            delay(ShoeProtocol.WEAK_SILENCE_MS)
            updateConnection { it.copy(isSignalStalled = true) }
        }
    }

    private fun showConnectionError(message: String) {
        updateConnection { it.copy(error = message) }
    }

    private fun updateConnection(transform: (Connection) -> Connection) {
        _uiState.update { state -> state.copy(connection = state.connection?.let(transform)) }
    }

    /** Ends everything related to the connection on the user's request or before a new one. */
    private fun closeGatt() {
        isAutoReconnectEnabled = false
        reconnectJob?.cancel()
        stopSearch()
        stopRecording()
        releaseGatt()
    }

    private fun releaseGatt() {
        silenceJob?.cancel()
        isNewLink = true
        gatt?.disconnect()
        gatt?.close()
        gatt = null
        isDiscoveryStarted = false
        pendingOperations.clear()
    }

    override fun onCleared() {
        stopScan()
        closeGatt()
    }
}
