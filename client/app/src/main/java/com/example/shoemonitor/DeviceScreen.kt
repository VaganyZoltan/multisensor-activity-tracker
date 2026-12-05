package com.example.shoemonitor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.shoemonitor.ui.theme.ShoeMonitorTheme
import kotlin.math.abs

private enum class DeviceTab(val title: String, val icon: Int) {
    OVERVIEW("Áttekintés", R.drawable.ic_tab_overview),
    CHART("Grafikon", R.drawable.ic_tab_chart),
    FOOT("Talp", R.drawable.ic_tab_foot),
    CSV("CSV", R.drawable.ic_tab_file),
}

private val goodColor = Color(0xFF43A047)
private val warningColor = Color(0xFFFB8C00)
private val badColor = Color(0xFFE53935)

/** Free space at the top of the tab contents, so that the floating status doesn't cover them */
internal val statusChipSpace = 64.dp

@Composable
fun DeviceScreen(
    connection: Connection,
    onDisconnect: () -> Unit,
    onReconnect: () -> Unit,
    onBackToList: () -> Unit,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    csvViewer: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    // Snapshot shown on the chart while paused, receiving and recording continue in the meantime
    var pausedReading by remember(connection.status == ConnectionStatus.CONNECTING) {
        mutableStateOf<SensorReading?>(null)
    }
    // Number of samples the live chart is scrolled back from the newest one
    var scrollBack by remember(connection.status == ConnectionStatus.CONNECTING) {
        mutableFloatStateOf(0f)
    }
    val overviewScrollState = rememberScrollState()
    val chartScrollState = rememberScrollState()

    val tab = DeviceTab.entries[selectedTab]
    val scrollState = when (tab) {
        DeviceTab.OVERVIEW -> overviewScrollState
        DeviceTab.CHART -> chartScrollState
        DeviceTab.FOOT, DeviceTab.CSV -> null
    }
    // The floating status is only shown while the content is scrolled to the top
    val isAtTop by remember(scrollState) {
        derivedStateOf { scrollState == null || scrollState.value == 0 }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            when (tab) {
                DeviceTab.OVERVIEW -> OverviewTab(connection, overviewScrollState, Modifier.fillMaxSize())
                DeviceTab.CHART -> ChartTab(
                    reading = pausedReading ?: connection.sensor,
                    isPaused = pausedReading != null,
                    onTogglePause = {
                        pausedReading = if (pausedReading == null) connection.sensor else null
                        scrollBack = 0f
                    },
                    scrollBack = scrollBack,
                    onScrollBack = { delta ->
                        // Scrolling back pauses the chart, so that the viewed part doesn't run away
                        if (pausedReading == null && delta > 0) pausedReading = connection.sensor
                        pausedReading?.let {
                            scrollBack = (scrollBack + delta).coerceIn(0f, maxScrollBack(it.history).toFloat())
                        }
                    },
                    isRecording = connection.isRecording,
                    canRecord = connection.status == ConnectionStatus.CONNECTED && connection.hasSensorService,
                    recordedSamples = connection.recordedSamples,
                    onToggleRecording = if (connection.isRecording) onStopRecording else onStartRecording,
                    scrollState = chartScrollState,
                    modifier = Modifier.fillMaxSize(),
                )

                DeviceTab.FOOT -> FootTab(
                    reading = connection.sensor,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = statusChipSpace - 16.dp),
                )

                DeviceTab.CSV -> csvViewer(Modifier.fillMaxSize())
            }

            // Qualified, because the ColumnScope variant would be picked up here otherwise
            connection.batteryLevel?.let { level ->
                androidx.compose.animation.AnimatedVisibility(
                    visible = isAtTop,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp),
                ) {
                    BatteryChip(level)
                }
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = isAtTop,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
            ) {
                ConnectionChip(connection, onDisconnect, onReconnect, onBackToList)
            }
        }

        val warning = connection.error ?: if (connection.isWeak) "Gyenge kapcsolat" else null
        warning?.let { message ->
            Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                Text(message, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
        }

        NavigationBar {
            DeviceTab.entries.forEach { item ->
                NavigationBarItem(
                    selected = tab == item,
                    onClick = { selectedTab = item.ordinal },
                    icon = { Icon(painterResource(item.icon), contentDescription = null) },
                    label = { Text(item.title) },
                )
            }
        }
    }
}

/** Small floating connection status, the available actions appear after tapping it. */
@Composable
private fun ConnectionChip(
    connection: Connection,
    onDisconnect: () -> Unit,
    onReconnect: () -> Unit,
    onBackToList: () -> Unit,
) {
    var isMenuOpen by remember { mutableStateOf(false) }
    val isBusy = connection.status == ConnectionStatus.SEARCHING ||
        connection.status == ConnectionStatus.CONNECTING ||
        connection.status == ConnectionStatus.DISCOVERING ||
        connection.status == ConnectionStatus.RECONNECTING

    Box {
        ElevatedCard(onClick = { isMenuOpen = true }) {
            ChipContent {
                if (isBusy) {
                    CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp)
                } else {
                    StatusDot(
                        when {
                            connection.isWeak -> warningColor
                            connection.status == ConnectionStatus.CONNECTED -> goodColor
                            else -> badColor
                        }
                    )
                }
                val status = when (connection.status) {
                    ConnectionStatus.SEARCHING -> "Keresés…"
                    ConnectionStatus.CONNECTING -> "Csatlakozás…"
                    ConnectionStatus.DISCOVERING -> "Felderítés…"
                    ConnectionStatus.CONNECTED -> "Csatlakozva"
                    ConnectionStatus.RECONNECTING -> "Újracsatlakozás…"
                    ConnectionStatus.DISCONNECTED -> "Nincs kapcsolat"
                }
                Text(
                    "${connection.name ?: "Névtelen eszköz"} · $status",
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }

        DropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
            fun menuAction(action: () -> Unit): () -> Unit = {
                isMenuOpen = false
                action()
            }
            if (connection.status == ConnectionStatus.DISCONNECTED) {
                DropdownMenuItem(text = { Text("Újracsatlakozás") }, onClick = menuAction(onReconnect))
            } else {
                DropdownMenuItem(text = { Text("Lecsatlakozás") }, onClick = menuAction(onDisconnect))
            }
            DropdownMenuItem(text = { Text("Eszközlista") }, onClick = menuAction(onBackToList))
        }
    }
}

/** Floating battery level in the same style as the connection status. */
@Composable
private fun BatteryChip(level: Int) {
    // The clickable status card reserves a larger touch target, this keeps the two cards aligned
    ElevatedCard(modifier = Modifier.minimumInteractiveComponentSize()) {
        ChipContent {
            StatusDot(
                when {
                    level > 30 -> goodColor
                    level > 15 -> warningColor
                    else -> badColor
                }
            )
            Text("Akku $level%", style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun ChipContent(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun StatusDot(color: Color) {
    Box(
        modifier = Modifier
            .size(10.dp)
            .background(color, CircleShape),
    )
}

@Preview(showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun DeviceScreenPreview() {
    val samples = List(ShoeProtocol.SAMPLES_PER_PACKET) {
        SensorSample(pressure = listOf(200, 2000, 4092), accelerationG = listOf(0.1f, -0.5f, 1f))
    }
    ShoeMonitorTheme {
        DeviceScreen(
            connection = Connection(
                name = "Shoe_R",
                address = "00:11:22:33:44:55",
                status = ConnectionStatus.CONNECTED,
                hasSensorService = true,
                batteryLevel = 87,
                sensor = SensorReading.next(null, SensorPacket('R', 0, samples)),
            ),
            onDisconnect = {},
            onReconnect = {},
            onBackToList = {},
            onStartRecording = {},
            onStopRecording = {},
            csvViewer = {},
        )
    }
}

@Composable
private fun OverviewTab(connection: Connection, scrollState: ScrollState, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(scrollState)
            .padding(start = 16.dp, end = 16.dp, top = statusChipSpace, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (connection.status == ConnectionStatus.CONNECTED && !connection.hasSensorService) {
            Text("Ezen az eszközön nem található a cipő szenzorszolgáltatása.")
        }
        if (connection.sensor == null) {
            Text(
                when (connection.status) {
                    ConnectionStatus.SEARCHING -> "A ${connection.name} eszköz keresése…"
                    ConnectionStatus.DISCONNECTED ->
                        "Nincs kapcsolat. Újracsatlakozni a jobb felső panelről lehet."

                    else -> "Várakozás szenzoradatokra…"
                }
            )
        }
        connection.sensor?.let { SensorCard(it) }
        // There is nothing to show until a device has been found
        if (connection.address.isNotEmpty()) {
            DeviceInfoCard(connection.address, connection.deviceInfo)
        }
    }
}

@Composable
private fun DeviceInfoCard(address: String, deviceInfo: Map<String, String>) {
    var expanded by rememberSaveable { mutableStateOf(false) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column {
            Text(
                text = (if (expanded) "▼ " else "▶ ") + "Eszközinformáció",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(16.dp),
            )
            if (expanded) {
                Column(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("MAC-cím: $address")
                    deviceInfo.forEach { (label, value) -> Text("$label: $value") }
                }
            }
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
    // The current values only show the newest sample, every sample is visible on the chart tab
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
