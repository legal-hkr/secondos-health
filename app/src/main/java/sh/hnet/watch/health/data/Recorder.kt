package sh.hnet.watch.health.data

import sh.hnet.watch.health.steps.MinuteSteps
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Whether the day met the steps goal it had. */
val Day.reached: Boolean get() = goal > 0 && steps >= goal

/** Whether the day had as many hours on the move as its goal asked. */
val Day.moved: Boolean get() = hoursGoal > 0 && hours >= hoursGoal

/** Whether the day's active energy reached the goal it had. */
val Day.burned: Boolean get() = energyGoal > 0 && energy >= energyGoal * Energy.CAL_PER_KCAL

/** The steps of an hour, the way they made, in millimetres, the active energy it took, in calories, and for how many seconds of it a workout ran. */
data class Sum(val steps: Int, val distance: Long, val energy: Long = 0, val workoutSeconds: Int = 0)

/** The steps one writing adds to a minute, the way they make by the step length, in millimetres, and how many of them were made in a workout. */
data class Walked(val minute: Long, val steps: Int, val distance: Long, val workoutSteps: Int = 0)

/**
 * A run of days for a chart: [days], oldest first, the empty ones included; [counted] of them – the latest – are
 * days the watch was counting on, [reached] of those met their steps goal, [moved] their goal of hours on the move
 * and [burned] their energy goal; the averages are theirs ([averageHours] to the nearest hour, [averageEnergy] in
 * calories).
 */
data class Span(
    val days: List<Day>,
    val counted: Int,
    val reached: Int,
    val moved: Int,
    val burned: Int,
    val averageSteps: Int,
    val averageDistance: Long,
    val averageHours: Int,
    val averageEnergy: Long,
)

/**
 * Steps on their way into the database (LOGIKA §4–§5): each minute gets its distance from the step length of the
 * moment and is added to its day, as the watch's time zone has that minute now. Pure, apart from the zone it is given.
 */
object Recorder {
    /** How long the minutes are kept (owner's D96); the days' sums stay. */
    const val KEPT_DAYS = 30L

    private const val MINUTE_S = 60L

    /** The day [minute] belongs to in [zone]: days since 1970 there. */
    fun dayOf(minute: Long, zone: ZoneId): Long = Instant.ofEpochSecond(minute * MINUTE_S).atZone(zone).toLocalDate().toEpochDay()

    /** [steps] made in no workout and those made in one ([ofWorkout]), minute by minute, with the distance [strideMm] gives them. */
    fun walked(steps: List<MinuteSteps>, strideMm: Int, ofWorkout: List<MinuteSteps> = emptyList()): List<Walked> {
        val own = steps.groupingBy { it.minute }.fold(0) { sum, it -> sum + it.steps }
        val inWorkout = ofWorkout.groupingBy { it.minute }.fold(0) { sum, it -> sum + it.steps }
        return (own.keys + inWorkout.keys).sorted().map { minute ->
            val all = (own[minute] ?: 0) + (inWorkout[minute] ?: 0)
            Walked(minute, all, all.toLong() * strideMm, inWorkout[minute] ?: 0)
        }
    }

    /**
     * A minute as it stands once steps ([added]) or a workout's part of it ([workout]) are written, where it stood as
     * [had] has it. A workout says once what it was to a minute, and two may share one: the second begun right after
     * the first (review). It says itself how far it went and what it took: only the steps made outside of it make
     * the way by the step length ([Walked.distance]) and take energy by it – nothing is counted twice. The energy is
     * worked out from all the minute's steps together – whether it was a minute of running shows only in their sum –,
     * those of the workout taken off in proportion, and is never less than the minute had ([Energy.grown]).
     */
    fun minute(minute: Long, had: Minute?, added: Walked?, workout: WorkoutMinute?, weightG: Int): Minute {
        val steps = (had?.steps ?: 0) + (added?.steps ?: 0)
        val walked = (had?.walked ?: 0) + (added?.distance ?: 0)
        val workoutSteps = (had?.workoutSteps ?: 0) + (added?.workoutSteps ?: 0)
        val workoutDistance = (had?.workoutDistance ?: 0) + (workout?.distance ?: 0)
        val workoutEnergy = (had?.workoutEnergy ?: 0) + (workout?.energy ?: 0)
        fun outside(value: Long): Long = if (workoutSteps == 0) value else value * (steps - workoutSteps).coerceAtLeast(0) / steps
        return Minute(
            minute = minute,
            steps = steps,
            distance = workoutDistance + outside(walked),
            energy = Energy.grown(had?.energy ?: 0, workoutEnergy + outside(Energy.active(steps, walked, weightG))),
            walked = walked,
            workoutSteps = workoutSteps,
            workoutSeconds = (had?.workoutSeconds ?: 0) + (workout?.seconds ?: 0),
            workoutDistance = workoutDistance,
            workoutEnergy = workoutEnergy,
        )
    }

    /**
     * The days in [zone] that [walked] and the [workout]'s minutes lie in, in order, each with its steps among them
     * and the goals of now: [goal] steps, [hoursGoal] hours on the move and [energyGoal] kilocalories. The way, the
     * hours and the energy aren't added up here: they are worked out from all of a day's or a minute's where the day
     * is written.
     */
    fun days(walked: List<Walked>, workout: List<WorkoutMinute>, zone: ZoneId, goal: Int, hoursGoal: Int, energyGoal: Int): List<Day> =
        (walked + workout.map { Walked(it.minute, 0, 0) })
            .groupBy { dayOf(it.minute, zone) }
            .toSortedMap()
            .map { (day, of) -> Day(day, of.sumOf { it.steps }, 0, goal, hoursGoal = hoursGoal, energyGoal = energyGoal) }

    /** The first minute of [day] in [zone], and the first of the day after: a day there may have 23 or 25 hours. */
    fun minutesOf(day: Long, zone: ZoneId): LongRange {
        val start = LocalDate.ofEpochDay(day).atStartOfDay(zone).toEpochSecond() / MINUTE_S
        val end = LocalDate.ofEpochDay(day + 1).atStartOfDay(zone).toEpochSecond() / MINUTE_S
        return start until end
    }

    /**
     * The hours of the day "on the move" (SPEC §3.5; owner's D100 and D131): the hours of the clock, 0 to 23 in
     * [zone], with at least [MOVE_STEPS] steps, however they fall within the hour. The watch can't tell standing from
     * sitting, only walking.
     *
     * The design's first rule – five minutes of thirty steps or more each – asked for a walk of several minutes
     * within the hour, which moving about a home never is: after a morning of 380 steps no hour counted and none
     * was on its way (owner, 21 Dec 2026). The next one, Fitbit's 250 steps, turned out a marathon at home: ten
     * minutes of cleaning didn't make it. 100 are about a minute of walking (owner, 22 Dec 2026).
     *
     * An hour also counts with [MOVE_WORKOUT_S] of a workout, its pauses left out (owner's D161): on a horse, on a
     * bicycle or with weights nobody walks, and nobody is still.
     */
    fun hoursOnTheMove(minutes: List<Minute>, zone: ZoneId): Set<Int> = hoursOnTheMove(byHour(minutes, zone))

    /** The same from what each hour of the clock holds ([byHour]). */
    fun hoursOnTheMove(hours: List<Sum>): Set<Int> = hours.withIndex().filter { onTheMove(it.value) }.mapTo(LinkedHashSet()) { it.index }

    fun onTheMove(hour: Sum): Boolean = hour.steps >= MOVE_STEPS || hour.workoutSeconds >= MOVE_WORKOUT_S

    const val MOVE_STEPS = 100
    const val MOVE_WORKOUT_S = 600

    /** The hours on the move a day is to have, unless another goal is chosen (design SPEC §3.5). */
    const val DEFAULT_GOAL_HOURS = 10

    const val HOURS = 24

    /** What each hour of the clock, 0 to 23 in [zone], holds of [minutes]: on the day the clocks go back, the hour that comes twice holds both. */
    fun byHour(minutes: List<Minute>, zone: ZoneId): List<Sum> {
        val steps = IntArray(HOURS)
        val distance = LongArray(HOURS)
        val energy = LongArray(HOURS)
        val workout = IntArray(HOURS)
        for (minute in minutes) {
            val hour = Instant.ofEpochSecond(minute.minute * MINUTE_S).atZone(zone).hour
            steps[hour] += minute.steps
            distance[hour] += minute.distance
            energy[hour] += minute.energy
            workout[hour] += minute.workoutSeconds
        }
        return List(HOURS) { Sum(steps[it], distance[it], energy[it], workout[it]) }
    }

    /**
     * The [length] days that end with [today], as the charts show them (SPEC §3.3). [days]: the rows there are of
     * them; a day without one is empty. [firstDay]: the first day of the month in view anything was counted on, null
     * for none – the days before it don't count: nobody failed a goal, or walked nothing, on a day the watch wasn't
     * counting yet. Of the month in view, not of all time: a row written under a wrong date long ago (a clock never
     * set) would make every later day count from the start (review).
     */
    fun span(days: List<Day>, today: Long, length: Int, firstDay: Long?): Span {
        val from = today - length + 1
        val rows = days.associateBy { it.day }
        val shown = List(length) { rows[from + it] ?: Day(from + it, 0, 0, 0, hoursGoal = 0) }
        val counted = if (firstDay == null || firstDay > today) 0 else (today - maxOf(from, firstDay) + 1).toInt()
        val of = shown.takeLast(counted)
        return Span(
            days = shown,
            counted = counted,
            reached = of.count { it.reached },
            moved = of.count { it.moved },
            burned = of.count { it.burned },
            averageSteps = if (counted > 0) (of.sumOf { it.steps.toLong() } / counted).toInt() else 0,
            averageDistance = if (counted > 0) of.sumOf { it.distance } / counted else 0,
            averageHours = if (counted > 0) (of.sumOf { it.hours } + counted / 2) / counted else 0,
            averageEnergy = if (counted > 0) of.sumOf { it.energy } / counted else 0,
        )
    }

    /** The phone gets the steps by the quarter of an hour (LOGIKA §7, §29). */
    const val QUARTER_MINUTES = 15L

    /** The first minute of the quarter of an hour [minute] lies in: those of the clock, in every time zone. */
    fun quarterOf(minute: Long): Long = Math.floorDiv(minute, QUARTER_MINUTES) * QUARTER_MINUTES

    /**
     * What the phone is to get: of [quarters] – the closed quarters as the minutes have them now, in order – those
     * it hasn't taken, and those it took with other sums ([sent]): steps the counter handed over late land in a
     * quarter that has gone already. Also those it took in fewer parts than they have – their
     * [parts] by the quarter –, as a phone that knew no workouts took them whole; in more, a workout being deleted since,
     * is no reason. [limit] at most, the oldest first.
     */
    fun pending(quarters: List<Quarter>, sent: List<Sent>, limit: Int, parts: Map<Long, List<Part>> = emptyMap()): List<Quarter> {
        val taken = sent.associateBy { it.quarter }
        return quarters.asSequence()
            .filter { quarter ->
                taken[quarter.quarter].let {
                    it == null || it.steps != quarter.steps || it.distance != quarter.distance || it.energy != quarter.energy ||
                        it.parts < (parts[quarter.quarter]?.size ?: 0)
                }
            }
            .take(limit)
            .toList()
    }

    /**
     * The first minute still kept at [nowMinute]: the first of a quarter of an hour, so that a quarter is kept whole
     * or not at all – the phone gets the steps by the quarter.
     */
    fun keptFrom(nowMinute: Long): Long = quarterOf(nowMinute - KEPT_DAYS * 24 * 60)

    /**
     * Before which minute what was kept goes: what is older than [keptFrom] and no longer among the last days there is
     * anything of ([firstOfKeptDays]; null: there are fewer than those, and nothing goes). By the clock alone a watch
     * set a month ahead by mistake would lose everything at its next step (review).
     */
    fun forgetBefore(keptFrom: Long, firstOfKeptDays: Long?): Long? = firstOfKeptDays?.let { minOf(it, keptFrom) }
}
