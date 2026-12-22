package sh.hnet.watch.health.workout

import sh.hnet.watch.health.data.Energy
import sh.hnet.watch.health.data.WorkoutMinute
import sh.hnet.watch.health.heart.HeartMeasure
import java.util.TreeMap
import kotlin.math.cos
import kotlin.math.hypot

/**
 * A position as the satellites gave it: when, in milliseconds after the watch's start, where, how high (null: not
 * said), how exactly in metres, and how fast in metres a second.
 */
data class Fix(val at: Long, val latitude: Double, val longitude: Double, val altitude: Double?, val accuracy: Float, val speed: Float)

/** A reading of the heart rate: [at] in milliseconds after the watch's start. */
data class Beat(val at: Long, val bpm: Int)

/** Whether something is measured: not at all in this workout, not yet, now, or no longer. */
enum class Signal { NONE, SEARCHING, FOUND, LOST }

/** What a workout has come to: the way in millimetres, the energy in calories, the climb in millimetres, the speeds in millimetres a second (0: not known). */
data class Figures(
    val steps: Int = 0,
    val distance: Long = 0,
    val speed: Int = 0,
    /** The fastest full minute's. */
    val fastest: Int = 0,
    val energy: Long = 0,
    val climbed: Long = 0,
    /** The heart rate of now, 0 for none, and the workout's mean and highest. */
    val heart: Int = 0,
    val averageHeart: Int = 0,
    val highestHeart: Int = 0,
    val gps: Signal = Signal.NONE,
    val heartSignal: Signal = Signal.SEARCHING,
) {
    val floors: Int get() = Floors.of(climbed)
}

/** Floors, as Health Connect and every counter of them have it: ten feet of climb each. */
object Floors {
    fun of(climbedMm: Long): Int = (climbedMm / FLOOR_MM).toInt()

    /** Less climb than this is what the height sensor says of a flat street. */
    const val LEAST_CLIMB_MM = 1_000L
    private const val FLOOR_MM = 3_048L
}

/** What a workout had come to when the app stopped in the middle of it: the new meter goes on from there. */
data class Carried(
    val activeMs: Long = 0,
    val steps: Int = 0,
    val distance: Long = 0,
    val energy: Long = 0,
    val climbed: Long = 0,
    val fastest: Int = 0,
    val heartSum: Long = 0,
    val heartCount: Int = 0,
    val highestHeart: Int = 0,
)

/**
 * A workout's measuring (LOGIKA §52): it is told of the starts, the pauses and the end, and of what the sensors say,
 * each with its own time – milliseconds after the watch's start –, and works out what the workout has come to. The
 * sensors tell late and out of step with one another: what counts is when a thing happened, not when it is told.
 *
 * The way: where satellite positions follow each other closely, their speeds make it (the receiver's own Doppler
 * speeds: on the owner's walks within 2 % of the way measured otherwise, where joining the points adds their
 * scatter); steps made there only say how long a step is. Steps made elsewhere – before the first position, in a
 * building – make the way by that length. Without steps, a gap between two positions is the straight line.
 *
 * All is kept by the minute of the wall clock, as [clock] has it, the time at which the watch started: the day's
 * minutes take their part from there ([minutes]). Pure, and for one thread.
 */
class WorkoutMeter(val kind: WorkoutKind, private val body: Body, private val clock: Long, private val carried: Carried = Carried()) {
    /** A stretch without a pause; [until] null: it goes on. */
    private class Run(val from: Long, var until: Long? = null) {
        fun has(at: Long): Boolean = at >= from && until.let { it == null || at < it }
    }

    private class Minute {
        var steps = 0

        /** Steps no position covers, and those made where positions made the way. */
        var loose = 0
        var covered = 0

        /** The way the positions made, in millimetres, and for how long they did. */
        var way = 0.0
        var measuredMs = 0L
        var climbed = 0.0
        var heartSum = 0L
        var heartCount = 0
    }

    private class Made(val at: Long, val steps: Int)

    private val runs = ArrayList<Run>()
    private val minutes = TreeMap<Long, Minute>()

    /** When the workout was ended, while it can still be gone on with; whether a run was cut by that; and what has been told of the time since. */
    private var endedAt: Long? = null
    private var cut = false
    private val late = ArrayList<() -> Unit>()

    private var lastCount: Long? = null
    private val undecided = ArrayDeque<Made>()
    private val recentSteps = ArrayDeque<Made>()

    private var good: Fix? = null

    /** Where positions made the way: stretches from – to, in order, neighbours joined. */
    private val covers = ArrayList<LongArray>()
    private val recentFixes = ArrayDeque<Fix>()

    private var beat: Beat? = null
    private var contact = true
    private val lastBeats = ArrayDeque<Int>()
    private var highest = carried.highestHeart

    /** The way and the energy as last told: neither goes back when a stretch turns out to have been walked, not run. */
    private var distanceTold = 0L
    private var energyTold = 0L

    private val newBeats = ArrayList<Beat>()
    private val newFixes = ArrayList<Fix>()

    val paused: Boolean get() = runs.lastOrNull()?.until != null

    /** The pauses there were, each from – to; the one under way ends with null. */
    val pauses: List<Pair<Long, Long?>>
        get() = runs.mapIndexedNotNull { index, run ->
            val until = run.until ?: return@mapIndexedNotNull null
            val next = runs.getOrNull(index + 1)
            if (next == null && endedAt != null && cut) null else until to next?.from
        }

    /** The stretches it ran in, each from – until; the one it runs in ends with null. */
    val stretches: List<Pair<Long, Long?>> get() = runs.map { it.from to it.until }

    /** Begins, or goes on after a pause. */
    fun go(at: Long) {
        if (runs.isEmpty() || paused) runs += Run(at)
    }

    fun pause(at: Long) {
        runs.lastOrNull()?.let { if (it.until == null) it.until = maxOf(at, it.from) }
    }

    /** The workout is over at [at] – unless [undoEnd] says otherwise: what is told of the time after it waits until then. */
    fun end(at: Long) {
        if (endedAt != null) return
        cut = !paused
        pause(at)
        endedAt = at
    }

    /** It isn't over: as if nothing had been said. */
    fun undoEnd() {
        if (endedAt == null) return
        endedAt = null
        if (cut) runs.last().until = null
        late.toList().also { late.clear() }.forEach { it() }
    }

    /** Whether [at] lies in the workout, pauses left out. */
    fun active(at: Long): Boolean = runs.any { it.has(at) }

    /** How long it has lasted until [now], pauses left out. */
    fun activeMs(now: Long): Long = carried.activeMs + runs.sumOf { ((it.until ?: now) - it.from).coerceAtLeast(0) }

    /** The step counter stands at [count] with a step made at [at]. Told also of steps from before the start: they say where the counter stood. */
    fun steps(count: Long, at: Long) {
        if (waits(at) { steps(count, at) }) return
        val before = lastCount
        lastCount = count
        val made = when {
            before == null -> 1
            count < before -> count
            else -> count - before
        }.coerceIn(0, MOST_STEPS).toInt()
        if (made == 0 || !active(at)) return
        minuteOf(at).steps += made
        if (kind.motion != Motion.ON_FOOT) return
        recentSteps += Made(at, made)
        while (recentSteps.size > 1 && at - recentSteps.first().at > RECENT_MS) recentSteps.removeFirst()
        undecided += Made(at, made)
    }

    /** Where the counter stood before the workout: the first step after it is known for one. */
    fun counterStood(count: Long) {
        if (lastCount == null) lastCount = count
    }

    fun fix(fix: Fix) {
        if (!kind.gps || waits(fix.at) { fix(fix) }) return
        if (fix.accuracy > EXACT_M) return
        val before = good
        if (before != null && fix.at <= before.at) return
        good = fix
        recentFixes += fix
        while (fix.at - recentFixes.first().at > RECENT_MS) recentFixes.removeFirst()
        val run = runs.firstOrNull { it.has(fix.at) } ?: return
        // The route has a position a second while there is movement: standing still adds nothing to it
        if (fix.speed >= MOVING_M_PER_S || newFixes.isEmpty()) newFixes += fix
        if (before == null || !run.has(before.at)) return
        val gap = fix.at - before.at
        if (gap <= GAP_MS) {
            // m/s × ms = mm
            val minute = minuteOf(before.at + gap / 2)
            minute.way += (before.speed + fix.speed) / 2.0 * gap
            minute.measuredMs += gap
            val last = covers.lastOrNull()
            if (last != null && last[1] == before.at) last[1] = fix.at else covers += longArrayOf(before.at, fix.at)
        } else if (kind.motion != Motion.ON_FOOT && gap <= LOST_MS) {
            between(before, fix)
        }
    }

    /** The straight line over a gap the receiver was lost in, spread evenly over its minutes. */
    private fun between(from: Fix, to: Fix) {
        val way = metres(from, to) * 1000
        val length = to.at - from.at
        var at = from.at
        while (at < to.at) {
            val end = minOf(to.at, (Math.floorDiv(clock + at, Stretch.MINUTE_MS) + 1) * Stretch.MINUTE_MS - clock)
            minuteOf(at).apply {
                this.way += way * (end - at) / length
                measuredMs += end - at
            }
            at = end
        }
    }

    /** The sensor says [bpm] with Android's [accuracy] ([HeartMeasure] knows what they mean). */
    fun heart(at: Long, bpm: Float, accuracy: Int) {
        if (waits(at) { heart(at, bpm, accuracy) }) return
        val value = Math.round(bpm)
        if (accuracy <= HeartMeasure.UNRELIABLE || value !in HeartMeasure.RANGE) {
            if (accuracy == HeartMeasure.NO_CONTACT) contact = false
            lastBeats.clear()
            return
        }
        contact = true
        val now = Beat(at, value)
        beat = now
        if (!active(at)) return
        minuteOf(at).apply {
            heartSum += value
            heartCount++
        }
        newBeats += now
        // The highest is one the heart held: the middle of five readings in a row, not the sensor's one wrong word
        lastBeats += value
        if (lastBeats.size > HeartMeasure.READINGS) lastBeats.removeFirst()
        if (lastBeats.size == HeartMeasure.READINGS) highest = maxOf(highest, lastBeats.sorted()[HeartMeasure.READINGS / 2])
    }

    /** The height changed by [metres]: what goes up counts. */
    fun climb(at: Long, metres: Float) {
        if (!kind.climbs || waits(at) { climb(at, metres) }) return
        if (metres > 0 && active(at)) minuteOf(at).climbed += metres * 1000.0
    }

    /** Whether what is told of [at] has to wait: the workout is over by then, or perhaps isn't. */
    private fun waits(at: Long, again: () -> Unit): Boolean {
        val end = endedAt ?: return false
        if (at <= end) return false
        late += again
        return true
    }

    /** What the workout has come to at [now]. */
    fun figures(now: Long): Figures {
        decide(now)
        val parts = parts(now)
        val length = lengths(parts)
        val stretches = parts.map { stretch(it, length) }
        distanceTold = maxOf(distanceTold, carried.distance + stretches.sumOf { it.distanceMm })
        energyTold = maxOf(energyTold, carried.energy + stretches.sumOf { kind.effort.active(it, body) })
        val beats = carried.heartCount + minutes.values.sumOf { it.heartCount }
        val sum = carried.heartSum + minutes.values.sumOf { it.heartSum }
        val heart = beat?.takeIf { contact && now - it.at <= SILENT_MS }
        return Figures(
            steps = if (kind.motion == Motion.ON_FOOT) carried.steps + minutes.values.sumOf { it.steps } else 0,
            distance = if (kind.hasDistance) distanceTold else 0,
            speed = if (paused) 0 else speed(now, length),
            fastest = maxOf(carried.fastest, if (kind.hasDistance) stretches.filter { it.activeMs >= FULL_MS }.maxOfOrNull { (it.distanceMm * 1000 / it.activeMs).toInt() } ?: 0 else 0),
            energy = energyTold,
            climbed = carried.climbed + minutes.values.sumOf { it.climbed }.toLong(),
            heart = heart?.bpm ?: 0,
            averageHeart = if (beats > 0) Math.round(sum.toDouble() / beats).toInt() else 0,
            highestHeart = highest,
            gps = when {
                !kind.gps -> Signal.NONE
                good.let { it != null && now - it.at <= SILENT_MS } -> Signal.FOUND
                good != null -> Signal.LOST
                else -> Signal.SEARCHING
            },
            heartSignal = when {
                heart != null -> Signal.FOUND
                beat == null && contact -> Signal.SEARCHING
                else -> Signal.LOST
            },
        )
    }

    /**
     * What the workout is to its day, minute by minute, from the minute [from] up to, not with, [until]: how long it
     * lasted in each, the energy, and the way made on foot – that of a bicycle, a horse, wheels or skis is the
     * workout's alone (owner's D160).
     */
    fun minutes(now: Long, from: Long, until: Long = Long.MAX_VALUE): List<WorkoutMinute> {
        decide(now)
        val parts = parts(now)
        val length = lengths(parts)
        return parts.filter { it.minute in from..<until && it.activeMs > 0 }.map { part ->
            val stretch = stretch(part, length)
            WorkoutMinute(
                minute = part.minute,
                seconds = (part.activeMs / 1000).toInt(),
                distance = when (kind.motion) {
                    Motion.ON_FOOT -> stretch.distanceMm
                    Motion.IN_PLACE -> part.of.steps.toLong() * body.strideMm
                    Motion.CARRIED -> 0
                },
                energy = kind.effort.active(stretch, body),
            )
        }
    }

    /** The readings of the heart rate since this was last asked. */
    fun takeBeats(): List<Beat> = newBeats.toList().also { newBeats.clear() }

    /** The route's positions since this was last asked. */
    fun takeRoute(): List<Fix> = newFixes.toList().also { newFixes.clear() }

    /** The length of a running step this workout measured, in millimetres, over [LEAST_RUN_MM] at least; null for less. */
    fun measuredRunMm(now: Long): Int? {
        val run = parts(now).filter { it.run }
        return if (run.sumOf { it.of.way } >= LEAST_RUN_MM) measured(run) else null
    }

    fun minuteAt(at: Long): Long = Math.floorDiv(clock + at, Stretch.MINUTE_MS)

    private fun minuteOf(at: Long): Minute = minutes.getOrPut(minuteAt(at)) { Minute() }

    /** Steps wait here until it is known whether positions cover them: the next one says so, or there is none for too long. */
    private fun decide(now: Long) {
        val fix = good
        val waiting = undecided.iterator()
        while (waiting.hasNext()) {
            val made = waiting.next()
            val covered = covers.asReversed().any { made.at > it[0] && made.at <= it[1] }
            if (covered) {
                minuteOf(made.at).covered += made.steps
            } else if (fix == null || made.at <= fix.at || made.at - fix.at > GAP_MS || now - made.at > GAP_MS + TOLD_MS) {
                minuteOf(made.at).loose += made.steps
            } else {
                continue
            }
            waiting.remove()
        }
    }

    /** A minute as it stands at [now]: how long the workout ran in it, and whether it was run by its steps a minute, as Zdrowie tells it. */
    private class Part(val minute: Long, val of: Minute, val activeMs: Long, val run: Boolean)

    private fun parts(now: Long): List<Part> {
        // Every minute the workout ran in has its part, also one nothing was measured in
        for (run in runs) {
            for (minute in minuteAt(run.from)..minuteAt(run.until ?: now)) if (minute !in minutes) minutes[minute] = Minute()
        }
        // Too short to tell by its steps: as the minute before it, the first as the kind has it
        var run = kind == WorkoutKind.RUN
        return minutes.map { (minute, of) ->
            val activeMs = activeIn(minute, now)
            if (activeMs >= TELLING_MS) run = runs(of.steps, activeMs)
            Part(minute, of, activeMs, run)
        }
    }

    private fun activeIn(minute: Long, now: Long): Long {
        val from = minute * Stretch.MINUTE_MS - clock
        val until = from + Stretch.MINUTE_MS
        return runs.sumOf { (minOf(it.until ?: now, until) - maxOf(it.from, from)).coerceAtLeast(0) }
    }

    /** How long a step is, walking and running, in millimetres: as the positions of this workout measured it, else the profile's. */
    private class Lengths(val walked: Int, val run: Int)

    private fun lengths(parts: List<Part>): Lengths {
        val (run, walked) = parts.partition { it.run }
        return Lengths(measured(walked) ?: body.strideMm, measured(run) ?: body.runMm)
    }

    private fun measured(parts: List<Part>): Int? {
        val steps = parts.sumOf { it.of.covered }
        return if (steps >= LEAST_STEPS) (parts.sumOf { it.of.way } / steps).toInt().takeIf { it in STEP_MM } else null
    }

    private fun stretch(part: Part, length: Lengths) = Stretch(
        activeMs = part.activeMs,
        distanceMm = part.of.way.toLong() + part.of.loose.toLong() * if (part.run) length.run else length.walked,
        climbedMm = part.of.climbed.toLong(),
        heart = part.of.let { if (it.heartCount > 0) Math.round(it.heartSum.toDouble() / it.heartCount).toInt() else null },
        run = part.run,
        measuredMs = part.of.measuredMs,
    )

    /** The speed of now, in millimetres a second: of the last positions, else of the last steps; 0 when neither says any. */
    private fun speed(now: Long, length: Lengths): Int {
        val fixes = recentFixes.filter { now - it.at <= RECENT_MS }
        if (fixes.isNotEmpty() && now - fixes.last().at <= GAP_MS) return Math.round(fixes.map { it.speed }.average() * 1000).toInt()
        val steps = recentSteps.filter { now - it.at <= RECENT_MS + TOLD_MS }
        if (steps.size < 2 || now - steps.last().at > GAP_MS) return 0
        val time = steps.last().at - steps.first().at
        val made = steps.drop(1).sumOf { it.steps }
        if (time < GAP_MS || made == 0) return 0
        val run = runs(made, time)
        return (made.toLong() * (if (run) length.run else length.walked) * 1000 / time).toInt()
    }

    private companion object {
        /** Positions exact to this many metres make the way; the others say only that there are satellites. */
        const val EXACT_M = 25f

        /** How far apart two positions may be for their speeds to make the way between them. */
        const val GAP_MS = 5_000L

        /** How late a step or a reading may be told while the watch is awake: the steps are asked for every few seconds. */
        const val TOLD_MS = 3_000L

        /** A longer gap is no gap any more: the straight line over it would say nothing. */
        const val LOST_MS = 10 * 60_000L

        /** The speed of now is that of so many seconds: shorter, it jumps; longer, it lags behind. */
        const val RECENT_MS = 10_000L

        /** After this long without a word a signal is lost. */
        const val SILENT_MS = 10_000L

        /** Slower than this nobody moves. */
        const val MOVING_M_PER_S = 0.5f

        /** A minute lasted all of it: give or take what the start's own second makes. */
        const val FULL_MS = 59_000L

        /** So much of a minute tells by its steps whether it was run. */
        const val TELLING_MS = 15_000L

        fun runs(steps: Int, ms: Long): Boolean = steps * Stretch.MINUTE_MS / ms in Energy.RUN_CADENCE..Energy.LUMP_CADENCE

        /** The most steps one reading adds: a counter handed over whole says nothing of a workout. */
        const val MOST_STEPS = 10_000L

        /** So many steps where positions made the way measure how long one is. */
        const val LEAST_STEPS = 100
        const val LEAST_RUN_MM = 1_000_000.0

        /** What a step may be, walking or running. */
        val STEP_MM = 300..2200
        const val METRES_PER_DEGREE = 111_195.0

        /** Between two positions near each other: the earth is flat there. */
        fun metres(a: Fix, b: Fix): Double {
            val north = (b.latitude - a.latitude) * METRES_PER_DEGREE
            val east = (b.longitude - a.longitude) * METRES_PER_DEGREE * cos(Math.toRadians((a.latitude + b.latitude) / 2))
            return hypot(north, east)
        }
    }
}
