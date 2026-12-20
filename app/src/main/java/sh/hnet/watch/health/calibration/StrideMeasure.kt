package sh.hnet.watch.health.calibration

import sh.hnet.watch.health.profile.Stride
import sh.hnet.watch.health.steps.StepLedger
import sh.hnet.watch.health.steps.StepReading
import kotlin.math.roundToInt

/**
 * What the positioning said at one moment, as far as the calibration reads it: the [speed] in metres per second,
 * [elapsed] milliseconds after the watch's start, and how exact the position was, in metres. Nothing of where.
 */
data class SpeedSample(val elapsed: Long, val speed: Float, val accuracy: Float)

/** What became of a minute of a measurement: [STEADY] counts, the others say why it doesn't. */
enum class Verdict {
    STEADY,

    /** Steady by itself, but its cadence lies more than a tenth from the median of the steady minutes. */
    UNEVEN,

    /** No speeds for a part of it. */
    GAPS,

    /** A position in it was too rough. */
    INEXACT,

    /** No steps in it, or steps that came in a lump: when they were made isn't known. */
    STEPS,

    /** Not at a walk's speed. */
    SPEED,

    /** Not at a walk's cadence. */
    CADENCE,

    /** A step length nobody has. */
    STRIDE,
}

/** A measurement so far: the step length in millimetres, null while there aren't enough steady minutes, and how many minutes got each verdict. */
class Outcome(val strideMm: Int?, val verdicts: Map<Verdict, Int>)

/**
 * Measures the step length from a stretch of walking with the positioning on (LOGIKA §5, §23; owner's rules of
 * 19 Dec 2026): the way from the speed the satellites give – steadier than the way between positions, measured –
 * over the steps made, minute by minute. Only minutes of steady walking count: positions exact and without gaps,
 * a walk's speed and cadence, the cadence within a tenth of the median, a step length a person can have. The result
 * is the median of at least [MIN_MINUTES] such minutes.
 *
 * The minutes are counted from the first speed kept, not from the clock's: the first minute begins when the first
 * position comes. Steps and speeds are on the same clock – the time since the watch's start –, so they fall into the
 * same minutes however late either comes; and a minute is judged only once all its steps are known to have come
 * ([stepsKnown]) – the counter hands them over in batches, and a minute short of steps would look like a long stride.
 *
 * Pure: no clock, no sensor, no positioning.
 */
class StrideMeasure {
    // A step, or a few handed over at once: when, how many, and since when they may have been made
    private class Steps(val elapsed: Long, val count: Int, val since: Long)

    private val steps = ArrayDeque<Steps>()
    private val speeds = ArrayList<SpeedSample>()
    private var lastCount: Long? = null
    private var lastElapsed = 0L
    private var known = Long.MIN_VALUE

    /** How many speeds are kept: for the diagnostic dump. */
    val speedCount: Int get() = speeds.size

    /** Until when (on the steps' clock) every step made is known to have come. */
    val stepsKnownUntil: Long get() = known

    /** The counter's readings, in the order the steps were made. */
    fun steps(readings: List<StepReading>) {
        for (reading in readings) {
            val count = lastCount
            // The first reading, and the first of a counter that began again, only say where the counter stands
            val added = if (count == null || reading.count < count || reading.elapsed < lastElapsed - StepLedger.BACK_MS) 0 else reading.count - count
            if (added > 0) steps.addLast(Steps(reading.elapsed, added.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), since = lastElapsed))
            lastCount = reading.count
            lastElapsed = reading.elapsed
            // The readings come in the order the steps were made: whatever was made before this one has come
            known = maxOf(known, reading.elapsed)
        }
        while (steps.isNotEmpty() && steps.first().elapsed < lastElapsed - KEPT_MS) steps.removeFirst()
    }

    /** The counter has handed over everything it held at [until]: no step made before then is still on its way. */
    fun stepsKnown(until: Long) {
        known = maxOf(known, until)
    }

    fun speed(sample: SpeedSample) {
        // In the order of their time: they come so, give or take one
        val at = speeds.indexOfLast { it.elapsed <= sample.elapsed } + 1
        speeds.add(at, sample)
        while (speeds.isNotEmpty() && speeds.first().elapsed < sample.elapsed - KEPT_MS) speeds.removeAt(0)
    }

    /** Forgets the speeds: the stretch is over. The steps stay – they tell when a walk is under way. */
    fun endStretch() {
        speeds.clear()
    }

    /** The measurement from the minutes whose speeds and steps are all there. */
    fun outcome(): Outcome {
        val origin = speeds.firstOrNull()?.elapsed ?: return Outcome(null, emptyMap())
        val verdicts = HashMap<Verdict, Int>()
        val steady = ArrayList<Pair<Int, Int>>()
        var start = origin
        while (start + StepLedger.MINUTE_MS <= known && start + StepLedger.MINUTE_MS <= speeds.last().elapsed + MAX_GAP_MS) {
            val end = start + StepLedger.MINUTE_MS
            val (verdict, minute) = judge(start, end)
            if (minute != null) steady += minute else verdicts[verdict] = (verdicts[verdict] ?: 0) + 1
            start = end
        }
        // Of the steady minutes those at one cadence: a stretch at another pace is another walk
        val cadence = median(steady.map { it.first })
        val even = steady.filter { it.first * 10 in cadence * 9..cadence * 11 }
        if (even.isNotEmpty()) verdicts[Verdict.STEADY] = even.size
        if (steady.size > even.size) verdicts[Verdict.UNEVEN] = steady.size - even.size
        return Outcome(if (even.size >= MIN_MINUTES) median(even.map { it.second }) else null, verdicts)
    }

    /** The minute from [start] to [end]: its verdict and, steady, its steps and step length in millimetres. */
    private fun judge(start: Long, end: Long): Pair<Verdict, Pair<Int, Int>?> {
        val within = speeds.filter { it.elapsed in start until end }
        if (within.isEmpty() || within.first().elapsed - start > MAX_GAP_MS || end - within.last().elapsed > MAX_GAP_MS) return Verdict.GAPS to null
        if (within.zipWithNext().any { (a, b) -> b.elapsed - a.elapsed > MAX_GAP_MS }) return Verdict.GAPS to null
        if (within.any { it.accuracy > ACCURACY_M }) return Verdict.INEXACT to null
        val made = steps.filter { it.elapsed in start until end }
        // More in one reading than a person makes between two: the counter was behind. When those steps were made
        // isn't known – some time since the reading before –, so no minute they may belong to can be counted
        if (made.isEmpty() || steps.any { it.count > LUMP && it.since < end && it.elapsed >= start }) return Verdict.STEPS to null
        val count = made.sumOf { it.count }
        // The way: each speed holds from halfway to the one before it to halfway to the one after
        var metres = 0.0
        for (i in within.indices) {
            val from = if (i == 0) start else (within[i - 1].elapsed + within[i].elapsed) / 2
            val to = if (i == within.lastIndex) end else (within[i].elapsed + within[i + 1].elapsed) / 2
            metres += within[i].speed * (to - from) / 1000.0
        }
        if (metres / (StepLedger.MINUTE_MS / 1000) !in SPEED_MPS) return Verdict.SPEED to null
        if (count !in CADENCE) return Verdict.CADENCE to null
        val stride = (metres * 1000 / count).roundToInt()
        if (stride !in Stride.RANGE_MM) return Verdict.STRIDE to null
        return Verdict.STEADY to (count to stride)
    }

    /**
     * Whether a steady walk is under way at [now], by the steps alone: the last step no more than [FRESH_MS] ago,
     * and before it [MIN_MINUTES] minutes each at a walk's cadence, within a tenth of their median.
     */
    fun walkingSteadily(now: Long): Boolean {
        val last = steps.lastOrNull()?.elapsed ?: return false
        if (now - last > FRESH_MS || last > now) return false
        // Steps that came in a lump say nothing of a walk's evenness
        if (steps.any { it.count > LUMP && it.elapsed > last - MIN_MINUTES * StepLedger.MINUTE_MS }) return false
        val minutes = (1..MIN_MINUTES).map { back ->
            steps.filter { it.elapsed > last - back * StepLedger.MINUTE_MS && it.elapsed <= last - (back - 1) * StepLedger.MINUTE_MS }.sumOf { it.count }
        }
        val cadence = median(minutes)
        return minutes.all { it in CADENCE && it * 10 in cadence * 9..cadence * 11 }
    }

    companion object {
        /** How many steady minutes make a measurement (SPEC §3.5: at least three minutes of steady walking). */
        const val MIN_MINUTES = 3

        /** The longest pause between two speeds, and at a minute's ends: the positioning gives one a second. */
        const val MAX_GAP_MS = 6_000L

        /** How exact a position must be, in metres (measured: 93 % of them were, median 7.5 m). */
        const val ACCURACY_M = 20f

        /** A walk: 3 to 7 km/h (SPEC §3.5), in metres per second. */
        val SPEED_MPS = 3 / 3.6..7 / 3.6

        /** A walk's steps a minute (measured: 94 to 113 at the owner's ordinary pace). */
        val CADENCE = 70..140

        /** The most steps one reading may add and still say when they were made. */
        const val LUMP = 5

        /** How recent the last step must be for a walk to be under way (measured: the newest step of a batch is half a second old). */
        const val FRESH_MS = 15_000L

        /** How far back steps and speeds are kept: a long stretch is measured by its last half hour. */
        const val KEPT_MS = 30 * 60_000L

        /** The middle of [values], the mean of the two in the middle of an even number; 0 of none. */
        fun median(values: List<Int>): Int {
            if (values.isEmpty()) return 0
            val sorted = values.sorted()
            val middle = sorted.size / 2
            return if (sorted.size % 2 == 1) sorted[middle] else (sorted[middle - 1] + sorted[middle] + 1) / 2
        }
    }
}
