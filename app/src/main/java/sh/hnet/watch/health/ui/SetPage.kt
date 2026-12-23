package sh.hnet.watch.health.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import sh.hnet.watch.health.R
import sh.hnet.watch.health.workout.Plan
import sh.hnet.watch.health.workout.Sets
import sh.hnet.watch.health.workout.SetsNow

/** What the timer of the sets counts: the time itself, something waited for, or a time well past its goal. */
private enum class Tone { PLAIN, WAITING, LATE }

/** The page of the sets in words: the set on top, a small line, the timer – [said]: what a screen reader calls it, where the figures don't say it – and the line under it. */
private class SetFace(val title: String, val line: String, val timer: String, val under: String, val tone: Tone = Tone.PLAIN, val said: String? = null)

/** [sets] at [time] of the workout's own (design SPEC §4.7, boards HR14, HR15). What is left is counted in seconds begun, what has passed in seconds full: together they move with the workout's own seconds. */
@Composable
private fun face(sets: SetsNow, time: Long): SetFace {
    val number = stringResource(R.string.label_set, sets.number)
    val total = stringResource(R.string.label_total, Format.clock(time))
    return when (val plan = sets.plan) {
        Plan.Free -> SetFace(number, "", Format.clock(sets.set(time)), total)
        is Plan.Lasting -> {
            val set = Format.clock(sets.set(time))
            val goal = stringResource(R.string.label_goal, length((plan.ms / 60_000).toInt()))
            if (time < plan.ms) {
                SetFace(number, set, Format.clock(begun(plan.ms - time)), goal)
            } else {
                val over = Format.clock(time - plan.ms)
                SetFace(number, set, "+$over", goal, if (time >= plan.ms + Sets.LATE_MS) Tone.LATE else Tone.WAITING, stringResource(R.string.cd_over_goal, over))
            }
        }
        is Plan.Counted -> if (sets.allDone) {
            SetFace(stringResource(R.string.label_all_done), stringResource(R.string.value_exercises_sets, plan.exercises, plan.all), Format.clock(time), stringResource(R.string.label_total_plain))
        } else {
            val exercise = stringResource(R.string.label_exercise_of, sets.done / plan.sets + 1, plan.exercises)
            val set = stringResource(R.string.label_set_of, sets.done % plan.sets + 1, plan.sets)
            val rest = sets.rest(time)
            if (rest > 0) {
                val left = Format.clock(begun(rest))
                SetFace(exercise, set, "−$left", total, Tone.WAITING, stringResource(R.string.cd_countdown_to_set, left))
            } else {
                SetFace(exercise, set, Format.clock(sets.set(time)), total)
            }
        }
    }
}

/** [ms] in seconds, one that has begun counted whole. */
private fun begun(ms: Long): Long = (ms + 999) / 1000 * 1000

/**
 * The strength training's own page, its first: the set on top, the timer always in the same place, and one button –
 * [onSetDone]; every set of the plan done, it ends the workout ([onFinish]).
 */
@Composable
fun BoxScope.SetPage(sets: SetsNow, time: Long, onSetDone: () -> Unit, onFinish: () -> Unit) {
    val face = face(sets, time)
    val color = when (face.tone) {
        Tone.PLAIN -> MaterialTheme.colorScheme.onSurface
        Tone.WAITING -> colorResource(R.color.workout_wait)
        Tone.LATE -> MaterialTheme.colorScheme.error
    }
    Words(face, color)
    val done = sets.allDone
    EdgeButton(
        onClick = if (done) onFinish else onSetDone,
        modifier = Modifier.align(Alignment.BottomCenter),
        buttonSize = EdgeButtonSize.Small,
        colors = if (done) ButtonDefaults.buttonColors(containerColor = colorResource(R.color.workout_finish), contentColor = colorResource(R.color.workout_finish_on)) else accentColors(),
    ) { FittedText(stringResource(if (done) R.string.button_finish else R.string.button_set_done)) }
}

@Composable
private fun Words(face: SetFace, timer: Color) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Box(Modifier.fillMaxSize().padding(top = TOP, bottom = BOTTOM, start = SIDE, end = SIDE)) {
        Fitted(Modifier.fillMaxSize()) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(face.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                // Its place stays where there is nothing to say: the timer never moves
                Text(face.line, style = MaterialTheme.typography.bodyMedium, color = quiet, maxLines = 1)
                Text(
                    face.timer,
                    modifier = if (face.said != null) Modifier.semantics { contentDescription = face.said } else Modifier,
                    style = MaterialTheme.typography.numeralMedium,
                    color = timer,
                    maxLines = 1,
                )
                Text(face.under, style = MaterialTheme.typography.bodySmall, color = quiet, maxLines = 1)
            }
        }
    }
}

private val TOP = 42.dp
private val BOTTOM = 61.dp
private val SIDE = 16.dp
