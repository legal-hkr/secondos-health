package sh.hnet.watch.health.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.pager.VerticalPager
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.wear.compose.material3.AnimatedPage
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.VerticalPagerScaffold
import sh.hnet.watch.health.Measure
import sh.hnet.watch.health.R
import sh.hnet.watch.health.data.Day
import sh.hnet.watch.health.data.Energy
import sh.hnet.watch.health.data.Recorder
import sh.hnet.watch.health.data.Span
import sh.hnet.watch.health.data.burned
import sh.hnet.watch.health.data.moved
import sh.hnet.watch.health.data.reached
import sh.hnet.watch.health.profile.ProfileNumber
import sh.hnet.watch.health.profile.StrideSource

/**
 * A measure's screen (design SPEC §3.3, board HN03): today's value – with its goal, where it has one – and today by
 * the hour – for the hours on the move, which of the day's hours they were –, then seven days, then thirty: three
 * pictures, one to a screen. The screen takes no accent of its own (SPEC §1.4): the measure's color is in the bars.
 * [restingSoFar]: what the body has used at rest since the day began, in calories – for the energy's total.
 */
@Composable
fun MeasureScreen(shown: Today, spans: Spans, measure: Measure, restingSoFar: Long = 0) {
    val locale = LocalConfiguration.current.locales[0]
    val week = spans.week
    val month = spans.month
    val color = colorResource(
        when (measure) {
            Measure.STEPS -> R.color.health_steps
            Measure.DISTANCE -> R.color.health_distance
            Measure.ENERGY -> R.color.health_energy
            Measure.MOVE -> R.color.health_move
        },
    )
    val plain = MaterialTheme.colorScheme.outlineVariant
    val track = MaterialTheme.colorScheme.surfaceContainerHigh
    // The goal of now, as the charts' dashed line; the way has none
    val goal = when (measure) {
        Measure.STEPS -> shown.goal.toFloat()
        Measure.DISTANCE -> null
        // The charts are in calories, as the days keep the energy
        Measure.ENERGY -> shown.energyGoal.toFloat() * Energy.CAL_PER_KCAL
        Measure.MOVE -> shown.hoursGoal.toFloat()
    }
    fun value(day: Day): Float = when (measure) {
        Measure.STEPS -> day.steps.toFloat()
        Measure.DISTANCE -> day.distance.toFloat()
        Measure.ENERGY -> day.energy.toFloat()
        Measure.MOVE -> day.hours.toFloat()
    }
    // Whether the day met the goal it had; a measure without a goal has no such days
    fun met(day: Day): Boolean = when (measure) {
        Measure.STEPS -> day.reached
        Measure.DISTANCE -> true
        Measure.ENERGY -> day.burned
        Measure.MOVE -> day.moved
    }
    fun met(span: Span): Int = when (measure) {
        Measure.ENERGY -> span.burned
        Measure.MOVE -> span.moved
        else -> span.reached
    }
    // A measure with a goal tells the days that met theirs from the others; one without has no others
    fun barColor(day: Day) = if (met(day)) color else plain
    val kcal = stringResource(R.string.unit_kcal)
    val weekTitle = stringResource(R.string.title_7_days)
    val monthTitle = stringResource(R.string.title_30_days)
    val hourLabels = HOUR_MARKS.map { AxisLabel(it / HOUR_MARKS.last().toFloat(), Format.number(it, locale)) }
    val average = when (measure) {
        Measure.STEPS -> Format.number(month.averageSteps, locale)
        Measure.DISTANCE -> Format.distance(month.averageDistance, locale)
        Measure.ENERGY -> Format.kcal(month.averageEnergy, locale, kcal)
        Measure.MOVE -> pluralStringResource(R.plurals.unit_hours, month.averageHours, month.averageHours)
    }
    val title = when (measure) {
        Measure.STEPS -> R.string.label_steps
        Measure.DISTANCE -> R.string.label_distance
        Measure.ENERGY -> R.string.label_energy
        Measure.MOVE -> R.string.label_on_the_move
    }
    // The way is worked out from a step length nobody measured or typed, and from a height nobody gave (SPEC §3.2);
    // the energy from a weight, an age or a sex nobody gave
    val approximate = when (measure) {
        Measure.DISTANCE -> shown.profile.strideSource == StrideSource.HEIGHT && shown.profile[ProfileNumber.HEIGHT_CM] == 0
        Measure.ENERGY -> !shown.profile.complete
        else -> false
    }
    val side = listPadding().calculateStartPadding(LocalLayoutDirection.current)
    val stops = rememberPagerState(pageCount = { STOPS })
    // Three pictures, each whole on the screen, turned with the crown or a swipe – today, seven days, thirty (owner,
    // 21 Dec 2026: the screen stops on each; before, it was one list to scroll through). Wear's own pager, which
    // stops the crown on each page and tells them apart with its dots
    VerticalPagerScaffold(pagerState = stops) {
        VerticalPager(state = stops, flingBehavior = pageFling(stops)) { stop ->
            AnimatedPage(pageIndex = stop, pagerState = stops) {
                ScreenScaffold(timeText = { HealthTimeText() }) {
                    Stop(side) {
                        when (stop) {
                            STOP_TODAY -> {
                                Heading(stringResource(title))
                                when (measure) {
                                    Measure.STEPS -> {
                                        Text(Format.number(shown.steps, locale), style = MaterialTheme.typography.numeralSmall, maxLines = 1)
                                        Note(stringResource(R.string.label_goal, Format.number(shown.goal, locale)))
                                    }
                                    Measure.DISTANCE -> {
                                        val (number, unit) = Format.distanceParts(shown.distance, locale)
                                        Parts(number, unit)
                                    }
                                    Measure.ENERGY -> {
                                        Parts(Format.number(Energy.kcal(shown.energy), locale), kcal)
                                        Note(stringResource(R.string.label_goal, Format.number(shown.energyGoal, locale)))
                                    }
                                    Measure.MOVE -> {
                                        Parts(Format.number(shown.hours.size, locale), stringResource(R.string.unit_hours_short))
                                        Note(stringResource(R.string.label_goal, Format.number(shown.hoursGoal, locale)))
                                    }
                                }
                                if (measure == Measure.MOVE) {
                                    // The hours of the day in a row, those on the move lit: the only place that shows when
                                    // they were (SPEC §3.3, revision 4). The chart's own bars, all of one height, with
                                    // the air the other measures' bars have above them
                                    HourBars(
                                        values = List(Recorder.HOURS) { 1f },
                                        colors = { if (it in shown.hours) color else track },
                                        labels = hourLabels,
                                        description = stringResource(R.string.label_today),
                                        modifier = Modifier.padding(top = STRIP_ABOVE),
                                        height = STRIP,
                                    )
                                } else {
                                    HourBars(
                                        values = shown.byHour.map {
                                            when (measure) {
                                                Measure.STEPS -> it.steps.toFloat()
                                                Measure.ENERGY -> it.energy.toFloat()
                                                else -> it.distance.toFloat()
                                            }
                                        },
                                        colors = { color },
                                        labels = hourLabels,
                                        description = stringResource(R.string.label_today),
                                    )
                                }
                                // With what the body has used at rest since the day began (SPEC §3.2: the total shows here only)
                                if (measure == Measure.ENERGY) Line(stringResource(R.string.label_total_energy, Format.number(Energy.kcal(shown.energy + restingSoFar), locale)))
                            }
                            STOP_WEEK -> {
                                Heading(weekTitle)
                                HourBars(
                                    values = week.days.map(::value),
                                    colors = { barColor(week.days[it]) },
                                    labels = week.days.mapIndexed { index, day -> AxisLabel((index + 0.5f) / WEEK, Format.weekday(day.day, locale)) },
                                    description = description(weekTitle, week.counted, met(week), goal != null),
                                    goal = goal,
                                    fill = 0.55f,
                                )
                                // Nothing is said of days before the watch counted: on the first opening there are none
                                if (goal != null && week.counted > 0) Line(pluralStringResource(R.plurals.label_goal_reached_days, week.counted, met(week), week.counted))
                            }
                            else -> {
                                Heading(monthTitle)
                                if (month.counted > 0) Line(stringResource(R.string.label_average, average))
                                HourBars(
                                    values = month.days.map(::value),
                                    colors = { barColor(month.days[it]) },
                                    labels = listOf(AxisLabel(0f, Format.dayOfMonth(month.days.first().day, locale)), AxisLabel(1f, stringResource(R.string.date_today))),
                                    description = description(monthTitle, month.counted, met(month), goal != null),
                                    goal = goal,
                                    fill = 0.5f,
                                )
                                if (goal != null && month.counted > 0) Line(pluralStringResource(R.plurals.label_goal_reached_days, month.counted, met(month), month.counted))
                                if (approximate) Line(stringResource(R.string.label_approximate))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * One of a measure's three pictures: its heading and what stands under it, in the middle of what the time leaves of
 * the screen, as wide as a list's rows. A picture too high for the screen – the largest font – is set smaller as a
 * whole until it fits: nothing of it is lost to the screen's edge, and there is nothing to scroll.
 */
@Composable
private fun Stop(side: Dp, content: @Composable ColumnScope.() -> Unit) {
    Layout(
        content = { Column(verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally, content = content) },
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(start = side, end = side, top = STOP_TOP, bottom = STOP_BOTTOM),
    ) { measurables, constraints ->
        val picture = measurables.single().measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
        val scale = if (picture.height > constraints.maxHeight) constraints.maxHeight.toFloat() / picture.height else 1f
        layout(constraints.maxWidth, constraints.maxHeight) {
            picture.placeWithLayer((constraints.maxWidth - picture.width) / 2, (constraints.maxHeight - picture.height) / 2) {
                scaleX = scale
                scaleY = scale
            }
        }
    }
}

/** What a chart of days is to a screen reader: its title, and with a goal the days that met it. */
@Composable
private fun description(title: String, counted: Int, met: Int, withGoal: Boolean): String =
    if (withGoal && counted > 0) pluralStringResource(R.plurals.cd_chart, counted, title, met, counted) else title

/** Today's value as a number and its unit, the unit smaller: "4,3 km", "4 godz.". */
@Composable
private fun Parts(number: String, unit: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(number, modifier = Modifier.alignByBaseline(), style = MaterialTheme.typography.numeralSmall, maxLines = 1)
        Text(unit, modifier = Modifier.alignByBaseline(), style = MaterialTheme.typography.titleMedium, maxLines = 1)
    }
}

/** A picture's title, as a list's header is written: the measure's name, "7 dni", "30 dni". */
@Composable
private fun Heading(text: String) {
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, maxLines = 1)
}

/**
 * A plain fact about a chart: "Cel osiągnięty: 4 z 7 dni". A size under the goal's line (the board draws them small),
 * and no wider than the round screen is where it stands ([LINE_WIDTH]): one too long for that breaks into even lines.
 */
@Composable
private fun Line(text: String) {
    Text(
        text,
        modifier = Modifier.widthIn(max = LINE_WIDTH),
        style = MaterialTheme.typography.labelSmall.copy(lineBreak = LineBreak.Heading),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

/** The goal under today's value (SPEC §3.3: `labelMedium`). */
@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
}

/** The hours named under today's chart, on their boundaries: the axis reads as the whole day (SPEC §3.3). */
private val HOUR_MARKS = listOf(0, 6, 12, 18, 24)

/** The height of the strip of hours on the move, and the room above it (board HN03). */
private val STRIP = 24.dp
private val STRIP_ABOVE = 24.dp

/** A measure's pictures, in their order. */
private const val STOPS = 3
private const val STOP_TODAY = 0
private const val STOP_WEEK = 1

/**
 * What a picture leaves free of the screen: the time above it, and under it the part where the round screen is too
 * narrow for a chart's axis.
 */
private val STOP_TOP = 22.dp
private val STOP_BOTTOM = 24.dp

/** How wide a line under a chart may be: it stands low on the round screen, where a wider one would lose its ends. */
private val LINE_WIDTH = 124.dp
