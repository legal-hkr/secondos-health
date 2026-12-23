package sh.hnet.watch.health.ui

import android.os.SystemClock
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.compose.foundation.CurvedTextStyle
import androidx.wear.compose.foundation.pager.PagerState
import androidx.wear.compose.foundation.pager.VerticalPager
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.wear.compose.material3.AnimatedPage
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.FilledIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.IconToggleButton
import androidx.wear.compose.material3.IconToggleButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.material3.VerticalPagerScaffold
import androidx.wear.compose.material3.timeTextCurvedText
import androidx.wear.compose.material3.touchTargetAwareSize
import java.time.LocalTime
import java.util.Locale
import kotlinx.coroutines.delay
import sh.hnet.watch.health.R
import sh.hnet.watch.health.data.Energy
import sh.hnet.watch.health.media.Playback
import sh.hnet.watch.health.workout.Figure
import sh.hnet.watch.health.workout.Figures
import sh.hnet.watch.health.workout.Halt
import sh.hnet.watch.health.workout.HeartZones
import sh.hnet.watch.health.workout.Motion
import sh.hnet.watch.health.workout.Session
import sh.hnet.watch.health.workout.Signal
import sh.hnet.watch.health.workout.WorkoutKind
import sh.hnet.watch.health.workout.Workouts

/**
 * "Trening" (design SPEC §4.1, boards HK07, HR17): the kinds of workouts, those used last ([recent], by their keys)
 * first – a tap begins one with its countdown, the strength training has a page of its own before it –, then Trening's
 * settings.
 */
@Composable
fun KindsScreen(recent: List<String>, onKind: (WorkoutKind) -> Unit, onSettings: () -> Unit, onHistory: () -> Unit) {
    val kinds = remember(recent) { recent.map { WorkoutKind.of(it) }.distinct().let { first -> first + (WorkoutKind.entries - first.toSet()) } }
    val accent = colorResource(R.color.workout_accent)
    HealthList(
        stringResource(R.string.app_workout),
        edgeButton = { EdgeButton(onClick = onHistory, colors = ButtonDefaults.filledTonalButtonColors()) { FittedText(stringResource(R.string.button_history)) } },
    ) { spec ->
        for (kind in kinds) item(key = kind.key) { NavRow(stringResource(kind.label), spec, onClick = { onKind(kind) }, icon = kind.icon, iconTint = accent) }
        item(key = "settings") { NavRow(stringResource(R.string.button_settings), spec, onClick = onSettings, icon = R.drawable.ic_settings) }
    }
}

/** Three, two, one (design SPEC §4.1): the sensors are looking for their signals already, and nothing is recorded yet. */
@Composable
fun CountdownScreen(session: Session, onCancel: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    ScreenScaffold(timeText = { HealthTimeText() }, modifier = Modifier.background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.fillMaxSize()) {
            Signals(session.figures, Modifier.align(Alignment.TopCenter))
            Fitted(Modifier.fillMaxSize().padding(start = SIDE, end = SIDE, top = VALUES_TOP, bottom = CANCEL)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(session.kind.label), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    Text(Format.number(session.count, locale), style = MaterialTheme.typography.numeralExtraLarge, color = colorResource(R.color.workout_wait), maxLines = 1)
                }
            }
            EdgeButton(
                onClick = onCancel,
                modifier = Modifier.align(Alignment.BottomCenter),
                buttonSize = EdgeButtonSize.Small,
                colors = ButtonDefaults.filledTonalButtonColors(),
            ) { FittedText(stringResource(R.string.button_cancel)) }
        }
    }
}

/** The pages of a workout, one above the other. */
private enum class Page { CONTROLS, SETS, VALUES, HEART, MORE }

private fun pages(session: Session): List<Page> = when {
    session.sets != null -> listOf(Page.CONTROLS, Page.SETS, Page.HEART, Page.VALUES)
    session.kind.more.isEmpty() -> listOf(Page.CONTROLS, Page.VALUES, Page.HEART)
    else -> listOf(Page.CONTROLS, Page.VALUES, Page.HEART, Page.MORE)
}

/** The page a workout opens on: the one under the controls. */
private const val FIRST = 1

/** Side by side: the workout's pages, and the music. */
private const val SIDES = 2
private const val SIDE_MUSIC = 1

/**
 * The workout under way (design SPEC §4.2, boards HK08, HK09): pages turned with the crown – above the first one the
 * controls, then the kind's values – a strength training's sets –, the heart rate with its zone, and what else the
 * kind measures. [greatest]: the greatest heart rate the zones are parts of; null while the profile has no year of
 * birth. Beside them, a swipe to the left away, the music ([MusicPage]). On the always-on screen the workout's page
 * that was open stays, in its plain look ([Dimmed]) – also from the music (owner's D174). [onFinish]: Trening is
 * closed, the workout runs on.
 */
@Composable
fun WorkoutScreen(session: Session, greatest: Int?, workouts: Workouts, onFinish: () -> Unit) {
    val pages = pages(session)
    val pager = rememberPagerState(initialPage = FIRST, pageCount = { pages.size })
    val sides = rememberPagerState(pageCount = { SIDES })
    val time = rememberTime(session)
    val zone = greatest?.let { HeartZones.of(session.figures.heart, it) }
    val dimmed = rememberDimmed()
    LifecycleStartEffect(workouts, dimmed) {
        workouts.dimmed(dimmed)
        onStopOrDispose { workouts.dimmed(false) }
    }
    val context = LocalContext.current
    val playback = remember { Playback(context.applicationContext) }
    val music by playback.music.collectAsStateWithLifecycle()
    LifecycleStartEffect(playback, dimmed) {
        // What is played is of no use to the always-on screen
        if (!dimmed) playback.follow()
        onStopOrDispose { playback.leave() }
    }
    if (dimmed) {
        // The controls are nothing to look at: the first page in their place
        Dimmed(session, time, pages[pager.currentPage].takeIf { it != Page.CONTROLS } ?: pages[FIRST], zone)
        return
    }
    SidePages(sides, onFinish) { side ->
        // Nothing of it until the sessions were looked at: "nothing is playing" would flash before what is
        if (side == SIDE_MUSIC) music?.let { MusicPage(playback, it.playback) } else WorkoutPages(session, time, pages, pager, zone, workouts)
    }
}

/** The workout's own pages, one above the other. */
@Composable
private fun WorkoutPages(session: Session, time: Long, pages: List<Page>, pager: PagerState, zone: Int?, workouts: Workouts) {
    val kind = session.kind
    // Read as state in the time text: the scaffold that draws it doesn't follow a value the lambda was made with
    val halt by rememberUpdatedState(session.halt)
    VerticalPagerScaffold(pagerState = pager) {
        VerticalPager(state = pager, flingBehavior = pageFling(pager)) { index ->
            AnimatedPage(pageIndex = index, pagerState = pager) {
                ScreenScaffold(timeText = { halt?.let { HaltText(it) } ?: HealthTimeText() }) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        when (pages[index]) {
                            Page.CONTROLS -> Picture { Controls(session, time, workouts) }
                            Page.SETS -> {
                                Signals(session.figures, Modifier.align(Alignment.TopCenter))
                                session.sets?.let { SetPage(it, time, onSetDone = workouts::setDone, onFinish = workouts::end) }
                            }
                            Page.VALUES -> {
                                Signals(session.figures, Modifier.align(Alignment.TopCenter))
                                Picture(top = VALUES_TOP) { kind.first.forEachIndexed { place, figure -> Value(shown(figure, session, time), if (place == 0) MaterialTheme.typography.numeralMedium else MaterialTheme.typography.numeralExtraSmall) } }
                            }
                            Page.HEART -> {
                                if (zone != null) Zones(zone)
                                Picture { HeartNow(session.figures, zone) }
                            }
                            Page.MORE -> Picture { for (figure in kind.more) Value(shown(figure, session, time), MaterialTheme.typography.numeralExtraSmall) }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The workout on the always-on screen (design SPEC §4.5, board HR21): [page] as it was, in thin figures, white and
 * grey on black – no icons, no colors, nothing to press. Why it stands is said in the clock's place.
 */
@Composable
private fun Dimmed(session: Session, time: Long, page: Page, zone: Int?) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val clock = remember(time / SECOND_MS) { Format.time(context, LocalTime.now()) }
    ScreenScaffold(timeText = {}) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            Text(
                session.halt?.let { stringResource(it.label) } ?: clock,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = DIMMED_CLOCK),
                style = MaterialTheme.typography.bodyMedium,
                color = quiet,
                maxLines = 1,
            )
            when (page) {
                Page.SETS -> session.sets?.let { DimmedSets(it, time) }
                Page.HEART -> Picture {
                    Text(heart(session.figures.heart, locale), style = MaterialTheme.typography.numeralMedium.thin(), color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                    if (zone != null) Text(if (zone > 0) stringResource(R.string.label_zone, zone) else "", style = MaterialTheme.typography.bodyMedium, color = quiet, maxLines = 1)
                }
                else -> {
                    val figures = if (page == Page.MORE) session.kind.more else session.kind.first
                    Picture(top = if (page == Page.MORE) PAGE_TOP + DIMMED_CLOCK else VALUES_TOP) {
                        figures.forEachIndexed { place, figure ->
                            val large = place == 0 && page == Page.VALUES
                            Value(
                                shown(figure, session, time),
                                (if (large) MaterialTheme.typography.numeralMedium else MaterialTheme.typography.numeralExtraSmall).thin(),
                                color = if (place == 0) MaterialTheme.colorScheme.onSurface else quiet,
                                plain = true,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** How long the workout has lasted, on whole seconds of its own while the screen is on. */
@Composable
private fun rememberTime(session: Session): Long {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(session.since, session.activeMs, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = SystemClock.elapsedRealtime()
                if (session.since == null) break
                delay(SECOND_MS - session.time(now) % SECOND_MS)
            }
        }
    }
    return session.time(now)
}

/** What stands on a page, in the middle of it, and set smaller as a whole where a large font makes it higher than the room ([Fitted]). */
@Composable
private fun Picture(top: Dp = PAGE_TOP, content: @Composable ColumnScope.() -> Unit) {
    Fitted(Modifier.fillMaxSize().padding(start = SIDE, end = SIDE, top = top, bottom = PAGE_BOTTOM)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.CenterHorizontally, content = content)
    }
}

/** "Wstrzymany", "Autopauza", "Zegarek zdjęty" where the time stands otherwise (design SPEC §4.3). */
@Composable
private fun HaltText(halt: Halt) {
    val text = stringResource(halt.label)
    val color = colorResource(R.color.workout_accent)
    // Without a word of its own for a screen reader: it is as large as the screen, and would lie over all that is on it
    TimeText { timeTextCurvedText(text, CurvedTextStyle(color = color)) }
}

/** Under the time, small: whether there are positions, and a heart rate (design SPEC §4.1, §4.3; the colors of board HK08). */
@Composable
private fun Signals(figures: Figures, modifier: Modifier = Modifier) {
    val on = MaterialTheme.colorScheme.onSurface
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier.padding(top = SIGNALS_TOP).clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when (figures.gps) {
            Signal.NONE -> Unit
            Signal.SEARCHING -> SignalIcon(R.drawable.ic_location_searching, quiet)
            Signal.FOUND -> SignalIcon(R.drawable.ic_location_on, on)
            Signal.LOST -> SignalIcon(R.drawable.ic_location_disabled, quiet)
            Signal.OFF -> SignalIcon(R.drawable.ic_location_off, quiet)
        }
        when (figures.heartSignal) {
            Signal.NONE -> Unit
            Signal.SEARCHING -> SignalIcon(R.drawable.ic_favorite, MaterialTheme.colorScheme.outlineVariant)
            Signal.FOUND -> SignalIcon(R.drawable.ic_favorite, colorResource(R.color.health_heart))
            Signal.LOST, Signal.OFF -> SignalIcon(R.drawable.ic_heart_broken, quiet)
        }
    }
}

@Composable
private fun SignalIcon(@DrawableRes icon: Int, tint: Color) = Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(SIGNAL), tint = tint)

/** A value as a page shows it: its icon in its measure's color, what a screen reader calls it, and the value with its unit. [quiet]: it is the last there was, and changes no more. */
private class Shown(@DrawableRes val icon: Int, @ColorRes val color: Int, @StringRes val label: Int, val value: String, val unit: String? = null, val quiet: Boolean = false)

@Composable
private fun shown(figure: Figure, session: Session, time: Long): Shown {
    val locale = LocalConfiguration.current.locales[0]
    val figures = session.figures
    val average = figures.average(time)
    // GPS turned off for the battery: on foot the steps go on with the way, nothing does otherwise (design board HR19)
    val blind = figures.gps == Signal.OFF && session.kind.motion != Motion.ON_FOOT
    return when (figure) {
        Figure.TIME -> Shown(R.drawable.ic_timer, R.color.workout_accent, R.string.label_time, Format.clock(time))
        Figure.DISTANCE -> Format.wayParts(figures.distance, locale).let { Shown(R.drawable.ic_straighten, R.color.health_distance, R.string.label_distance, it.first, it.second, quiet = blind) }
        Figure.PACE -> Shown(R.drawable.ic_avg_pace, R.color.health_distance, R.string.label_pace, Format.pace(figures.speed, locale) ?: NOTHING, paceUnit(locale))
        Figure.AVERAGE_PACE -> Shown(R.drawable.ic_avg_pace, R.color.health_distance, R.string.label_average_pace, Format.pace(average, locale) ?: NOTHING, paceUnit(locale))
        Figure.SPEED -> Format.speedParts(figures.speed, locale).let { Shown(R.drawable.ic_speed, R.color.health_distance, R.string.label_speed, if (blind) NOTHING else it.first, it.second) }
        Figure.AVERAGE_SPEED -> Format.speedParts(average, locale).let { Shown(R.drawable.ic_speed, R.color.health_distance, R.string.label_average_speed, it.first, it.second) }
        Figure.STEPS -> Shown(R.drawable.ic_footprint, R.color.health_steps, R.string.label_steps, Format.number(figures.steps, locale))
        Figure.HEART -> Shown(R.drawable.ic_favorite, R.color.health_heart, R.string.label_heart_rate, heart(figures.heart, locale), stringResource(R.string.unit_bpm))
        Figure.ENERGY -> Shown(R.drawable.ic_local_fire_department, R.color.health_energy, R.string.label_energy, Format.number(Energy.kcal(figures.energy), locale), stringResource(R.string.unit_kcal))
        Figure.CLIMB -> Format.climbParts(figures.climbed, locale).let { Shown(R.drawable.ic_elevation, R.color.health_distance, R.string.label_elevation_gain, it.first, it.second) }
        Figure.FLOORS -> Shown(R.drawable.ic_floor, R.color.health_floors, R.string.label_floors, Format.number(figures.floors, locale))
    }
}

/** What a pace is told in: minutes for a kilometre, or for a mile. */
@Composable
fun paceUnit(locale: Locale): String = stringResource(if (Format.miles(locale)) R.string.unit_min_per_mi else R.string.unit_min_per_km)

private fun heart(bpm: Int, locale: Locale): String = if (bpm > 0) Format.number(bpm, locale) else NOTHING

/** One value: the icon in its color – none where it is [plain] –, the number in [style], the unit small (design SPEC §4.2). One thing to a screen reader: "Dystans, 2,21 km" (§8). */
@Composable
private fun Value(shown: Shown, style: TextStyle, color: Color = Color.Unspecified, plain: Boolean = false) {
    val said = stringResource(R.string.value_join, stringResource(shown.label), listOfNotNull(shown.value, shown.unit).joinToString(" "))
    Row(Modifier.clearAndSetSemantics { contentDescription = said }, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!plain) Icon(painterResource(shown.icon), contentDescription = null, modifier = Modifier.size(VALUE_ICON), tint = colorResource(shown.color))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(shown.value, modifier = Modifier.alignByBaseline(), style = style, color = if (shown.quiet) MaterialTheme.colorScheme.onSurfaceVariant else color, maxLines = 1)
            val unit = MaterialTheme.typography.labelSmall
            if (shown.unit != null) Text(shown.unit, modifier = Modifier.alignByBaseline(), style = if (plain) unit.regular() else unit, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

/**
 * Pause and end (design SPEC §4.2): a page of their own above the first, never in the way of a value. In a pause the
 * watch made by itself the first is still "Wstrzymaj" (§4.3): it makes the pause one that only a tap ends.
 */
@Composable
private fun Controls(session: Session, time: Long, workouts: Workouts) {
    val running = session.halt != Halt.BY_HAND
    val pause = stringResource(if (running) R.string.button_pause else R.string.button_resume)
    val finish = stringResource(R.string.button_finish)
    val halted = session.halt?.let { stringResource(it.label) }
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    Text(
        stringResource(R.string.value_join, stringResource(session.kind.label), Format.clock(time)),
        modifier = Modifier.padding(bottom = 10.dp).semantics { if (halted != null) stateDescription = halted },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Control(pause) {
            IconToggleButton(
                checked = running,
                onCheckedChange = { if (running) workouts.pause() else workouts.resume() },
                modifier = Modifier.touchTargetAwareSize(IconToggleButtonDefaults.LargeSize).semantics { contentDescription = pause },
                colors = IconToggleButtonDefaults.colors(checkedContainerColor = primary, checkedContentColor = onPrimary, uncheckedContainerColor = primary, uncheckedContentColor = onPrimary),
                // As the player's: what stops is a circle, what goes on a rounded square (owner, 23 Dec 2026)
                shapes = IconToggleButtonDefaults.variantAnimatedShapes(uncheckedShape = MaterialTheme.shapes.medium, checkedShape = CircleShape),
            ) {
                Icon(painterResource(if (running) R.drawable.ic_pause else R.drawable.ic_play_arrow), contentDescription = null, modifier = Modifier.size(IconToggleButtonDefaults.LargeIconSize))
            }
        }
        Control(finish) {
            FilledIconButton(
                onClick = workouts::end,
                modifier = Modifier.touchTargetAwareSize(IconButtonDefaults.LargeButtonSize).semantics { contentDescription = finish },
                shapes = IconButtonDefaults.animatedShapes(),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = colorResource(R.color.workout_finish), contentColor = colorResource(R.color.workout_finish_on)),
            ) {
                Icon(painterResource(R.drawable.ic_stop), contentDescription = null, modifier = Modifier.size(IconButtonDefaults.LargeIconSize))
            }
        }
    }
}

/** A button with its name under it; the name is the button's to a screen reader. */
@Composable
private fun Control(name: String, button: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        button()
        Text(name, modifier = Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

/** The heart rate now, its [zone] (null: not known without an age; 0: below the first) and the workout's mean (design SPEC §4.2). */
@Composable
private fun ColumnScope.HeartNow(figures: Figures, zone: Int?) {
    val locale = LocalConfiguration.current.locales[0]
    Icon(painterResource(R.drawable.ic_favorite), contentDescription = stringResource(R.string.label_heart_rate), modifier = Modifier.size(20.dp), tint = colorResource(R.color.health_heart))
    Text(heart(figures.heart, locale), style = MaterialTheme.typography.numeralMedium, maxLines = 1)
    if (zone != null) {
        // Its place stays below the first zone: the value above it doesn't jump
        Text(if (zone > 0) stringResource(R.string.label_zone, zone) else "", style = MaterialTheme.typography.titleSmall, color = if (zone > 0) colorResource(ZONES[zone - 1]) else Color.Unspecified, maxLines = 1)
    }
    Text(
        stringResource(R.string.label_average, heart(figures.averageHeart, locale)),
        modifier = Modifier.padding(top = 8.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
    )
}

/** The five zones along the screen's left edge, from the calmest at the bottom, the current one thick (design SPEC §4.2). The words beside them say the same. */
@Composable
private fun Zones(zone: Int) {
    val colors = ZONES.map { colorResource(it) }
    Canvas(Modifier.fillMaxSize().padding(ZONES_EDGE)) {
        val sweep = (ZONES_SWEEP - ZONES_GAP * (colors.size - 1)) / colors.size
        // Every arc on the same circle, the thick one's half its width inside the edge
        val inset = ZONE_THICK.toPx() / 2
        colors.forEachIndexed { index, color ->
            drawArc(
                color = color,
                startAngle = ZONES_FROM + index * (sweep + ZONES_GAP),
                sweepAngle = sweep,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = Size(size.width - 2 * inset, size.height - 2 * inset),
                style = Stroke(if (index == zone - 1) ZONE_THICK.toPx() else ZONE_THIN.toPx(), cap = StrokeCap.Round),
            )
        }
    }
}

private val ZONES = listOf(R.color.hr_zone_1, R.color.hr_zone_2, R.color.hr_zone_3, R.color.hr_zone_4, R.color.hr_zone_5)

/** What stands where there is no value. */
private const val NOTHING = "–"
private const val SECOND_MS = 1_000L

private val SIDE = 22.dp
private val PAGE_TOP = 26.dp
private val PAGE_BOTTOM = 26.dp

/** Under the time and the two signs. */
private val VALUES_TOP = 42.dp
private val SIGNALS_TOP = 27.dp

/** Where the clock stands on the always-on screen: straight, about an eighth of the screen down. */
private val DIMMED_CLOCK = 18.dp
private val SIGNAL = 12.dp
private val VALUE_ICON = 14.dp

/** The room of the edge button "Anuluj", as Wear's small one has it. */
private val CANCEL = 58.dp

/** The zones' arcs on the left edge, degrees clockwise from three o'clock (board HK08). */
private const val ZONES_FROM = 124f
private const val ZONES_SWEEP = 112f
private const val ZONES_GAP = 5f
private val ZONES_EDGE = 4.dp
private val ZONE_THICK = 9.dp
private val ZONE_THIN = 3.dp
