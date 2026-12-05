package com.example.shoemonitor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun ScanScreen(
    state: BleUiState,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onConnect: (BleDevice) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize()) {
        TextButton(onClick = onBack, modifier = Modifier.padding(start = 4.dp)) {
            Text("← Áttekintés")
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Eszközök: ${state.devices.size}", style = MaterialTheme.typography.titleLarge)
            Button(onClick = if (state.isScanning) onStopScan else onStartScan) {
                Text(if (state.isScanning) "Leállítás" else "Keresés")
            }
        }

        if (state.isScanning) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        state.message?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(16.dp),
            )
        }

        LazyColumn(modifier = Modifier.weight(1f)) {
            items(state.devices, key = { it.address }) { device ->
                val side = ShoeSide.fromName(device.name)
                ListItem(
                    headlineContent = { Text(device.name ?: "Névtelen eszköz") },
                    supportingContent = {
                        val suffix = when {
                            !device.isConnectable -> " · nem csatlakoztatható"
                            side != null -> " · ${side.title}"
                            else -> ""
                        }
                        Text(device.address + suffix)
                    },
                    trailingContent = { Text("${device.rssi} dBm") },
                    // Only the two shoes have a place in the app
                    modifier = Modifier.clickable(enabled = device.isConnectable && side != null) {
                        onConnect(device)
                    },
                )
                HorizontalDivider()
            }
        }
    }
}
