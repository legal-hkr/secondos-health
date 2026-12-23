package sh.hnet.watch.health.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.wear.compose.foundation.pager.PagerState
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import java.time.Instant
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
 * How they are turned, and how Zdrowie is closed from the first of them ([onFinish]): [SidePages].
 *
 * [pages]: which page is shown, kept by the navigation – a new state, at the picture, whenever Zdrowie starts anew
 * (opened again, or everything deleted). [starts]: how often it has: the pages are new ones after each, their lists
 * at the top again.
 */
@Composable
fun DayScreen(
    pages: PagerState,
    starts: Int,
    today: Today,
    heart: HeartShown,
    app: HealthApplication,
    store: HealthApplication.Store,
    sending: Boolean?,
    go: (Route) -> Unit,
    onForgotten: () -> Unit,
    onFinish: () -> Unit,
) {
    SidePages(pages, onFinish, key = { starts * PAGES + it }) { page ->
        when (page) {
            PAGE_PICTURE -> PicturePage(today)
            PAGE_MEASURES -> MeasuresPage(today, heart, go)
            else -> SettingsScreen(app, store, sending, go, onForgotten)
        }
    }
}

/** The day's picture filling the screen (design SPEC §3.1): the app's face, so without the time. */
@Composable
private fun PicturePage(today: Today) {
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
