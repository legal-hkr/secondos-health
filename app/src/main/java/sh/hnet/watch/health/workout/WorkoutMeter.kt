package sh.hnet.watch.health.workout

import androidx.annotation.StringRes
import java.util.TreeMap
import sh.hnet.watch.health.R
import sh.hnet.watch.health.data.Energy
import sh.hnet.watch.health.data.WorkoutMinute
import sh.hnet.watch.health.heart.HeartMeasure
import kotlin.math.cos
import kotlin.math.hypot
import sh.hnet.watch.health.steps.MinuteSteps

/**
 * A position as the satellites gave it: when, in milliseconds after the watch's start, where, how high (null: not
 * said), how exactly in metres, and how fast in metres a second.
 */
data class Fix(val at: Long, val latitude: Double, val longitude: Double, val altitude: Double?, val accuracy: Float, val speed: Float)

/** A reading of the heart rate: [at] in milliseconds after the watch's start. */
data class Beat(val at: Long, val bpm: Int)

/** Whether something is measured: not at all in this workout, not yet, now, no longer, or turned off to save the battery. */
enum class Signal { NONE, SEARCHING, FOUND, LOST, OFF }

/**
 * Why a workout stands (design SPEC §4.3): its owner paused it, nothing moves, or the watch is off the wrist. [key]:
 * what the database knows it by – for good; [label]: what the screens call it.
 */
enum class Halt(val key: Int, @StringRes val label: Int) {
    BY_HAND(0, R.string.label_paused), STILL(1, R.string.label_autopause), OFF_WRIST(2, R.string.label_watch_off);

    companion object {
        fun of(key: Int): Halt = entries.firstOrNull { it.key == key } ?: BY_HAND
    }
}

/** A pause there was, or is ([until] null). */
data class Pause(val from: Long, val until: Long?, val halt: Halt)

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
    /** For how much of the workout its way was measured, in milliseconds, where that ended before it ([WorkoutMeter.blind]); null: for all of it. */
    val wayMs: Long? = null,
) {
    /** The mean speed of a workout that has lasted [time], in millimetres a second. */
    fun average(time: Long): Int = (wayMs ?: time).let { if (it >= 1000) (distance * 1000 / it).toInt() else 0 }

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
    /** [Figures.wayMs]. */
    val wayMs: Long? = null,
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
 * A pause by hand begins and ends when it is said to; one that the watch makes by itself ([Halt.STILL],
 * [Halt.OFF_WRIST]) is told of late, and so is its end: what is measured in it waits, and counts from the moment it
 * turns out to have been over. The steps made while the pause was one belong to no part of the workout, and still to
 * the day: [minutes] has their way, so that nobody else has to tell which steps those were.
 *
 * All is kept by the minute of the wall clock, as [clock] has it, the time at which the watch started: the day's
 * minutes take their part from there ([minutes]). Pure, and for one thread.
 */
class WorkoutMeter(val kind: WorkoutKind, private val body: Body, private val clock: Long, private val carried: Carried = Carried()) {
    /** A stretch without a pause; [until] null: it goes on. [halt]: why it ended. */
    private class Run(val from: Long, var until: Long? = null, var halt: Halt = Halt.BY_HAND) {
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

        /** Steps made in an automatic pause: the day's, not the workout's. */
        var aside = 0
    }

    private class Made(val at: Long, val steps: Int)

    /** Something measured at [at], in a pause the watch made by itself: [count] counts it, if it wasn't one any more. */
    private class Told(val at: Long, val count: () -> Unit)

    private val runs = ArrayList<Run>()
    private val minutes = TreeMap<Long, Minute>()

    /** When the workout was ended, while it can still be gone on with; whether a run was cut by that; and what has been told of the time since. */
    private var endedAt: Long? = null
    private var cut = false
    private val late = ArrayList<() -> Unit>()
    private val told = ArrayList<Told>()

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

    /** When positions were given up for good ([blind]), and for how long the workout had lasted then. */
    private var wayMs: Long? = carried.wayMs
    private var blind = false

    private val newBeats = ArrayList<Beat>()
    private val newFixes = ArrayList<Fix>()

    val paused: Boolean get() = runs.lastOrNull()?.until != null

    /** Why it stands; null while it goes on. */
    val halt: Halt? get() = runs.lastOrNull()?.let { if (it.until != null) it.halt else null }

    /** The pauses there were; the one under way ends with null. */
    val pauses: List<Pause>
        get() = runs.mapIndexedNotNull { index, run ->
            val until = run.until ?: return@mapIndexedNotNull null
            val next = runs.getOrNull(index + 1)
            if (next == null && endedAt != null && cut) null else Pause(until, next?.from, run.halt)
        }

    /**
     * The stretches whose steps the workout answers for, each from – until, the one under way with null: those it ran
     * in, and on foot its automatic pauses.
     */
    val stretches: List<Pair<Long, Long?>>
        get() = runs.map { it.from to it.until } + if (kind.motion == Motion.ON_FOOT) pauses.filter { it.halt == Halt.STILL }.map { it.from to (it.until ?: endedAt) } else emptyList()

    /** Begins, or goes on after a pause – a while ago, perhaps, but not before the pause began. */
    fun go(at: Long) {
        val until = runs.lastOrNull()?.let { it.until ?: return }
        runs += Run(maxOf(at, until ?: at))
        settle()
    }

    /** Stands since [at], for [halt]. Standing already, it stands for another reason from then on. */
    fun pause(at: Long, halt: Halt = Halt.BY_HAND) {
        val run = runs.lastOrNull() ?: return
        val until = run.until
        if (until == null) {
            run.until = maxOf(at, run.from)
            run.halt = halt
        } else if (run.halt != halt) {
            // What was measured until now was measured in the pause as it was
            settle()
            val from = maxOf(at, until)
            runs += Run(from, from, halt)
        }
    }

    /** There are no positions any more, from [at] on: the battery is low. Without steps the way ends with them. */
    fun blind(at: Long) {
        if (blind) return
        blind = true
        if (kind.motion != Motion.ON_FOOT && wayMs == null) wayMs = activeMs(at)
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

    /**
     * The workout was over at [at] already, and nobody said so: what came after that isn't part of it. Only of what
     * wasn't given away yet: neither the [minutes] nor [takeBeats] and [takeRoute] take anything back. Gives back
     * when it ended: with the last pause before [at], if it stood then. The steps made since are the day's: on foot
     * it has them already and hears of their way as of those of a pause, of the others it hears now ([returned]).
     */
    fun cut(at: Long): Long {
        settle()
        while (runs.size > 1 && runs.last().from >= at) runs.removeAt(runs.lastIndex)
        val run = runs.lastOrNull() ?: return at
        val over = maxOf(run.from, minOf(run.until ?: at, at))
        run.until = over
        cut = true
        endedAt = over
        late.clear()
        undecided.removeAll { it.at > over }
        newBeats.removeAll { it.at > over }
        newFixes.removeAll { it.at > over }
        wayMs = wayMs?.let { minOf(it, activeMs(over)) }
        for ((minute, of) in minutes.tailMap(minuteAt(over), false).toMap()) {
            if (kind.motion == Motion.CARRIED && of.steps > 0) returned += MinuteSteps(minute, of.steps)
            minutes[minute] = Minute().apply { aside = of.aside + if (kind.motion == Motion.CARRIED) 0 else of.steps }
        }
        distanceTold = 0
        energyTold = 0
        return over
    }

    /** Steps the day was never told of, because something carried whoever made them – so it seemed, until the workout was [cut]. */
    val returned = ArrayList<MinuteSteps>()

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
        if (made > 0) add(at) { made(made, at) }
    }

    private fun made(steps: Int, at: Long) {
        if (!active(at)) {
            if (kind.motion == Motion.ON_FOOT && pauses.any { it.halt == Halt.STILL && at >= it.from && (it.until == null || at < it.until) }) minuteOf(at).aside += steps
            return
        }
        minuteOf(at).steps += steps
        if (kind.motion != Motion.ON_FOOT) return
        recentSteps += Made(at, steps)
        while (recentSteps.size > 1 && at - recentSteps.first().at > RECENT_MS) recentSteps.removeFirst()
        undecided += Made(at, steps)
    }

    /** Counts what was measured at [at] – now, or, in a pause the watch made by itself, once it is known whether it was one then. */
    private fun add(at: Long, count: () -> Unit) {
        val last = runs.lastOrNull()
        val until = last?.until
        if (until != null && at >= until && last.halt != Halt.BY_HAND) told += Told(at, count) else count()
    }

    /** What waits of the minutes before [before] is counted, as things stand. */
    private fun settle(before: Long = Long.MAX_VALUE) {
        if (told.isEmpty()) return
        val known = told.filter { minuteAt(it.at) < before }
        told.removeAll(known.toSet())
        known.forEach { it.count() }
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
        add(fix.at) { way(before, fix) }
    }

    /** The way from one position to the next, [fix], and the route's part of it. */
    private fun way(before: Fix?, fix: Fix) {
        val run = runs.firstOrNull { it.has(fix.at) } ?: return
        // The route has a position a second while there is movement: standing still adds nothing to it
        if (fix.speed >= MOVING_M_PER_S || newFixes.isEmpty()) newFixes += fix
        if (before == null) return
        if (!run.has(before.at)) {
            // The receiver was off in the pause: the way since the workout goes on is the line from where it stood
            if (kind.motion != Motion.ON_FOOT && before.at < run.from && fix.at - run.from in GAP_MS..LOST_MS) between(before, fix, since = run.from)
            return
        }
        val gap = fix.at - before.at
        if (gap <= GAP_MS) {
            // m/s × ms = mm
            val minute = minuteOf(before.at + gap / 2)
            minute.way += (before.speed + fix.speed) / 2.0 * gap
            minute.measuredMs += gap
            val last = covers.lastOrNull()
            if (last != null && last[1] == before.at) last[1] = fix.at else covers += longArrayOf(before.at, fix.at)
        } else if (kind.motion != Motion.ON_FOOT && gap <= LOST_MS) {
            between(before, fix, since = before.at)
        }
    }

    /**
     * The straight line over a gap the receiver was lost in, or off, spread evenly over the minutes since [since]. A
     * pause may have been travelled: no more than what the speed now makes possible, and a half.
     */
    private fun between(from: Fix, to: Fix, since: Long) {
        val length = to.at - since
        val way = (metres(from, to) * 1000).let { if (since > from.at) minOf(it, to.speed * 1.5 * length) else it }
        var at = since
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
        add(at) { beat(now) }
    }

    private fun beat(now: Beat) {
        if (!active(now.at)) return
        val value = now.bpm
        minuteOf(now.at).apply {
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
        if (metres > 0) add(at) { if (active(at)) minuteOf(at).climbed += metres * 1000.0 }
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
                blind -> Signal.OFF
                good.let { it != null && now - it.at <= SILENT_MS } -> Signal.FOUND
                good != null -> Signal.LOST
                else -> Signal.SEARCHING
            },
            heartSignal = when {
                heart != null -> Signal.FOUND
                beat == null && contact -> Signal.SEARCHING
                else -> Signal.LOST
            },
            wayMs = wayMs,
        )
    }

    /**
     * What the workout is to its day, minute by minute, from the minute [from] up to, not with, [until]: how long it
     * lasted in each, the energy, and the way made on foot – that of a bicycle, a horse, wheels or skis is the
     * workout's alone (owner's D160). The steps of its automatic pauses are walked as any others of the day: they
     * have their way and their energy here, and no time.
     */
    fun minutes(now: Long, from: Long, until: Long = Long.MAX_VALUE): List<WorkoutMinute> {
        settle(until)
        return told(now, from, until)
    }

    /** The minutes from [from] on as they stand now, though they may yet turn out otherwise: for whoever has to go on without this meter. */
    fun waiting(now: Long, from: Long): List<WorkoutMinute> = told(now, from, Long.MAX_VALUE)

    private fun told(now: Long, from: Long, until: Long): List<WorkoutMinute> {
        decide(now)
        val parts = parts(now)
        val length = lengths(parts)
        return parts.filter { it.minute in from..<until && (it.activeMs > 0 || it.of.aside > 0) }.map { part ->
            val stretch = stretch(part, length)
            val aside = part.of.aside.toLong() * body.strideMm
            WorkoutMinute(
                minute = part.minute,
                seconds = (part.activeMs / 1000).toInt(),
                distance = when (kind.motion) {
                    Motion.ON_FOOT -> stretch.distanceMm
                    Motion.IN_PLACE -> part.of.steps.toLong() * body.strideMm
                    Motion.CARRIED -> 0
                } + aside,
                energy = (if (part.activeMs > 0) kind.effort.active(stretch, body) else 0) + Effort.OnFoot.active(Stretch(0, aside), body),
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
