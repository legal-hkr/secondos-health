package sh.hnet.watch.health.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import sh.hnet.watch.health.HealthApplication
import sh.hnet.watch.health.data.Energy
import sh.hnet.watch.health.data.Recorder
import sh.hnet.watch.health.data.Span
import sh.hnet.watch.health.data.Sum
import sh.hnet.watch.health.profile.ProfileNumber
import sh.hnet.watch.health.profile.ProfileValues
import java.time.LocalDate
import java.time.ZoneId

/**
 * The day it is, as the screens show it: the [steps] and the way they made, in millimetres, the steps [goal] of now,
 * what each hour of the clock holds ([byHour]), the hours the person moved in ([hours]) with the goal for them of
 * now ([hoursGoal]), the active [energy] in calories with its goal of now in kilocalories ([energyGoal]), and what
 * the body uses at rest in a day ([restingKcal]).
 */
data class Today(
    val steps: Int,
    val distance: Long,
    val goal: Int,
    val byHour: List<Sum>,
    val hours: Set<Int>,
    val hoursGoal: Int,
    val energy: Long,
    val energyGoal: Int,
    val restingKcal: Int,
    val profile: ProfileValues,
) {
    /** The steps and the active energy as parts of their goals: 1 and more, reached. */
    val stepsDone: Float get() = if (goal > 0) steps.toFloat() / goal else 0f
    val energyDone: Float get() = if (energyGoal > 0) energy.toFloat() / (energyGoal * Energy.CAL_PER_KCAL) else 0f

    /** All three goals are reached: the day is in bloom (SPEC §3.1). */
    val allReached: Boolean
        get() = goal > 0 && steps >= goal && energyGoal > 0 && energy >= energyGoal * Energy.CAL_PER_KCAL && hoursGoal > 0 && hours.size >= hoursGoal
}

/**
 * The day of [moment], followed while Health is on screen: told again when steps are written and when the profile or
 * the goal changes – and not otherwise. Null until it has been read. Read in one place, for every screen: a screen
 * come back to has its numbers at once.
 */
@Composable
fun rememberToday(store: HealthApplication.Store, moment: Moment): Today? {
    val day = moment.day
    val zone = moment.zone
    val flow = remember(store, day, zone) { today(store, day, zone) }
    val today by flow.collectAsStateWithLifecycle(initialValue = null)
    return today
}

/** [day], days since 1970 in [zone], told again whenever something of it changes. */
fun today(store: HealthApplication.Store, day: Long, zone: ZoneId): Flow<Today> {
    val dao = store.database.steps()
    val minutes = Recorder.minutesOf(day, zone)
    return combine(dao.observeDay(day), dao.observeMinutes(minutes.first, minutes.last + 1), store.values) { row, of, profile ->
        val byHour = Recorder.byHour(of, zone)
        Today(
            steps = row?.steps ?: 0,
            distance = row?.distance ?: 0,
            goal = profile[ProfileNumber.GOAL_STEPS],
            byHour = byHour,
            hours = Recorder.hoursOnTheMove(byHour),
            hoursGoal = profile[ProfileNumber.GOAL_HOURS],
            energy = row?.energy ?: 0,
            energyGoal = profile.energyGoalKcal,
            restingKcal = profile.restingKcalPerDay(LocalDate.ofEpochDay(day).year),
            profile = profile,
        )
    }.distinctUntilChanged().flowOn(Dispatchers.Default)
}

/** The seven days and the thirty that end with the day of [moment] (SPEC §3.3), followed as [rememberToday] is. Null until read. */
data class Spans(val week: Span, val month: Span)

@Composable
fun rememberSpans(store: HealthApplication.Store, moment: Moment): Spans? {
    val day = moment.day
    val flow = remember(store, day) {
        val dao = store.database.steps()
        dao.observeDays(day - MONTH + 1, day).map { days ->
            val first = days.minOfOrNull { it.day }
            Spans(Recorder.span(days, day, WEEK, first), Recorder.span(days, day, MONTH, first))
        }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }
    val spans by flow.collectAsStateWithLifecycle(initialValue = null)
    return spans
}

const val WEEK = 7
const val MONTH = 30
