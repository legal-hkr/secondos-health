package sh.hnet.watch.health.heart

import sh.hnet.watch.health.data.Heart
import sh.hnet.watch.health.data.HeartDay
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** What a measurement of the heart rate came to. */
sealed interface HeartResult {
    /** [steady]: readings agreed on it; else it is what the last ones said when the time was up. */
    data class Value(val bpm: Int, val steady: Boolean = true) : HeartResult

    /** The sensor sees no skin: the watch is off the wrist, or its strap is loose. */
    data object NoContact : HeartResult

    /** There were readings, but none that agreed for long enough: nothing to write down. */
    data object Unsteady : HeartResult
}

/**
 * One measurement as its readings come, one a second (LOGIKA §43; measured on this watch: research/sensors.md): the
 * sensor warms up for about twenty seconds, saying "unreliable" each second, then gives values. The result is the
 * median of the first [READINGS] values in a row that lie within [SPREAD] beats of each other. Pure.
 */
class HeartMeasure {
    private val last = ArrayDeque<Int>()

    /** A reading of [bpm] with Android's [accuracy]; the measurement's result once there is one. */
    fun take(bpm: Float, accuracy: Int): HeartResult? {
        // Said apart from "unreliable", which is what the sensor says while it warms up
        if (accuracy == NO_CONTACT) return HeartResult.NoContact
        val value = Math.round(bpm)
        if (accuracy <= UNRELIABLE || value !in RANGE) {
            // Contact was lost for a moment: what came before it doesn't count with what comes after
            last.clear()
            return null
        }
        last += value
        if (last.size > READINGS) last.removeFirst()
        return if (last.size == READINGS && last.max() - last.min() <= SPREAD) HeartResult.Value(median()) else null
    }

    /**
     * The time a measurement may take is up without a steady value. Someone who asked for it ([demanded]) gets what
     * the last readings say – their heart beats unevenly, or they move; the watch measuring by itself writes nothing
     * down that it isn't sure of.
     */
    fun timeUp(demanded: Boolean): HeartResult = when {
        last.isEmpty() -> HeartResult.NoContact
        !demanded -> HeartResult.Unsteady
        last.size < READINGS -> HeartResult.NoContact
        else -> HeartResult.Value(median(), steady = false)
    }

    private fun median(): Int = last.sorted()[last.size / 2]

    companion object {
        /** Android's words for a sensor's accuracy (`SensorManager.SENSOR_STATUS_*`). */
        const val NO_CONTACT = -1
        const val UNRELIABLE = 0

        const val READINGS = 5
        const val SPREAD = 5

        /** What a human heart does; anything else is the sensor's mistake. */
        val RANGE = 25..240
    }
}

/** When the watch measures by itself, and what a day's measurements come to (design SPEC §3.6; owner's D153, D154). Pure. */
object HeartRule {
    /** How often the watch may be asked to measure, in minutes; 0: never. */
    val INTERVALS = listOf(0, 10, 30, 60)
    const val DEFAULT_INTERVAL = 30

    /**
     * The next time to measure after [now], every [interval] minutes by the watch's own clock – so placed that ten to
     * the hour is one of them: the watch is woken then anyway, for the move reminder. Day and night alike (D154).
     */
    fun next(now: ZonedDateTime, interval: Int): ZonedDateTime {
        val ahead = Math.floorMod(ANCHOR % interval - now.minute, interval)
        return now.truncatedTo(ChronoUnit.MINUTES).plusMinutes((if (ahead == 0) interval else ahead).toLong())
    }

    /**
     * What [measured], a day's measurements, come to; null for none. The resting heart rate is the mean of the
     * day's [CALMEST] lowest measured at rest – [Heart.still] – (owner's D153: one alone may be a wrong reading; the
     * design's lowest five minutes can't be told from measurements of seconds), 0 until there are as many. A value
     * the readings didn't agree on ([Heart.steady]) was shown to whoever asked, and says nothing about the day.
     *
     * [had]: what the day had come to before. More measurements only ever lower the lowest and the resting one and
     * raise the highest, so what it had stands where [measured] doesn't go beyond it: after a journey west the day
     * begins later by the watch's clock, and its first hours are no longer among them (review).
     */
    fun day(day: Long, measured: List<Heart>, had: HeartDay? = null): HeartDay? {
        val sure = measured.filter { it.steady }
        val lowest = sure.minByOrNull { it.bpm } ?: return had
        val highest = sure.maxBy { it.bpm }
        val calm = sure.filter { it.still }.map { it.bpm }.sorted().take(CALMEST)
        val now = HeartDay(
            day = day,
            resting = if (calm.size == CALMEST) Math.round(calm.average()).toInt() else 0,
            lowest = lowest.bpm,
            lowestAt = lowest.at,
            highest = highest.bpm,
            highestAt = highest.at,
        )
        if (had == null) return now
        val low = if (had.lowest <= now.lowest) had else now
        val high = if (had.highest >= now.highest) had else now
        return HeartDay(
            day = day,
            resting = listOf(now.resting, had.resting).filter { it > 0 }.minOrNull() ?: 0,
            lowest = low.lowest,
            lowestAt = low.lowestAt,
            highest = high.highest,
            highestAt = high.highestAt,
            // What the phone has stays what it has: another resting rate now is told by the two being different
            sentResting = had.sentResting,
        )
    }

    /** At rest: no step for this many minutes before a measurement (the design's five). */
    const val STILL_MINUTES = 5L

    private const val CALMEST = 3
    private const val ANCHOR = 50
}
