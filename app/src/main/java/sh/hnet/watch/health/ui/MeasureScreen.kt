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
import sh.hnet.watch.health.data.Span
import sh.hnet.watch.health.data.reached
import sh.hnet.watch.health.profile.ProfileNumber
import sh.hnet.watch.health.profile.StrideSource
import java.util.Locale

/**
 * A measure's screen (design SPEC §3.3, board HK03): today's value – with its goal, where it has one –, today by the
 * hour, then seven days and thirty. The crown scrolls through. The screen takes no accent of its own (SPEC §1.4):
 * the measure's color is in the bars.
 */
@Composable
fun MeasureScreen(shown: Today, spans: Spans, measure: Measure) {
    val locale = LocalConfiguration.current.locales[0]
    val week = spans.week
    val month = spans.month
    val steps = measure == Measure.STEPS
    val color = colorResource(if (steps) R.color.health_steps else R.color.health_distance)
    val plain = MaterialTheme.colorScheme.outlineVariant
    val goal = if (steps) shown.goal.toFloat() else null
    fun value(day: Day): Float = if (steps) day.steps.toFloat() else day.distance.toFloat()
    // A measure with a goal tells the days that met theirs from the others; one without has no others
    fun barColor(day: Day) = if (!steps || day.reached) color else plain
    val weekTitle = stringResource(R.string.title_7_days)
    val monthTitle = stringResource(R.string.title_30_days)
    HealthList(stringResource(if (steps) R.string.label_steps else R.string.label_distance)) { spec ->
        item {
            Column(Modifier.listItem(this, spec), horizontalAlignment = Alignment.CenterHorizontally) {
                if (steps) {
                    Text(Format.number(shown.steps, locale), style = MaterialTheme.typography.numeralSmall, maxLines = 1)
                    Note(stringResource(R.string.label_goal, Format.number(shown.goal, locale)))
                } else {
                    val (number, unit) = Format.distanceParts(shown.distance, locale)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(number, modifier = Modifier.alignByBaseline(), style = MaterialTheme.typography.numeralSmall, maxLines = 1)
                        Text(unit, modifier = Modifier.alignByBaseline(), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    }
                }
            }
        }
        item {
            HourBars(
                values = shown.byHour.map { if (steps) it.steps.toFloat() else it.distance.toFloat() },
                colors = { color },
                labels = HOUR_MARKS.map { AxisLabel(it / HOUR_MARKS.last().toFloat(), Format.number(it, locale)) },
                description = stringResource(R.string.label_today),
                modifier = Modifier.listItem(this, spec),
            )
        }
        item { Title(weekTitle, spec) }
        item {
            HourBars(
                values = week.days.map(::value),
                colors = { barColor(week.days[it]) },
                labels = week.days.mapIndexed { index, day -> AxisLabel((index + 0.5f) / WEEK, Format.weekday(day.day, locale)) },
                description = description(weekTitle, week, steps),
                modifier = Modifier.listItem(this, spec),
                goal = goal,
                fill = 0.55f,
            )
        }
        // Nothing is said of days before the watch counted: on the first opening there are none
        if (steps && week.counted > 0) item { Line(pluralStringResource(R.plurals.label_goal_reached_days, week.counted, week.reached, week.counted), spec) }
        item { Title(monthTitle, spec) }
        if (month.counted > 0) item { Line(stringResource(R.string.label_average, average(month, steps, locale)), spec) }
        item {
            HourBars(
                values = month.days.map(::value),
                colors = { barColor(month.days[it]) },
                labels = listOf(AxisLabel(0f, Format.dayOfMonth(month.days.first().day, locale)), AxisLabel(1f, stringResource(R.string.date_today))),
                description = description(monthTitle, month, steps),
                modifier = Modifier.listItem(this, spec),
                goal = goal,
                fill = 0.5f,
            )
        }
        if (steps && month.counted > 0) item { Line(pluralStringResource(R.plurals.label_goal_reached_days, month.counted, month.reached, month.counted), spec) }
        // The way is worked out from a step length nobody measured or typed, and from a height nobody gave (SPEC §3.2)
        if (!steps && shown.profile.strideSource == StrideSource.HEIGHT && shown.profile[ProfileNumber.HEIGHT_CM] == 0) {
            item { StaticLine(stringResource(R.string.label_approximate), spec) }
        }
    }
}

@Composable
private fun description(title: String, span: Span, steps: Boolean): String =
    if (steps && span.counted > 0) pluralStringResource(R.plurals.cd_chart, span.counted, title, span.reached, span.counted) else title

private fun average(span: Span, steps: Boolean, locale: Locale): String = if (steps) Format.number(span.averageSteps, locale) else Format.distance(span.averageDistance, locale)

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
