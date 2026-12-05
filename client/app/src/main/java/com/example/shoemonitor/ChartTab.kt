package com.example.shoemonitor

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

private enum class ChartSelection(val title: String, val sides: List<ShoeSide>) {
    RIGHT("Jobb", listOf(ShoeSide.RIGHT)),
    LEFT("Bal", listOf(ShoeSide.LEFT)),
    BOTH("Mindkettő", ShoeSide.entries),
}

/**
 * @param readings the shown data of both shoes in the order of [ShoeSide]
 * @param scrollBack how many samples the view is scrolled back from the newest one
 * @param onScrollBack called with the change of [scrollBack] while a chart is dragged
 */
@Composable
fun ChartTab(
    shoes: List<ShoeState>,
    readings: List<SensorReading?>,
    isPaused: Boolean,
    onTogglePause: () -> Unit,
    scrollBack: Float,
    onScrollBack: (Float) -> Unit,
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
) {
    var selectedIndex by rememberSaveable { mutableIntStateOf(ChartSelection.BOTH.ordinal) }
    val selection = ChartSelection.entries[selectedIndex]

    var chartWidth by remember { mutableIntStateOf(0) }
    val dragState = rememberDraggableState { pixels ->
        // Dragging to the right reveals the older samples
        if (chartWidth > 0) onScrollBack(pixels * ShoeProtocol.LIVE_WINDOW_SAMPLES / chartWidth)
    }
    val chartModifier = Modifier
        .onSizeChanged { chartWidth = it.width }
        .draggable(dragState, Orientation.Horizontal)
    // Every chart gets the same button, as they are always paused and resumed together
    val playPauseButton: @Composable () -> Unit = { PlayPauseButton(isPaused, onTogglePause) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(scrollState)
            .padding(start = 16.dp, end = 16.dp, top = statusChipSpace, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChartSelection.entries.forEach { option ->
                FilterChip(
                    selected = selection == option,
                    onClick = { selectedIndex = option.ordinal },
                    label = { Text(option.title) },
                )
            }
        }

        if (selection.sides.all { readings[it.ordinal] == null }) {
            Text("Várakozás szenzoradatokra…")
            return@Column
        }

        Text(
            "Húzd jobbra a grafikont a visszagörgetéshez.",
            style = MaterialTheme.typography.labelMedium,
        )
        val isCompact = selection == ChartSelection.BOTH
        val height = if (isCompact) compactChartHeight else defaultChartHeight

        fun window(side: ShoeSide) =
            liveWindow(readings[side.ordinal]?.history.orEmpty(), scrollBack.toInt(), isPaused)

        fun title(quantity: String, side: ShoeSide): String {
            val isLive = shoes[side.ordinal].status == ConnectionStatus.CONNECTED
            // Without a connection the newest data of the chart is not the current one
            return "${side.shortTitle} $quantity" + if (isLive || isPaused) "" else " (nem élő)"
        }

        // Right and left pressure first, then right and left acceleration
        selection.sides.forEach { side ->
            PressureChart(window(side), title("nyomás", side), chartModifier, height, playPauseButton)
        }
        selection.sides.forEach { side ->
            AccelerationChart(window(side), title("gyorsulás", side), chartModifier, height, playPauseButton)
        }

        selection.sides.forEach { side ->
            readings[side.ordinal]?.let {
                Text(
                    "${side.title}: érkezett ${it.receivedPackets} · elveszett ${it.lostPackets} csomag",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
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

private fun liveWindow(history: List<SensorSample?>, scrollBack: Int, isPaused: Boolean): ChartWindow {
    val size = ShoeProtocol.LIVE_WINDOW_SAMPLES
    val end = (history.size - scrollBack).coerceAtLeast(0)
    val visible = history.subList((end - size).coerceAtLeast(0), end)
    fun label(samplesAgo: Int) = "−%.1f s".format(samplesAgo * ShoeProtocol.SAMPLE_PERIOD_MS / 1000f)
    return ChartWindow(
        samples = visible,
        size = size,
        // The newest sample is at the right edge
        startSlot = size - visible.size,
        startLabel = label(scrollBack + size),
        endLabel = when {
            scrollBack > 0 -> label(scrollBack)
            isPaused -> "szünet"
            else -> "most"
        },
    )
}

/** The largest number of samples the live view can be scrolled back with the given history. */
fun maxScrollBack(history: List<SensorSample?>): Int =
    (history.size - ShoeProtocol.LIVE_WINDOW_SAMPLES).coerceAtLeast(0)
