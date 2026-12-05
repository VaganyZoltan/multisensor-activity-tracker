package com.example.shoemonitor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import kotlin.math.abs

@Composable
fun ScanScreen(
    state: BleUiState,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onConnect: (BleDevice) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize()) {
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
                ListItem(
                    headlineContent = { Text(device.name ?: "Névtelen eszköz") },
                    supportingContent = {
                        val suffix = if (device.isConnectable) "" else " · nem csatlakoztatható"
                        Text(device.address + suffix)
                    },
                    trailingContent = { Text("${device.rssi} dBm") },
                    modifier = Modifier.clickable(enabled = device.isConnectable) { onConnect(device) },
                )
                HorizontalDivider()
            }
        }
    }
}

@Composable
fun DeviceScreen(
    connection: Connection,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(connection.name ?: "Névtelen eszköz", style = MaterialTheme.typography.titleLarge)
        Text(connection.address)
        Text(
            when (connection.status) {
                ConnectionStatus.CONNECTING -> "Csatlakozás…"
                ConnectionStatus.DISCOVERING -> "Szolgáltatások felderítése…"
                ConnectionStatus.CONNECTED -> "Csatlakozva"
                ConnectionStatus.DISCONNECTED -> "Lecsatlakozva"
            }
        )
        connection.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        OutlinedButton(onClick = onDisconnect) {
            Text(if (connection.status == ConnectionStatus.DISCONNECTED) "Vissza" else "Lecsatlakozás")
        }

        if (connection.status == ConnectionStatus.CONNECTING ||
            connection.status == ConnectionStatus.DISCOVERING
        ) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            connection.batteryLevel?.let { level ->
                item { BatteryCard(level) }
            }
            connection.sensor?.let { reading ->
                item { SensorCard(reading) }
            }
            items(connection.services) { service ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("Szolgáltatás", style = MaterialTheme.typography.titleMedium)
                        Text(service.uuid, style = MaterialTheme.typography.bodySmall)
                        service.characteristics.forEach { characteristic ->
                            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                            Text(characteristic.uuid, style = MaterialTheme.typography.bodySmall)
                            Text(characteristic.properties, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BatteryCard(level: Int) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Akkumulátor: $level%", style = MaterialTheme.typography.titleMedium)
            LinearProgressIndicator(
                progress = { level / 100f },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** Bar growing from the center: to the right for positive, to the left for negative values. */
@Composable
private fun SignedBar(fraction: Float, modifier: Modifier = Modifier) {
    val trackColor = MaterialTheme.colorScheme.secondaryContainer
    val barColor = MaterialTheme.colorScheme.primary
    val zeroColor = MaterialTheme.colorScheme.onSurface

    Canvas(modifier = modifier) {
        val center = size.width / 2
        val length = center * fraction.coerceIn(-1f, 1f)
        drawRect(trackColor)
        drawRect(
            color = barColor,
            topLeft = Offset(if (length < 0) center + length else center, 0f),
            size = Size(abs(length), size.height),
        )
        // Zero mark
        drawLine(zeroColor, Offset(center, 0f), Offset(center, size.height), strokeWidth = 2.dp.toPx())
    }
}

@Composable
private fun SensorCard(reading: SensorReading) {
    // 10 packets arrive every second, showing the newest sample of each is enough
    val sample = reading.packet.samples.last()
    val side = when (reading.packet.side) {
        'L' -> "Bal cipő"
        'R' -> "Jobb cipő"
        else -> "Ismeretlen oldal"
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(side, style = MaterialTheme.typography.titleMedium)
            sample.pressure.forEachIndexed { index, value ->
                Text("Nyomás ${index + 1}: $value")
                LinearProgressIndicator(
                    progress = { value / ShoeProtocol.PRESSURE_MAX.toFloat() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            listOf("X", "Y", "Z").zip(sample.accelerationG).forEach { (axis, value) ->
                Text("Gyorsulás $axis: %+.2f g".format(value))
                SignedBar(
                    fraction = value / ShoeProtocol.ACCELERATION_MAX_G,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp),
                )
            }
            Text(
                "Sávok tartománya: ±${ShoeProtocol.ACCELERATION_MAX_G.toInt()} g",
                style = MaterialTheme.typography.labelMedium,
            )
            Text(
                "Csomagok: ${reading.receivedPackets} · elveszett: ${reading.lostPackets}",
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}
