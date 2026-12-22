package sh.hnet.watch.health.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.GestureInclusion
import androidx.wear.compose.foundation.SwipeToDismissBoxDefaults
import androidx.wear.compose.foundation.edgeSwipeToDismiss
import androidx.wear.compose.foundation.pager.HorizontalPager
import androidx.wear.compose.foundation.pager.PagerState
import androidx.wear.compose.foundation.rememberSwipeToDismissBoxState
import androidx.wear.compose.material3.AnimatedPage
import androidx.wear.compose.material3.HorizontalPageIndicator
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.PagerScaffoldDefaults
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SwipeToDismissBox
import java.time.Instant
import kotlinx.coroutines.delay
import sh.hnet.watch.health.HealthApplication
import sh.hnet.watch.health.Measure
import sh.hnet.watch.health.R
import sh.hnet.watch.health.Route
import sh.hnet.watch.health.data.Energy

/**
 * Zdrowie's first screen: three pages side by side, turned by a swipe – the day's picture, the day's measures, the
 * settings (owner, 21 Dec 2026; in place of the design's one list with the picture on top – SPEC §3.2 –, where the
 * picture could hardly be kept still: the lightest touch of the crown moved it a little). The picture's page has
 * nothing to scroll; the other two are lists as everywhere, and the crown belongs to the page shown.
 *
 * Wear's own pager, its pages animated as the library's scaffold of pages has them ([AnimatedPage]), with the dots
 * that tell the pages ([PageDots]).
 *
 * **A swipe to the right is "back"**: on the second and third page it turns back a page, wherever it begins; on the
 * picture it closes Zdrowie ([onFinish]), begun at the screen's left edge – what Wear's pagers do by default. Done
 * the library's way for pages turned sideways (`Modifier.edgeSwipeToDismiss`, its zone there only on the picture): the
 * dismissing box doesn't listen for the swipe itself – its touch slop is smaller than the pager's, so a slow drag
 * anywhere on the picture was its own and turned no page (seen on the emulator) –, the pager has every gesture and
 * hands the box those that begin at the edge and go right.
 *
 * [pages]: which page is shown, kept by the navigation – a new state, at the picture, whenever Zdrowie starts anew
 * (opened again, or everything deleted). [starts]: how often it has: the pages are new ones after each, their lists
 * at the top again. [hour]: the hour of the clock it is; not the minute, which would have the screen worked out anew
 * every minute.
 */
@Composable
fun DayScreen(
    pages: PagerState,
    starts: Int,
    today: Today,
    heart: HeartShown,
    hour: Int,
    app: HealthApplication,
    store: HealthApplication.Store,
    sending: Boolean?,
    go: (Route) -> Unit,
    onForgotten: () -> Unit,
    onFinish: () -> Unit,
) {
    val dismissing = rememberSwipeToDismissBoxState()
    SwipeToDismissBox(state = dismissing, onDismissed = onFinish, userSwipeEnabled = false) { isBackground ->
        // Behind the screen while it's swiped away: nothing of Zdrowie
        if (isBackground) return@SwipeToDismissBox
        // The edge that closes Zdrowie is the picture's: on the other pages the zone has no width. The modifier itself
        // stays where it is – taken off, it took a page's settling with it, which runs in the scope of the nested
        // scrolling above the pager: the pages came to rest half-way (seen on the emulator)
        val edge = if (pages.settledPage == PAGE_PICTURE) SwipeToDismissBoxDefaults.EdgeWidth else 0.dp
        HorizontalPager(
            state = pages,
            modifier = Modifier.edgeSwipeToDismiss(dismissing, edge),
            flingBehavior = pageFling(pages),
            gestureInclusion = EVERY_GESTURE,
            key = { starts * PAGES + it },
        ) { page ->
            AnimatedPage(pageIndex = page, pagerState = pages) {
                when (page) {
                    PAGE_PICTURE -> PicturePage(today, hour)
                    PAGE_MEASURES -> MeasuresPage(today, heart, go)
                    else -> SettingsScreen(app, store, sending, go, onForgotten)
                }
            }
        }
        PageDots(pages, Modifier.align(Alignment.BottomCenter))
    }
}

/**
 * The dots that tell the pages: there when the screen appears and while a page is turned, gone after a moment at
 * rest – they would lie over the picture's ring. As `HorizontalPagerScaffold` has them with its fading indicator,
 * but for a page's list being scrolled, which shows them there too.
 * That scaffold itself isn't used: in Wear Compose 1.7 it joins the app's scaffold after the shown page's own
 * `ScreenScaffold` whenever the two appear together – on the way back from a screen that a list page opened –, and
 * the time then stays over that page's list instead of scrolling away with it (review; seen on the emulator).
 */
@Composable
private fun PageDots(pages: PagerState, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(true) }
    // Between two pages. Not the pager's own "scroll in progress": that is also true while a page's list is scrolled
    // (seen on the emulator), and the dots would lie over the list's last rows
    val turning by remember(pages) { derivedStateOf { pages.currentPageOffsetFraction != 0f } }
    LaunchedEffect(turning) {
        if (!turning) delay(DOTS_REST_MS)
        shown = turning
    }
    val alpha = animateFloatAsState(if (shown) 1f else 0f, PagerScaffoldDefaults.FadeOutAnimationSpec, label = "dots")
    Box(modifier.graphicsLayer { this.alpha = alpha.value }) { HorizontalPageIndicator(pages) }
}

/** The pager takes every gesture, its first page's left edge too: the edge is told apart by `edgeSwipeToDismiss`, which needs the pager's own scrolling to do it. */
private val EVERY_GESTURE = object : GestureInclusion {
    override fun ignoreGestureStart(offset: Offset, layoutCoordinates: LayoutCoordinates): Boolean = false
}

/** The day's picture filling the screen (design SPEC §3.1): the app's face, so without the time. */
@Composable
private fun PicturePage(today: Today, hour: Int) {
    val locale = LocalConfiguration.current.locales[0]
    val steps = Format.number(today.steps, locale)
    val energy = Format.number(Energy.kcal(today.energy), locale)
    val hours = pluralStringResource(R.plurals.unit_hours, today.hours.size, today.hours.size)
    ScreenScaffold(timeText = {}) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
            DayDial(
                progress = if (today.goal > 0) today.steps.toFloat() / today.goal else 0f,
                energyProgress = if (today.energyGoal > 0) today.energy.toFloat() / (today.energyGoal * Energy.CAL_PER_KCAL) else 0f,
                segments = today.hoursGoal,
                hours = today.hours.size,
                onTheWay = today.onTheWay(hour),
                description = stringResource(
                    R.string.cd_day_dial,
                    steps,
                    Format.number(today.goal, locale),
                    energy,
                    Format.number(today.energyGoal, locale),
                    hours,
                    Format.number(today.hoursGoal, locale),
                ),
                modifier = Modifier.size(DIAL),
                bloom = today.allReached,
            ) {
                DayNumbers(steps, stringResource(R.string.unit_steps), energy, hours)
            }
        }
    }
}

/** The day's measures (design SPEC §3.2), each a row with its value and, where it has one, its goal; a row opens the measure's own screen. */
@Composable
private fun MeasuresPage(today: Today, heart: HeartShown, go: (Route) -> Unit) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val hours = pluralStringResource(R.plurals.unit_hours, today.hours.size, today.hours.size)
    val unit = stringResource(R.string.unit_kcal)
    HealthList(stringResource(R.string.label_today)) { spec ->
        item {
            NavRow(
                label = stringResource(R.string.label_steps),
                spec = spec,
                onClick = { go(Route.Of(Measure.STEPS)) },
                value = stringResource(R.string.value_with_goal, Format.number(today.steps, locale), Format.number(today.goal, locale)),
                icon = R.drawable.ic_footprint,
                iconTint = colorResource(R.color.health_steps),
                valueLines = 3,
            )
        }
        item {
            NavRow(
                label = stringResource(R.string.label_distance),
                spec = spec,
                onClick = { go(Route.Of(Measure.DISTANCE)) },
                value = Format.distance(today.distance, locale),
                icon = R.drawable.ic_straighten,
                iconTint = colorResource(R.color.health_distance),
            )
        }
        item {
            NavRow(
                label = stringResource(R.string.label_energy),
                spec = spec,
                onClick = { go(Route.Of(Measure.ENERGY)) },
                value = stringResource(R.string.value_with_goal, Format.kcal(today.energy, locale, unit), Format.number(today.energyGoal, locale)),
                icon = R.drawable.ic_local_fire_department,
                iconTint = colorResource(R.color.health_energy),
                valueLines = 3,
            )
        }
        item {
            NavRow(
                label = stringResource(R.string.label_on_the_move),
                spec = spec,
                onClick = { go(Route.Of(Measure.MOVE)) },
                value = stringResource(R.string.value_with_goal, hours, Format.number(today.hoursGoal, locale)),
                icon = R.drawable.ic_directions_walk,
                iconTint = colorResource(R.color.health_move),
                valueLines = 3,
            )
        }
        item {
            // The latest of today, with its time; nothing before the day's first
            NavRow(
                label = stringResource(R.string.label_heart_rate),
                spec = spec,
                onClick = { go(Route.Heart) },
                value = heart.latest?.let {
                    val bpm = Format.together("${Format.number(it.bpm, locale)} ${stringResource(R.string.unit_bpm)}")
                    stringResource(R.string.value_join, bpm, Format.time(context, Instant.ofEpochSecond(it.at).atZone(heart.zone).toLocalTime()))
                },
                icon = R.drawable.ic_favorite,
                iconTint = colorResource(R.color.health_heart),
            )
        }
    }
}

/** The first screen's pages, in their order. */
const val PAGES = 3
private const val PAGE_PICTURE = 0
private const val PAGE_MEASURES = 1

/** How long the dots stay once a page rests: as long as Wear's scaffolds keep theirs. */
private const val DOTS_REST_MS = 2000L
