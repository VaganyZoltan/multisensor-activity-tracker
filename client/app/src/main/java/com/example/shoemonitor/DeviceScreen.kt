package com.example.shoemonitor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
    SPRAIN("Bokaficam", R.drawable.ic_tab_risk),
    LOG("Napló", R.drawable.ic_tab_file),
}

private val goodColor = Color(0xFF43A047)
private val warningColor = Color(0xFFFB8C00)
private val badColor = Color(0xFFE53935)

/** Free space at the top of the tab contents, so that the floating statuses don't cover them */
internal val statusChipSpace = 80.dp

@Composable
fun DeviceScreen(
    state: BleUiState,
    onDisconnect: (ShoeSide) -> Unit,
    onDisconnectAll: () -> Unit,
    onReconnect: (ShoeSide) -> Unit,
    onShowDeviceList: () -> Unit,
    onSprainWarningChange: (SprainWarningSettings) -> Unit,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    csvViewer: @Composable (LazyListState, Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    // Snapshot of both shoes shown on the chart while paused, receiving and recording continue
    var pausedReadings by remember { mutableStateOf<List<SensorReading?>?>(null) }
    // Number of samples the live charts are scrolled back from the newest one
    var scrollBack by remember { mutableFloatStateOf(0f) }
    val overviewScrollState = rememberScrollState()
    val chartScrollState = rememberScrollState()
    val csvListState = rememberLazyListState()
    val sprainScrollState = rememberScrollState()

    val tab = DeviceTab.entries[selectedTab]
    // The floating statuses are only shown while the content is scrolled to the top
    val isAtTop by remember(tab) {
        derivedStateOf {
            when (tab) {
                DeviceTab.OVERVIEW -> overviewScrollState.value == 0
                DeviceTab.CHART -> chartScrollState.value == 0
                DeviceTab.FOOT -> true
                DeviceTab.SPRAIN -> sprainScrollState.value == 0
                DeviceTab.LOG -> csvListState.firstVisibleItemIndex == 0 &&
                    csvListState.firstVisibleItemScrollOffset == 0
            }
        }
    }
    val liveReadings = state.shoes.map { it.sensor }

    Column(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            when (tab) {
                DeviceTab.OVERVIEW -> OverviewTab(
                    shoes = state.shoes,
                    scrollState = overviewScrollState,
                    recordingButton = {
                        RecordingButton(
                            recording = state.recording,
                            canRecord = state.shoes.any {
                                it.status == ConnectionStatus.CONNECTED && it.hasSensorService
                            },
                            onStart = onStartRecording,
                            onStop = onStopRecording,
                        )
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                DeviceTab.CHART -> ChartTab(
                    shoes = state.shoes,
                    readings = pausedReadings ?: liveReadings,
                    isPaused = pausedReadings != null,
                    onTogglePause = {
                        pausedReadings = if (pausedReadings == null) liveReadings else null
                        scrollBack = 0f
                    },
                    scrollBack = scrollBack,
                    onScrollBack = { delta ->
                        // Scrolling back pauses the charts, so that the viewed part doesn't run away
                        if (pausedReadings == null && delta > 0) pausedReadings = liveReadings
                        pausedReadings?.let { paused ->
                            val max = paused.maxOf { it?.let { reading -> maxScrollBack(reading.history) } ?: 0 }
                            scrollBack = (scrollBack + delta).coerceIn(0f, max.toFloat())
                        }
                    },
                    scrollState = chartScrollState,
                    modifier = Modifier.fillMaxSize(),
                )

                DeviceTab.FOOT -> FootTab(
                    right = state.shoe(ShoeSide.RIGHT).sensor,
                    left = state.shoe(ShoeSide.LEFT).sensor,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = statusChipSpace - 16.dp),
                )

                DeviceTab.SPRAIN -> SprainTab(
                    loads = state.loads,
                    warning = state.sprainWarning,
                    onWarningChange = onSprainWarningChange,
                    scrollState = sprainScrollState,
                    modifier = Modifier.fillMaxSize(),
                )

                DeviceTab.LOG -> csvViewer(csvListState, Modifier.fillMaxSize())
            }

            // Qualified, because the ColumnScope variant would be picked up here otherwise
            androidx.compose.animation.AnimatedVisibility(
                visible = isAtTop,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp),
            ) {
                BatteryChip(state.shoes)
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = isAtTop,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp),
            ) {
                ConnectionChip(
                    shoes = state.shoes,
                    canDisconnectAll = state.isBackgroundNeeded,
                    onDisconnect = onDisconnect,
                    onDisconnectAll = onDisconnectAll,
                    onReconnect = onReconnect,
                    onShowDeviceList = onShowDeviceList,
                )
            }
        }

        // Every problem gets its own line, so that they can't hide each other
        val warnings = listOfNotNull(state.message) +
            state.shoes.mapNotNull { shoe -> shoe.warning?.let { "${shoe.side.title}: $it" } }
        if (warnings.isNotEmpty()) {
            Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    warnings.forEach { Text(it) }
                }
            }
        }

        NavigationBar {
            DeviceTab.entries.forEach { item ->
                NavigationBarItem(
                    selected = tab == item,
                    onClick = { selectedTab = item.ordinal },
                    icon = { Icon(painterResource(item.icon), contentDescription = null) },
                    // Smaller, so that the longest title doesn't touch the edge of the screen
                    label = { Text(item.title, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                )
            }
        }
    }
}

/** Small floating connection status of both shoes, the available actions appear after tapping it. */
@Composable
private fun ConnectionChip(
    shoes: List<ShoeState>,
    canDisconnectAll: Boolean,
    onDisconnect: (ShoeSide) -> Unit,
    onDisconnectAll: () -> Unit,
    onReconnect: (ShoeSide) -> Unit,
    onShowDeviceList: () -> Unit,
) {
    var isMenuOpen by remember { mutableStateOf(false) }

    Box {
        ElevatedCard(onClick = { isMenuOpen = true }) {
            ChipContent {
                shoes.forEach { shoe ->
                    val isBusy = shoe.status == ConnectionStatus.SEARCHING ||
                        shoe.status == ConnectionStatus.CONNECTING ||
                        shoe.status == ConnectionStatus.DISCOVERING ||
                        shoe.status == ConnectionStatus.RECONNECTING
                    val status = when (shoe.status) {
                        ConnectionStatus.SEARCHING -> "Keresés…"
                        ConnectionStatus.CONNECTING -> "Csatlakozás…"
                        ConnectionStatus.DISCOVERING -> "Felderítés…"
                        ConnectionStatus.CONNECTED -> if (shoe.isWeak) "Gyenge jel" else "Csatlakozva"
                        ConnectionStatus.RECONNECTING -> "Újracsatlakozás…"
                        ConnectionStatus.DISCONNECTED -> "Nincs kapcsolat"
                    }
                    ChipRow(
                        indicator = {
                            if (isBusy) {
                                CircularProgressIndicator(modifier = Modifier.size(10.dp), strokeWidth = 2.dp)
                            } else {
                                StatusDot(
                                    when {
                                        shoe.isWeak -> warningColor
                                        shoe.status == ConnectionStatus.CONNECTED -> goodColor
                                        else -> badColor
                                    }
                                )
                            }
                        },
                        text = "${shoe.side.deviceName} · $status",
                    )
                }
            }
        }

        DropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
            fun menuAction(action: () -> Unit): () -> Unit = {
                isMenuOpen = false
                action()
            }
            shoes.forEach { shoe ->
                if (shoe.status == ConnectionStatus.DISCONNECTED) {
                    DropdownMenuItem(
                        text = { Text("${shoe.side.title}: újracsatlakozás") },
                        onClick = menuAction { onReconnect(shoe.side) },
                    )
                } else {
                    DropdownMenuItem(
                        text = { Text("${shoe.side.title}: lecsatlakozás") },
                        onClick = menuAction { onDisconnect(shoe.side) },
                    )
                }
            }
            DropdownMenuItem(
                text = { Text("Mindkét cipő lecsatlakozása") },
                enabled = canDisconnectAll,
                onClick = menuAction(onDisconnectAll),
            )
            DropdownMenuItem(text = { Text("Eszközlista") }, onClick = menuAction(onShowDeviceList))
        }
    }
}

/** Floating battery levels in the same style as the connection status. */
@Composable
private fun BatteryChip(shoes: List<ShoeState>) {
    // The clickable status card reserves a larger touch target, this keeps the two cards aligned
    ElevatedCard(modifier = Modifier.minimumInteractiveComponentSize()) {
        ChipContent {
            shoes.forEach { shoe ->
                val level = shoe.batteryLevel
                val color = when {
                    level == null -> MaterialTheme.colorScheme.outline
                    level > 30 -> goodColor
                    level > 15 -> warningColor
                    else -> badColor
                }
                ChipRow(
                    indicator = { StatusDot(color) },
                    text = "${shoe.side.shortTitle} akku ${level?.let { "$it%" } ?: "–"}",
                )
            }
        }
    }
}

@Composable
private fun ChipContent(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        content()
    }
}

@Composable
private fun ChipRow(indicator: @Composable () -> Unit, text: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        indicator()
        Text(text, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun StatusDot(color: Color) {
    Box(
        modifier = Modifier
            .size(10.dp)
            .background(color, CircleShape),
    )
}

@Composable
private fun OverviewTab(
    shoes: List<ShoeState>,
    scrollState: ScrollState,
    recordingButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(scrollState)
            .padding(start = 16.dp, end = 16.dp, top = statusChipSpace, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        recordingButton()
        shoes.forEach { shoe ->
            // Keeps the expanded state of the two shoes apart
            key(shoe.side) { ShoeSection(shoe) }
        }
    }
}

/** Frame around everything belonging to one shoe. */
@Composable
private fun ShoeSection(shoe: ShoeState) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(shoe.side.title, style = MaterialTheme.typography.titleLarge)
            if (shoe.status == ConnectionStatus.CONNECTED && !shoe.hasSensorService) {
                Text("Ezen az eszközön nem található a cipő szenzorszolgáltatása.")
            }
            val reading = shoe.sensor
            if (reading != null) {
                SensorCard(reading)
            } else {
                Text(
                    when (shoe.status) {
                        ConnectionStatus.SEARCHING -> "A ${shoe.side.deviceName} eszköz keresése…"
                        ConnectionStatus.DISCONNECTED ->
                            "Nincs kapcsolat. Újracsatlakozni a jobb felső panelről lehet."

                        else -> "Várakozás szenzoradatokra…"
                    }
                )
            }
            // There is nothing to show until a device has been found
            if (shoe.address.isNotEmpty()) {
                DeviceInfoCard(shoe.address, shoe.deviceInfo)
            }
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

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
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
                "Csomagok: érkezett ${reading.receivedPackets} · elveszett ${reading.lostPackets}",
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun DeviceScreenPreview() {
    val samples = List(ShoeProtocol.SAMPLES_PER_PACKET) {
        SensorSample(pressure = listOf(200, 2000, 4092), accelerationG = listOf(0.1f, -0.5f, 1f))
    }
    ShoeMonitorTheme {
        DeviceScreen(
            state = BleUiState(
                shoes = listOf(
                    ShoeState(
                        side = ShoeSide.RIGHT,
                        status = ConnectionStatus.CONNECTED,
                        address = "00:11:22:33:44:55",
                        hasSensorService = true,
                        batteryLevel = 87,
                        sensor = SensorReading.next(null, SensorPacket('R', 0, samples)),
                        isSignalStalled = true,
                    ),
                    ShoeState(
                        side = ShoeSide.LEFT,
                        status = ConnectionStatus.RECONNECTING,
                        error = "Kapcsolat megszakadt",
                    ),
                ),
            ),
            onDisconnect = {},
            onDisconnectAll = {},
            onReconnect = {},
            onShowDeviceList = {},
            onSprainWarningChange = {},
            onStartRecording = {},
            onStopRecording = {},
            csvViewer = { _, _ -> },
        )
    }
}
