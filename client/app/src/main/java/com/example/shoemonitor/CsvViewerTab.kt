package com.example.shoemonitor

import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Selectable chart widths in seconds, null shows the whole recording */
private val windowOptions = listOf(5, 30, null)

private val axisTimeFormat = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")

/** @param activeRecordingName the stored file which is being recorded right now */
@Composable
fun CsvViewerTab(
    viewModel: CsvViewerViewModel,
    state: CsvViewerState,
    activeRecordingName: String?,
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
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.openExternal(uri)
    }

    fun export(name: String) {
        exportName = name
        exportLauncher.launch(name)
    }

    // The list changes when a recording is started or stopped
    LaunchedEffect(activeRecordingName) { viewModel.refresh() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(start = 16.dp, end = 16.dp, top = statusChipSpace),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state.isLoading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        state.message?.let { Text(it) }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        val recording = state.recording
        if (recording == null) {
            // CSV files are reported with various MIME types, the content is checked after opening
            OutlinedButton(onClick = { openLauncher.launch(arrayOf("*/*")) }) {
                Text("Külső fájl megnyitása")
            }
            RecordingList(
                recordings = state.storedRecordings,
                activeRecordingName = activeRecordingName,
                onOpen = viewModel::openStored,
                onExport = ::export,
                onDelete = viewModel::delete,
                modifier = Modifier.weight(1f),
            )
        } else {
            OpenedRecording(
                fileName = state.fileName,
                recording = recording,
                onClose = viewModel::close,
                onExport = state.fileName?.takeIf { state.isStored }?.let { name -> { export(name) } },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun RecordingList(
    recordings: List<StoredRecording>,
    activeRecordingName: String?,
    onOpen: (String) -> Unit,
    onExport: (String) -> Unit,
    onDelete: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var nameToDelete by rememberSaveable { mutableStateOf<String?>(null) }

    Column(modifier = modifier) {
        Text("Mentett felvételek", style = MaterialTheme.typography.titleMedium)
        if (recordings.isEmpty()) {
            Text("Még nincs felvétel. A Grafikon fülről lehet indítani.")
        }
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(recordings, key = { it.name }) { item ->
                val isActive = item.name == activeRecordingName
                Column(modifier = Modifier.clickable { onOpen(item.name) }) {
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
                            TextButton(onClick = { onExport(item.name) }) { Text("Exportálás") }
                            TextButton(onClick = { nameToDelete = item.name }) { Text("Törlés") }
                        }
                    }
                    HorizontalDivider()
                }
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
                    onDelete(name)
                }) { Text("Törlés") }
            },
            dismissButton = {
                TextButton(onClick = { nameToDelete = null }) { Text("Mégse") }
            },
        )
    }
}

/** @param onExport null if the file can't be exported */
@Composable
private fun OpenedRecording(
    fileName: String?,
    recording: CsvRecording,
    onClose: () -> Unit,
    onExport: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    var isGraphical by rememberSaveable { mutableStateOf(true) }
    BackHandler(onBack = onClose)

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onClose) { Text("← Lista") }
            FilterChip(selected = isGraphical, onClick = { isGraphical = true }, label = { Text("Grafikus") })
            FilterChip(selected = !isGraphical, onClick = { isGraphical = false }, label = { Text("Szöveg") })
        }
        Text(fileName ?: "Névtelen fájl", style = MaterialTheme.typography.titleMedium)
        onExport?.let { OutlinedButton(onClick = it) { Text("Exportálás a tárhelyre") } }
        Text(
            "Minták: ${recording.rows.size} · csomagok: ${recording.packetCount} · " +
                "elveszett: ${recording.lostPackets}",
            style = MaterialTheme.typography.labelMedium,
        )
        if (recording.invalidRows > 0) Text("Hibás, kihagyott sorok: ${recording.invalidRows}")
        if (recording.isTruncated) Text("A fájl túl nagy, csak az eleje látható.")

        when {
            recording.rows.isEmpty() -> Text("A felvételben nincs adat.")
            isGraphical -> RecordingCharts(recording, Modifier.weight(1f))
            else -> RecordingText(recording, Modifier.weight(1f))
        }
    }
}

@Composable
private fun RecordingCharts(recording: CsvRecording, modifier: Modifier = Modifier) {
    var optionIndex by remember(recording) { mutableIntStateOf(0) }
    // Index of the first visible sample, fractional so that slow drags add up
    var position by remember(recording) { mutableFloatStateOf(0f) }
    var chartWidth by remember { mutableIntStateOf(0) }

    val total = recording.samples.size
    val size = windowOptions[optionIndex]?.let { it * 1000 / ShoeProtocol.SAMPLE_PERIOD_MS } ?: total
    val maxStart = (total - size).coerceAtLeast(0)
    val start = position.toInt().coerceIn(0, maxStart)

    // Unlike a plain drag, this also keeps moving after a flick
    val pagingState = rememberScrollableState { pixels ->
        if (chartWidth == 0) return@rememberScrollableState 0f
        val samplesPerPixel = size.toFloat() / chartWidth
        val previous = position.coerceIn(0f, maxStart.toFloat())
        // The chart follows the finger: dragging to the left shows the later samples
        position = (previous - pixels * samplesPerPixel).coerceIn(0f, maxStart.toFloat())
        // Only the used part is reported, so that a flick stops at the ends
        (previous - position) / samplesPerPixel
    }
    val chartModifier = Modifier
        .onSizeChanged { chartWidth = it.width }
        .scrollable(pagingState, Orientation.Horizontal)
    val visible = remember(recording, start, size) {
        recording.samples.subList(start, minOf(start + size, total))
    }

    fun timeAt(indices: IntProgression): String {
        val time: LocalDateTime? = indices.firstNotNullOfOrNull { recording.times[it] }
        return time?.let { axisTimeFormat.format(it) }.orEmpty()
    }

    val window = ChartWindow(
        samples = visible,
        size = size,
        startSlot = 0,
        startLabel = timeAt(start until start + visible.size),
        endLabel = timeAt(start + visible.size - 1 downTo start),
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            windowOptions.forEachIndexed { index, seconds ->
                FilterChip(
                    selected = optionIndex == index,
                    onClick = { optionIndex = index },
                    label = { Text(seconds?.let { "$it s" } ?: "Teljes") },
                )
            }
        }
        if (maxStart > 0) {
            fun seconds(samples: Int) = samples * ShoeProtocol.SAMPLE_PERIOD_MS / 1000
            Text(
                "Lapozz a grafikonon húzva · ${seconds(start)}–${seconds(start + size)} s / ${seconds(total)} s",
                style = MaterialTheme.typography.labelMedium,
            )
        }
        PressureChart(window, chartModifier)
        AccelerationChart(window, chartModifier)
    }
}

@Composable
private fun RecordingText(recording: CsvRecording, modifier: Modifier = Modifier) {
    // The rows are wider than the screen, so the whole table scrolls horizontally
    Column(modifier = modifier.horizontalScroll(rememberScrollState())) {
        val rowModifier = Modifier.width(620.dp)
        Text(
            CsvFormatter.HEADER.trim(),
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.labelSmall,
            modifier = rowModifier.padding(bottom = 4.dp),
        )
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(recording.rows) { row ->
                Text(
                    row,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    modifier = rowModifier,
                )
            }
        }
    }
}
