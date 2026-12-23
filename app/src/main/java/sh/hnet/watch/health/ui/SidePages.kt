package sh.hnet.watch.health.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.wear.compose.foundation.pager.HorizontalPager
import androidx.wear.compose.foundation.pager.PagerDefaults
import androidx.wear.compose.foundation.pager.PagerState
import androidx.wear.compose.material3.AnimatedPage
import androidx.wear.compose.material3.HorizontalPageIndicator
import androidx.wear.compose.material3.PagerScaffoldDefaults
import androidx.wear.compose.material3.SwipeToDismissBox
import kotlinx.coroutines.delay

/**
 * A first screen of a few pages side by side, turned by a swipe: Zdrowie's ([DayScreen]), the workout's with the
 * music beside it ([WorkoutScreen]). Wear's own pager, its pages animated as the library's scaffold of pages has them
 * ([AnimatedPage]), with the dots that tell the pages ([PageDots]). The crown belongs to the page shown.
 *
 * **A swipe to the right is "back"**: on every page but the first it turns back a page, wherever it begins; on the
 * first it closes the app ([onFinish]), begun at the screen's left edge – what Wear's pagers do by default, by the
 * library's own rule of what begins there (`PagerDefaults.gestureInclusion`): the pager leaves those gestures alone,
 * and the dismissing box listens to no others. Left to listen to all, it took them from the pager: its touch slop is
 * smaller, so a slow drag anywhere on the first page was its own and turned no page (seen on the emulator). Not
 * `Modifier.edgeSwipeToDismiss`: at the edge it also swallows a swipe up or down, and the workout's pages, one above
 * the other, weren't turned there (review; seen on the emulator).
 */
@Composable
fun SidePages(pages: PagerState, onFinish: () -> Unit, key: ((Int) -> Any)? = null, page: @Composable (Int) -> Unit) {
    val edge = PagerDefaults.gestureInclusion(pages)
    // Whether the gesture under way is one that closes the app. Between gestures it is: the box must hear a gesture's
    // beginning to follow it, and is told at once when it isn't its own – as Wear's pager does it for itself
    var closing by remember { mutableStateOf(true) }
    val place = remember { mutableStateOf<LayoutCoordinates?>(null) }
    SwipeToDismissBox(onDismissed = onFinish, userSwipeEnabled = closing) { isBackground ->
        // Behind the screen while it's swiped away: nothing of the app
        if (isBackground) return@SwipeToDismissBox
        HorizontalPager(
            state = pages,
            modifier = Modifier
                .onPlaced { place.value = it }
                .pointerInput(edge) {
                    awaitEachGesture {
                        closing = true
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        closing = place.value?.let { edge.ignoreGestureStart(down.position, it) } == true
                    }
                },
            flingBehavior = pageFling(pages),
            gestureInclusion = edge,
            key = key,
        ) { index -> AnimatedPage(pageIndex = index, pagerState = pages) { page(index) } }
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

/** How long the dots stay once a page rests: as long as Wear's scaffolds keep theirs. */
private const val DOTS_REST_MS = 2000L
