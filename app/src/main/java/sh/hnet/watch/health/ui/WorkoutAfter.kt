package sh.hnet.watch.health.ui

import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.AlertDialogDefaults
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import sh.hnet.watch.health.HealthApplication
import sh.hnet.watch.health.R
import sh.hnet.watch.health.data.Workout
import sh.hnet.watch.health.data.WorkoutSet
import sh.hnet.watch.health.workout.At
import sh.hnet.watch.health.workout.Floors
import sh.hnet.watch.health.workout.Phase
import sh.hnet.watch.health.workout.Pictures
import sh.hnet.watch.health.workout.Plan
import sh.hnet.watch.health.workout.Session
import sh.hnet.watch.health.workout.WorkoutKind

/** A workout as its summary shows it: what it came to, its heart rate over its time, the shape of its route, and a strength training's sets. */
private class Summed(val workout: Workout, val heart: List<At>, val route: List<Pair<Float, Float>>, val sets: List<WorkoutSet>)

/**
 * What a workout came to (design SPEC §4.6, board HK10). [session]: the workout just ended, while it can still be
 * gone on with – "Wznów" on top, counting down. [onDeleted]: from the history, where it can be deleted; null right
 * after the workout. Deleted, it stays on the screen until that has been said.
 */
@Composable
fun SummaryScreen(app: HealthApplication, store: HealthApplication.Store, id: Long, session: Session?, onDone: () -> Unit, onDeleted: (() -> Unit)?) {
    val summed by remember(store, id) {
        val dao = store.database.workouts()
        dao.observe(id).filterNotNull().distinctUntilChanged().map { Summed(it, Pictures.heart(it, dao.heart(id)), Pictures.route(dao.route(id)), dao.sets(id)) }.flowOn(Dispatchers.Default)
    }.collectAsStateWithLifecycle(initialValue = null)
    val shown = summed
    // Nothing before it has been read
    if (shown == null) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        return
    }
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val scope = rememberCoroutineScope()
    val workout = shown.workout
    val kind = WorkoutKind.of(workout.kind)
    val name = stringResource(kind.label)
    fun time(at: Long) = Format.time(context, Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalTime())
    val start = onDay(workout.start, time(workout.start), locale)
    val left = secondsLeft(session)
    val parts = parts(workout, shown.sets)
    val exercises = Plan.of(workout.plan) is Plan.Counted
    var asking by remember { mutableStateOf(false) }
    var deleted by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ScreenScaffold(
            scrollState = state,
            timeText = { HealthTimeText() },
            edgeButton = { EdgeButton(onClick = onDone) { FittedText(stringResource(R.string.button_done)) } },
        ) { padding ->
            TransformingLazyColumn(state = state, contentPadding = padding) {
                item(key = "title") {
                    Column(Modifier.plain(this, spec).animateItem(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                        Text(start, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (left != null) {
                    item(key = "resume") {
                        Button(
                            onClick = { app.workouts?.undo() },
                            modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).animateItem(),
                            transformation = SurfaceTransformation(spec),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colorResource(R.color.workout_accent),
                                contentColor = colorResource(R.color.workout_accent_on),
                                secondaryContentColor = colorResource(R.color.workout_accent_on),
                                iconColor = colorResource(R.color.workout_accent_on),
                            ),
                            icon = { Icon(painterResource(R.drawable.ic_play_arrow), contentDescription = null) },
                            secondaryLabel = { Text(stringResource(R.string.duration_s, left)) },
                            label = { Text(stringResource(R.string.button_resume)) },
                        )
                    }
                }
                if (shown.route.isNotEmpty()) {
                    item(key = "route") {
                        Box(Modifier.plain(this, spec).animateItem(), contentAlignment = Alignment.Center) { RouteShape(shown.route) }
                    }
                }
                item(key = "time") {
                    Column(Modifier.plain(this, spec).animateItem(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(Format.clock(workout.active), style = MaterialTheme.typography.numeralSmall, maxLines = 1)
                        // One from before sets were counted has none, and no goal
                        val lines = if (workout.plan.isNotEmpty()) goal(workout, shown.sets) else listOfNotNull(Format.way(workout.distance, locale).takeIf { kind.hasDistance && workout.distance > 0 })
                        lines.forEachIndexed { index, line ->
                            // A strength training's sets first, white; its goal under them
                            val color = if (index == 0 && lines.size > 1) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                            Text(line, style = MaterialTheme.typography.bodyMedium, color = color, textAlign = TextAlign.Center)
                        }
                    }
                }
                items(parts.size, key = { "part $it" }) { index ->
                    val part = parts[index]
                    NavRow(part.first, spec, onClick = {}, modifier = Modifier.animateItem(), value = part.second, icon = R.drawable.ic_fitness_center.takeIf { exercises }, iconTint = colorResource(R.color.workout_accent))
                }
                // Without a way the heart rate comes first (design SPEC §4.6)
                val rows = listOf(Row.PACE, Row.ENERGY, Row.HEART, Row.STEPS, Row.CLIMB, Row.FLOORS).let { if (kind.hasDistance) it else listOf(Row.HEART) + (it - Row.HEART) }
                for (row in rows.filter { it.has(kind, workout) }) {
                    item(key = row) {
                        val icon = row.icon(kind)
                        NavRow(stringResource(row.label(kind)), spec, onClick = {}, modifier = Modifier.animateItem(), value = row.value(kind, workout, locale), icon = icon.first, iconTint = colorResource(icon.second))
                    }
                    if (row == Row.HEART && shown.heart.size > 1) {
                        item(key = "chart") {
                            Box(Modifier.plain(this, spec).animateItem()) {
                                HrDots(
                                    dots = shown.heart.map { Dot(it.at, it.value) },
                                    color = colorResource(R.color.health_heart),
                                    labels = listOf(AxisLabel(0f, time(workout.start)), AxisLabel(1f, time(workout.end))),
                                    description = stringResource(R.string.label_heart_rate),
                                )
                            }
                        }
                    }
                }
                if (onDeleted != null) {
                    item(key = "delete") {
                        val error = MaterialTheme.colorScheme.error
                        NavRow(stringResource(R.string.button_delete), spec, onClick = { asking = true }, icon = R.drawable.ic_delete, iconTint = error, labelColor = error)
                    }
                }
            }
        }
    }
    AlertDialog(
        visible = asking,
        onDismissRequest = { asking = false },
        icon = { Icon(painterResource(R.drawable.ic_delete), contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        title = { Text(stringResource(R.string.title_delete_workout), textAlign = TextAlign.Center) },
        text = { Text(stringResource(R.string.msg_delete_workout, stringResource(R.string.value_join, name, start)), textAlign = TextAlign.Center) },
        confirmButton = {
            AlertDialogDefaults.ConfirmButton(
                onClick = {
                    asking = false
                    scope.launch {
                        try {
                            store.database.workouts().delete(id)
                            deleted = true
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // No room left, for one (review: it ended the app)
                            Log.w("Health", "Workout not deleted: ${e.javaClass.simpleName}")
                            failed = true
                        }
                    }
                },
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
            )
        },
        dismissButton = { AlertDialogDefaults.DismissButton(onClick = { asking = false }) },
    )
    SuccessPopup(deleted, stringResource(R.string.label_deleted)) {
        deleted = false
        onDeleted?.invoke()
    }
    FailureSign(failed) { failed = false }
}

/** What stands in the list without a surface of its own leaves it at the edges as the rows do, instead of being covered by them. */
private fun Modifier.plain(scope: TransformingLazyColumnItemScope, spec: TransformationSpec): Modifier =
    fillMaxWidth().transformedHeight(scope, spec).graphicsLayer { with(scope) { with(spec) { applyContainerTransformation(scrollProgress) } } }

/** What a strength training came to beside its goal, under its time (design SPEC §4.7, "The summaries"). */
@Composable
private fun goal(workout: Workout, sets: List<WorkoutSet>): List<String> = when (val plan = Plan.of(workout.plan)) {
    Plan.Free -> listOf(stringResource(R.string.value_sets, sets.size), stringResource(R.string.label_no_goal))
    is Plan.Lasting -> {
        val goal = length((plan.ms / 60_000).toInt())
        val over = ((workout.active - plan.ms) / 60_000).toInt()
        listOf(
            stringResource(R.string.value_sets, sets.size),
            when {
                workout.active < plan.ms -> stringResource(R.string.label_goal, goal)
                over == 0 -> stringResource(R.string.value_goal_reached, goal)
                else -> stringResource(R.string.value_goal_over, goal, Format.together(length(over)))
            },
        )
    }
    is Plan.Counted -> {
        val made = sets.sumOf { it.until - it.start }
        // Between the sets; what came after the last one is neither
        val rests = sets.zipWithNext { before, next -> (next.start - before.until).coerceAtLeast(0) }.sum()
        listOf(
            stringResource(R.string.value_exercises_sets, (sets.size + plan.sets - 1) / plan.sets, sets.size),
            stringResource(R.string.value_sets_and_waits, Format.together(duration(made)), Format.together(duration(rests))),
        )
    }
}

/** A strength training's parts with what each came to: the exercises of a goal of sets, their rests between included, else every set. */
@Composable
private fun parts(workout: Workout, sets: List<WorkoutSet>): List<Pair<String, String>> {
    fun seconds(from: WorkoutSet, until: WorkoutSet) = ((until.until - from.start) / 1000).toInt()
    val plan = Plan.of(workout.plan)
    if (plan !is Plan.Counted) return sets.map { stringResource(R.string.label_set, it.number) to rest(seconds(it, it)) }
    return sets.chunked(plan.sets).mapIndexed { index, of ->
        val time = Format.together(rest(seconds(of.first(), of.last())))
        stringResource(R.string.label_exercise, index + 1) to stringResource(R.string.value_join, Format.together(pluralStringResource(R.plurals.count_sets, of.size, of.size)), time)
    }
}

/** For how many seconds the ended workout [session] can still be gone on with; null when it can't. */
@Composable
private fun secondsLeft(session: Session?): Int? {
    val until = session?.takeIf { it.phase == Phase.ENDED }?.savedAt ?: return null
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(until) {
        while (now < until) {
            now = SystemClock.elapsedRealtime()
            delay((until - now - 1).mod(1000L) + 1)
        }
    }
    return ((until - now + 999) / 1000).toInt().takeIf { it > 0 }
}

/** The summary's rows (design SPEC §4.6). */
private enum class Row {
    PACE, ENERGY, HEART, STEPS, CLIMB, FLOORS;

    fun has(kind: WorkoutKind, workout: Workout): Boolean = when (this) {
        PACE -> kind.hasDistance && workout.distance > 0
        ENERGY -> true
        HEART -> workout.averageHeart > 0
        STEPS -> workout.steps > 0
        CLIMB -> kind.climbs && workout.climbed >= Floors.LEAST_CLIMB_MM
        FLOORS -> kind.floors && Floors.of(workout.climbed) > 0
    }

    fun label(kind: WorkoutKind): Int = when (this) {
        PACE -> if (kind.bySpeed) R.string.label_speed else R.string.label_pace
        ENERGY -> R.string.label_energy
        HEART -> R.string.label_heart_rate
        STEPS -> R.string.label_steps
        CLIMB -> R.string.label_elevation_gain
        FLOORS -> R.string.label_floors
    }

    fun icon(kind: WorkoutKind): Pair<Int, Int> = when (this) {
        PACE -> (if (kind.bySpeed) R.drawable.ic_speed else R.drawable.ic_avg_pace) to R.color.health_distance
        ENERGY -> R.drawable.ic_local_fire_department to R.color.health_energy
        HEART -> R.drawable.ic_favorite to R.color.health_heart
        STEPS -> R.drawable.ic_footprint to R.color.health_steps
        CLIMB -> R.drawable.ic_elevation to R.color.health_distance
        FLOORS -> R.drawable.ic_floor to R.color.health_floors
    }

    @Composable
    fun value(kind: WorkoutKind, workout: Workout, locale: Locale): String = when (this) {
        PACE -> {
            // Where GPS was turned off for the battery, that of the time with it
            val time = workout.measured ?: workout.active
            val average = if (time > 0) (workout.distance * 1000 / time).toInt() else 0
            fun said(speed: Int): String? = if (kind.bySpeed) Format.together(Format.speedParts(speed, locale).let { "${it.first} ${it.second}" }) else Format.pace(speed, locale)
            val best = workout.fastest.takeIf { it > average }?.let { said(it) }
            val mean = said(average)
            // A workout shorter than a full minute has no fastest one
            when {
                mean == null -> best ?: "–"
                best == null -> stringResource(R.string.label_average, mean)
                else -> stringResource(R.string.value_avg_best, mean, best)
            }
        }
        ENERGY -> Format.kcal(workout.energy, locale, stringResource(R.string.unit_kcal))
        HEART -> if (workout.highestHeart > 0) {
            stringResource(R.string.value_avg_max, Format.number(workout.averageHeart, locale), Format.number(workout.highestHeart, locale))
        } else {
            stringResource(R.string.label_average, Format.number(workout.averageHeart, locale))
        }
        STEPS -> Format.number(workout.steps, locale)
        CLIMB -> Format.climbParts(workout.climbed, locale).let { Format.together("${it.first} ${it.second}") }
        FLOORS -> Format.number(Floors.of(workout.climbed), locale)
    }
}

/** The route's shape, no map (design SPEC §4.6): a line in Trening's color, its start a dot. */
@Composable
private fun RouteShape(route: List<Pair<Float, Float>>) {
    val line = colorResource(R.color.workout_accent)
    val dot = MaterialTheme.colorScheme.onSurface
    Canvas(Modifier.size(ROUTE)) {
        val edge = ROUTE_DOT.toPx()
        fun at(point: Pair<Float, Float>) = Offset(edge + point.first * (size.width - 2 * edge), edge + point.second * (size.height - 2 * edge))
        val path = Path()
        route.forEachIndexed { index, point -> at(point).let { if (index == 0) path.moveTo(it.x, it.y) else path.lineTo(it.x, it.y) } }
        drawPath(path, line, style = Stroke(ROUTE_LINE.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(dot, ROUTE_DOT.toPx(), at(route.first()))
    }
}

/** "Historia" (design SPEC §4.6): what this week came to, then every workout, the latest first. */
@Composable
fun HistoryScreen(workouts: List<Workout>, moment: Moment, onOpen: (Long) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val accent = colorResource(R.color.workout_accent)
    val week = remember(workouts, moment.day, moment.zone, locale) {
        val first = LocalDate.ofEpochDay(moment.day).with(TemporalAdjusters.previousOrSame(WeekFields.of(locale).firstDayOfWeek)).atStartOfDay(moment.zone).toInstant().toEpochMilli()
        workouts.filter { it.start >= first }
    }
    HealthList(stringResource(R.string.button_history)) { spec ->
        item(key = "week") {
            StaticLine(if (workouts.isEmpty()) stringResource(R.string.label_no_workouts) else stringResource(R.string.label_this_week, totals(week, locale)), spec)
        }
        items(workouts.size, key = { workouts[it].id }) { index ->
            val workout = workouts[index]
            val kind = WorkoutKind.of(workout.kind)
            val what = if (kind.hasDistance && workout.distance > 0) Format.way(workout.distance, locale) else duration(workout.active)
            NavRow(
                stringResource(kind.label),
                spec,
                onClick = { onOpen(workout.id) },
                // "dziś" begins the line here
                value = onDay(workout.start, what, locale).replaceFirstChar { it.titlecase(locale) },
                icon = kind.icon,
                iconTint = accent,
            )
        }
    }
}

/** "4 treningi, 4 godz. 10 min, 18,3 km". */
@Composable
private fun totals(workouts: List<Workout>, locale: Locale): String {
    val count = Format.together(pluralStringResource(R.plurals.count_workouts, workouts.size, workouts.size))
    if (workouts.isEmpty()) return count
    val time = stringResource(R.string.value_join, count, Format.together(duration(workouts.sumOf { it.active })))
    val way = workouts.filter { WorkoutKind.of(it.kind).hasDistance }.sumOf { it.distance }
    return if (way > 0) stringResource(R.string.value_join, time, Format.together(Format.distance(way, locale))) else time
}

/** A length of time in words: "52 min", "1 godz. 10 min"; under a minute "40 s". */
@Composable
private fun duration(ms: Long): String {
    val minutes = (ms / 60_000).toInt()
    return when {
        minutes >= 60 -> stringResource(R.string.duration_h_min, minutes / 60, minutes % 60)
        minutes > 0 -> stringResource(R.string.unit_minutes, minutes)
        else -> stringResource(R.string.duration_s, (ms / 1000).toInt())
    }
}

private val ROUTE = 68.dp
private val ROUTE_LINE = 3.dp
private val ROUTE_DOT = 4.dp
