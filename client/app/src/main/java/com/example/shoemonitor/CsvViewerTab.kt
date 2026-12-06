package com.example.shoemonitor

import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter

/**
 * Selectable chart widths in seconds. Only this much is read from the file at a time,
 * so even recordings of hours can be opened.
 */
private val windowOptions = listOf(5, 30, 300)

/** The shown part of a recording and what is needed to move it. */
private class ViewWindow(
    val optionIndex: Int,
    /** Number of samples shown */
    val size: Int,
    /** Index of the first sample shown */
    val start: Int,
    val maxStart: Int,
    /** Length of the recording in samples */
    val total: Int,
)

private val axisTimeFormat = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")

/** The whole tab scrolls as one list, so that the header doesn't take space from the content. */
@Composable
fun CsvViewerTab(
    viewModel: CsvViewerViewModel,
    state: CsvViewerState,
    activeRecordingName: String?,
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    // Saveable, because the activity may be recreated while the file picker is open
    var exportName by rememberSaveable { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri: Uri? ->
        val name = exportName
        if (uri != null && name != null) viewModel.export(name, uri)
    }
    val scope = rememberCoroutineScope()
    var isGraphical by rememberSaveable { mutableStateOf(true) }
    var nameToDelete by rememberSaveable { mutableStateOf<String?>(null) }
    // Shared by the rows of the text view, so that they move together
    val textScrollState = rememberScrollState()

    // A newly shown content starts at its top
    fun scrollToTop() {
        scope.launch { listState.scrollToItem(0) }
    }

    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scrollToTop()
            viewModel.openExternal(uri)
        }
    }

    fun close() {
        scrollToTop()
        viewModel.close()
    }

    fun export(name: String) {
        exportName = name
        exportLauncher.launch(name)
    }

    // The list changes when a recording is started or stopped
    LaunchedEffect(activeRecordingName) { viewModel.refresh() }

    val openedRecording = state.recording
    if (openedRecording != null) BackHandler(onBack = ::close)

    var optionIndex by remember(openedRecording) { mutableIntStateOf(0) }
    // Index of the first visible sample, fractional so that slow drags add up
    var position by remember(openedRecording) { mutableFloatStateOf(0f) }
    val windowSize = windowOptions[optionIndex] * 1000 / ShoeProtocol.SAMPLE_PERIOD_MS
    val total = openedRecording?.length ?: 0
    val maxStart = (total - windowSize).coerceAtLeast(0)
    val viewWindow = ViewWindow(optionIndex, windowSize, position.toInt().coerceIn(0, maxStart), maxStart, total)
    if (openedRecording != null) {
        LaunchedEffect(openedRecording, viewWindow.start, windowSize) {
            viewModel.showWindow(openedRecording, viewWindow.start, windowSize)
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = statusChipSpace, bottom = 16.dp),
    ) {
        item {
            Column(
                modifier = Modifier.padding(bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.isLoading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                state.message?.let { Text(it) }
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

                if (openedRecording == null) {
                    // CSV files are reported with various MIME types, the content is checked after opening
                    OutlinedButton(onClick = { openLauncher.launch(arrayOf("*/*")) }) {
                        Text("Külső fájl megnyitása")
                    }
                    Text("Mentett felvételek", style = MaterialTheme.typography.titleMedium)
                    if (state.storedRecordings.isEmpty()) Text("Még nincs felvétel.")
                } else {
                    OpenedRecordingHeader(
                        fileName = state.fileName,
                        recording = openedRecording,
                        isGraphical = isGraphical,
                        onGraphicalChange = { isGraphical = it },
                        onClose = ::close,
                        onExport = state.fileName?.takeIf { state.isStored }?.let { name -> { export(name) } },
                    )
                }
            }
        }

        when {
            openedRecording == null -> items(state.storedRecordings, key = { it.name }) { item ->
                RecordingItem(
                    item = item,
                    isActive = item.name == activeRecordingName,
                    onOpen = {
                        scrollToTop()
                        viewModel.openStored(item.name)
                    },
                    onExport = { export(item.name) },
                    onDelete = { nameToDelete = item.name },
                )
            }

            openedRecording.rowCount == 0 -> item { Text("A felvételben nincs adat.") }

            isGraphical -> item {
                RecordingCharts(
                    recording = openedRecording,
                    window = state.window,
                    view = viewWindow,
                    position = position,
                    onPositionChange = { position = it },
                    onOptionChange = { optionIndex = it },
                )
            }

            else -> {
                item {
                    WindowControls(
                        view = viewWindow,
                        onPositionChange = { position = it },
                        onOptionChange = { optionIndex = it },
                    )
                }
                item { TextRow(CsvFormatter.HEADER.trim(), textScrollState, isHeader = true) }
                items(state.window?.rows.orEmpty()) { row -> TextRow(row, textScrollState) }
            }
        }
    }

    nameToDelete?.let { name ->
        AlertDialog(
            onDismissRequest = { nameToDelete = null },
            title = { Text("Felvétel törlése") },
            text = { Text("Véglegesen töröljük? $name") },
            confirmButton = {
                TextButton(onClick = {
                    nameToDelete = null
                    viewModel.delete(name)
                }) { Text("Törlés") }
            },
            dismissButton = {
                TextButton(onClick = { nameToDelete = null }) { Text("Mégse") }
            },
        )
    }
}

@Composable
private fun RecordingItem(
    item: StoredRecording,
    isActive: Boolean,
    onOpen: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current

    Column(modifier = Modifier.clickable(onClick = onOpen)) {
        ListItem(
            headlineContent = { Text(item.name.removeSuffix(".csv")) },
            supportingContent = {
                Text(
                    if (isActive) {
                        "Felvétel folyamatban…"
                    } else {
                        Formatter.formatShortFileSize(context, item.sizeBytes)
                    }
                )
            },
        )
        // A running recording can't be exported or deleted until it is finished
        if (!isActive) {
            Row {
                TextButton(onClick = onExport) { Text("Exportálás") }
                TextButton(onClick = onDelete) { Text("Törlés") }
            }
        }
        HorizontalDivider()
    }
}

/** @param onExport null if the file can't be exported */
@Composable
private fun OpenedRecordingHeader(
    fileName: String?,
    recording: CsvIndex,
    isGraphical: Boolean,
    onGraphicalChange: (Boolean) -> Unit,
    onClose: () -> Unit,
    onExport: (() -> Unit)?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onClose) { Text("← Lista") }
            FilterChip(selected = isGraphical, onClick = { onGraphicalChange(true) }, label = { Text("Grafikus") })
            FilterChip(selected = !isGraphical, onClick = { onGraphicalChange(false) }, label = { Text("Szöveg") })
        }
        Text(fileName ?: "Névtelen fájl", style = MaterialTheme.typography.titleMedium)
        onExport?.let { OutlinedButton(onClick = it) { Text("Exportálás a tárhelyre") } }
        ShoeSide.entries.forEach { side ->
            val data = recording.side(side)
            Text(
                "${side.title}: ${data.sampleCount} minta · érkezett ${data.receivedPackets} · " +
                    "elveszett ${data.lostPackets} csomag",
                style = MaterialTheme.typography.labelMedium,
            )
        }
        if (recording.invalidRows > 0) Text("Hibás, kihagyott sorok: ${recording.invalidRows}")
        if (recording.isTruncated) Text("A felvétel túl hosszú (24 óra felett), csak az eleje látható.")
    }
}

@Composable
private fun RecordingCharts(
    recording: CsvIndex,
    window: RecordingWindow?,
    view: ViewWindow,
    position: Float,
    onPositionChange: (Float) -> Unit,
    onOptionChange: (Int) -> Unit,
) {
    var chartWidth by remember { mutableIntStateOf(0) }

    // Unlike a plain drag, this also keeps moving after a flick
    val pagingState = rememberScrollableState { pixels ->
        if (chartWidth == 0) return@rememberScrollableState 0f
        val samplesPerPixel = view.size.toFloat() / chartWidth
        val previous = position.coerceIn(0f, view.maxStart.toFloat())
        // The chart follows the finger: dragging to the left shows the later samples
        val next = (previous - pixels * samplesPerPixel).coerceIn(0f, view.maxStart.toFloat())
        onPositionChange(next)
        // Only the used part is reported, so that a flick stops at the ends
        (previous - next) / samplesPerPixel
    }
    val chartModifier = Modifier
        .onSizeChanged { chartWidth = it.width }
        .scrollable(pagingState, Orientation.Horizontal)

    fun timeAt(slot: Int): String = recording.startTime
        ?.plusNanos(slot.toLong() * ShoeProtocol.SAMPLE_PERIOD_MS * 1_000_000)
        ?.let { axisTimeFormat.format(it) }
        .orEmpty()

    // Both shoes share the time axis, so their windows only differ in the samples
    val windows = remember(recording, window) {
        window?.sides?.map { samples ->
            ChartWindow(
                samples = samples,
                size = window.size,
                startSlot = 0,
                startLabel = timeAt(window.start),
                endLabel = timeAt(window.start + (samples.size - 1).coerceAtLeast(0)),
            )
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        WindowControls(view, onPositionChange, onOptionChange)
        if (windows == null) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        } else {
            // Right and left pressure first, then right and left acceleration
            ShoeSide.entries.forEach { side ->
                PressureChart(windows[side.ordinal], "${side.shortTitle} nyomás", chartModifier, compactChartHeight)
            }
            ShoeSide.entries.forEach { side ->
                AccelerationChart(
                    windows[side.ordinal],
                    "${side.shortTitle} gyorsulás",
                    chartModifier,
                    compactChartHeight,
                )
            }
        }
    }
}

/** The width of the shown part and a slider to move it along the whole recording. */
@Composable
private fun WindowControls(
    view: ViewWindow,
    onPositionChange: (Float) -> Unit,
    onOptionChange: (Int) -> Unit,
) {
    fun duration(samples: Int): String {
        val seconds = samples.toLong() * ShoeProtocol.SAMPLE_PERIOD_MS / 1000
        val hours = seconds / 3600
        val minutes = seconds / 60 % 60
        return if (hours > 0) {
            "%d:%02d:%02d".format(hours, minutes, seconds % 60)
        } else {
            "%02d:%02d".format(minutes, seconds % 60)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            windowOptions.forEachIndexed { index, seconds ->
                FilterChip(
                    selected = view.optionIndex == index,
                    onClick = { onOptionChange(index) },
                    label = { Text(if (seconds < 60) "$seconds s" else "${seconds / 60} perc") },
                )
            }
        }
        if (view.maxStart > 0) {
            Slider(
                value = view.start.toFloat(),
                onValueChange = onPositionChange,
                valueRange = 0f..view.maxStart.toFloat(),
            )
        }
        Text(
            "${duration(view.start)} – ${duration(minOf(view.start + view.size, view.total))} / ${duration(view.total)}",
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

/** A line of the text view, which is wider than the screen. */
@Composable
private fun TextRow(text: String, scrollState: ScrollState, isHeader: Boolean = false) {
    Text(
        text,
        fontFamily = FontFamily.Monospace,
        style = if (isHeader) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodySmall,
        maxLines = 1,
        modifier = Modifier
            .horizontalScroll(scrollState)
            .width(620.dp),
    )
}
