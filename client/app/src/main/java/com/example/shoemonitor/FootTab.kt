package com.example.shoemonitor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shoemonitor.ui.theme.ShoeMonitorTheme

// The coordinates below are taken from the drawing of the left sole
private const val SOLE_LEFT = 146f
private const val SOLE_RIGHT = 378f
private const val SOLE_TOP = 93f
private const val SOLE_BOTTOM = 760f
private const val SENSOR_RADIUS = 40f

/** Sensor centers in the order of the pressure values in the packet: sensor 1, 2, 3 */
private val sensorPositions = listOf(
    Offset(198f, 317f),
    Offset(301f, 171f),
    Offset(271f, 682f),
)

private val soleStart = Offset(283f, 93f)

/** Cubic Bézier segments of the outline: control point 1, control point 2, end point */
private val soleCurves = listOf(
    floatArrayOf(292f, 93f, 301f, 94f, 310f, 97f),
    floatArrayOf(345f, 110f, 363f, 165f, 376f, 222f),
    floatArrayOf(380f, 250f, 378f, 290f, 372f, 314f),
    floatArrayOf(360f, 347f, 346f, 400f, 333f, 446f),
    floatArrayOf(330f, 475f, 333f, 515f, 335f, 550f),
    floatArrayOf(338f, 600f, 343f, 640f, 343f, 670f),
    floatArrayOf(343f, 730f, 320f, 760f, 270f, 760f),
    floatArrayOf(225f, 760f, 208f, 730f, 200f, 690f),
    floatArrayOf(193f, 650f, 195f, 610f, 188f, 565f),
    floatArrayOf(178f, 485f, 155f, 395f, 147f, 343f),
    floatArrayOf(146f, 335f, 146f, 328f, 146f, 320f),
    floatArrayOf(147f, 260f, 175f, 185f, 198f, 145f),
    floatArrayOf(220f, 112f, 250f, 93f, 283f, 93f),
)

private val pressureColors = listOf(
    Color(0xFF1E88E5), // no pressure
    Color(0xFF43A047),
    Color(0xFFFDD835),
    Color(0xFFE53935), // maximum
)

private fun pressureColor(value: Int): Color {
    val position = (value / ShoeProtocol.PRESSURE_MAX.toFloat()).coerceIn(0f, 1f) * (pressureColors.size - 1)
    val index = position.toInt().coerceAtMost(pressureColors.size - 2)
    return lerp(pressureColors[index], pressureColors[index + 1], position - index)
}

@Composable
fun FootTab(right: SensorReading?, left: SensorReading?, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // The soles are placed like the feet: the left one on the left side
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LabeledSole(ShoeSide.LEFT, left, Modifier.weight(1f))
            LabeledSole(ShoeSide.RIGHT, right, Modifier.weight(1f))
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(12.dp)
                .background(Brush.horizontalGradient(pressureColors)),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("0", style = MaterialTheme.typography.labelSmall)
            Text("${ShoeProtocol.PRESSURE_MAX}", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun LabeledSole(side: ShoeSide, reading: SensorReading?, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("${side.shortTitle} talp", style = MaterialTheme.typography.titleMedium)
        Text(
            if (reading == null) "nincs adat" else "",
            style = MaterialTheme.typography.labelSmall,
        )
        FootSole(
            pressure = reading?.packet?.samples?.last()?.pressure,
            isMirrored = side == ShoeSide.RIGHT,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        )
    }
}

@Preview(showBackground = true, widthDp = 360, heightDp = 560)
@Composable
private fun FootTabPreview() {
    val samples = List(ShoeProtocol.SAMPLES_PER_PACKET) {
        SensorSample(pressure = listOf(200, 2000, 4092), accelerationG = listOf(0f, 0f, 1f))
    }
    ShoeMonitorTheme {
        FootTab(right = SensorReading.next(null, SensorPacket('R', 0, samples)), left = null)
    }
}

/**
 * @param pressure null if there is no data
 * @param isMirrored true for the right foot, which is the mirror image of the drawn left one
 */
@Composable
private fun FootSole(pressure: List<Int>?, isMirrored: Boolean, modifier: Modifier = Modifier) {
    val noDataColor = MaterialTheme.colorScheme.outlineVariant
    val outlineColor = MaterialTheme.colorScheme.onSurface
    val fillColor = MaterialTheme.colorScheme.surfaceVariant
    val textMeasurer = rememberTextMeasurer()

    Canvas(modifier = modifier) {
        val soleWidth = SOLE_RIGHT - SOLE_LEFT
        val soleHeight = SOLE_BOTTOM - SOLE_TOP
        // Leave a small margin for the stroke
        val scale = minOf(size.width / soleWidth, size.height / soleHeight) * 0.98f
        val origin = Offset((size.width - soleWidth * scale) / 2, (size.height - soleHeight * scale) / 2)

        fun map(x: Float, y: Float): Offset {
            val sourceX = if (isMirrored) SOLE_RIGHT - x else x - SOLE_LEFT
            return origin + Offset(sourceX * scale, (y - SOLE_TOP) * scale)
        }

        val outline = Path().apply {
            val start = map(soleStart.x, soleStart.y)
            moveTo(start.x, start.y)
            soleCurves.forEach { c ->
                val first = map(c[0], c[1])
                val second = map(c[2], c[3])
                val end = map(c[4], c[5])
                cubicTo(first.x, first.y, second.x, second.y, end.x, end.y)
            }
            close()
        }
        drawPath(outline, fillColor)
        drawPath(outline, outlineColor, style = Stroke(width = 3.dp.toPx()))

        sensorPositions.forEachIndexed { index, position ->
            val value = pressure?.getOrNull(index)
            val center = map(position.x, position.y)
            val radius = SENSOR_RADIUS * scale
            val color = value?.let(::pressureColor) ?: noDataColor
            drawCircle(color, radius, center)
            drawCircle(outlineColor, radius, center, style = Stroke(width = 2.dp.toPx()))

            val label = textMeasurer.measure(
                text = "S${index + 1}\n${value ?: "–"}",
                style = TextStyle(
                    color = if (color.luminance() > 0.4f) Color.Black else Color.White,
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    textAlign = TextAlign.Center,
                ),
            )
            drawText(label, topLeft = center - Offset(label.size.width / 2f, label.size.height / 2f))
        }
    }
}
