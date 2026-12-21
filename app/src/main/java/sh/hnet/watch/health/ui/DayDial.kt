package sh.hnet.watch.health.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.wear.compose.material3.LocalContentColor
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ProgressIndicatorDefaults
import androidx.wear.compose.material3.SegmentedCircularProgressIndicator
import androidx.wear.compose.material3.Text
import sh.hnet.watch.health.R
import kotlin.math.cos
import kotlin.math.sin

/**
 * The day's picture (design SPEC §3.1, board HN01; revision 4): the day as a dial whose parts fill toward their goals
 * and close when they are reached. On the edge the hours on the move: as many segments as the goal has hours, filled
 * in order from the top, one for each hour on the move – when they happened is on "W ruchu"'s own screen. The hour
 * of the clock under way, until it is one on the move, fills the next segment in a darker shade by its minutes on
 * the move. On the left the steps toward their goal, filling upward from their icon; on the right the active energy
 * toward its goal, filling downward from its; in the middle the steps and, under them, the energy and the hours on
 * the move. A goal reached closes its arc and puts its icon in a circle of the goal's color.
 *
 * Built from Wear's own indicators laid over each other; only the icon at the arc's start is placed here. Their
 * lambdas must read state: the indicators follow what a lambda reads, not the lambda itself (review).
 *
 * @param progress The steps as a part of their goal, 0 to 1
 * @param energyProgress The active energy as a part of its goal, 0 to 1
 * @param segments The hours on the move the day is to have
 * @param hours The hours on the move the day has; more than [segments] leave the ring closed
 * @param onTheWay How far the hour under way is on its way to being one on the move, 0 to 1
 * @param bloom All three goals are reached (SPEC §3.1): a shape of twelve waves lies behind the middle for the rest
 *   of the day – grown in where that comes true while the dial is shown
 * @param middle What stands in the middle: the day's numbers ([DayNumbers]), or what is said when the last goal is
 *   reached ([DayCelebration])
 */
@Composable
fun DayDial(
    progress: Float,
    energyProgress: Float,
    segments: Int,
    hours: Int,
    onTheWay: Float,
    description: String,
    modifier: Modifier = Modifier,
    bloom: Boolean = false,
    middle: @Composable ColumnScope.() -> Unit,
) {
    val energy = colorResource(R.color.health_energy)
    val move = colorResource(R.color.health_move)
    val track = MaterialTheme.colorScheme.surfaceContainerHigh
    val count = segments.coerceAtLeast(1)
    // The hour under way reaches into the segment after the last one on the move. Nothing at all while nothing is on
    // its way: a fraction that stands for whole segments comes back from Wear's own arithmetic a hair over for some
    // counts (7 of 13), and the next segment gets a dot (review)
    val coming by rememberUpdatedState(if (onTheWay > 0f && hours < count) (hours + onTheWay.coerceAtMost(1f)) / count else 0f)
    // One for as long as the same hours are lit: the ring plays its filling again for every new one
    val lit = remember(hours) { { segment: Int -> segment < hours } }
    Box(modifier.clearAndSetSemantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        // A ring of another count is another ring: it doesn't slide there from this one's filling (review)
        key(count) {
            // The edge, in two layers of the same segments. Under: the track, and on it the hour under way in the
            // darker shade. Over it: the hours on the move, segment by segment, each wholly on or off
            SegmentedCircularProgressIndicator(
                segmentCount = count,
                progress = { coming },
                modifier = Modifier.fillMaxSize().padding(RING_INSET),
                // Wear counts its angles from three o'clock: the top is 270°
                startAngle = TOP,
                endAngle = TOP,
                colors = ProgressIndicatorDefaults.colors(indicatorColor = colorResource(R.color.health_move_pending), trackColor = track),
                strokeWidth = RING,
                gapSize = RING_GAP,
            )
            SegmentedCircularProgressIndicator(
                segmentCount = count,
                segmentValue = lit,
                modifier = Modifier.fillMaxSize().padding(RING_INSET),
                startAngle = TOP,
                endAngle = TOP,
                colors = ProgressIndicatorDefaults.colors(indicatorColor = move, trackColor = Color.Transparent),
                strokeWidth = RING,
                gapSize = RING_GAP,
            )
        }
        // The left arc: the steps, from the lower left upward (the design's 200° to 340°, counted from the top). The
        // right one: the energy, from the upper right downward (20° to 160°)
        GoalArc(progress, STEPS_START, STEPS_END, colorResource(R.color.health_steps), colorResource(R.color.health_steps_on), R.drawable.ic_footprint, track)
        GoalArc(energyProgress, ENERGY_START, ENERGY_END, energy, colorResource(R.color.health_energy_on), R.drawable.ic_local_fire_department, track)
        // The day in bloom, behind the middle
        val grown = remember { Animatable(if (bloom) 1f else 0f) }
        val growing = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
        LaunchedEffect(bloom) { grown.animateTo(if (bloom) 1f else 0f, growing) }
        Box(
            Modifier
                .size(BLOOM)
                .graphicsLayer {
                    scaleX = grown.value
                    scaleY = grown.value
                }
                .background(MaterialTheme.colorScheme.primaryContainer, BLOOM_SHAPE),
        )
        // The middle: a drawing, as a face's numbers – it keeps its size at every font size (design SPEC §3.2)
        CompositionLocalProvider(
            LocalDensity provides Density(LocalDensity.current.density, fontScale = 1f),
            LocalContentColor provides if (bloom) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            LocalBloom provides bloom,
        ) {
            Column(Modifier.widthIn(max = MIDDLE), horizontalAlignment = Alignment.CenterHorizontally, content = middle)
        }
    }
}

/**
 * The dial's middle on any day: the steps and, under them, the energy and the hours on the move.
 *
 * @param stepsText The steps, written out; [stepsLabel] under them
 * @param energyText The active energy in kilocalories, written out, without the unit: its icon says what it is
 */
@Composable
fun DayNumbers(stepsText: String, stepsLabel: String, energyText: String, hoursText: String) {
    Text(stepsText, style = if (stepsText.length > LONG_STEPS) MaterialTheme.typography.numeralExtraSmall else MaterialTheme.typography.numeralSmall, maxLines = 1)
    // On the bloom everything is written in the color that belongs on it
    Text(stepsLabel, style = MaterialTheme.typography.labelSmall, color = if (LocalBloom.current) LocalContentColor.current else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Small(R.drawable.ic_local_fire_department, colorResource(R.color.health_energy), energyText)
        Small(R.drawable.ic_directions_walk, colorResource(R.color.health_move), hoursText)
    }
}

/** The dial's middle at the moment the last of the three goals is reached (SPEC §3.4): [text] inside the day's bloom, two lines at most. */
@Composable
fun DayCelebration(text: String) {
    Icon(painterResource(R.drawable.ic_celebration), contentDescription = null, modifier = Modifier.size(CELEBRATION))
    Spacer(Modifier.height(4.dp))
    Text(text, Modifier.widthIn(max = BLOOM_TEXT), style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, maxLines = 2)
}

/**
 * A goal's arc on the dial: from [start] to [end], clockwise, Wear's degrees (from three o'clock), filled by
 * [progress], 0 to 1. It begins after its icon, which stands at the arc's own start (board HN01) – in a circle of the
 * goal's [color] once the goal is reached, the icon then in [onColor].
 */
@Composable
private fun GoalArc(progress: Float, start: Float, end: Float, color: Color, onColor: Color, icon: Int, track: Color) {
    val reached = progress >= 1f
    val shown by rememberUpdatedState(progress.coerceIn(0f, 1f))
    CircularProgressIndicator(
        progress = { shown },
        modifier = Modifier.size(ARC_RADIUS * 2 + ARC),
        startAngle = start + ICON_ANGLE,
        endAngle = end,
        colors = ProgressIndicatorDefaults.colors(indicatorColor = color, trackColor = track),
        strokeWidth = ARC,
    )
    val angle = Math.toRadians(start.toDouble())
    Box(
        Modifier
            // Where the arc is, whichever way the language is written
            .absoluteOffset(x = ARC_RADIUS * cos(angle).toFloat(), y = ARC_RADIUS * sin(angle).toFloat())
            .size(ICON_CIRCLE)
            .background(if (reached) color else Color.Transparent, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(ICON), tint = if (reached) onColor else color)
    }
}

@Composable
private fun Small(icon: Int, color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(14.dp), tint = color)
        Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false, textAlign = TextAlign.Center)
    }
}

private const val TOP = 270f

// The design's measures (SPEC §3.1)
private val RING = 5.dp

/** The same between the segments however many there are (SPEC §3.1, revision 4). */
private val RING_GAP = 3.5.dp
private val RING_INSET = CircularProgressIndicatorDefaults.FullScreenPadding
private val ARC = 8.dp
private val ARC_RADIUS = 84.dp
private const val STEPS_START = 110f
private const val STEPS_END = 250f
private const val ENERGY_START = 290f

/** Less than the start: the arc runs on through three o'clock. */
private const val ENERGY_END = 70f
private val ICON = 12.dp
private val ICON_CIRCLE = 18.dp

/** The part of the arc its icon takes, in degrees: the icon's circle (9 dp at the arc's radius) and a little air – the arc's round end lies within the arc itself. */
private const val ICON_ANGLE = 8f

/** The middle's width: what fits between the two arcs (the design's 110 dp is the text's own column; the row under it is wider on the boards too). */
private val MIDDLE = 140.dp

/** The steps keep their size up to six digits with their separator, then step down. */
private const val LONG_STEPS = 7

/** Whether the dial's middle stands on the day's bloom. */
private val LocalBloom = compositionLocalOf { false }

/** The dial's size: the watch's screen (design SPEC §3.1). */
val DIAL = 208.dp

/** The day's bloom: it fills the inside of the arcs – their inner edge less 8 dp –, and what is said in it keeps to the 110 dp in its middle (SPEC §3.1). */
private val BLOOM = 140.dp
private val BLOOM_SHAPE = ScallopShape(12)
private val BLOOM_TEXT = 110.dp
private val CELEBRATION = 32.dp
