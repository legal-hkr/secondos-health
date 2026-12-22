package sh.hnet.watch.health

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.navigation3.rememberSwipeDismissableSceneStrategy
import kotlinx.coroutines.launch
import sh.hnet.watch.health.data.Energy
import sh.hnet.watch.health.profile.ProfileNumber
import sh.hnet.watch.health.ui.BiologicalSexScreen
import sh.hnet.watch.health.ui.BirthYearScreen
import sh.hnet.watch.health.ui.DayScreen
import sh.hnet.watch.health.ui.GoalsScreen
import sh.hnet.watch.health.ui.HealthTimeText
import sh.hnet.watch.health.ui.HeartIntervalScreen
import sh.hnet.watch.health.ui.HeartMeasuringScreen
import sh.hnet.watch.health.ui.HeartScreen
import sh.hnet.watch.health.ui.MeasureScreen
import sh.hnet.watch.health.ui.NumberScreen
import sh.hnet.watch.health.ui.PAGES
import sh.hnet.watch.health.ui.ProfileScreen
import sh.hnet.watch.health.ui.StepLengthScreen
import sh.hnet.watch.health.ui.rememberHeart
import sh.hnet.watch.health.ui.rememberMoment
import sh.hnet.watch.health.ui.rememberSendingToPhone
import sh.hnet.watch.health.ui.rememberSpans
import sh.hnet.watch.health.ui.rememberToday

/**
 * Health's navigation, as Settings': Back is a swipe to the right. Deeper screens are Wear's swipe-dismissable
 * scenes; the first one – three pages turned by a swipe – closes Health with a swipe of its own, from the left edge
 * of its first page ([DayScreen]).
 */
@Composable
fun HealthNav(navigation: Navigation, app: HealthApplication, onFinish: () -> Unit) {
    val backStack = navigation.backStack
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
    val heart = rememberHeart(store, moment)
    // Whether the steps go to the phone, for the settings' row: asked here, known by the time that screen opens
    val sending = rememberSendingToPhone()
    // Nothing before the day has been read: no "0" that turns into the day's steps a moment later
    if (today == null || spans == null || heart == null) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        return
    }
    // Which of the first screen's pages is shown: a new state, at the picture, whenever Zdrowie starts anew – opened
    // again (owner's D126), or everything deleted
    val starts = navigation.starts
    val pages = key(starts) { rememberPagerState(pageCount = { PAGES }) }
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
                // The first screen closes Zdrowie itself, from the screen's edge: its pages have the swipe everywhere else
                entry<Route.Day> {
                    // Everything deleted: Zdrowie opens on its empty day (SPEC §7.1), at the picture, the lists at their tops
                    DayScreen(pages, starts, today, heart, moment.hour, app, store, sending, ::go, onForgotten = navigation::startAnew, onFinish = onFinish)
                }
                entry<Route.Of> { route ->
                    // Only the energy's screen follows the minute: its total grows with the day
                    val resting = if (route.measure == Measure.ENERGY) Energy.restingSoFar(today.restingKcal, moment.minuteOfDay, moment.minutesInDay) else 0
                    MeasureScreen(today, spans, route.measure, resting)
                }
                entry<Route.Goals> { GoalsScreen(store, ::go) }
                entry<Route.Profile> { route -> ProfileScreen(store, ::go, onDone = if (route.first) ({ leave(route) }) else null) }
                entry<Route.Number> { route -> NumberScreen(app, store, route.number, onDone = { leave(route) }) }
                entry<Route.BirthYear> { route -> BirthYearScreen(app, store, onDone = { leave(route) }) }
                entry<Route.BiologicalSex> { route -> BiologicalSexScreen(app, store, onDone = { leave(route) }) }
                entry<Route.Heart> { HeartScreen(heart, onMeasure = { go(Route.HeartMeasuring) }) }
                entry<Route.HeartMeasuring> { route -> HeartMeasuringScreen(app.heartRate, onDone = { leave(route) }) }
                entry<Route.HeartInterval> { route -> HeartIntervalScreen(app, store, onDone = { leave(route) }) }
                entry<Route.StepLength> { StepLengthScreen(app, store) { go(Route.Number(ProfileNumber.STRIDE_MM)) } }
            },
        )
    }
}
