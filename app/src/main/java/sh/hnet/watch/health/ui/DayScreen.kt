package sh.hnet.watch.health.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnState
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import sh.hnet.watch.health.Measure
import sh.hnet.watch.health.R
import sh.hnet.watch.health.Route

/**
 * Zdrowie's first screen (design SPEC §3.2, board HN01): the day's picture filling the screen – the app's face, so
 * without the time –, then the measures, each a row with its value, and "Ustawienia" at the end. The time is back
 * once the picture has scrolled away. [state]: the list's place, kept by the navigation, which sends it back to the
 * picture when everything was deleted. [hour]: the hour of the clock it is – not the minute, which would have the
 * screen worked out anew every minute for nothing.
 */
@Composable
fun DayScreen(today: Today, hour: Int, state: TransformingLazyColumnState, go: (Route) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val screen = LocalConfiguration.current.screenHeightDp.dp
    val direction = LocalLayoutDirection.current
    val spec = rememberTransformationSpec()
    // How much of the screen's height the picture still takes, from the top: 1 while it fills the screen, 0 once it has gone
    fun pictureLeft(): Float {
        val info = state.layoutInfo
        val picture = info.visibleItems.firstOrNull { it.index == 0 } ?: return if (info.visibleItems.isEmpty()) 1f else 0f
        return (picture.offset + picture.measuredHeight).toFloat() / info.viewportSize.height.coerceAtLeast(1)
    }
    val timeShown by remember(state) { derivedStateOf { pictureLeft() <= TIME_UNDER } }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val steps = Format.number(today.steps, locale)
        val goal = Format.number(today.goal, locale)
        val distance = Format.distance(today.distance, locale)
        val hours = pluralStringResource(R.plurals.unit_hours, today.hours.size, today.hours.size)
        val hoursGoal = Format.number(today.hoursGoal, locale)
        ScreenScaffold(
            scrollState = state,
            // The time as on every list – away while the list moves, back when it rests –, but not over the picture
            timeText = { AnimatedVisibility(visible = timeShown, enter = fadeIn(), exit = fadeOut()) { HealthTimeText() } },
            edgeButton = {
                EdgeButton(onClick = { go(Route.Settings) }, colors = ButtonDefaults.filledTonalButtonColors()) { FittedText(stringResource(R.string.button_settings)) }
            },
        ) { padding ->
            val side = padding.calculateStartPadding(direction)
            // The picture reaches the screen's edges: the list has no padding of its own above it or beside it, the rows bring theirs
            TransformingLazyColumn(state = state, contentPadding = PaddingValues(bottom = padding.calculateBottomPadding())) {
                item {
                    // Its last part fades as it leaves, as a list's rows do at the screen's edge: the time comes in over black
                    Box(Modifier.fillMaxWidth().height(screen).graphicsLayer { alpha = ((pictureLeft() - TIME_UNDER) / FADE).coerceIn(0f, 1f) }, contentAlignment = Alignment.Center) {
                        DayDial(
                            stepsText = steps,
                            stepsLabel = stringResource(R.string.unit_steps),
                            progress = if (today.goal > 0) today.steps.toFloat() / today.goal else 0f,
                            distance = distance,
                            // The hours in their shortest form: with "godz." the row doesn't fit the dial beside a distance with its unit
                            hoursText = pluralStringResource(R.plurals.unit_hours_dial, today.hours.size, today.hours.size),
                            segments = today.hoursGoal,
                            hours = today.hours.size,
                            onTheWay = today.onTheWay(hour),
                            description = stringResource(R.string.cd_day_dial, steps, goal, distance, hours, hoursGoal),
                            modifier = Modifier.size(DIAL),
                        )
                    }
                }
                item {
                    NavRow(
                        label = stringResource(R.string.label_steps),
                        spec = spec,
                        onClick = { go(Route.Of(Measure.STEPS)) },
                        value = stringResource(R.string.value_with_goal, steps, goal),
                        icon = R.drawable.ic_footprint,
                        iconTint = colorResource(R.color.health_steps),
                        valueLines = 3,
                        modifier = Modifier.padding(horizontal = side),
                    )
                }
                item {
                    NavRow(
                        label = stringResource(R.string.label_distance),
                        spec = spec,
                        onClick = { go(Route.Of(Measure.DISTANCE)) },
                        value = distance,
                        icon = R.drawable.ic_straighten,
                        iconTint = colorResource(R.color.health_distance),
                        modifier = Modifier.padding(horizontal = side),
                    )
                }
                item {
                    NavRow(
                        label = stringResource(R.string.label_on_the_move),
                        spec = spec,
                        onClick = { go(Route.Of(Measure.MOVE)) },
                        value = stringResource(R.string.value_with_goal, hours, hoursGoal),
                        icon = R.drawable.ic_directions_walk,
                        iconTint = colorResource(R.color.health_move),
                        valueLines = 3,
                        modifier = Modifier.padding(horizontal = side),
                    )
                }
            }
        }
    }
}

/** The picture's size: the watch's screen (design SPEC §3.1). */
private val DIAL = 208.dp

/** The time shows once the picture's lower edge is above this part of the screen; by then the picture has faded out, over [FADE] of the screen. */
private const val TIME_UNDER = 0.3f
private const val FADE = 0.2f
