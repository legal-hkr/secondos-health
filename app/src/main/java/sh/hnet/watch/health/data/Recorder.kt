package sh.hnet.watch.health.data

import sh.hnet.watch.health.steps.MinuteSteps
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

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

    /** The first minute still kept at [nowMinute]. */
    fun keptFrom(nowMinute: Long): Long = nowMinute - KEPT_DAYS * 24 * 60
}
