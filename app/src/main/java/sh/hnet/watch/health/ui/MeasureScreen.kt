package sh.hnet.watch.health.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import sh.hnet.watch.health.Measure
import sh.hnet.watch.health.R
import sh.hnet.watch.health.data.Day
import sh.hnet.watch.health.data.Recorder
import sh.hnet.watch.health.data.Span
import sh.hnet.watch.health.data.moved
import sh.hnet.watch.health.data.reached
import sh.hnet.watch.health.profile.ProfileNumber
import sh.hnet.watch.health.profile.StrideSource

/**
 * A measure's screen (design SPEC §3.3, board HN03): today's value – with its goal, where it has one –, today by the
 * hour – for the hours on the move, which of the day's hours they were –, then seven days and thirty. The crown
 * scrolls through. The screen takes no accent of its own (SPEC §1.4): the measure's color is in the bars.
 */
@Composable
fun MeasureScreen(shown: Today, spans: Spans, measure: Measure) {
    val locale = LocalConfiguration.current.locales[0]
    val week = spans.week
    val month = spans.month
    val color = colorResource(
        when (measure) {
            Measure.STEPS -> R.color.health_steps
            Measure.DISTANCE -> R.color.health_distance
            Measure.MOVE -> R.color.health_move
        },
    )
    val plain = MaterialTheme.colorScheme.outlineVariant
    val track = MaterialTheme.colorScheme.surfaceContainerHigh
    // The goal of now, as the charts' dashed line; the way has none
    val goal = when (measure) {
        Measure.STEPS -> shown.goal.toFloat()
        Measure.DISTANCE -> null
        Measure.MOVE -> shown.hoursGoal.toFloat()
    }
    fun value(day: Day): Float = when (measure) {
        Measure.STEPS -> day.steps.toFloat()
        Measure.DISTANCE -> day.distance.toFloat()
        Measure.MOVE -> day.hours.toFloat()
    }
    // Whether the day met the goal it had; a measure without a goal has no such days
    fun met(day: Day): Boolean = when (measure) {
        Measure.STEPS -> day.reached
        Measure.DISTANCE -> true
        Measure.MOVE -> day.moved
    }
    fun met(span: Span): Int = if (measure == Measure.MOVE) span.moved else span.reached
    // A measure with a goal tells the days that met theirs from the others; one without has no others
    fun barColor(day: Day) = if (met(day)) color else plain
    val weekTitle = stringResource(R.string.title_7_days)
    val monthTitle = stringResource(R.string.title_30_days)
    val hourLabels = HOUR_MARKS.map { AxisLabel(it / HOUR_MARKS.last().toFloat(), Format.number(it, locale)) }
    val average = when (measure) {
        Measure.STEPS -> Format.number(month.averageSteps, locale)
        Measure.DISTANCE -> Format.distance(month.averageDistance, locale)
        Measure.MOVE -> pluralStringResource(R.plurals.unit_hours, month.averageHours, month.averageHours)
    }
    val title = when (measure) {
        Measure.STEPS -> R.string.label_steps
        Measure.DISTANCE -> R.string.label_distance
        Measure.MOVE -> R.string.label_on_the_move
    }
    HealthList(stringResource(title)) { spec ->
        item {
            Column(Modifier.listItem(this, spec), horizontalAlignment = Alignment.CenterHorizontally) {
                when (measure) {
                    Measure.STEPS -> {
                        Text(Format.number(shown.steps, locale), style = MaterialTheme.typography.numeralSmall, maxLines = 1)
                        Note(stringResource(R.string.label_goal, Format.number(shown.goal, locale)))
                    }
                    Measure.DISTANCE -> {
                        val (number, unit) = Format.distanceParts(shown.distance, locale)
                        Parts(number, unit)
                    }
                    Measure.MOVE -> {
                        Parts(Format.number(shown.hours.size, locale), stringResource(R.string.unit_hours_short))
                        Note(stringResource(R.string.label_goal, Format.number(shown.hoursGoal, locale)))
                    }
                }
            }
        }
        item {
            if (measure == Measure.MOVE) {
                // The hours of the day in a row, those on the move lit: the only place that shows when they were
                // (SPEC §3.3, revision 4). The chart's own bars, all of one height
                HourBars(
                    values = List(Recorder.HOURS) { 1f },
                    colors = { if (it in shown.hours) color else track },
                    labels = hourLabels,
                    description = stringResource(R.string.label_today),
                    // The air the other measures' bars have above them: the strip stands where their feet do
                    modifier = Modifier.listItem(this, spec).padding(top = STRIP_ABOVE),
                    height = STRIP,
                )
            } else {
                HourBars(
                    values = shown.byHour.map { if (measure == Measure.STEPS) it.steps.toFloat() else it.distance.toFloat() },
                    colors = { color },
                    labels = hourLabels,
                    description = stringResource(R.string.label_today),
                    modifier = Modifier.listItem(this, spec),
                )
            }
        }
        item { Title(weekTitle, spec) }
        item {
            HourBars(
                values = week.days.map(::value),
                colors = { barColor(week.days[it]) },
                labels = week.days.mapIndexed { index, day -> AxisLabel((index + 0.5f) / WEEK, Format.weekday(day.day, locale)) },
                description = description(weekTitle, week.counted, met(week), goal != null),
                modifier = Modifier.listItem(this, spec),
                goal = goal,
                fill = 0.55f,
            )
        }
        // Nothing is said of days before the watch counted: on the first opening there are none
        if (goal != null && week.counted > 0) item { Line(pluralStringResource(R.plurals.label_goal_reached_days, week.counted, met(week), week.counted), spec) }
        item { Title(monthTitle, spec) }
        if (month.counted > 0) item { Line(stringResource(R.string.label_average, average), spec) }
        item {
            HourBars(
                values = month.days.map(::value),
                colors = { barColor(month.days[it]) },
                labels = listOf(AxisLabel(0f, Format.dayOfMonth(month.days.first().day, locale)), AxisLabel(1f, stringResource(R.string.date_today))),
                description = description(monthTitle, month.counted, met(month), goal != null),
                modifier = Modifier.listItem(this, spec),
                goal = goal,
                fill = 0.5f,
            )
        }
        if (goal != null && month.counted > 0) item { Line(pluralStringResource(R.plurals.label_goal_reached_days, month.counted, met(month), month.counted), spec) }
        // The way is worked out from a step length nobody measured or typed, and from a height nobody gave (SPEC §3.2)
        if (measure == Measure.DISTANCE && shown.profile.strideSource == StrideSource.HEIGHT && shown.profile[ProfileNumber.HEIGHT_CM] == 0) {
            item { StaticLine(stringResource(R.string.label_approximate), spec) }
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

/** A chart's title: a header within the list. */
@Composable
private fun TransformingLazyColumnItemScope.Title(text: String, spec: TransformationSpec) {
    ListHeader(modifier = Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
        Text(text, textAlign = TextAlign.Center, maxLines = 2)
    }
}

/**
 * A plain fact about a chart: "Cel osiągnięty: 4 z 7 dni". A size under the goal's line (the board draws them small),
 * and within the chart's width: the last of them ends the list, low on the round screen, where a line as wide as the
 * list would lose its ends. One too long for that breaks into even lines.
 */
@Composable
private fun TransformingLazyColumnItemScope.Line(text: String, spec: TransformationSpec) {
    Box(Modifier.listItem(this, spec).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.labelSmall.copy(lineBreak = LineBreak.Heading), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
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
