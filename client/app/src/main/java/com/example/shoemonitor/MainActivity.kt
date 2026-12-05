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

private val blePermissions: Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }

/** Actions which need the Bluetooth permissions and Bluetooth turned on */
private enum class BleAction { SCAN, CONNECT_ALL, CONNECT_RIGHT, CONNECT_LEFT }

class MainActivity : ComponentActivity() {
    private val viewModel: BleViewModel by viewModels()
    private val csvViewModel: CsvViewerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ShoeMonitorTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    BleApp(
                        viewModel = viewModel,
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

    override fun onStop() {
        super.onStop()
        viewModel.stopScan()
    }
}

@Composable
fun BleApp(viewModel: BleViewModel, csvViewModel: CsvViewerViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsState()
    val csvState by csvViewModel.state.collectAsState()
    val context = LocalContext.current

    // The action to continue with after returning from a system dialog
    var pendingAction by rememberSaveable { mutableStateOf(BleAction.CONNECT_ALL) }

    fun perform() = when (pendingAction) {
        BleAction.SCAN -> viewModel.startScan()
        BleAction.CONNECT_ALL -> viewModel.reconnectAll()
        BleAction.CONNECT_RIGHT -> viewModel.reconnect(ShoeSide.RIGHT)
        BleAction.CONNECT_LEFT -> viewModel.reconnect(ShoeSide.LEFT)
    }

    val enableBluetoothLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (viewModel.isBluetoothEnabled) {
            perform()
        } else {
            viewModel.showMessage("A folytatáshoz kapcsold be a Bluetooth-t")
        }
    }

    // Must only be called once the permissions are granted
    fun performIfReady() {
        val locationManager = context.getSystemService(LocationManager::class.java)
        when {
            !viewModel.isBluetoothEnabled ->
                enableBluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))

            // Before Android 12 a BLE scan returns nothing while location is turned off
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
                !LocationManagerCompat.isLocationEnabled(locationManager) ->
                viewModel.showMessage("A kereséshez kapcsold be a helymeghatározást")

            else -> perform()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.isNotEmpty() && results.values.all { it }) {
            performIfReady()
        } else {
            viewModel.showMessage("Hiányzó engedély. Add meg az alkalmazás beállításaiban.")
        }
    }

    fun request(action: BleAction) {
        pendingAction = action
        val granted = blePermissions.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        if (granted) performIfReady() else permissionLauncher.launch(blePermissions)
    }

    LaunchedEffect(Unit) {
        if (viewModel.consumeAutoConnect()) request(BleAction.CONNECT_ALL)
    }

    if (state.isDeviceListShown) {
        BackHandler(onBack = viewModel::hideDeviceList)
        ScanScreen(
            state = state,
            onStartScan = { request(BleAction.SCAN) },
            onStopScan = viewModel::stopScan,
            onConnect = viewModel::connect,
            onBack = viewModel::hideDeviceList,
            modifier = modifier,
        )
    } else {
        DeviceScreen(
            state = state,
            onDisconnect = viewModel::disconnect,
            onReconnect = { side ->
                request(if (side == ShoeSide.RIGHT) BleAction.CONNECT_RIGHT else BleAction.CONNECT_LEFT)
            },
            onShowDeviceList = viewModel::showDeviceList,
            csvViewer = { listState, tabModifier ->
                CsvViewerTab(
                    listState = listState,
                    viewModel = csvViewModel,
                    state = csvState,
                    recording = state.recording,
                    canRecord = state.shoes.any {
                        it.status == ConnectionStatus.CONNECTED && it.hasSensorService
                    },
                    onStartRecording = viewModel::startRecording,
                    onStopRecording = viewModel::stopRecording,
                    modifier = tabModifier,
                )
            },
            modifier = modifier,
        )
    }
}
