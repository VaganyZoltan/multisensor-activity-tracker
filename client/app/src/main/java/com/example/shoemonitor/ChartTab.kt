package com.example.shoemonitor

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

/**
 * @param scrollBack how many samples the view is scrolled back from the newest one
 * @param onScrollBack called with the change of [scrollBack] while the chart is dragged
 */
@Composable
fun ChartTab(
    reading: SensorReading?,
    isPaused: Boolean,
    onTogglePause: () -> Unit,
    scrollBack: Float,
    onScrollBack: (Float) -> Unit,
    isRecording: Boolean,
    canRecord: Boolean,
    recordedSamples: Int,
    onToggleRecording: () -> Unit,
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
) {
    var chartWidth by remember { mutableIntStateOf(0) }
    val dragState = rememberDraggableState { pixels ->
        // Dragging to the right reveals the older samples
        if (chartWidth > 0) onScrollBack(pixels * ShoeProtocol.LIVE_WINDOW_SAMPLES / chartWidth)
    }
    val chartModifier = Modifier
        .onSizeChanged { chartWidth = it.width }
        .draggable(dragState, Orientation.Horizontal)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(scrollState)
            .padding(start = 16.dp, end = 16.dp, top = statusChipSpace, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(onClick = onToggleRecording, enabled = isRecording || canRecord) {
            Text(if (isRecording) "Felvétel leállítása" else "CSV felvétel")
        }
        if (isRecording) {
            Text("Felvétel folyamatban: $recordedSamples minta", color = MaterialTheme.colorScheme.error)
        } else if (recordedSamples > 0) {
            Text("Utolsó felvétel: $recordedSamples minta, a CSV fülön található")
        }

        if (reading == null) {
            Text("Várakozás szenzoradatokra…")
            return@Column
        }

        Text(
            "Húzd jobbra a grafikont a visszagörgetéshez (legfeljebb " +
                "${seconds(ShoeProtocol.HISTORY_SIZE - ShoeProtocol.LIVE_WINDOW_SAMPLES)} s).",
            style = MaterialTheme.typography.labelMedium,
        )
        val window = liveWindow(reading.history, scrollBack.toInt(), isPaused)
        // Both charts get the same button, as they are always paused and resumed together
        val playPauseButton: @Composable () -> Unit = { PlayPauseButton(isPaused, onTogglePause) }
        PressureChart(window, chartModifier, playPauseButton)
        AccelerationChart(window, chartModifier, playPauseButton)

        Text(
            "Elveszett csomagok: ${reading.lostPackets}",
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
private fun PlayPauseButton(isPaused: Boolean, onClick: () -> Unit) {
    FilledTonalIconButton(onClick = onClick) {
        Icon(
            painter = painterResource(if (isPaused) R.drawable.ic_play else R.drawable.ic_pause),
            contentDescription = if (isPaused) "Folytatás" else "Szünet",
        )
    }
}

private fun seconds(samples: Int): Int = samples * ShoeProtocol.SAMPLE_PERIOD_MS / 1000

private fun liveWindow(history: List<SensorSample?>, scrollBack: Int, isPaused: Boolean): ChartWindow {
    val size = ShoeProtocol.LIVE_WINDOW_SAMPLES
    val back = scrollBack.coerceIn(0, maxScrollBack(history))
    val end = history.size - back
    val visible = history.subList((end - size).coerceAtLeast(0), end)
    fun label(samplesAgo: Int) = "−%.1f s".format(samplesAgo * ShoeProtocol.SAMPLE_PERIOD_MS / 1000f)
    return ChartWindow(
        samples = visible,
        size = size,
        // The newest sample is at the right edge
        startSlot = size - visible.size,
        startLabel = label(back + size),
        endLabel = when {
            back > 0 -> label(back)
            isPaused -> "szünet"
            else -> "most"
        },
    )
}

/** The largest number of samples the live view can be scrolled back with the given history. */
fun maxScrollBack(history: List<SensorSample?>): Int =
    (history.size - ShoeProtocol.LIVE_WINDOW_SAMPLES).coerceAtLeast(0)
