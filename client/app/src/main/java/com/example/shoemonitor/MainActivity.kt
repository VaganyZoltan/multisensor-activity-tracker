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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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

class MainActivity : ComponentActivity() {
    private val viewModel: BleViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ShoeMonitorTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    BleApp(
                        viewModel = viewModel,
                        modifier = Modifier.padding(innerPadding)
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
fun BleApp(viewModel: BleViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current

    val enableBluetoothLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (viewModel.isBluetoothEnabled) {
            viewModel.startScan()
        } else {
            viewModel.showMessage("A kereséshez kapcsold be a Bluetooth-t")
        }
    }

    // Must only be called once the permissions are granted
    fun scanIfReady() {
        val locationManager = context.getSystemService(LocationManager::class.java)
        when {
            !viewModel.isBluetoothEnabled ->
                enableBluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))

            // Before Android 12 a BLE scan returns nothing while location is turned off
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
                !LocationManagerCompat.isLocationEnabled(locationManager) ->
                viewModel.showMessage("A kereséshez kapcsold be a helymeghatározást")

            else -> viewModel.startScan()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.isNotEmpty() && results.values.all { it }) {
            scanIfReady()
        } else {
            viewModel.showMessage("Hiányzó engedély. Add meg az alkalmazás beállításaiban.")
        }
    }

    fun onStartScan() {
        val granted = blePermissions.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        if (granted) scanIfReady() else permissionLauncher.launch(blePermissions)
    }

    val connection = state.connection
    if (connection == null) {
        ScanScreen(
            state = state,
            onStartScan = ::onStartScan,
            onStopScan = viewModel::stopScan,
            onConnect = viewModel::connect,
            modifier = modifier,
        )
    } else {
        BackHandler(onBack = viewModel::disconnect)
        DeviceScreen(
            connection = connection,
            onDisconnect = viewModel::disconnect,
            modifier = modifier,
        )
    }
}
