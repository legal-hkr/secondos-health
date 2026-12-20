package sh.hnet.watch.health.steps

/**
 * The counter's word at one moment: [count] steps since it began, and when the step was made – [elapsed]
 * milliseconds after the watch started (the clock that runs while it sleeps, and begins again only with the watch).
 */
data class StepReading(val count: Long, val elapsed: Long)

/** The steps made in one minute, named by its start: minutes since 1970, UTC. */
data class MinuteSteps(val minute: Long, val steps: Int)

/**
 * Turns the step counter's readings into steps by the minute (LOGIKA §4). The counter only ever says how many steps
 * there were since it began – and it begins again with every start of the watch, counting only while someone
 * listens. So the ledger keeps the last reading it has accounted for: a later reading adds the difference; one whose
 * count went down, or whose clock since the watch's start went back, is a counter that began again and adds what it
 * has counted since. Each reading carries the moment of its step, so the steps land in the minutes they were made in
 * however late the watch hands them over – and whatever the wall clock said meanwhile: the time of day is worked out
 * when they are written (review).
 *
 * Pure: no clock, no sensor.
 */
class StepLedger(lastCount: Long?, lastElapsed: Long?) {
    /** The last reading accounted for; null before the first ever. */
    var lastCount: Long? = lastCount
        private set
    var lastElapsed: Long? = lastElapsed
        private set

    /**
     * Accounts for [readings], in the order they were made: the steps they add, by minute, minutes in order.
     * [startedAt]: the wall clock's time, in milliseconds, at which the watch started, as known now; [now]: the
     * milliseconds since then – no step was made later. A reading out of order in time counts for the latest minute
     * seen: steps are never taken back from a minute already given out.
     */
    fun take(readings: List<StepReading>, startedAt: Long, now: Long): List<MinuteSteps> {
        val byMinute = LinkedHashMap<Long, Int>()
        var latest = Long.MIN_VALUE
        for (reading in readings) {
            if (reading.count < 0) continue
            val count = lastCount
            val elapsed = lastElapsed
            // The watch started anew since the last reading: its counter did too
            val began = count == null || elapsed == null || reading.count < count || reading.elapsed < elapsed - BACK_MS
            val added = if (began) reading.count else reading.count - count
            lastCount = reading.count
            lastElapsed = reading.elapsed
            if (added <= 0) continue
            latest = maxOf(latest, Math.floorDiv(startedAt + reading.elapsed.coerceIn(0, maxOf(now, 0)), MINUTE_MS))
            // More than a person makes in a moment: the counter ran while nobody listened for its steps one by one
            // (the process was away); they are all that is known, and counted at the moment they were told
            byMinute[latest] = (byMinute[latest] ?: 0) + added.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
        return byMinute.map { (minute, steps) -> MinuteSteps(minute, steps) }
    }

    companion object {
        const val MINUTE_MS = 60_000L

        /** How far back the clock since the watch's start must go to mean another start: the hub's times within one are in order, give or take nothing like this. */
        const val BACK_MS = 60_000L
    }
}
