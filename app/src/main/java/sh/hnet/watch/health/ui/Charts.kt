package sh.hnet.watch.health.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import kotlin.math.roundToInt

/** A label under a chart: [text], centred at the part [at] of the chart's width, 0 to 1 – kept inside the chart at its ends. */
class AxisLabel(val at: Float, val text: String)

/**
 * A bar chart (design SPEC §2.2, §3.3: `HourBars`; Wear M3 has no charts): today by the hour, seven days, thirty
 * days. One bar per value, as high as its value against the greatest – or against [goal], where that is greater,
 * drawn as a dashed line in `outline`. A value of nothing leaves nothing: the labels under the chart are its axis.
 * Narrower than the list, as the design draws it: the round screen cuts no corner of it wherever it is scrolled to.
 * To a screen reader the chart is one thing, [description].
 *
 * @param colors The color of each bar
 * @param fill How much of its slot a bar takes, 0 to 1
 */
@Composable
fun HourBars(values: List<Float>, colors: (Int) -> Color, labels: List<AxisLabel>, description: String, modifier: Modifier = Modifier, goal: Float? = null, fill: Float = 0.6f, height: Dp = BARS) {
    val line = MaterialTheme.colorScheme.outline
    Column(modifier.padding(horizontal = SIDE).clearAndSetSemantics { contentDescription = description }) {
        Canvas(Modifier.fillMaxWidth().height(height)) {
            if (values.isEmpty()) return@Canvas
            val top = maxOf(values.max(), goal ?: 0f)
            val slot = size.width / values.size
            val bar = (slot * fill).coerceAtLeast(MIN_BAR.toPx())
            val radius = CornerRadius(minOf(bar / 2, BAR_CORNER.toPx()))
            val least = LEAST.toPx()
            values.forEachIndexed { index, value ->
                if (value > 0f && top > 0f) {
                    // However little: it shows
                    val high = (size.height * value / top).coerceAtLeast(least)
                    drawRoundRect(colors(index), Offset(slot * index + (slot - bar) / 2, size.height - high), Size(bar, high), radius)
                }
            }
            if (goal != null && goal > 0f && top > 0f) {
                val y = size.height * (1 - goal / top)
                val dash = DASH.toPx()
                drawLine(line, Offset(0f, y), Offset(size.width, y), strokeWidth = LINE.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash)))
            }
        }
        Spacer(Modifier.height(4.dp))
        Axis(labels)
    }
}

/** The labels of a chart's axis, each centred where it belongs. */
@Composable
private fun Axis(labels: List<AxisLabel>) {
    Layout(
        content = { labels.forEach { Text(it.text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) } },
        modifier = Modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val width = constraints.maxWidth
        layout(width, placeables.maxOfOrNull { it.height } ?: 0) {
            placeables.forEachIndexed { index, placeable ->
                val x = (width * labels[index].at - placeable.width / 2f).roundToInt().coerceIn(0, (width - placeable.width).coerceAtLeast(0))
                placeable.place(x, 0)
            }
        }
    }
}

private val BARS = 52.dp

/** Beside the chart, within the list's own padding: the chart takes about seven tenths of the screen (board HK03). */
private val SIDE = 20.dp
private val MIN_BAR = 2.dp
private val BAR_CORNER = 4.dp
private val LEAST = 2.dp
private val LINE = 1.dp
private val DASH = 4.dp
