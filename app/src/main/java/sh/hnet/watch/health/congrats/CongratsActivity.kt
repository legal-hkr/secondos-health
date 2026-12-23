package sh.hnet.watch.health.congrats

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.ConfirmationDialog
import androidx.wear.compose.material3.ConfirmationDialogDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import kotlinx.coroutines.delay
import sh.hnet.watch.health.HealthApplication
import sh.hnet.watch.health.R
import sh.hnet.watch.health.data.Congrats
import sh.hnet.watch.health.ui.DIAL
import sh.hnet.watch.health.ui.DayCelebration
import sh.hnet.watch.health.ui.DayDial
import sh.hnet.watch.health.ui.Fitted
import sh.hnet.watch.health.ui.HealthTheme
import sh.hnet.watch.health.ui.ScallopShape

/**
 * The moment of congratulation (design SPEC §3.4, board HN04): Wear's `ConfirmationDialog`, a couple of seconds long, shown
 * by the app itself over whatever is on screen (owner's D128). A tap anywhere sends it away with all that was to
 * follow; a swipe, as everywhere, sends away what is shown. The activity is only where the dialog stands: it draws
 * nothing of its own and ends with the last moment.
 *
 * It never waits for anyone: the screen going off ends it – the system's own "no history" doesn't, while the watch
 * sleeps, and the moment would play at the next wake, whenever that is (review). A moment nobody could see – the
 * screen went off before it came up – becomes the card, and waits as one reached with the screen off does.
 */
class CongratsActivity : ComponentActivity() {
    /** What is still to be shown; a goal reached while this is on screen joins the line. */
    private var moments by mutableStateOf(emptyList<Congrats.Moment>())
    private var goals by mutableStateOf(CongratsGoals(0, 0, 0))

    /** What is said of an hour on the move, if anything is. */
    private var hour by mutableStateOf<Congratulator.Hour?>(null)
    private var at = 0L

    /** No card in place of a moment that couldn't be shown: it is the night Zdrowie keeps quiet in. */
    private var quiet = false

    /** It has been in front: someone may have seen it. */
    private var seen = false

    private val congratulator get() = (application as HealthApplication).congratulator

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A congratulation is said once: not again by a screen put back together from what it was
        if (savedInstanceState != null || !take(intent)) {
            finish()
            return
        }
        // The start may have waited its turn while the screen went off
        if (!congratulator.onScreen()) {
            unseen()
            finish()
            return
        }
        congratulator.momentsCome()
        setContent {
            HealthTheme { CongratsScreen(moments, goals, hour, onDone = ::finish) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    override fun onResume() {
        super.onResume()
        seen = true
    }

    override fun onStop() {
        if (!isFinishing) {
            if (!seen) unseen()
            finish()
        }
        super.onStop()
    }

    override fun onDestroy() {
        congratulator.momentsGone()
        super.onDestroy()
    }

    /** Nobody could see it: what it was to say waits for the next look – the hour's own without another stir. */
    private fun unseen() {
        val said = hour
        val reached = moments.filter { it != said?.moment }
        if (!quiet && reached.isNotEmpty()) congratulator.later(reached, goals, at)
        if (said != null) congratulator.wait(said)
    }

    /** False when [intent] names no moment. */
    private fun take(intent: Intent): Boolean {
        val named = intent.getIntArrayExtra(MOMENTS)?.asList()?.mapNotNull { Congrats.Moment.entries.getOrNull(it) }.orEmpty()
        val said = intent.getIntExtra(HOUR, -1).let { Congrats.Moment.entries.getOrNull(it) }
            ?.let { Congratulator.Hour(it, intent.getLongExtra(HOUR_UNTIL, 0), intent.getIntExtra(HOUR_HOURS, 0), intent.getIntExtra(HOUR_GOAL, 0)) }
        val line = Congrats.line(named, said?.moment)
        if (line.isEmpty()) return false
        if (said != null) hour = said
        if (named.isNotEmpty()) {
            goals = CongratsGoals(intent.getIntExtra(STEPS, 0), intent.getIntExtra(ENERGY, 0), intent.getIntExtra(HOURS, 0))
            at = intent.getLongExtra(AT, System.currentTimeMillis())
            quiet = intent.getBooleanExtra(QUIET, false)
        }
        moments = moments + line
        return true
    }

    companion object {
        private const val MOMENTS = "moments"
        private const val STEPS = "steps"
        private const val ENERGY = "energy"
        private const val HOURS = "hours"
        private const val AT = "at"
        private const val QUIET = "quiet"
        private const val HOUR = "hour"
        private const val HOUR_UNTIL = "hour_until"
        private const val HOUR_HOURS = "hour_hours"
        private const val HOUR_GOAL = "hour_goal"

        /**
         * [moments] of goals – the day's were [goals], reached at [at], for the card this becomes if it can't be shown,
         * unless it is to stay [quiet] –, and what is said of an [hour] on the move.
         */
        fun intent(context: Context, moments: List<Congrats.Moment>, goals: CongratsGoals?, at: Long, hour: Congratulator.Hour?, quiet: Boolean): Intent = Intent(context, CongratsActivity::class.java)
            .putExtra(MOMENTS, IntArray(moments.size) { moments[it].ordinal })
            .putExtra(STEPS, goals?.steps ?: 0)
            .putExtra(ENERGY, goals?.energyKcal ?: 0)
            .putExtra(HOURS, goals?.hours ?: 0)
            .putExtra(AT, at)
            .putExtra(QUIET, quiet)
            .apply {
                if (hour != null) putExtra(HOUR, hour.moment.ordinal).putExtra(HOUR_UNTIL, hour.until).putExtra(HOUR_HOURS, hour.hours).putExtra(HOUR_GOAL, hour.goal)
            }
    }
}

/** [moments] one after another; [onDone] after the last, or after a tap. */
@Composable
private fun CongratsScreen(moments: List<Congrats.Moment>, goals: CongratsGoals, hour: Congratulator.Hour?, onDone: () -> Unit) {
    var index by remember { mutableIntStateOf(0) }
    val moment = moments.getOrNull(index)
    if (moment == null) {
        LaunchedEffect(Unit) { onDone() }
        return
    }
    // Each moment is its own dialog, with its own time: it comes and goes as dialogs do, and the next one comes once
    // it has gone
    key(index) {
        Moment(moment, onGone = { tapped -> if (tapped) onDone() else index++ }) {
            when (moment) {
                Congrats.Moment.ALL -> AllReached(goals)
                Congrats.Moment.TIME_TO_MOVE -> OfTheHour(moment, stringResource(R.string.notif_move_nudge_text), onDisc = false)
                Congrats.Moment.HOUR_COUNTED -> OfTheHour(moment, stringResource(R.string.notif_hour_counted_text, hour?.hours ?: 0, hour?.goal ?: 0), onDisc = true)
                else -> GoalReached(moment, goals)
            }
        }
    }
}

/**
 * One moment: Wear's confirmation dialog around [content], for its time. [onGone] once it has left the screen – its
 * time ran out, it was swiped away, or it was tapped (then with true) –, after the dialog's own way of leaving: the
 * dialog keeps what it shows until that is over, so what it shows is let go of exactly then.
 */
@Composable
private fun Moment(moment: Congrats.Moment, onGone: (tapped: Boolean) -> Unit, content: @Composable () -> Unit) {
    // Shown from the first frame on, so that the dialog comes in as dialogs do
    var visible by remember { mutableStateOf(false) }
    var tapped by remember { mutableStateOf(false) }
    val gone by rememberUpdatedState(onGone)
    LaunchedEffect(Unit) { visible = true }
    val shown: @Composable () -> Unit = {
        DisposableEffect(Unit) { onDispose { gone(tapped) } }
        content()
    }
    val tap = Modifier.clickable(interactionSource = null, indication = null) {
        tapped = true
        visible = false
    }
    // The dialog's own little container stays unseen: the picture is the content
    val colors = ConfirmationDialogDefaults.colors(iconContainerColor = Color.Transparent)
    if (moment == Congrats.Moment.ALL) {
        // The one that leaves its content the whole screen
        ConfirmationDialog(visible = visible, onDismissRequest = { visible = false }, curvedText = null, modifier = tap, colors = colors, durationMillis = ALL_MS, content = shown)
    } else {
        // The words stand under the shape as part of the one picture: shape and words are fitted to the screen
        // together, which the dialog's own slot for text doesn't do at the largest font
        ConfirmationDialog(visible = visible, onDismissRequest = { visible = false }, text = null, modifier = tap, colors = colors, durationMillis = duration(moment), content = shown)
    }
}

/** One goal: its icon on a shape of nine waves in its color, under it what was reached; one gentle haptic. */
@Composable
private fun GoalReached(moment: Congrats.Moment, goals: CongratsGoals) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val haptics = LocalHapticFeedback.current
    val (color, on) = when (moment) {
        Congrats.Moment.ENERGY -> colorResource(R.color.health_energy) to colorResource(R.color.health_energy_on)
        Congrats.Moment.MOVE -> colorResource(R.color.health_move) to colorResource(R.color.health_move_on)
        else -> colorResource(R.color.health_steps) to colorResource(R.color.health_steps_on)
    }
    val grown = remember { Animatable(0f) }
    val growing = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    LaunchedEffect(Unit) {
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        grown.animateTo(1f, growing)
    }
    Fitted(Modifier.fillMaxSize().padding(top = EDGE_TOP, bottom = EDGE_BOTTOM)) {
        // Said to whoever listens rather than looks, without breaking in on what is being said (SPEC §9)
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier
                    .size(SHAPE)
                    .graphicsLayer {
                        scaleX = grown.value
                        scaleY = grown.value
                    }
                    .background(color, GOAL_SHAPE),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(Congratulator.icon(moment)), contentDescription = null, modifier = Modifier.size(ICON), tint = on)
            }
            Spacer(Modifier.height(GAP))
            Text(stringResource(Congratulator.title(moment)), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground, textAlign = TextAlign.Center)
            Congratulator.target(context, moment, goals, locale)?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 1)
            }
        }
    }
}

/** How long a moment stays: the reminder asks for something in a whole sentence, and is given the time to be read. */
private fun duration(moment: Congrats.Moment): Long = when (moment) {
    Congrats.Moment.TIME_TO_MOVE -> REMINDER_MS
    Congrats.Moment.HOUR_COUNTED -> HOUR_MS
    else -> MOMENT_MS
}

/**
 * What is said of an hour on the move (design board HN16): the walker in the hours' sky – on a disc once the hour
 * counted – over the words, no ring; one gentle haptic.
 */
@Composable
private fun OfTheHour(moment: Congrats.Moment, text: String, onDisc: Boolean) {
    val haptics = LocalHapticFeedback.current
    val sky = colorResource(R.color.health_move)
    LaunchedEffect(Unit) { haptics.performHapticFeedback(HapticFeedbackType.Confirm) }
    // At the sides the dialog's own margin is enough: with more the words break sooner than on the board
    Fitted(Modifier.fillMaxSize().padding(vertical = EDGE_BOTTOM)) {
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(HOUR_PICTURE).background(if (onDisc) sky else Color.Transparent, CircleShape), contentAlignment = Alignment.Center) {
                Icon(
                    painterResource(Congratulator.icon(moment)),
                    contentDescription = null,
                    modifier = Modifier.size(if (onDisc) HOUR_ICON_ON_DISC else HOUR_ICON),
                    tint = if (onDisc) colorResource(R.color.health_move_on) else sky,
                )
            }
            Spacer(Modifier.height(GAP))
            Text(stringResource(Congratulator.title(moment)), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground, textAlign = TextAlign.Center)
            Spacer(Modifier.height(GAP / 2))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

/** The last of the three: the day's picture itself, closed and in bloom, with what is said inside the bloom; two haptics. */
@Composable
private fun AllReached(goals: CongratsGoals) {
    val haptics = LocalHapticFeedback.current
    val said = stringResource(R.string.congrats_all)
    // The dial is there before its bloom: the bloom grows in
    var bloom by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        bloom = true
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        delay(PULSE_MS)
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
    }
    // Everything is reached: both arcs and the ring are closed whatever the day's numbers are
    DayDial(
        progress = 1f,
        energyProgress = 1f,
        segments = goals.hours,
        hours = goals.hours,
        description = said,
        modifier = Modifier.size(DIAL).semantics { liveRegion = LiveRegionMode.Polite },
        bloom = bloom,
    ) {
        if (bloom) DayCelebration(said)
    }
}

/** About two seconds for a goal (SPEC §3.4); a little longer for all three, where there is a picture to take in. */
private const val MOMENT_MS = 2000L
private const val ALL_MS = 3000L
private const val REMINDER_MS = 4000L
private const val HOUR_MS = 3000L

/** Between the two haptics of all three. */
private const val PULSE_MS = 250L

// The design's measures (SPEC §3.4)
private val SHAPE = 128.dp
private val GOAL_SHAPE = ScallopShape(9)
private val ICON = 52.dp
private val GAP = 8.dp

// The hour's two (board HN16): the walker alone, or smaller on its disc
private val HOUR_PICTURE = 40.dp
private val HOUR_ICON = 36.dp
private val HOUR_ICON_ON_DISC = 24.dp

/** What the round screen leaves of itself to a picture with words at its lower end. */
private val EDGE_TOP = 8.dp
private val EDGE_BOTTOM = 14.dp
