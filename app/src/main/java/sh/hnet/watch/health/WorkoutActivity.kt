package sh.hnet.watch.health

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import sh.hnet.watch.health.ui.HealthTheme
import sh.hnet.watch.health.ui.SetsNumber
import sh.hnet.watch.health.workout.Phase
import sh.hnet.watch.health.workout.Session
import sh.hnet.watch.health.workout.StrengthChoice

/**
 * Trening (design SPEC §4): beginning a workout, following it, and what it came to. The workout itself doesn't need
 * this screen: it runs in the process ([sh.hnet.watch.health.workout.Workouts]), and whoever opens Trening while
 * there is one is taken to it.
 */
class WorkoutActivity : ComponentActivity() {
    private val navigation: WorkoutNavigation by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as HealthApplication
        setContent {
            HealthTheme { WorkoutNav(navigation, app, onFinish = ::finish) }
        }
        // Nothing is to cover a workout: Android's own mark for that, which the launcher keeps to with its previews of
        // notifications (owner's D156). The manifest has it too: by that the launcher knows this screen for one to
        // wake to while there is a workout
        lifecycleScope.launch {
            app.allWorkouts.filterNotNull().first().session.map { it != null && it.phase != Phase.ENDED }.distinctUntilChanged().collect { setImmersive(it) }
        }
    }

    /** Opened again – from the app list, the face, the notification: at the workout, or anew (owner's D126). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        navigation.startAnew((application as HealthApplication).workouts?.session?.value)
    }
}

/** Trening's screens: the back stack's keys. */
sealed interface WorkoutRoute {
    /** Whether a workout is begun from here, or from a page above it. */
    val begins: Boolean get() = this == Kinds || this == Strength || this == GoalTime || this == GoalSets

    data object Kinds : WorkoutRoute
    data object Countdown : WorkoutRoute

    /** The workout under way: while there is one, the only screen. */
    data object During : WorkoutRoute

    /** What the workout [id] came to; [kept]: opened from the history, where it can be deleted. */
    data class Summary(val id: Long, val kept: Boolean) : WorkoutRoute
    data object History : WorkoutRoute

    /** Trening's own settings. */
    data object Settings : WorkoutRoute

    /** The strength training's ways to begin, and what its goals are set to. */
    data object Strength : WorkoutRoute
    data object GoalTime : WorkoutRoute
    data object CustomTime : WorkoutRoute
    data object GoalSets : WorkoutRoute
    data class SetsOf(val number: SetsNumber) : WorkoutRoute
}

/** Trening's back stack, which follows the workout: kept while the activity is recreated for a configuration change. */
class WorkoutNavigation : ViewModel() {
    val backStack = mutableStateListOf<WorkoutRoute>()

    /** Counted up whenever Trening is opened again: the kinds are at their top then, as Zdrowie's lists ([Navigation.starts]). */
    var starts by mutableIntStateOf(0)
        private set

    /** What the strength training was last set to on its pages, before the profile has it; null: nothing since they were opened. */
    var strength by mutableStateOf<StrengthChoice?>(null)

    /** The workout has begun, runs, is over: its screen comes with it. Told of when its phase changes. */
    fun follow(session: Session?) {
        when (session?.phase) {
            // Over the page it was begun on: given up, the countdown leads back there
            Phase.COUNTDOWN -> {
                val from = backStack.filter { it.begins }
                show(*(from.ifEmpty { listOf(WorkoutRoute.Kinds) } + WorkoutRoute.Countdown).toTypedArray())
            }
            Phase.RUNNING, Phase.PAUSED -> show(WorkoutRoute.During)
            Phase.ENDED -> show(WorkoutRoute.Kinds, WorkoutRoute.Summary(session.id, kept = false))
            // Written down for good, or never begun: what else is open stays
            null -> when {
                backStack.isEmpty() || backStack.last() == WorkoutRoute.During -> show(WorkoutRoute.Kinds)
                backStack.last() == WorkoutRoute.Countdown -> if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) else show(WorkoutRoute.Kinds)
            }
        }
    }

    fun startAnew(session: Session?) {
        if (session == null) show(WorkoutRoute.Kinds) else follow(session)
        starts++
    }

    private fun show(vararg routes: WorkoutRoute) {
        if (backStack.toList() == routes.toList()) return
        backStack.clear()
        backStack.addAll(routes)
    }
}
