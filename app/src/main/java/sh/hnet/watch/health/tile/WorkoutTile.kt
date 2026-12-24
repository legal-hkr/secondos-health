package sh.hnet.watch.health.tile

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.LayoutElementBuilders.TEXT_ALIGN_START
import androidx.wear.protolayout.LayoutElementBuilders.VERTICAL_ALIGN_CENTER
import androidx.wear.protolayout.ModifiersBuilders.Clickable
import androidx.wear.protolayout.layout.androidImageResource
import androidx.wear.protolayout.layout.box
import androidx.wear.protolayout.layout.column
import androidx.wear.protolayout.layout.imageResource
import androidx.wear.protolayout.layout.spacer
import androidx.wear.protolayout.material3.ButtonDefaults.filledTonalButtonColors
import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.protolayout.material3.Typography
import androidx.wear.protolayout.material3.button
import androidx.wear.protolayout.material3.buttonGroup
import androidx.wear.protolayout.material3.icon
import androidx.wear.protolayout.material3.iconButton
import androidx.wear.protolayout.material3.primaryLayout
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.material3.textEdgeButton
import androidx.wear.protolayout.modifiers.LayoutModifier
import androidx.wear.protolayout.modifiers.background
import androidx.wear.protolayout.modifiers.clickable
import androidx.wear.protolayout.modifiers.clip
import androidx.wear.protolayout.modifiers.contentDescription
import androidx.wear.protolayout.modifiers.loadAction
import androidx.wear.protolayout.modifiers.padding
import androidx.wear.protolayout.types.layoutString
import androidx.wear.tiles.Material3TileService
import androidx.wear.tiles.RequestBuilders.TileRequest
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.TileService
import androidx.wear.tiles.tile
import androidx.wear.tiles.timeline
import androidx.wear.tiles.timelineEntry
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import sh.hnet.watch.health.HealthApplication
import sh.hnet.watch.health.R
import sh.hnet.watch.health.WorkoutActivity
import sh.hnet.watch.health.ui.Format
import sh.hnet.watch.health.workout.Phase
import sh.hnet.watch.health.workout.Session
import sh.hnet.watch.health.workout.WorkoutKind
import sh.hnet.watch.health.workout.Workouts

/**
 * Trening as a tile of Wear's (tiles SPEC §2.3, board T05): a workout of a kind used lately begins with one tap, and
 * while there is one the tile leads back to it. It tells when the workout began, not how long it has lasted: a tile
 * isn't drawn every second, and the beginning stays true.
 *
 * **A workout is begun by the tile's own service**, asked for its next layout by a tap (ProtoLayout's load action): only
 * whoever shows tiles may ask it, which on SecondOS is the launcher. A screen that a tile opens must be open to every
 * app, and any app could begin a workout with it.
 */
class WorkoutTile : Material3TileService(allowDynamicTheme = false, defaultColorScheme = OLIVE) {

    override suspend fun MaterialScope.tileResponse(requestParams: TileRequest): Tile {
        val app = applicationContext as HealthApplication
        // Not there in the moment after the start; whoever asks gives up by itself where it stays so (never unlocked)
        val workouts = app.allWorkouts.filterNotNull().first()
        val tapped = requestParams.currentState.lastClickableId
        WorkoutKind.entries.firstOrNull { tapped == START + it.key }?.let { begin(it, workouts) }
        val session = workouts.session.value?.takeIf { it.phase != Phase.ENDED }
        val layout = if (session != null) underWay(session) else {
            val recent = app.stores.filterNotNull().first().database.workouts().observeKinds(WorkoutKind.RECENT).first()
            quickStart(WorkoutKind.usedFirst(recent).take(3))
        }
        return tile(timeline(timelineEntry(layout)), resourcesVersion = PICTURES)
    }

    /** Begins with the countdown, on Trening's screen; with a workout under way that one is shown, and nothing begins. */
    private fun begin(kind: WorkoutKind, workouts: Workouts) {
        workouts.begin(kind)
        startActivity(Intent(this, WorkoutActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** The kind used last, large, and the two before it. */
    private fun MaterialScope.quickStart(kinds: List<WorkoutKind>): LayoutElement = primaryLayout(
        titleSlot = { text(getString(R.string.app_workout).layoutString) },
        mainSlot = {
            column(
                button(
                    onClick = start(kinds[0]),
                    // "Trening siłowy" and its like take two
                    labelContent = { text(getString(kinds[0].label).layoutString, maxLines = 2, alignment = TEXT_ALIGN_START) },
                    iconContent = { icon(imageResource(androidImageResource(kinds[0].icon))) },
                    width = dp(WIDTH),
                    height = dp(LAST),
                    horizontalAlignment = HORIZONTAL_ALIGN_CENTER,
                    // Less above and below than usual: two lines fit at the largest font, too
                    contentPadding = padding(horizontal = 14f, vertical = 2f),
                ),
                spacer(height = dp(GAP)),
                buttonGroup(width = dp(WIDTH), height = expand(), spacing = GAP) {
                    for (kind in kinds.drop(1)) buttonGroupItem {
                        iconButton(
                            onClick = start(kind),
                            iconContent = { icon(imageResource(androidImageResource(kind.icon))) },
                            modifier = LayoutModifier.contentDescription(getString(kind.label)),
                            width = expand(),
                            height = expand(),
                            colors = filledTonalButtonColors(),
                        )
                    }
                },
                height = expand(),
                horizontalAlignment = HORIZONTAL_ALIGN_CENTER,
            )
        },
        bottomSlot = { textEdgeButton(onClick = open("all"), colors = filledTonalButtonColors().copy(containerColor = colorScheme.surfaceContainerHigh)) { text(getString(R.string.button_all_kinds).layoutString) } },
    )

    /** The strength training is chosen its goal first: its page opens. Any other kind begins. */
    private fun start(kind: WorkoutKind): Clickable = if (kind == WorkoutKind.STRENGTH) {
        clickable(ActionBuilders.launchAction(trening, mapOf(WorkoutActivity.EXTRA_STRENGTH to ActionBuilders.booleanExtra(true))), id = "strength")
    } else {
        clickable(loadAction(), id = START + kind.key)
    }

    /** The workout there is: a tap anywhere leads to it, and none other can be begun. */
    private fun MaterialScope.underWay(session: Session): LayoutElement {
        val told = when {
            session.phase == Phase.PAUSED -> getString(R.string.label_paused)
            session.start > 0 -> getString(R.string.label_started_at, Format.time(this@WorkoutTile, Instant.ofEpochMilli(session.start).atZone(ZoneId.systemDefault()).toLocalTime()))
            // Still counted down to
            else -> ""
        }
        return primaryLayout(
            titleSlot = { text(getString(R.string.app_workout).layoutString) },
            mainSlot = {
                column(
                    box(
                        icon(imageResource(androidImageResource(session.kind.icon)), width = dp(KIND_ICON), height = dp(KIND_ICON), tintColor = colorScheme.onPrimary),
                        width = dp(KIND),
                        height = dp(KIND),
                        modifier = LayoutModifier.background(colorScheme.primary).clip(KIND / 2),
                        horizontalAlignment = HORIZONTAL_ALIGN_CENTER,
                        verticalAlignment = VERTICAL_ALIGN_CENTER,
                    ),
                    spacer(height = dp(GAP)),
                    text(getString(session.kind.label).layoutString, typography = Typography.TITLE_MEDIUM, color = colorScheme.onSurface),
                    text(told.layoutString, typography = Typography.BODY_SMALL, color = colorScheme.onSurfaceVariant),
                    horizontalAlignment = HORIZONTAL_ALIGN_CENTER,
                )
            },
            bottomSlot = { textEdgeButton(onClick = open("open")) { text(getString(R.string.button_open).layoutString) } },
            onClick = open("workout"),
        )
    }

    private fun open(id: String): Clickable = clickable(ActionBuilders.launchAction(trening), id = id)

    private val trening get() = ComponentName(this, WorkoutActivity::class.java)

    /** What the tile shows of a workout: another one is worth asking for. */
    private data class Shown(val kind: WorkoutKind, val phase: Phase, val start: Long)

    companion object {
        /** The names of the taps that begin a workout: this, and the kind's key. */
        private const val START = "start:"

        /** As the day's tile ([DayTile]). */
        private const val PICTURES = "1"

        // In dp (board T05)
        private const val WIDTH = 168f
        private const val LAST = 56f
        private const val GAP = 4f
        private const val KIND = 60f
        private const val KIND_ICON = 32f

        /**
         * Tells whoever shows the tile that there is something new on it, whenever a workout begins, stands, goes on or
         * ends. Not on a sleeping watch, where nobody looks: a tile is asked for anew whenever it is come back to.
         */
        suspend fun follow(context: Context, workouts: Workouts) {
            val power = context.getSystemService(PowerManager::class.java)
            workouts.session.map { now -> now?.let { Shown(it.kind, it.phase, it.start) } }.distinctUntilChanged().drop(1).collect {
                if (power.isInteractive) TileService.getUpdater(context).requestUpdate(WorkoutTile::class.java)
            }
        }
    }
}
