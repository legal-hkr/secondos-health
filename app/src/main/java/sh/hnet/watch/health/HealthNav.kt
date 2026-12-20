package sh.hnet.watch.health

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.entryProvider
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.navigation3.ui.NavDisplay
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SwipeToDismissBox
import androidx.wear.compose.navigation3.rememberSwipeDismissableSceneStrategy
import kotlinx.coroutines.launch
import sh.hnet.watch.health.profile.ProfileNumber
import sh.hnet.watch.health.ui.BiologicalSexScreen
import sh.hnet.watch.health.ui.BirthYearScreen
import sh.hnet.watch.health.ui.DayScreen
import sh.hnet.watch.health.ui.GoalsScreen
import sh.hnet.watch.health.ui.HealthTimeText
import sh.hnet.watch.health.ui.MeasureScreen
import sh.hnet.watch.health.ui.NumberScreen
import sh.hnet.watch.health.ui.ProfileScreen
import sh.hnet.watch.health.ui.SettingsScreen
import sh.hnet.watch.health.ui.StepLengthScreen
import sh.hnet.watch.health.ui.rememberMoment
import sh.hnet.watch.health.ui.rememberSendingToPhone
import sh.hnet.watch.health.ui.rememberSpans
import sh.hnet.watch.health.ui.rememberToday

/**
 * Health's navigation, as Settings': Back is a swipe to the right. Deeper screens are Wear's swipe-dismissable
 * scenes; the first one closes Health with its own swipe, what is below showing through the translucent window.
 */
@Composable
fun HealthNav(backStack: SnapshotStateList<Route>, app: HealthApplication, onFinish: () -> Unit) {
    val opened by app.stores.collectAsStateWithLifecycle()
    val store = opened
    // Before the storage is open, and before the first screen is known: black, for a moment
    if (store == null || backStack.isEmpty()) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        return
    }
    // The minute and the day the screens show, and the day's numbers: one clock and one reading for all of them
    val moment = rememberMoment()
    val today = rememberToday(store, moment)
    val spans = rememberSpans(store, moment)
    // Whether the steps go to the phone, for the settings' row: asked here, known by the time that screen opens
    val sending = rememberSendingToPhone()
    // Nothing before the day has been read: no "0" that turns into the day's steps a moment later
    if (today == null || spans == null) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        return
    }
    // The first screen's place in its list: here, so that deleting everything can send it back to the picture
    val dayList = rememberTransformingLazyColumnState()
    // A screen still takes taps while it leaves: a second tap opens nothing twice, and closes nothing further (review)
    fun go(route: Route) {
        if (backStack.lastOrNull() != route) backStack.add(route)
    }
    fun back() {
        val leaving = backStack.lastOrNull()
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) else onFinish()
        // The profile's first showing is over however it was left: it was asked once (SPEC §3.5)
        if (leaving == Route.Profile(first = true)) app.scope.launch { store.profile.setAsked() }
    }

    /** [route]'s own way of leaving ("Gotowe", a choice made): only while it is the screen on top. */
    fun leave(route: Route) {
        if (backStack.lastOrNull() == route) back()
    }
    AppScaffold(timeText = { HealthTimeText() }) {
        NavDisplay(
            backStack = backStack,
            onBack = { back() },
            sceneStrategies = listOf(rememberSwipeDismissableSceneStrategy()),
            entryProvider = entryProvider {
                entry<Route.Day> { Root(backStack, it, onFinish) { DayScreen(today, moment.hour, dayList, ::go) } }
                entry<Route.Of> { route -> Root(backStack, route, onFinish) { MeasureScreen(today, spans, route.measure) } }
                entry<Route.Settings> { Root(backStack, it, onFinish) { SettingsScreen(app, store, sending, ::go, onForgotten = {
                            // Zdrowie opens on its empty day (SPEC §7.1): the first screen, at the picture
                            while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
                            dayList.requestScrollToItem(0)
                        }) } }
                entry<Route.Goals> { Root(backStack, it, onFinish) { GoalsScreen(store, ::go) } }
                entry<Route.Profile> { route -> Root(backStack, route, onFinish) { ProfileScreen(store, ::go, onDone = if (route.first) ({ leave(route) }) else null) } }
                entry<Route.Number> { route -> Root(backStack, route, onFinish) { NumberScreen(app, store, route.number, onDone = { leave(route) }) } }
                entry<Route.BirthYear> { route -> Root(backStack, route, onFinish) { BirthYearScreen(app, store, onDone = { leave(route) }) } }
                entry<Route.BiologicalSex> { route -> Root(backStack, route, onFinish) { BiologicalSexScreen(app, store, onDone = { leave(route) }) } }
                entry<Route.StepLength> { Root(backStack, it, onFinish) { StepLengthScreen(app, store) { go(Route.Number(ProfileNumber.STRIDE_MM)) } } }
            },
        )
    }
}

/** The stack's first screen closes Health with a swipe of its own; the others are left to Wear's scenes. */
@Composable
private fun Root(backStack: List<Route>, route: Route, onFinish: () -> Unit, content: @Composable () -> Unit) {
    if (backStack.firstOrNull() != route) {
        content()
        return
    }
    SwipeToDismissBox(onDismissed = onFinish) { isBackground ->
        // Behind the first screen while it's swiped away: what is below, through the translucent window
        if (!isBackground) content()
    }
}
