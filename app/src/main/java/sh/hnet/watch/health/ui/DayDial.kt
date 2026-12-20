package sh.hnet.watch.health.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.CircularProgressIndicatorDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ProgressIndicatorDefaults
import androidx.wear.compose.material3.SegmentedCircularProgressIndicator
import androidx.wear.compose.material3.Text
import sh.hnet.watch.health.R
import kotlin.math.cos
import kotlin.math.sin

/**
 * The day's picture (design SPEC §3.1, board HK01): the day as a dial. On the edge the 24 hours, midnight at the
 * top, an hour lit when the person moved in it, a white tick at now; on the left the steps toward their goal,
 * filling upward from their icon; in the middle the steps and, under them, the way covered and the hours on the
 * move. Before the energy's stage there is no right arc, and the distance stands in the energy's place, with its
 * unit (owner, 20 Dec 2026); the hours are then written in their shortest form ("4 h"), or the row wouldn't fit.
 *
 * Built from Wear's own indicators laid over each other; only the icon at the arc's start and the tick are drawn here.
 *
 * @param stepsText The steps, written out; [stepsLabel] under them
 * @param progress The steps as a part of their goal, 0 to 1
 * @param hours The hours of the clock, 0 to 23, the person moved in
 * @param now The time of day in hours, 0 to 24
 */
@Composable
fun DayDial(stepsText: String, stepsLabel: String, progress: Float, distance: String, hoursText: String, hours: Set<Int>, now: Float, description: String, modifier: Modifier = Modifier) {
    val steps = colorResource(R.color.health_steps)
    val move = colorResource(R.color.health_move)
    val track = MaterialTheme.colorScheme.surfaceContainerHigh
    val reached = progress >= 1f
    // Wear's indicators follow what their lambdas read, not the lambdas themselves: the arc moves only if its lambda
    // reads state, and the ring plays its filling again for every new lambda – so one is kept for as long as the same
    // hours are lit (review)
    val shown by rememberUpdatedState(progress.coerceIn(0f, 1f))
    val lit = remember(hours) { { hour: Int -> hour in hours } }
    Box(modifier.clearAndSetSemantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        // The edge: the hours, each on or off
        SegmentedCircularProgressIndicator(
            segmentCount = HOURS,
            segmentValue = lit,
            modifier = Modifier.fillMaxSize().padding(RING_INSET),
            // Wear counts its angles from three o'clock: midnight at the top is 270°
            startAngle = TOP,
            endAngle = TOP,
            colors = ProgressIndicatorDefaults.colors(indicatorColor = move, trackColor = track),
            strokeWidth = RING,
            gapSize = RING_GAP,
        )
        // Now: a white tick across the ring
        val tick = MaterialTheme.colorScheme.onBackground
        Canvas(Modifier.fillMaxSize()) {
            val angle = Math.toRadians((TOP + now / HOURS * 360f).toDouble())
            val outer = size.minDimension / 2 - RING_INSET.toPx()
            val inner = outer - RING.toPx()
            val over = TICK_OVER.toPx()
            val center = Offset(size.width / 2, size.height / 2)
            fun at(radius: Float) = Offset(center.x + radius * cos(angle).toFloat(), center.y + radius * sin(angle).toFloat())
            drawLine(tick, at(inner - over), at(outer + over), strokeWidth = TICK.toPx(), cap = StrokeCap.Round)
        }
        // The left arc: the steps toward their goal, from the lower left upward (the design's 200° to 340°, counted
        // from the top). It begins after its icon, which stands at the arc's own start (board HK01)
        CircularProgressIndicator(
            progress = { shown },
            modifier = Modifier.size(ARC_RADIUS * 2 + ARC),
            startAngle = ARC_START + ICON_ANGLE,
            endAngle = ARC_END,
            colors = ProgressIndicatorDefaults.colors(indicatorColor = steps, trackColor = track),
            strokeWidth = ARC,
        )
        // The goal's icon at the arc's start; in a circle of the goal's color once the goal is reached
        val iconAngle = Math.toRadians(ARC_START.toDouble())
        Box(
            Modifier
                // Where the arc is, whichever way the language is written
                .absoluteOffset(x = ARC_RADIUS * cos(iconAngle).toFloat(), y = ARC_RADIUS * sin(iconAngle).toFloat())
                .size(ICON_CIRCLE)
                .background(if (reached) steps else Color.Transparent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_footprint), contentDescription = null, modifier = Modifier.size(ICON), tint = if (reached) colorResource(R.color.health_steps_on) else steps)
        }
        // The middle: a drawing, as a face's numbers – it keeps its size at every font size (design SPEC §3.2)
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1f)) {
            Column(Modifier.widthIn(max = MIDDLE), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stepsText, style = if (stepsText.length > LONG_STEPS) MaterialTheme.typography.numeralExtraSmall else MaterialTheme.typography.numeralSmall, maxLines = 1)
                Text(stepsLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Small(R.drawable.ic_straighten, colorResource(R.color.health_distance), distance)
                    Small(R.drawable.ic_directions_walk, move, hoursText)
                }
            }
        }
    }
}

@Composable
private fun Small(icon: Int, color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(14.dp), tint = color)
        Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false, textAlign = TextAlign.Center)
    }
}

private const val HOURS = 24
private const val TOP = 270f

// The design's measures (SPEC §3.1)
private val RING = 5.dp
private val RING_GAP = 3.dp
private val RING_INSET = CircularProgressIndicatorDefaults.FullScreenPadding
private val TICK = 1.5.dp

/** How far the tick of now reaches beyond the ring on each side. */
private val TICK_OVER = 1.5.dp
private val ARC = 8.dp
private val ARC_RADIUS = 84.dp
private const val ARC_START = 110f
private const val ARC_END = 250f
private val ICON = 12.dp
private val ICON_CIRCLE = 18.dp

/** The part of the arc its icon takes, in degrees: the icon's circle (9 dp at the arc's radius) and a little air – the arc's round end lies within the arc itself. */
private const val ICON_ANGLE = 8f

/** The middle's width: what fits between the left arc and the place the energy's arc will take (the design's 110 dp is the text's own column; the row under it is wider on the boards too). */
private val MIDDLE = 140.dp

/** The steps keep their size up to six digits with their separator, then step down. */
private const val LONG_STEPS = 7
