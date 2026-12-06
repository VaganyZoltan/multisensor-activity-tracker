package com.example.shoemonitor

import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.LocalDateTime

private const val SCAN_DURATION_MS = 15_000L

/** Number of evaluated loads kept for each shoe */
private const val LOAD_HISTORY_SIZE = 20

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
    /** Results of the ankle sprain demo, newest last */
    val loads: Map<ShoeSide, List<LoadResult>> = emptyMap(),
    val sprainWarning: SprainWarningSettings = SprainWarningSettings(),
    /** Problem which doesn't belong to either shoe */
    val message: String? = null,
) {
    fun shoe(side: ShoeSide): ShoeState = shoes[side.ordinal]

    /** True while there is something which has to keep running in the background */
    val isBackgroundNeeded: Boolean
        get() = recording.isActive || shoes.any { it.status != ConnectionStatus.DISCONNECTED }
}

/**
 * Owns the connections of the shoes and the recording. It lives as long as the process, and
 * [ShoeService] keeps the process alive while it is needed.
 *
 * Must be used on the main thread. The caller must make sure the Bluetooth permissions are granted
 * before scanning or connecting.
 */
@SuppressLint("MissingPermission")
class ShoeController private constructor(private val application: Application) {

    private val scope = MainScope()
    private val adapter = application.getSystemService(BluetoothManager::class.java)?.adapter
    private val mainHandler = Handler(Looper.getMainLooper())

    private val sprainWarnings = SprainWarnings(application)
    private val connectionWarnings = ConnectionWarnings(application)
    private val _uiState = MutableStateFlow(BleUiState(sprainWarning = sprainWarnings.loadSettings()))
    val uiState = _uiState.asStateFlow()

    private val connections = ShoeSide.entries.associateWith { side ->
        ShoeConnection(
            context = application,
            side = side,
            adapter = adapter,
            scope = scope,
            updateState = { transform -> updateShoe(side, transform) },
            onPacket = { packet ->
                evaluate(side, packet)
                record(side, packet)
            },
        )
    }

    private var detectors = ShoeSide.entries.associateWith { AnkleSprainDetector() }
    private val foundDevices = LinkedHashMap<String, BleDevice>()
    private var scanTimeoutJob: Job? = null
    private var recorder: CsvRecorder? = null
    private val recordingStore = RecordingStore(application)

    val isBluetoothEnabled: Boolean get() = adapter?.isEnabled == true

    private val bluetoothStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_OFF -> {
                    stopScan()
                    connections.values.forEach { it.onBluetoothOff() }
                }

                BluetoothAdapter.STATE_ON -> {
                    _uiState.update { it.copy(message = null) }
                    connections.values.forEach { it.onBluetoothOn() }
                }
            }
        }
    }

    init {
        // Never unregistered, as the controller lives as long as the process
        ContextCompat.registerReceiver(
            application,
            bluetoothStateReceiver,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            // The broadcast is sent by the Bluetooth process, only the system can send this action
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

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

        scanTimeoutJob = scope.launch {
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

    fun setAppVisible(isVisible: Boolean) {
        connectionWarnings.isAppVisible = isVisible
    }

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
        keepRunningInBackground()
    }

    fun reconnect(side: ShoeSide) {
        _uiState.update { it.copy(message = null) }
        connections.getValue(side).reconnect()
        keepRunningInBackground()
    }

    fun reconnectAll() {
        ShoeSide.entries
            .filter { _uiState.value.shoe(it).status == ConnectionStatus.DISCONNECTED }
            .forEach(::reconnect)
    }

    fun disconnect(side: ShoeSide) {
        connections.getValue(side).disconnect()
    }

    /** Disconnects both shoes and finishes the recording, which also ends the background operation. */
    fun disconnectAll() {
        stopRecording()
        connections.values.forEach { it.disconnect() }
    }

    /** Ends everything when the app is removed from the recent apps. */
    fun shutdown() {
        stopScan()
        // The process may be killed soon, so the file has to be complete before returning
        recorder?.stopAndWait()
        recorder = null
        connections.values.forEach { it.release() }
        detectors = ShoeSide.entries.associateWith { AnkleSprainDetector() }
        _uiState.value = BleUiState(sprainWarning = sprainWarnings.loadSettings())
    }

    /** Starts recording both shoes into a new file in the storage of the app. */
    fun startRecording() {
        stopRecording()
        val file = try {
            recordingStore.createFile("cipok")
        } catch (e: IOException) {
            showMessage("Naplómentési hiba: ${e.message}")
            return
        }
        var newRecorder: CsvRecorder? = null
        newRecorder = CsvRecorder(
            openOutput = { file.outputStream() },
            onError = { error ->
                mainHandler.post {
                    if (recorder === newRecorder) stopRecording()
                    showMessage("Naplómentési hiba: ${error.message}")
                }
            },
        )
        recorder = newRecorder
        _uiState.update { it.copy(recording = RecordingState(name = file.name), message = null) }
        keepRunningInBackground()
    }

    fun stopRecording() {
        recorder?.stop() ?: return
        recorder = null
        _uiState.update { it.copy(recording = it.recording.copy(name = null)) }
    }

    /** The service stops itself when it is not needed anymore. */
    private fun keepRunningInBackground() {
        if (!_uiState.value.isBackgroundNeeded) return
        try {
            ShoeService.start(application)
        } catch (e: IllegalStateException) {
            // Android doesn't allow starting it while the app is not visible
            showMessage("A háttérben futás nem indult el: ${e.message}")
        }
    }

    fun setSprainWarning(settings: SprainWarningSettings) {
        sprainWarnings.saveSettings(settings)
        _uiState.update { it.copy(sprainWarning = settings) }
    }

    /** Runs for every packet, so it also works while the app is in the background. */
    private fun evaluate(side: ShoeSide, packet: SensorPacket) {
        val results = detectors.getValue(side).process(packet)
        if (results.isEmpty()) return
        sprainWarnings.check(side, results, _uiState.value.sprainWarning)
        _uiState.update {
            val history = (it.loads[side].orEmpty() + results).takeLast(LOAD_HISTORY_SIZE)
            it.copy(loads = it.loads + (side to history))
        }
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
        val previous = _uiState.value.shoe(side)
        _uiState.update { state ->
            state.copy(shoes = state.shoes.map { if (it.side == side) transform(it) else it })
        }
        connectionWarnings.onShoeChanged(previous, _uiState.value.shoe(side))
    }

    companion object {
        // Holds only the application context, so nothing can leak
        @SuppressLint("StaticFieldLeak")
        private var instance: ShoeController? = null

        fun get(context: Context): ShoeController = instance
            ?: ShoeController(context.applicationContext as Application).also { instance = it }
    }
}
