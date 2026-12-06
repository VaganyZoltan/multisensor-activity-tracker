package com.example.shoemonitor

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val SEARCH_DURATION_MS = 15_000L
private const val RECONNECT_DELAY_MS = 2_000L
private const val CONNECTION_LOST_MESSAGE = "Kapcsolat megszakadt"
private const val BLUETOOTH_OFF_MESSAGE = "Bluetooth kikapcsolva"

/** Pause between two searches while restoring a connection, as Android limits how often a scan may start */
private const val SEARCH_PAUSE_MS = 10_000L

/** Time given to the disconnection to reach the shoe before the GATT client is closed */
private const val CLOSE_DELAY_MS = 300L

/** Connecting to two devices at once fails sometimes, so the first connection is retried */
private const val INITIAL_RETRIES = 2

/** GATT status reported when the connection supervision timeout expires */
private const val STATUS_CONNECTION_TIMEOUT = 8

enum class ConnectionStatus { SEARCHING, CONNECTING, DISCOVERING, CONNECTED, RECONNECTING, DISCONNECTED }

data class ShoeState(
    val side: ShoeSide,
    val status: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    /** Empty until the device has been found */
    val address: String = "",
    val hasSensorService: Boolean = false,
    /** Device Information Service values by their display names */
    val deviceInfo: Map<String, String> = emptyMap(),
    val batteryLevel: Int? = null,
    val sensor: SensorReading? = null,
    /** True if the sensor packets have stopped arriving */
    val isSignalStalled: Boolean = false,
    val error: String? = null,
) {
    val isWeak: Boolean
        get() = status == ConnectionStatus.CONNECTED && (isSignalStalled || sensor?.isLossy == true)

    /** The problem to show to the user, if there is any */
    val warning: String?
        get() = error ?: if (isWeak) "Gyenge kapcsolat" else null
}

/**
 * Manages the connection of one shoe: searching, connecting, subscribing and reconnecting.
 *
 * Must be used on the main thread. The caller must make sure the Bluetooth permissions are granted
 * before connecting.
 */
@SuppressLint("MissingPermission")
class ShoeConnection(
    private val context: Context,
    private val side: ShoeSide,
    private val adapter: BluetoothAdapter?,
    private val scope: CoroutineScope,
    private val updateState: ((ShoeState) -> ShoeState) -> Unit,
    private val onPacket: (SensorPacket) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    private var gatt: BluetoothGatt? = null
    private var lastDevice: BluetoothDevice? = null
    private var isDiscoveryStarted = false
    private var isSearching = false
    private var searchJob: Job? = null
    private var reconnectJob: Job? = null
    private var silenceJob: Job? = null
    private var retriesLeft = 0

    /** True while a connection is being established or kept, so it has to survive a Bluetooth restart */
    private var isWanted = false

    /** True while searching for the shoe in order to restore its connection */
    private var isResuming = false

    /** Set once a connection has been established, until the user closes it */
    private var isAutoReconnectEnabled = false

    /** True until the first packet of the current link, because losses can't be counted across links */
    private var isNewLink = true

    private var currentSensor: SensorReading? = null

    // Android allows only one pending GATT operation at a time, the rest has to wait here
    private val pendingOperations = ArrayDeque<() -> Boolean>()

    fun connect(device: BluetoothDevice) {
        release()
        isWanted = true
        lastDevice = device
        retriesLeft = INITIAL_RETRIES
        currentSensor = null
        updateState { ShoeState(side, ConnectionStatus.CONNECTING, device.address) }
        openGatt(device)
    }

    /**
     * Searches for the shoe by its name. The last used device isn't reused on purpose: there can be
     * more shoes with the same name, and one chosen earlier may be the wrong or an absent one.
     */
    fun reconnect() {
        searchAndConnect()
    }

    /** Closes the connection on the user's request. */
    fun disconnect() {
        release()
        // No callback arrives after closing, so the state has to be updated here
        updateState { it.copy(status = ConnectionStatus.DISCONNECTED, error = null) }
    }

    /** Ends every pending activity without touching the state. */
    fun release() {
        isWanted = false
        isResuming = false
        isAutoReconnectEnabled = false
        reconnectJob?.cancel()
        stopSearch()
        releaseGatt()
    }

    /** Android doesn't reliably report the end of the connections when Bluetooth is turned off. */
    fun onBluetoothOff() {
        // The system forgets the found devices, connecting to them again needs a new search
        lastDevice = null
        if (!isWanted) return
        suspendConnection()
        updateState {
            it.copy(status = ConnectionStatus.RECONNECTING, isSignalStalled = false, error = BLUETOOTH_OFF_MESSAGE)
        }
    }

    fun onBluetoothOn() {
        if (!isWanted) return
        suspendConnection()
        updateState { it.copy(status = ConnectionStatus.RECONNECTING, error = CONNECTION_LOST_MESSAGE) }
        resumeBySearch(RECONNECT_DELAY_MS)
    }

    private fun suspendConnection() {
        reconnectJob?.cancel()
        stopSearch()
        releaseGatt()
        isAutoReconnectEnabled = false
    }

    /** Restores the connection by searching for the shoe until it is found, keeping the received data. */
    private fun resumeBySearch(delayMs: Long) {
        isResuming = true
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(delayMs)
            startSearch()
        }
    }

    private val searchCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            // Results can still arrive shortly after stopping the scan
            if (!isSearching) return
            stopSearch()
            if (isResuming) resume(result.device) else connect(result.device)
        }

        override fun onScanFailed(errorCode: Int) {
            stopSearch()
            onSearchFailed("A keresés sikertelen (hibakód: $errorCode)")
        }
    }

    private fun searchAndConnect() {
        release()
        isWanted = true
        currentSensor = null
        updateState { ShoeState(side, ConnectionStatus.SEARCHING) }
        startSearch()
    }

    private fun resume(device: BluetoothDevice) {
        isResuming = false
        lastDevice = device
        // From here a failed attempt is retried like after any other lost connection
        isAutoReconnectEnabled = true
        updateState { it.copy(address = device.address) }
        openGatt(device)
    }

    private fun startSearch() {
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            onSearchFailed("A Bluetooth nem elérhető")
            return
        }

        isSearching = true
        val filter = ScanFilter.Builder()
            .setDeviceName(side.deviceName)
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(listOf(filter), settings, searchCallback)

        searchJob = scope.launch {
            delay(SEARCH_DURATION_MS)
            stopSearch()
            onSearchFailed("A ${side.deviceName} eszköz nem található")
        }
    }

    private fun stopSearch() {
        if (!isSearching) return
        isSearching = false
        searchJob?.cancel()
        // The scanner is null if Bluetooth has been turned off in the meantime
        adapter?.bluetoothLeScanner?.stopScan(searchCallback)
    }

    private fun onSearchFailed(message: String) {
        if (isResuming) {
            updateState { it.copy(error = message) }
            resumeBySearch(SEARCH_PAUSE_MS)
        } else {
            isWanted = false
            updateState { it.copy(status = ConnectionStatus.DISCONNECTED, error = message) }
        }
    }

    private fun openGatt(device: BluetoothDevice) {
        // Passing the main handler makes every GATT callback arrive on the main thread
        gatt = device.connectGatt(
            context,
            false,
            gattCallback,
            BluetoothDevice.TRANSPORT_LE,
            BluetoothDevice.PHY_LE_1M_MASK,
            mainHandler,
        )
    }

    private fun releaseGatt() {
        silenceJob?.cancel()
        isNewLink = true
        val old = gatt
        if (old != null) {
            old.disconnect()
            // Closing right away can leave the link open on some phones, so the shoe would
            // keep thinking it is connected and wouldn't advertise for another device
            mainHandler.postDelayed({ old.close() }, CLOSE_DELAY_MS)
        }
        gatt = null
        isDiscoveryStarted = false
        pendingOperations.clear()
    }

    private fun scheduleReconnect() {
        val device = lastDevice ?: return
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            do {
                delay(RECONNECT_DELAY_MS)
            } while (adapter?.isEnabled != true)
            // A failed attempt arrives as a disconnection, which schedules the next one
            openGatt(device)
            if (gatt == null) scheduleReconnect()
        }
    }

    private fun onDisconnected(status: Int) {
        // Closing on our side produces no callback, so this disconnection is unexpected
        releaseGatt()
        when {
            // Keeps the received data and tries to connect again
            isAutoReconnectEnabled -> {
                updateState {
                    it.copy(
                        status = ConnectionStatus.RECONNECTING,
                        isSignalStalled = false,
                        error = CONNECTION_LOST_MESSAGE,
                    )
                }
                scheduleReconnect()
            }

            retriesLeft > 0 -> {
                retriesLeft--
                scheduleReconnect()
            }

            else -> {
                isWanted = false
                val message = if (status == STATUS_CONNECTION_TIMEOUT) {
                    CONNECTION_LOST_MESSAGE
                } else {
                    "Nem sikerült csatlakozni (hibakód: $status)"
                }
                updateState { it.copy(status = ConnectionStatus.DISCONNECTED, error = message) }
            }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (gatt !== this@ShoeConnection.gatt) return

            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                isAutoReconnectEnabled = true
                updateState { it.copy(status = ConnectionStatus.DISCOVERING) }
                // The sensor packets don't fit into the default 23 byte MTU
                if (!gatt.requestMtu(ShoeProtocol.REQUESTED_MTU)) startDiscovery(gatt)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                onDisconnected(status)
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (gatt !== this@ShoeConnection.gatt) return
            startDiscovery(gatt)
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (gatt !== this@ShoeConnection.gatt) return

            updateState {
                it.copy(
                    status = ConnectionStatus.CONNECTED,
                    hasSensorService = gatt.getService(ShoeProtocol.SENSOR_SERVICE) != null,
                    error = if (status == BluetoothGatt.GATT_SUCCESS) {
                        null
                    } else {
                        "Szolgáltatás-felderítési hiba: $status"
                    },
                )
            }
            if (status == BluetoothGatt.GATT_SUCCESS) subscribeToShoeData(gatt)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (gatt !== this@ShoeConnection.gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS) showError("Feliratkozási hiba: $status")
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
            if (gatt !== this@ShoeConnection.gatt) return
            onValue(characteristic, value)
        }

        // Android 12 and older
        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (gatt !== this@ShoeConnection.gatt) return
            onValue(characteristic, characteristic.value ?: return)
        }
    }

    private fun startDiscovery(gatt: BluetoothGatt) {
        if (isDiscoveryStarted) return
        isDiscoveryStarted = true
        if (!gatt.discoverServices()) showError("A szolgáltatások felderítése nem indult el")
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
            showError("Egy GATT művelet nem indult el")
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
            showError("Olvasási hiba: $status")
        }
        runNextOperation()
    }

    private fun onValue(characteristic: BluetoothGattCharacteristic, value: ByteArray) {
        when (characteristic.uuid) {
            ShoeProtocol.BATTERY_LEVEL_CHARACTERISTIC -> {
                val level = value.firstOrNull()?.toInt()?.and(0xFF) ?: return
                updateState { it.copy(batteryLevel = level) }
            }

            ShoeProtocol.SENSOR_CHARACTERISTIC -> {
                val packet = ShoeProtocol.parsePacket(value)
                if (packet == null) {
                    showError("Hibás csomagméret: ${value.size} bájt")
                } else {
                    addSensorPacket(packet)
                }
            }

            else -> {
                val label = ShoeProtocol.DEVICE_INFO_FIELDS[characteristic.uuid] ?: return
                val text = value.decodeToString().trimEnd('\u0000')
                updateState { it.copy(deviceInfo = it.deviceInfo + (label to text)) }
            }
        }
    }

    private fun addSensorPacket(received: SensorPacket) {
        if (received.side != side.code) {
            showError("A csomagban jelzett oldal (${received.side}) nem egyezik az eszköz nevével")
        }
        // The device name decides which shoe this is, so that the two can't get mixed up
        val packet = received.copy(side = side.code)
        val reading = SensorReading.next(if (isNewLink) null else currentSensor, packet)
        currentSensor = reading
        isNewLink = false
        restartSilenceTimer()
        updateState { it.copy(sensor = reading, isSignalStalled = false) }
        onPacket(packet)
    }

    private fun restartSilenceTimer() {
        silenceJob?.cancel()
        silenceJob = scope.launch {
            delay(ShoeProtocol.WEAK_SILENCE_MS)
            updateState { it.copy(isSignalStalled = true) }
        }
    }

    private fun showError(message: String) {
        updateState { it.copy(error = message) }
    }
}
