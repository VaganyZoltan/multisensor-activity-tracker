package com.example.shoemonitor

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.example.shoemonitor.ui.theme.ShoeMonitorTheme
import kotlinx.coroutines.delay

private val blePermissions: Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }

/** Asked together with the others, but the app works without it too, only the notification is hidden */
private val requestedPermissions: Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        blePermissions + Manifest.permission.POST_NOTIFICATIONS
    } else {
        blePermissions
    }

/** How long the loading screen is shown when the app is opened */
private const val LOADING_SCREEN_MS = 1_500L

/** Actions which need the Bluetooth permissions and Bluetooth turned on */
private enum class BleAction { SCAN, CONNECT_ALL, CONNECT_RIGHT, CONNECT_LEFT }

class MainActivity : ComponentActivity() {
    private val controller by lazy { ShoeController.get(this) }
    private val csvViewModel: CsvViewerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ShoeMonitorTheme {
                // Saveable, so that a rotation doesn't show the loading screen again
                var isLoading by rememberSaveable { mutableStateOf(true) }
                if (isLoading) {
                    LaunchedEffect(Unit) {
                        delay(LOADING_SCREEN_MS)
                        isLoading = false
                    }
                    LoadingScreen()
                } else {
                    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                        BleApp(
                            controller = controller,
                            csvViewModel = csvViewModel,
                            modifier = Modifier
                                .padding(innerPadding)
                                // So that the navigation bar doesn't apply the same insets again
                                .consumeWindowInsets(innerPadding)
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        controller.setAppVisible(true)
    }

    override fun onStop() {
        super.onStop()
        controller.stopScan()
        // A rotation stops the activity only for a moment
        if (!isChangingConfigurations) controller.setAppVisible(false)
    }
}

@Composable
fun BleApp(controller: ShoeController, csvViewModel: CsvViewerViewModel, modifier: Modifier = Modifier) {
    val state by controller.uiState.collectAsState()
    val csvState by csvViewModel.state.collectAsState()
    val context = LocalContext.current

    // The action to continue with after returning from a system dialog
    var pendingAction by rememberSaveable { mutableStateOf(BleAction.CONNECT_ALL) }

    fun perform() = when (pendingAction) {
        BleAction.SCAN -> controller.startScan()
        BleAction.CONNECT_ALL -> controller.reconnectAll()
        BleAction.CONNECT_RIGHT -> controller.reconnect(ShoeSide.RIGHT)
        BleAction.CONNECT_LEFT -> controller.reconnect(ShoeSide.LEFT)
    }

    val enableBluetoothLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (controller.isBluetoothEnabled) {
            perform()
        } else {
            controller.showMessage("A folytatáshoz kapcsold be a Bluetooth-t")
        }
    }

    // Must only be called once the permissions are granted
    fun performIfReady() {
        val locationManager = context.getSystemService(LocationManager::class.java)
        when {
            !controller.isBluetoothEnabled ->
                enableBluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))

            // Before Android 12 a BLE scan returns nothing while location is turned off
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
                !LocationManagerCompat.isLocationEnabled(locationManager) ->
                controller.showMessage("A kereséshez kapcsold be a helymeghatározást")

            else -> perform()
        }
    }

    fun isGranted(permissions: Array<String>) = permissions.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (isGranted(blePermissions)) {
            performIfReady()
        } else {
            controller.showMessage("Hiányzó engedély. Add meg az alkalmazás beállításaiban.")
        }
    }

    fun request(action: BleAction) {
        pendingAction = action
        if (isGranted(requestedPermissions)) performIfReady() else permissionLauncher.launch(requestedPermissions)
    }

    // Saveable, so that it only happens when the screen is opened anew
    var isAutoConnectDone by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!isAutoConnectDone) {
            isAutoConnectDone = true
            request(BleAction.CONNECT_ALL)
        }
    }

    if (state.isDeviceListShown) {
        BackHandler(onBack = controller::hideDeviceList)
        ScanScreen(
            state = state,
            onStartScan = { request(BleAction.SCAN) },
            onStopScan = controller::stopScan,
            onConnect = controller::connect,
            onBack = controller::hideDeviceList,
            modifier = modifier,
        )
    } else {
        DeviceScreen(
            state = state,
            onDisconnect = controller::disconnect,
            onDisconnectAll = controller::disconnectAll,
            onReconnect = { side ->
                request(if (side == ShoeSide.RIGHT) BleAction.CONNECT_RIGHT else BleAction.CONNECT_LEFT)
            },
            onShowDeviceList = controller::showDeviceList,
            onSprainWarningChange = controller::setSprainWarning,
            onStartRecording = controller::startRecording,
            onStopRecording = controller::stopRecording,
            csvViewer = { listState, tabModifier ->
                CsvViewerTab(
                    listState = listState,
                    viewModel = csvViewModel,
                    state = csvState,
                    activeRecordingName = state.recording.name,
                    modifier = tabModifier,
                )
            },
            modifier = modifier,
        )
    }
}
