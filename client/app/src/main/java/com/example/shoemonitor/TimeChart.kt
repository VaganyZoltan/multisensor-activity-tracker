package com.example.shoemonitor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

private val seriesColors = listOf(Color(0xFF1E88E5), Color(0xFFFB8C00), Color(0xFF43A047))

/** Possible symmetric ranges of the acceleration chart in g */
private val accelerationRanges = listOf(2f, 4f, 8f, ShoeProtocol.ACCELERATION_MAX_G)

/** Above this many samples only the extremes of each group of samples are drawn */
private const val MAX_DRAWN_BUCKETS = 600

val defaultChartHeight = 200.dp

/** Height used when the charts of both shoes are shown together */
val compactChartHeight = 100.dp

/** The visible part of a recording and its position on the time axis. */
data class ChartWindow(
    val samples: List<SensorSample?>,
    /** Number of samples fitting into the width of the chart */
    val size: Int,
    /** Empty slots left of the first sample */
    val startSlot: Int,
    val startLabel: String,
    val endLabel: String,
)

@Composable
fun PressureChart(
    window: ChartWindow,
    title: String,
    modifier: Modifier = Modifier,
    height: Dp = defaultChartHeight,
    headerAction: @Composable () -> Unit = {},
) {
    TimeChart(
        title = title,
        labels = listOf("1", "2", "3"),
        window = window,
        valueOf = { sample, series -> sample.pressure[series].toFloat() },
        minValue = 0f,
        maxValue = ShoeProtocol.PRESSURE_MAX.toFloat(),
        formatLimit = { it.toInt().toString() },
        modifier = modifier,
        height = height,
        headerAction = headerAction,
    )
}

@Composable
fun AccelerationChart(
    window: ChartWindow,
    title: String,
    modifier: Modifier = Modifier,
    height: Dp = defaultChartHeight,
    headerAction: @Composable () -> Unit = {},
) {
    // Zoom to the largest value visible, so that small movements can be seen too
    val range = remember(window.samples) {
        val peak = window.samples.maxOfOrNull { sample -> sample?.accelerationG?.maxOf { abs(it) } ?: 0f } ?: 0f
        accelerationRanges.firstOrNull { it >= peak } ?: ShoeProtocol.ACCELERATION_MAX_G
    }
    TimeChart(
        title = title,
        labels = listOf("X", "Y", "Z"),
        window = window,
        valueOf = { sample, series -> sample.accelerationG[series] },
        minValue = -range,
        maxValue = range,
        formatLimit = { "%+.0f g".format(it) },
        modifier = modifier,
        height = height,
        headerAction = headerAction,
    )
}

/**
 * Line chart of a sample window.
 *
 * @param valueOf returns the value of a sample in the series with the given index
 * @param modifier applied to the plot area, so that gestures can be attached to it
 * @param headerAction shown at the right end of the title row
 */
@Composable
private fun TimeChart(
    title: String,
    labels: List<String>,
    window: ChartWindow,
    valueOf: (sample: SensorSample, series: Int) -> Float,
    minValue: Float,
    maxValue: Float,
    formatLimit: (Float) -> String,
    modifier: Modifier = Modifier,
    height: Dp = defaultChartHeight,
    headerAction: @Composable () -> Unit = {},
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val zeroColor = MaterialTheme.colorScheme.onSurface

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                headerAction()
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                labels.forEachIndexed { index, label ->
                    Text("● $label", color = seriesColors[index])
                }
            }
            Text(formatLimit(maxValue), style = MaterialTheme.typography.labelSmall)
            Canvas(
                modifier = modifier
                    .fillMaxWidth()
                    .height(height),
            ) {
                fun y(value: Float) = size.height * (maxValue - value) / (maxValue - minValue)
                val step = size.width / (window.size - 1).coerceAtLeast(1)

                // Vertical grid line every second, as long as they don't get too dense
                val seconds = window.size * ShoeProtocol.SAMPLE_PERIOD_MS / 1000
                if (seconds in 1..30) {
                    for (second in 0..seconds) {
                        val x = size.width * second / seconds
                        drawLine(gridColor, Offset(x, 0f), Offset(x, size.height))
                    }
                }
                for (value in listOf(minValue, (minValue + maxValue) / 2, maxValue)) {
                    drawLine(
                        color = if (value == 0f && minValue < 0f) zeroColor else gridColor,
                        start = Offset(0f, y(value)),
                        end = Offset(size.width, y(value)),
                    )
                }

                val bucketSize = (window.samples.size + MAX_DRAWN_BUCKETS - 1) / MAX_DRAWN_BUCKETS
                clipRect {
                    labels.indices.forEach { series ->
                        val path = Path()
                        var isLineBroken = true
                        fun addPoint(index: Int, value: Float) {
                            val x = (window.startSlot + index) * step
                            if (isLineBroken) path.moveTo(x, y(value)) else path.lineTo(x, y(value))
                            isLineBroken = false
                        }

                        for (from in window.samples.indices step bucketSize.coerceAtLeast(1)) {
                            if (bucketSize <= 1) {
                                val sample = window.samples[from]
                                if (sample == null) isLineBroken = true else addPoint(from, valueOf(sample, series))
                            } else {
                                // Keeps the peaks visible in long recordings
                                var low = Float.MAX_VALUE
                                var high = -Float.MAX_VALUE
                                for (index in from until minOf(from + bucketSize, window.samples.size)) {
                                    val value = window.samples[index]?.let { valueOf(it, series) } ?: continue
                                    low = minOf(low, value)
                                    high = maxOf(high, value)
                                }
                                if (low > high) {
                                    isLineBroken = true
                                } else {
                                    addPoint(from, low)
                                    addPoint(from, high)
                                }
                            }
                        }
                        drawPath(path, seriesColors[series], style = Stroke(width = 1.5.dp.toPx()))
                    }
                }
            }
            Text(formatLimit(minValue), style = MaterialTheme.typography.labelSmall)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(window.startLabel, style = MaterialTheme.typography.labelSmall)
                Text(window.endLabel, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
