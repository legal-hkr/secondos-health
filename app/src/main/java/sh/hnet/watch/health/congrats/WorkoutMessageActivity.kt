package sh.hnet.watch.health.congrats

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.AlertDialogDefaults
import androidx.wear.compose.material3.ConfirmationDialog
import androidx.wear.compose.material3.ConfirmationDialogDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import sh.hnet.watch.health.HealthApplication
import sh.hnet.watch.health.R
import sh.hnet.watch.health.WorkoutActivity
import sh.hnet.watch.health.ui.HealthTheme
import sh.hnet.watch.health.workout.Doubt
import sh.hnet.watch.health.workout.Motion
import sh.hnet.watch.health.workout.Question
import sh.hnet.watch.health.workout.Workouts

/**
 * What the workout under way has to say on the whole screen, over whatever is there: a question whether it still goes
 * on (design SPEC §4.6, board HR18), and that GPS is off for a low battery (§4.3, board HR19). What it says is read
 * from [Workouts], for as long as it is so: a question that is answered elsewhere, or no longer one, leaves by
 * itself. One that wasn't answered – the screen went off – is asked again at the next look.
 */
class WorkoutMessageActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as HealthApplication
        val workouts = app.workouts
        if (workouts == null) {
            finish()
            return
        }
        // The start may have waited its turn while the screen went off
        if (!app.congratulator.onScreen()) {
            app.congratulator.ofWorkoutWaits()
            finish()
            return
        }
        setContent {
            HealthTheme {
                Messages(workouts, onDone = ::finish) {
                    workouts.end()
                    // What it came to, with "Wznów" for whoever didn't mean it
                    startActivity(Intent(this, WorkoutActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        }
    }

    override fun onStop() {
        if (!isFinishing) {
            val app = application as HealthApplication
            if (app.workouts?.let { it.question.value ?: it.lowBattery.value } != null) app.congratulator.ofWorkoutWaits()
            finish()
        }
        super.onStop()
    }
}

/** One message after another, until there is none ([onDone]); the battery's first: it goes by itself. */
@Composable
private fun Messages(workouts: Workouts, onDone: () -> Unit, onEnd: () -> Unit) {
    val question by workouts.question.collectAsStateWithLifecycle()
    val low by workouts.lowBattery.collectAsStateWithLifecycle()
    // What is on the screen, until it has left it
    var shownLow by remember { mutableStateOf<Workouts.LowBattery?>(null) }
    var shown by remember { mutableStateOf<Question?>(null) }
    if (shownLow == null && shown == null) {
        shownLow = low
        if (shownLow == null) shown = question
    }
    val battery = shownLow
    val asked = shown
    when {
        battery != null -> LowBattery(battery) {
            workouts.lowBatterySeen()
            shownLow = null
        }
        asked != null -> Asked(asked, stands = question?.let { it.why == asked.why && it.since == asked.since } == true, onGoOn = workouts::goOn, onLeft = workouts::leaveIt, onEnd = onEnd) { shown = null }
        else -> LaunchedEffect(Unit) { onDone() }
    }
}

/** "Bateria: 10%", or what it is by then, and what becomes of the way without GPS. */
@Composable
private fun LowBattery(low: Workouts.LowBattery, onGone: () -> Unit) {
    var visible by remember { mutableStateOf(false) }
    val gone by rememberUpdatedState(onGone)
    LaunchedEffect(Unit) { visible = true }
    ConfirmationDialog(
        visible = visible,
        onDismissRequest = { visible = false },
        text = {
            Text(stringResource(R.string.label_battery_level, low.percent), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Text(
                stringResource(if (low.kind.motion == Motion.ON_FOOT) R.string.msg_gps_off_low_battery else R.string.msg_gps_off_no_steps),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        },
        colors = ConfirmationDialogDefaults.failureColors(iconColor = MaterialTheme.colorScheme.onErrorContainer, iconContainerColor = MaterialTheme.colorScheme.errorContainer),
        durationMillis = BATTERY_MS,
    ) {
        // Gone with the screen, it wasn't seen to its end: it is said again
        DisposableEffect(Unit) { onDispose { if (!visible) gone() } }
        Icon(painterResource(R.drawable.ic_battery_alert), contentDescription = null, modifier = Modifier.size(ConfirmationDialogDefaults.SmallIconSize))
    }
}

/**
 * The question; it leaves once it no longer [stands]. [onLeft]: it was sent away without an answer. [onGone] once it
 * is off the screen.
 */
@Composable
private fun Asked(question: Question, stands: Boolean, onGoOn: () -> Unit, onLeft: () -> Unit, onEnd: () -> Unit, onGone: () -> Unit) {
    var visible by remember { mutableStateOf(false) }
    val gone by rememberUpdatedState(onGone)
    LaunchedEffect(stands) { visible = stands }
    val paused = question.why == Doubt.PAUSED
    val minutes = remember(question) { question.minutes(SystemClock.elapsedRealtime()) }
    val goOn = stringResource(if (paused) R.string.button_resume else R.string.cd_continue)
    val end = stringResource(R.string.button_finish)
    AlertDialog(
        visible = visible,
        onDismissRequest = {
            visible = false
            onLeft()
        },
        icon = {
            DisposableEffect(Unit) { onDispose { gone() } }
            Box(Modifier.size(DISC).background(colorResource(R.color.workout_accent), CircleShape), contentAlignment = Alignment.Center) {
                Icon(painterResource(question.kind.icon), contentDescription = null, modifier = Modifier.size(ICON), tint = colorResource(R.color.workout_accent_on))
            }
        },
        title = { Text(stringResource(if (paused) R.string.title_resume_workout else R.string.title_continue_workout), textAlign = TextAlign.Center) },
        text = {
            Text(
                stringResource(
                    when (question.why) {
                        Doubt.CALM -> R.string.label_calm_hr_for
                        Doubt.STILL -> R.string.label_no_movement_for
                        Doubt.PAUSED -> R.string.label_paused_for
                    },
                    minutes,
                ),
                textAlign = TextAlign.Center,
            )
        },
        // The larger one of the two is the end (board HR18): the question is there because the workout may be over
        confirmButton = {
            AlertDialogDefaults.ConfirmButton(
                onClick = {
                    visible = false
                    onEnd()
                },
                modifier = Modifier.semantics { contentDescription = end },
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = colorResource(R.color.workout_finish), contentColor = colorResource(R.color.workout_finish_on)),
            ) { Icon(painterResource(R.drawable.ic_stop), contentDescription = null) }
        },
        dismissButton = {
            AlertDialogDefaults.DismissButton(
                onClick = {
                    visible = false
                    onGoOn()
                },
                modifier = Modifier.semantics { contentDescription = goOn },
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = colorResource(R.color.workout_accent), contentColor = colorResource(R.color.workout_accent_on)),
            ) { Icon(painterResource(R.drawable.ic_play_arrow), contentDescription = null) }
        },
    )
}

private const val BATTERY_MS = 3_000L
private val DISC = 44.dp
private val ICON = 24.dp
