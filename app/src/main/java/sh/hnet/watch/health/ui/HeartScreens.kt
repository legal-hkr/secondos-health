package sh.hnet.watch.health.ui

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.pager.VerticalPager
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.wear.compose.material3.AnimatedPage
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.VerticalPagerScaffold
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import sh.hnet.watch.health.HealthApplication
import sh.hnet.watch.health.R
import sh.hnet.watch.health.data.Heart
import sh.hnet.watch.health.data.HeartDay
import sh.hnet.watch.health.data.Recorder
import sh.hnet.watch.health.heart.HeartRate
import sh.hnet.watch.health.heart.HeartResult
import sh.hnet.watch.health.heart.HeartRule
import sh.hnet.watch.health.profile.ProfileValues

/** The heart rate as the screens show it: today's measurements in order ([measured]) in the watch's [zone], what they come to ([today], null before the first), and the last thirty [days], those without a measurement left out. */
data class HeartShown(val measured: List<Heart>, val today: HeartDay?, val days: List<HeartDay>, val day: Long, val zone: ZoneId) {
    val latest: Heart? get() = measured.lastOrNull()
}

/** The heart rate of the day of [moment], followed as [rememberToday] is. Null until read. */
@Composable
fun rememberHeart(store: HealthApplication.Store, moment: Moment): HeartShown? {
    val day = moment.day
    val zone = moment.zone
    val flow = remember(store, day, zone) {
        val dao = store.database.heart()
        val minutes = Recorder.minutesOf(day, zone)
        combine(dao.observe(minutes.first * 60, (minutes.last + 1) * 60), dao.observeDays(day - MONTH + 1, day)) { measured, days ->
            HeartShown(measured, days.lastOrNull { it.day == day }, days, day, zone)
        }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }
    val shown by flow.collectAsStateWithLifecycle(initialValue = null)
    return shown
}

/**
 * "Tętno" (design SPEC §3.6, board HK06), as every measure one picture to a screen (owner, 21 Dec 2026) and not the
 * board's one list: the latest value with today's measurements and "Zmierz", what the day came to, then the resting
 * heart rate of seven days and of thirty.
 */
@Composable
fun HeartScreen(shown: HeartShown, onMeasure: () -> Unit) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val color = colorResource(R.color.health_heart)
    val unit = stringResource(R.string.unit_bpm)
    val side = listPadding().calculateStartPadding(LocalLayoutDirection.current)
    val stops = rememberPagerState(pageCount = { HEART_STOPS })
    fun time(at: Long) = Format.time(context, Instant.ofEpochSecond(at).atZone(shown.zone).toLocalTime())
    VerticalPagerScaffold(pagerState = stops) {
        VerticalPager(state = stops, flingBehavior = pageFling(stops)) { stop ->
            AnimatedPage(pageIndex = stop, pagerState = stops) {
                ScreenScaffold(timeText = { HealthTimeText() }) {
                    when (stop) {
                        HEART_NOW -> Box(Modifier.fillMaxSize()) {
                            Stop(side, bottom = EDGE_SMALL) {
                                Heading(stringResource(R.string.label_heart_rate))
                                val latest = shown.latest
                                Parts(latest?.let { Format.number(it.bpm, locale) } ?: NOTHING, unit)
                                if (latest != null) Note(stringResource(R.string.label_last_at, time(latest.at)))
                                val start = Recorder.minutesOf(shown.day, shown.zone).first * 60
                                val length = Recorder.minutesOf(shown.day, shown.zone).count() * 60f
                                HrDots(
                                    dots = shown.measured.map { Dot((it.at - start) / length, it.bpm.toFloat()) },
                                    color = color,
                                    labels = hourLabels(locale),
                                    description = stringResource(R.string.label_today),
                                    line = shown.today?.resting?.takeIf { it > 0 }?.toFloat(),
                                    height = DOTS_NOW,
                                )
                            }
                            EdgeButton(onClick = onMeasure, modifier = Modifier.align(Alignment.BottomCenter), buttonSize = EdgeButtonSize.ExtraSmall) { FittedText(stringResource(R.string.button_measure)) }
                        }
                        HEART_TODAY -> Stop(side) {
                            Heading(stringResource(R.string.label_today))
                            val today = shown.today
                            @Composable
                            fun line(@StringRes label: Int, bpm: Int?, at: Long?) {
                                val value = bpm?.takeIf { it > 0 }?.let { Format.together("${Format.number(it, locale)} $unit") } ?: NOTHING
                                Fact(stringResource(label), if (at == null) value else stringResource(R.string.value_join, value, time(at)))
                            }
                            line(R.string.label_resting, today?.resting, null)
                            line(R.string.label_highest, today?.highest, today?.highestAt)
                            line(R.string.label_lowest, today?.lowest, today?.lowestAt)
                        }
                        else -> Stop(side) {
                            val length = if (stop == HEART_WEEK) WEEK else MONTH
                            val from = shown.day - length + 1
                            val title = stringResource(if (stop == HEART_WEEK) R.string.title_7_days else R.string.title_30_days)
                            val days = shown.days.filter { it.day >= from && it.resting > 0 }
                            Heading(title)
                            Note(stringResource(R.string.label_resting))
                            HrDots(
                                dots = days.map { Dot((it.day - from + 0.5f) / length, it.resting.toFloat()) },
                                color = color,
                                labels = if (stop == HEART_WEEK) {
                                    List(WEEK) { AxisLabel((it + 0.5f) / WEEK, Format.weekday(from + it, locale)) }
                                } else {
                                    listOf(AxisLabel(0f, Format.dayOfMonth(from, locale)), AxisLabel(1f, stringResource(R.string.date_today)))
                                },
                                description = title,
                            )
                            if (days.isNotEmpty()) Line(stringResource(R.string.label_average, "${Format.number(Math.round(days.map { it.resting }.average()), locale)} $unit"))
                        }
                    }
                }
            }
        }
    }
}

/** One of the day's facts: what it is, small, and under it its value – no wider than the round screen is at the lowest of them: at the largest font it is set smaller. */
@Composable
private fun Fact(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        FittedText(value, Modifier.widthIn(max = FACT_WIDTH), style = MaterialTheme.typography.titleMedium)
    }
}

/**
 * Measuring now (design SPEC §3.6): begun as the screen opens. The value is the screen's end – it stands on the
 * screen underneath by then ([onDone]); without contact the screen says so and offers another try. The screen stays
 * on while the sensor works; left, or the watch asleep, the sensor is off at once.
 */
@Composable
fun HeartMeasuringScreen(heart: HeartRate?, onDone: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var noContact by remember { mutableStateOf(false) }
    val ring = remember { Animatable(0f) }
    val measuring = remember { arrayOfNulls<Job>(1) }
    LaunchedEffect(attempt) {
        measuring[0] = coroutineContext.job
        noContact = false
        ring.snapTo(0f)
        val running = launch { ring.animateTo(1f, tween(HeartRate.USUAL_S * 1000, easing = LinearEasing)) }
        val result = heart?.measureNow() ?: HeartResult.NoContact
        running.cancel()
        if (result is HeartResult.Value) onDone() else noContact = true
    }
    // The watch fell asleep, or something took the screen: nobody waits for the value any more. The sensor is
    // switched off from here, not once the screen has been drawn without this one
    LifecycleStartEffect(Unit) {
        onStopOrDispose {
            measuring[0]?.cancel()
            onDone()
        }
    }
    ScreenScaffold(timeText = { HealthTimeText() }, modifier = Modifier.background(MaterialTheme.colorScheme.background)) {
        if (noContact) {
            Box(Modifier.fillMaxSize()) {
                Fitted(Modifier.fillMaxSize().padding(start = WORDS_SIDE, end = WORDS_SIDE, top = WORDS_TOP, bottom = EDGE_WIDE)) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(PROBLEM).background(MaterialTheme.colorScheme.errorContainer, CircleShape), contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.ic_heart_broken), contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                        }
                        Text(stringResource(R.string.label_no_skin_contact), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                    }
                }
                EdgeButton(
                    onClick = { attempt++ },
                    modifier = Modifier.align(Alignment.BottomCenter),
                    buttonSize = EdgeButtonSize.Small,
                    colors = ButtonDefaults.filledTonalButtonColors(),
                ) { FittedText(stringResource(R.string.button_measure_again)) }
            }
        } else {
            Box(Modifier.fillMaxSize().keepScreenOn(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(progress = { ring.value }, modifier = Modifier.fillMaxSize().padding(RING_EDGE), startAngle = RING_FROM, endAngle = RING_TO)
                Column(Modifier.padding(horizontal = WORDS_SIDE), verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(painterResource(R.drawable.ic_favorite), contentDescription = null, modifier = Modifier.size(HEART), tint = colorResource(R.color.health_heart))
                    Text(stringResource(R.string.label_measuring), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                    Text(
                        stringResource(R.string.label_result_in, HeartRate.USUAL_S),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** "Pomiar tętna" (design SPEC §3.6): how often the watch measures by itself; the choice saves and goes back. */
@Composable
fun HeartIntervalScreen(app: HealthApplication, store: HealthApplication.Store, onDone: () -> Unit) {
    val profile = rememberProfile(store)
    val labels = HeartRule.INTERVALS.map { intervalLabel(it) }
    HealthList(stringResource(R.string.title_hr_interval)) { spec ->
        HeartRule.INTERVALS.forEachIndexed { index, interval ->
            item {
                RadioRow(
                    labels[index],
                    profile.heartInterval == interval,
                    {
                        app.scope.launch { store.profile.setHeartInterval(interval.toLong()) }
                        onDone()
                    },
                    spec,
                )
            }
        }
    }
}

/** The interval for the settings' row: "Co 30 min", "Wyłączony". */
@Composable
fun heartIntervalSummary(profile: ProfileValues): String = intervalLabel(profile.heartInterval)

@Composable
private fun intervalLabel(interval: Int): String = if (interval == 0) stringResource(R.string.option_off) else stringResource(R.string.option_every_min, interval)

/** What stands where there is no value yet. */
private const val NOTHING = "–"

/** The heart rate's pictures, in their order. */
private const val HEART_STOPS = 4
private const val HEART_NOW = 0
private const val HEART_TODAY = 1
private const val HEART_WEEK = 2

/** Today's dots share their screen with the value and the button: lower than the other charts. */
private val DOTS_NOW = 32.dp

/** The room Wear's smallest edge button (as the board draws it) takes at the screen's bottom: 46 dp with 3 dp around it, and a little air. */
private val EDGE_SMALL = 52.dp

/** The same for the size above it, which two words need. */
private val EDGE_WIDE = 62.dp
private val FACT_WIDTH = 136.dp

/** The ring of a measurement leaves the time free (design SPEC §3.6: from 28° to 332°, from the top; Wear counts from three o'clock). */
private const val RING_FROM = 298f
private const val RING_TO = 242f
private val RING_EDGE = 2.dp
private val HEART = 40.dp
private val PROBLEM = 52.dp
private val WORDS_SIDE = 28.dp
private val WORDS_TOP = 30.dp
