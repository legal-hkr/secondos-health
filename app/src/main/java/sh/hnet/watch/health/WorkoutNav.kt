package sh.hnet.watch.health

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import androidx.wear.compose.foundation.rememberSwipeToDismissBoxState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SwipeToDismissBox
import androidx.wear.compose.navigation3.rememberSwipeDismissableSceneStrategy
import java.time.Year
import kotlinx.coroutines.launch
import sh.hnet.watch.health.profile.ProfileNumber
import sh.hnet.watch.health.ui.CountdownScreen
import sh.hnet.watch.health.ui.CustomTimeScreen
import sh.hnet.watch.health.ui.GoalSetsScreen
import sh.hnet.watch.health.ui.GoalTimeScreen
import sh.hnet.watch.health.ui.HealthTimeText
import sh.hnet.watch.health.ui.HistoryScreen
import sh.hnet.watch.health.ui.KindsScreen
import sh.hnet.watch.health.ui.SetsNumberScreen
import sh.hnet.watch.health.ui.StrengthScreen
import sh.hnet.watch.health.ui.SummaryScreen
import sh.hnet.watch.health.ui.WorkoutScreen
import sh.hnet.watch.health.ui.WorkoutSettingsScreen
import sh.hnet.watch.health.ui.rememberMoment
import sh.hnet.watch.health.ui.rememberProfile
import sh.hnet.watch.health.workout.HeartZones
import sh.hnet.watch.health.workout.Phase
import sh.hnet.watch.health.workout.Plan
import sh.hnet.watch.health.workout.Session
import sh.hnet.watch.health.workout.StrengthChoice
import sh.hnet.watch.health.workout.WorkoutKind

/** Trening's navigation, as Zdrowie's ([HealthNav]): Back is a swipe to the right; the first screen – the kinds, or the workout under way, which runs on – closes Trening. */
@Composable
fun WorkoutNav(navigation: WorkoutNavigation, app: HealthApplication, onFinish: () -> Unit) {
    val backStack = navigation.backStack
    val opened by app.stores.collectAsStateWithLifecycle()
    val known by app.allWorkouts.collectAsStateWithLifecycle()
    val store = opened
    val workouts = known
    // Before the storage is open: black, for a moment
    if (store == null || workouts == null) {
        Black()
        return
    }
    val session by workouts.session.collectAsStateWithLifecycle()
    LaunchedEffect(session?.phase, session?.id) { navigation.follow(session) }
    // While this is on screen the workout is told anew every second
    LifecycleStartEffect(workouts) {
        workouts.watch()
        onStopOrDispose { workouts.unwatch() }
    }
    val moment = rememberMoment()
    val profile = rememberProfile(store)
    val recent by remember(store) { store.database.workouts().observeKinds(RECENT) }.collectAsStateWithLifecycle(initialValue = null)
    val all by remember(store) { store.database.workouts().observeAll() }.collectAsStateWithLifecycle(initialValue = null)
    val kinds = recent
    val history = all
    if (kinds == null || history == null || backStack.isEmpty()) {
        Black()
        return
    }
    fun go(route: WorkoutRoute) {
        if (backStack.lastOrNull() != route) backStack.add(route)
    }
    fun back() {
        // The countdown left is given up: nothing is recorded
        if (backStack.lastOrNull() == WorkoutRoute.Countdown) workouts.cancel()
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) else onFinish()
    }

    /** [route]'s own way of leaving: only while it is the screen on top. */
    fun leave(route: WorkoutRoute) {
        if (backStack.lastOrNull() == route) back()
    }
    val strength = navigation.strength ?: profile.strength
    fun choose(choice: StrengthChoice) {
        navigation.strength = choice
        app.scope.launch { store.profile.setStrength(choice) }
    }
    val startStrength = { plan: Plan -> workouts.begin(WorkoutKind.STRENGTH, plan) }
    AppScaffold(timeText = { HealthTimeText() }) {
        NavDisplay(
            backStack = backStack,
            onBack = { back() },
            sceneStrategies = listOf(rememberSwipeDismissableSceneStrategy()),
            entryProvider = entryProvider {
                entry<WorkoutRoute.Kinds> {
                    First(onFinish) { key(navigation.starts) {
                        KindsScreen(
                            kinds,
                            onKind = { if (it == WorkoutKind.STRENGTH) go(WorkoutRoute.Strength) else workouts.begin(it) },
                            onSettings = { go(WorkoutRoute.Settings) },
                            onHistory = { go(WorkoutRoute.History) },
                        )
                    } }
                }
                entry<WorkoutRoute.Settings> { WorkoutSettingsScreen(app, store) }
                entry<WorkoutRoute.Strength> { StrengthScreen(strength, startStrength, onTime = { go(WorkoutRoute.GoalTime) }, onSets = { go(WorkoutRoute.GoalSets) }) }
                entry<WorkoutRoute.GoalTime> { GoalTimeScreen(strength, ::choose, onCustom = { go(WorkoutRoute.CustomTime) }, startStrength) }
                entry<WorkoutRoute.CustomTime> { route ->
                    CustomTimeScreen(strength) {
                        choose(it)
                        leave(route)
                    }
                }
                entry<WorkoutRoute.GoalSets> { GoalSetsScreen(strength, onNumber = { go(WorkoutRoute.SetsOf(it)) }, startStrength) }
                entry<WorkoutRoute.SetsOf> { route ->
                    SetsNumberScreen(route.number, strength) {
                        choose(it)
                        leave(route)
                    }
                }
                entry<WorkoutRoute.Countdown> { route -> Lasting(session, { it.phase == Phase.COUNTDOWN }) { CountdownScreen(it, onCancel = { leave(route) }) } }
                entry<WorkoutRoute.During> {
                    First(onFinish) {
                        Lasting(session, { it.phase == Phase.RUNNING || it.phase == Phase.PAUSED }) {
                            WorkoutScreen(it, HeartZones.greatest(profile[ProfileNumber.BIRTH_YEAR].takeIf { year -> year > 0 }?.let { year -> Year.now().value - year }), workouts)
                        }
                    }
                }
                entry<WorkoutRoute.Summary> { route ->
                    SummaryScreen(
                        app,
                        store,
                        route.id,
                        session?.takeIf { it.id == route.id },
                        onDone = {
                            if (!route.kept) workouts.save()
                            leave(route)
                        },
                        onDeleted = if (route.kept) ({ leave(route) }) else null,
                    )
                }
                // The one just ended joins it once it can't be gone on with any more
                entry<WorkoutRoute.History> { HistoryScreen(history.filter { it.id != session?.id }, moment, onOpen = { go(WorkoutRoute.Summary(it, kept = true)) }) }
            },
        )
    }
}

/** A first screen, which nothing of Trening lies under: a swipe to the right closes Trening. */
@Composable
private fun First(onFinish: () -> Unit, content: @Composable () -> Unit) {
    SwipeToDismissBox(state = rememberSwipeToDismissBoxState(), onDismissed = onFinish) { isBackground -> if (!isBackground) content() }
}

/** [content] with the workout as it last was the screen's own ([its]): a screen on its way out shows what it showed, not the phase that took it away. */
@Composable
private fun Lasting(session: Session?, its: (Session) -> Boolean, content: @Composable (Session) -> Unit) {
    val last = remember { arrayOfNulls<Session>(1) }
    if (session != null && its(session)) last[0] = session
    last[0]?.let { content(it) } ?: Black()
}

@Composable
private fun Black() = Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))

/** How many of the kinds used last come first (design SPEC §4.1). */
private const val RECENT = 3
