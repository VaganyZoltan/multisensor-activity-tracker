package com.example.shoemonitor

import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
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

data class BleDevice(
    val device: BluetoothDevice,
    val name: String?,
    val rssi: Int,
    val isConnectable: Boolean,
) {
    val address: String get() = device.address
}

/** The CSV recording of both shoes. */
data class RecordingState(
    /** File name of the running recording */
    val name: String? = null,
    /** Number of samples of each shoe in the current or in the last finished recording */
    val samples: Map<ShoeSide, Int> = emptyMap(),
) {
    val isActive: Boolean get() = name != null

    fun sampleCount(side: ShoeSide): Int = samples[side] ?: 0
}

data class BleUiState(
    val isScanning: Boolean = false,
    val devices: List<BleDevice> = emptyList(),
    val isDeviceListShown: Boolean = false,
    /** Both shoes in the order of [ShoeSide] */
    val shoes: List<ShoeState> = ShoeSide.entries.map { ShoeState(it) },
    val recording: RecordingState = RecordingState(),
    /** Problem which doesn't belong to either shoe */
    val message: String? = null,
) {
    fun shoe(side: ShoeSide): ShoeState = shoes[side.ordinal]
}

/** The caller must make sure the Bluetooth permissions are granted before scanning or connecting. */
@SuppressLint("MissingPermission")
class BleViewModel(application: Application) : AndroidViewModel(application) {

    private val adapter = application.getSystemService(BluetoothManager::class.java)?.adapter
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _uiState = MutableStateFlow(BleUiState())
    val uiState = _uiState.asStateFlow()

    private val connections = ShoeSide.entries.associateWith { side ->
        ShoeConnection(
            context = application,
            side = side,
            adapter = adapter,
            scope = viewModelScope,
            updateState = { transform -> updateShoe(side, transform) },
            onPacket = { packet -> record(side, packet) },
        )
    }

    private val foundDevices = LinkedHashMap<String, BleDevice>()
    private var scanTimeoutJob: Job? = null
    private var isAutoConnectPending = true
    private var recorder: CsvRecorder? = null
    private val recordingStore = RecordingStore(application)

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

    /** Returns true only once, so that a configuration change doesn't restart the automatic connection. */
    fun consumeAutoConnect(): Boolean = isAutoConnectPending.also { isAutoConnectPending = false }

    fun showDeviceList() {
        _uiState.update { it.copy(isDeviceListShown = true, message = null) }
    }

    fun hideDeviceList() {
        stopScan()
        _uiState.update { it.copy(isDeviceListShown = false, message = null) }
    }

    /** Connects to a shoe chosen in the device list. */
    fun connect(device: BleDevice) {
        val side = ShoeSide.fromName(device.name) ?: return
        hideDeviceList()
        connections.getValue(side).connect(device.device)
    }

    fun reconnect(side: ShoeSide) {
        _uiState.update { it.copy(message = null) }
        connections.getValue(side).reconnect()
    }

    fun reconnectAll() {
        ShoeSide.entries
            .filter { _uiState.value.shoe(it).status == ConnectionStatus.DISCONNECTED }
            .forEach(::reconnect)
    }

    fun disconnect(side: ShoeSide) {
        connections.getValue(side).disconnect()
    }

    /** Starts recording both shoes into a new file in the storage of the app. */
    fun startRecording() {
        stopRecording()
        val file = try {
            recordingStore.createFile("cipok")
        } catch (e: IOException) {
            showMessage("CSV mentési hiba: ${e.message}")
            return
        }
        var newRecorder: CsvRecorder? = null
        newRecorder = CsvRecorder(
            openOutput = { file.outputStream() },
            onError = { error ->
                mainHandler.post {
                    if (recorder === newRecorder) stopRecording()
                    showMessage("CSV mentési hiba: ${error.message}")
                }
            },
        )
        recorder = newRecorder
        _uiState.update { it.copy(recording = RecordingState(name = file.name), message = null) }
    }

    fun stopRecording() {
        recorder?.stop() ?: return
        recorder = null
        _uiState.update { it.copy(recording = it.recording.copy(name = null)) }
    }

    private fun record(side: ShoeSide, packet: SensorPacket) {
        val activeRecorder = recorder ?: return
        // This runs directly in the notification callback, so now is the arrival time of the packet
        activeRecorder.add(packet, receivedAt = LocalDateTime.now())
        _uiState.update {
            val count = it.recording.sampleCount(side) + packet.samples.size
            it.copy(recording = it.recording.copy(samples = it.recording.samples + (side to count)))
        }
    }

    private fun updateShoe(side: ShoeSide, transform: (ShoeState) -> ShoeState) {
        _uiState.update { state ->
            state.copy(shoes = state.shoes.map { if (it.side == side) transform(it) else it })
        }
    }

    override fun onCleared() {
        stopScan()
        connections.values.forEach { it.release() }
        stopRecording()
    }
}
