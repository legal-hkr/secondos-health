package sh.hnet.watch.health.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonColors
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.PickerGroup
import androidx.wear.compose.material3.PickerState
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.transformedHeight
import androidx.wear.compose.material3.rememberPickerState
import sh.hnet.watch.health.R
import sh.hnet.watch.health.workout.Plan
import sh.hnet.watch.health.workout.StrengthChoice

/**
 * "Trening siłowy" (design SPEC §4.7, board HR13): begun at once, with a time, or with so many sets – each goal with
 * what it was last set to.
 */
@Composable
fun StrengthScreen(choice: StrengthChoice, onStart: (Plan) -> Unit, onTime: () -> Unit, onSets: () -> Unit) {
    val accent = colorResource(R.color.workout_accent)
    HealthList(stringResource(R.string.kind_strength)) { spec ->
        item {
            Button(
                onClick = { onStart(Plan.Free) },
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = SurfaceTransformation(spec),
                colors = accentColors(),
                icon = { Icon(painterResource(R.drawable.ic_play_arrow), contentDescription = null) },
                label = { Text(stringResource(R.string.button_quick_start)) },
            )
        }
        item { NavRow(stringResource(R.string.title_goal_time), spec, onClick = onTime, value = length(choice.time), icon = R.drawable.ic_timer, iconTint = accent) }
        item { NavRow(stringResource(R.string.title_goal_sets), spec, onClick = onSets, value = described(choice), icon = R.drawable.ic_repeat, iconTint = accent, valueLines = 4) }
    }
}

/** "5 ćwiczeń po 4 serie, przerwy: 2 min, 1 min": the rest between the exercises first, as on the page where they are set. */
@Composable
private fun described(choice: StrengthChoice): String {
    val sets = stringResource(
        R.string.value_sets_goal,
        Format.together(pluralStringResource(R.plurals.count_exercises, choice.exercises, choice.exercises)),
        Format.together(pluralStringResource(R.plurals.count_sets_each, choice.sets, choice.sets)),
    )
    val rests = stringResource(R.string.value_waits, Format.together(rest(choice.betweenExercises)), Format.together(rest(choice.betweenSets)))
    return stringResource(R.string.value_join, sets, rests)
}

/** "Cel: czas": one of the usual times, or one's own; "Start" begins with it. */
@Composable
fun GoalTimeScreen(choice: StrengthChoice, onChoice: (StrengthChoice) -> Unit, onCustom: () -> Unit, onStart: (Plan) -> Unit) {
    HealthList(stringResource(R.string.title_goal_time), edgeButton = { StartButton { onStart(choice.lasting) } }) { spec ->
        for (minutes in StrengthChoice.TIMES) {
            item(key = minutes) { RadioRow(length(minutes), !choice.own && choice.minutes == minutes, { onChoice(choice.copy(minutes = minutes, own = false)) }, spec) }
        }
        item(key = "custom") { RadioRow(stringResource(R.string.option_custom), choice.own, onCustom, spec, value = choice.custom.takeIf { it > 0 }?.let { length(it) }) }
    }
}

/** One's own time: Wear's picker, the hours and the minutes by fives. */
@Composable
fun CustomTimeScreen(choice: StrengthChoice, onDone: (StrengthChoice) -> Unit) {
    val opening = remember { choice.custom.takeIf { it > 0 } ?: choice.minutes }
    val hours = rememberPickerState(initialNumberOfOptions = StrengthChoice.MOST_HOURS + 1, initiallySelectedIndex = opening / 60, shouldRepeatOptions = false)
    val minutes = rememberPickerState(initialNumberOfOptions = 60 / StrengthChoice.STEP_MINUTES, initiallySelectedIndex = opening % 60 / StrengthChoice.STEP_MINUTES)
    var column by remember { mutableIntStateOf(0) }
    val time by remember { derivedStateOf { hours.selectedOptionIndex * 60 + minutes.selectedOptionIndex * StrengthChoice.STEP_MINUTES } }
    val ofHours = stringResource(R.string.unit_hours_short)
    val ofMinutes = stringResource(R.string.unit_minutes_short)
    ScreenScaffold(modifier = Modifier.background(MaterialTheme.colorScheme.background), timeText = { HealthTimeText() }) { padding ->
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()), horizontalAlignment = Alignment.CenterHorizontally) {
                PickerGroup(modifier = Modifier.weight(1f).fillMaxWidth(), selectedPickerState = if (column == 0) hours else minutes, autoCenter = false) {
                    @Composable
                    fun Numbers(state: PickerState, index: Int, unit: String, value: (Int) -> String) = PickerGroupItem(
                        pickerState = state,
                        selected = column == index,
                        onSelected = { column = index },
                        modifier = Modifier.width(PICKER),
                        contentDescription = { "${value(state.selectedOptionIndex)} $unit" },
                    ) { option, selected ->
                        Text(
                            value(option),
                            style = MaterialTheme.typography.numeralSmall,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                    }
                    Numbers(hours, 0, ofHours) { it.toString() }
                    Numbers(minutes, 1, ofMinutes) { (it * StrengthChoice.STEP_MINUTES).toString().padStart(2, '0') }
                }
                Row {
                    for (unit in listOf(ofHours, ofMinutes)) {
                        Text(unit, Modifier.width(PICKER), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 1)
                    }
                }
                Spacer(Modifier.height(EDGE_BUTTON))
            }
            EdgeButton(
                onClick = { onDone(choice.copy(custom = time, own = true)) },
                modifier = Modifier.align(Alignment.BottomCenter),
                enabled = time > 0,
            ) { FittedText(stringResource(R.string.button_done)) }
        }
    }
}

/** The four numbers of a goal of sets. */
enum class SetsNumber(@StringRes val label: Int) {
    EXERCISES(R.string.label_exercises), SETS(R.string.label_sets_per_exercise), BETWEEN_EXERCISES(R.string.label_wait_between_exercises), BETWEEN_SETS(R.string.label_wait_between_sets);

    val step: Int get() = if (this == EXERCISES || this == SETS) 1 else StrengthChoice.REST_STEP

    /** Its values, by [step]. */
    val range: IntRange
        get() = when (this) {
            EXERCISES -> StrengthChoice.EXERCISES
            SETS -> StrengthChoice.SETS
            else -> StrengthChoice.RESTS
        }

    fun of(choice: StrengthChoice): Int = when (this) {
        EXERCISES -> choice.exercises
        SETS -> choice.sets
        BETWEEN_EXERCISES -> choice.betweenExercises
        BETWEEN_SETS -> choice.betweenSets
    }

    fun set(choice: StrengthChoice, value: Int): StrengthChoice = when (this) {
        EXERCISES -> choice.copy(exercises = value)
        SETS -> choice.copy(sets = value)
        BETWEEN_EXERCISES -> choice.copy(betweenExercises = value)
        BETWEEN_SETS -> choice.copy(betweenSets = value)
    }
}

/** "Cel: serie": its four numbers, each set in a stepper; "Start" begins with them. */
@Composable
fun GoalSetsScreen(choice: StrengthChoice, onNumber: (SetsNumber) -> Unit, onStart: (Plan) -> Unit) {
    HealthList(stringResource(R.string.title_goal_sets), edgeButton = { StartButton { onStart(choice.counted) } }) { spec ->
        for (number in SetsNumber.entries) {
            item(key = number) {
                val value = number.of(choice)
                NavRow(stringResource(number.label), spec, onClick = { onNumber(number) }, value = if (number.step == 1) value.toString() else rest(value))
            }
        }
    }
}

/** One of the four numbers, in the watch's stepper. */
@Composable
fun SetsNumberScreen(number: SetsNumber, choice: StrengthChoice, onDone: (StrengthChoice) -> Unit) {
    var value by remember { mutableIntStateOf(number.of(choice)) }
    val range = number.range
    val clock = stringResource(R.string.value_labelled, stringResource(R.string.title_wait), Format.clock(value * 1000L))
    StepperScreen(
        title = when (number) {
            SetsNumber.BETWEEN_EXERCISES -> stringResource(R.string.unit_between_exercises)
            SetsNumber.BETWEEN_SETS -> stringResource(R.string.unit_between_sets)
            else -> stringResource(number.label)
        },
        step = value / number.step,
        steps = range.first / number.step..range.last / number.step,
        value = if (number.step == 1) value.toString() else clock,
        onStep = { value = it * number.step },
        onDone = { onDone(number.set(choice, value)) },
        icon = when (number) {
            SetsNumber.EXERCISES -> R.drawable.ic_fitness_center
            SetsNumber.SETS -> R.drawable.ic_repeat
            else -> R.drawable.ic_timer
        },
        iconTint = colorResource(R.color.workout_accent),
    )
}

@Composable
private fun StartButton(onClick: () -> Unit) = EdgeButton(onClick = onClick, colors = accentColors()) { FittedText(stringResource(R.string.button_start)) }

/** What is a part of the workout is olive (design SPEC §1.4). */
@Composable
fun accentColors(): ButtonColors = colorResource(R.color.workout_accent_on).let {
    ButtonDefaults.buttonColors(containerColor = colorResource(R.color.workout_accent), contentColor = it, secondaryContentColor = it, iconColor = it)
}

/** A time of [minutes], in words: "30 min", "1 godz.", "1 godz. 15 min". */
@Composable
fun length(minutes: Int): String = when {
    minutes < 60 -> stringResource(R.string.unit_minutes, minutes)
    minutes % 60 == 0 -> pluralStringResource(R.plurals.unit_hours, minutes / 60, minutes / 60)
    else -> stringResource(R.string.duration_h_min, minutes / 60, minutes % 60)
}

/** A rest, or a set's time, of [seconds]: "45 s", "2 min", "1 min 30 s". */
@Composable
fun rest(seconds: Int): String = when {
    seconds < 60 -> stringResource(R.string.duration_s, seconds)
    seconds % 60 == 0 -> stringResource(R.string.unit_minutes, seconds / 60)
    else -> stringResource(R.string.duration_min_s, seconds / 60, seconds % 60)
}

private val PICKER = 64.dp

/** The room of an edge button, as Wear's default one has it. */
private val EDGE_BUTTON = 62.dp
