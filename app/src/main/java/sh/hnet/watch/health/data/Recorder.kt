package sh.hnet.watch.health.data

import sh.hnet.watch.health.steps.MinuteSteps
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Whether the day met the steps goal it had. */
val Day.reached: Boolean get() = goal > 0 && steps >= goal

/** The steps of an hour and the way they made, in millimetres. */
data class Sum(val steps: Int, val distance: Long)

/**
 * A run of days for a chart: [days], oldest first, the empty ones included; [counted] of them – the latest – are
 * days the watch was counting on, [reached] of those met their goal; the averages are theirs.
 */
data class Span(val days: List<Day>, val counted: Int, val reached: Int, val averageSteps: Int, val averageDistance: Long)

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

    /** [steps] as rows: with the distance [strideMm] gives each minute. */
    fun minutes(steps: List<MinuteSteps>, strideMm: Int): List<Minute> = steps.map { Minute(it.minute, it.steps, it.steps.toLong() * strideMm) }

    /** What [minutes] add to their days in [zone], days in order, each with the steps goal [goal] of now. */
    fun days(minutes: List<Minute>, zone: ZoneId, goal: Int): List<Day> = minutes
        .groupBy { dayOf(it.minute, zone) }
        .toSortedMap()
        .map { (day, of) -> Day(day, of.sumOf { it.steps }, of.sumOf { it.distance }, goal) }

    /** The first minute of [day] in [zone], and the first of the day after: a day there may have 23 or 25 hours. */
    fun minutesOf(day: Long, zone: ZoneId): LongRange {
        val start = LocalDate.ofEpochDay(day).atStartOfDay(zone).toEpochSecond() / MINUTE_S
        val end = LocalDate.ofEpochDay(day + 1).atStartOfDay(zone).toEpochSecond() / MINUTE_S
        return start until end
    }

    /**
     * The hours of the day "on the move" (SPEC §3.5; owner's D100): the hours of the clock, 0 to 23 in [zone], that
     * have at least [MOVE_MINUTES] minutes with [MOVE_STEPS] steps or more each. The watch can't tell standing from
     * sitting, only walking: a few minutes of it make the hour. The thresholds are the design's, to check on data.
     */
    fun hoursOnTheMove(minutes: List<Minute>, zone: ZoneId): Set<Int> = minutes
        .filter { it.steps >= MOVE_STEPS }
        .groupingBy { Instant.ofEpochSecond(it.minute * MINUTE_S).atZone(zone).hour }
        .eachCount()
        .filterValues { it >= MOVE_MINUTES }
        .keys

    const val MOVE_MINUTES = 5
    const val MOVE_STEPS = 30

    const val HOURS = 24

    /** What each hour of the clock, 0 to 23 in [zone], holds of [minutes]: on the day the clocks go back, the hour that comes twice holds both. */
    fun byHour(minutes: List<Minute>, zone: ZoneId): List<Sum> {
        val steps = IntArray(HOURS)
        val distance = LongArray(HOURS)
        for (minute in minutes) {
            val hour = Instant.ofEpochSecond(minute.minute * MINUTE_S).atZone(zone).hour
            steps[hour] += minute.steps
            distance[hour] += minute.distance
        }
        return List(HOURS) { Sum(steps[it], distance[it]) }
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
        val shown = List(length) { rows[from + it] ?: Day(from + it, 0, 0, 0) }
        val counted = if (firstDay == null || firstDay > today) 0 else (today - maxOf(from, firstDay) + 1).toInt()
        val of = shown.takeLast(counted)
        return Span(
            days = shown,
            counted = counted,
            reached = of.count { it.reached },
            averageSteps = if (counted > 0) (of.sumOf { it.steps.toLong() } / counted).toInt() else 0,
            averageDistance = if (counted > 0) of.sumOf { it.distance } / counted else 0,
        )
    }

    /** The phone gets the steps by the quarter of an hour (LOGIKA §7, §29). */
    const val QUARTER_MINUTES = 15L

    /** The first minute of the quarter of an hour [minute] lies in: those of the clock, in every time zone. */
    fun quarterOf(minute: Long): Long = Math.floorDiv(minute, QUARTER_MINUTES) * QUARTER_MINUTES

    /**
     * What the phone is to get: of [quarters] – the closed quarters as the minutes have them now, in order – those
     * it hasn't taken, and those it took with other sums ([sent]): steps the counter handed over late land in a
     * quarter that has gone already. [limit] at most, the oldest first.
     */
    fun pending(quarters: List<Quarter>, sent: List<Sent>, limit: Int): List<Quarter> {
        val taken = sent.associateBy { it.quarter }
        return quarters.asSequence().filter { quarter -> taken[quarter.quarter].let { it == null || it.steps != quarter.steps || it.distance != quarter.distance } }.take(limit).toList()
    }

    /**
     * The first minute still kept at [nowMinute]: the first of a quarter of an hour, so that a quarter is kept whole
     * or not at all – the phone gets the steps by the quarter.
     */
    fun keptFrom(nowMinute: Long): Long = quarterOf(nowMinute - KEPT_DAYS * 24 * 60)
}
