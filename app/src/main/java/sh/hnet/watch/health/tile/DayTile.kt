package sh.hnet.watch.health.tile

import android.content.ComponentName
import androidx.core.content.ContextCompat
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER
import androidx.wear.protolayout.LayoutElementBuilders.HORIZONTAL_ALIGN_LEFT
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.LayoutElementBuilders.VERTICAL_ALIGN_CENTER
import androidx.wear.protolayout.LayoutElementBuilders.VERTICAL_ALIGN_TOP
import androidx.wear.protolayout.ModifiersBuilders.SEMANTICS_ROLE_IMAGE
import androidx.wear.protolayout.layout.androidImageResource
import androidx.wear.protolayout.layout.box
import androidx.wear.protolayout.layout.column
import androidx.wear.protolayout.layout.imageResource
import androidx.wear.protolayout.layout.row
import androidx.wear.protolayout.layout.spacer
import androidx.wear.protolayout.material3.ColorScheme
import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.protolayout.material3.ProgressIndicatorColors
import androidx.wear.protolayout.material3.Typography
import androidx.wear.protolayout.material3.circularProgressIndicator
import androidx.wear.protolayout.material3.icon
import androidx.wear.protolayout.material3.segmentedCircularProgressIndicator
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.modifiers.LayoutModifier
import androidx.wear.protolayout.modifiers.background
import androidx.wear.protolayout.modifiers.clickable
import androidx.wear.protolayout.modifiers.clip
import androidx.wear.protolayout.modifiers.contentDescription
import androidx.wear.protolayout.modifiers.padding
import androidx.wear.protolayout.modifiers.semanticsRole
import androidx.wear.protolayout.types.LayoutColor
import androidx.wear.protolayout.types.argb
import androidx.wear.protolayout.types.layoutString
import androidx.wear.tiles.Material3TileService
import androidx.wear.tiles.RequestBuilders.TileRequest
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.tile
import androidx.wear.tiles.timeline
import androidx.wear.tiles.timelineEntry
import kotlin.math.cos
import kotlin.math.sin
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import sh.hnet.watch.health.HealthActivity
import sh.hnet.watch.health.HealthApplication
import sh.hnet.watch.health.R
import sh.hnet.watch.health.data.Energy
import sh.hnet.watch.health.ui.Format
import sh.hnet.watch.health.ui.Moment
import sh.hnet.watch.health.ui.Today
import sh.hnet.watch.health.ui.today

/**
 * The day's dial as a tile of Wear's (`androidx.wear.tiles`): on SecondOS a card beside the watch face, shown by the
 * launcher (owner's D184 A) – the same picture as Zdrowie's first page (`ui/DayDial`), which a tap on it opens. A tile
 * is a layout drawn by whoever shows it, so the dial's measures stand here once more: **what changes there changes here.**
 *
 * Asked, it first has the counter hand over what it holds ([HealthApplication.settle]), as the steps for a face are
 * asked for. It goes stale after [FRESH]: while someone looks, the launcher asks again, and the steps grow; nobody
 * asks once it is out of sight, so nothing tells of changes. Nothing of what is told is logged.
 */
class DayTile : Material3TileService(allowDynamicTheme = false, defaultColorScheme = MONOCHROME) {

    override suspend fun MaterialScope.tileResponse(requestParams: TileRequest): Tile {
        val app = applicationContext as HealthApplication
        // Not open in the moment after the start; whoever asks gives up by itself where it stays closed (never unlocked)
        val store = app.stores.filterNotNull().first()
        app.settle()
        val moment = Moment.now()
        val layout = dial(today(store, moment.day, moment.zone).first())
        return tile(timeline(timelineEntry(layout)), freshness = FRESH, resourcesVersion = PICTURES)
    }

    private fun MaterialScope.dial(today: Today): LayoutElement {
        val locale = resources.configuration.locales[0]
        val steps = Format.number(today.steps, locale)
        val energy = Format.number(Energy.kcal(today.energy), locale)
        val hours = resources.getQuantityString(R.plurals.unit_hours, today.hours.size, today.hours.size)
        val description = getString(R.string.cd_day_dial, steps, Format.number(today.goal, locale), energy, Format.number(today.energyGoal, locale), hours, Format.number(today.hoursGoal, locale))
        val bloom = today.allReached
        val on = if (bloom) colorScheme.onPrimaryContainer else colorScheme.onSurface
        val segments = today.hoursGoal.coerceAtLeast(1)
        return box(
            // The hours on the move: a segment for each of the goal's, lit in order from the top
            segmentedCircularProgressIndicator(
                segmentCount = segments,
                staticProgress = today.hours.size.coerceAtMost(segments) / segments.toFloat(),
                strokeWidth = RING,
                gapSize = RING_GAP,
                colors = ProgressIndicatorColors(color(R.color.health_move), colorScheme.surfaceContainerHigh),
                size = dp(DIAL - 2 * RING_INSET),
            ),
            goalArc(today.stepsDone, STEPS_START, STEPS_END, R.color.health_steps),
            goalIcon(today.stepsDone, STEPS_START, R.color.health_steps, R.color.health_steps_on, R.drawable.ic_footprint),
            goalArc(today.energyDone, ENERGY_START, ENERGY_END, R.color.health_energy),
            goalIcon(today.energyDone, ENERGY_START, R.color.health_energy, R.color.health_energy_on, R.drawable.ic_local_fire_department),
            *(if (bloom) arrayOf(picture(R.drawable.tile_bloom, BLOOM, colorScheme.primaryContainer)) else emptyArray()),
            // The numbers keep their size at every font size, as a face's (design SPEC §3.2)
            column(
                text(steps.layoutString, typography = if (steps.length > LONG_STEPS) Typography.NUMERAL_EXTRA_SMALL else Typography.NUMERAL_SMALL, color = on, scalable = false),
                text(getString(R.string.unit_steps).layoutString, typography = Typography.LABEL_SMALL, color = if (bloom) on else colorScheme.onSurfaceVariant, scalable = false),
                spacer(height = dp(6f)),
                row(
                    *small(R.drawable.ic_local_fire_department, R.color.health_energy, energy, on),
                    spacer(width = dp(8f)),
                    *small(R.drawable.ic_directions_walk, R.color.health_move, hours, on),
                    verticalAlignment = VERTICAL_ALIGN_CENTER,
                ),
                horizontalAlignment = HORIZONTAL_ALIGN_CENTER,
            ),
            width = expand(),
            height = expand(),
            modifier = LayoutModifier.contentDescription(description).semanticsRole(SEMANTICS_ROLE_IMAGE)
                .clickable(ActionBuilders.launchAction(ComponentName(this@DayTile, HealthActivity::class.java)), id = "open"),
            horizontalAlignment = HORIZONTAL_ALIGN_CENTER,
            verticalAlignment = VERTICAL_ALIGN_CENTER,
        )
    }

    /** A goal's arc, clockwise, after its icon; degrees from the top. */
    private fun MaterialScope.goalArc(done: Float, start: Float, end: Float, color: Int): LayoutElement = circularProgressIndicator(
        staticProgress = done.coerceIn(0f, 1f),
        startAngleDegrees = start + ICON_ANGLE,
        endAngleDegrees = end,
        strokeWidth = ARC,
        colors = ProgressIndicatorColors(color(color), colorScheme.surfaceContainerHigh),
        size = dp(2 * ARC_RADIUS + ARC),
    )

    /** The icon at the arc's own start – in a circle of the goal's color once the goal is reached. */
    private fun MaterialScope.goalIcon(done: Float, start: Float, color: Int, onColor: Int, icon: Int): LayoutElement {
        val reached = done >= 1f
        val angle = Math.toRadians(start.toDouble())
        val circle = LayoutModifier.clip(ICON_CIRCLE / 2).let { if (reached) it.background(color(color)) else it }
        return box(
            box(picture(icon, ICON, if (reached) color(onColor) else color(color)), width = dp(ICON_CIRCLE), height = dp(ICON_CIRCLE), modifier = circle),
            width = dp(DIAL),
            height = dp(DIAL),
            // Where the arc is, whichever way the language is written
            modifier = LayoutModifier.padding(
                start = DIAL / 2 + ARC_RADIUS * sin(angle).toFloat() - ICON_CIRCLE / 2,
                top = DIAL / 2 - ARC_RADIUS * cos(angle).toFloat() - ICON_CIRCLE / 2,
                end = 0f,
                bottom = 0f,
                rtlAware = false,
            ),
            horizontalAlignment = HORIZONTAL_ALIGN_LEFT,
            verticalAlignment = VERTICAL_ALIGN_TOP,
        )
    }

    private fun MaterialScope.small(icon: Int, color: Int, text: String, on: LayoutColor): Array<LayoutElement> =
        arrayOf(picture(icon, SMALL_ICON, color(color)), spacer(width = dp(2f)), text(text.layoutString, typography = Typography.LABEL_MEDIUM, color = on, scalable = false))

    private fun MaterialScope.picture(id: Int, size: Float, tint: LayoutColor): LayoutElement =
        icon(imageResource(androidImageResource(id)), width = dp(size), height = dp(size), tintColor = tint)

    private fun color(id: Int): LayoutColor = ContextCompat.getColor(this, id).argb

    private companion object {
        /** How long what is told holds while it is looked at. */
        val FRESH = 10.seconds

        /**
         * The library makes the pictures' real version by itself, from what the layout uses, and says this may be left
         * out – but a host that asks for the pictures apart from the tile is then given none (tiles 1.6.2: the
         * service doesn't know its own version again without a word in the middle of it).
         */
        const val PICTURES = "1"

        // The dial's measures (ui/DayDial.kt), in dp and degrees – there from three o'clock, here from the top
        const val DIAL = 208f
        const val RING = 5f
        const val RING_GAP = 3.5f
        const val RING_INSET = 2f
        const val ARC = 8f
        const val ARC_RADIUS = 84f
        const val STEPS_START = 200f
        const val STEPS_END = 340f
        const val ENERGY_START = 20f
        const val ENERGY_END = 160f
        const val ICON = 12f
        const val ICON_CIRCLE = 18f
        const val ICON_ANGLE = 8f
        const val SMALL_ICON = 14f
        const val BLOOM = 140f
        const val LONG_STEPS = 7
    }
}

/** What the dial takes of the app's monochrome scheme (ui/Theme.kt). */
private val MONOCHROME = ColorScheme(
    primaryContainer = 0xFF474747.argb,
    onPrimaryContainer = 0xFFE2E2E2.argb,
    surfaceContainerHigh = 0xFF393939.argb,
    onSurface = 0xFFE8E8E8.argb,
    onSurfaceVariant = 0xFFC1C1C1.argb,
)
