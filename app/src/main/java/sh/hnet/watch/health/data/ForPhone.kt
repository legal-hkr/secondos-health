package sh.hnet.watch.health.data

import sh.hnet.watch.health.workout.Motion
import sh.hnet.watch.health.workout.WorkoutKind

/**
 * A stretch of a quarter of an hour, [from] up to [until] in milliseconds from the quarter's start, and what of the
 * quarter was made in it: steps, their distance in millimetres and the active energy in calories.
 */
data class Part(val from: Int, val until: Int, val steps: Int, val distance: Long, val energy: Long)

/** A stretch of time by the clock, in milliseconds since 1970. */
data class Clocked(val from: Long, val until: Long)

/**
 * What the phone gets of the workouts (LOGIKA §57). Health Connect keeps no distance or energy with a workout: whoever
 * shows one asks what was made between its start and its end, and of a record that lies only partly in between counts
 * the share of its time. A quarter in which a workout began or ended is therefore told in its [parts] – each on its
 * own side of that moment –, and what lies in the workout is what was made in its time. That is all of it, also what
 * someone walks in a pause: the workout itself doesn't count that, but the day does, and there is no other time to
 * tell it at. Pure.
 */
object ForPhone {
    private const val MINUTE_MS = 60_000L
    private const val QUARTER_MS = Recorder.QUARTER_MINUTES * MINUTE_MS

    /** [ownWay]: the workout in it is told to have made a way of its own in that time. */
    private class Stretch(val from: Long, val until: Long, val workout: Boolean, val ownWay: Boolean) {
        var steps = 0
        var distance = 0L
        var energy = 0L

        /** For how much of the minute that begins at [minute] it lasts. */
        fun within(minute: Long): Long = minOf(until, minute + MINUTE_MS) - maxOf(from, minute)

        fun add(steps: Int, distance: Long, energy: Long) {
            this.steps += steps
            // What someone walks while they stand with a bicycle lies within the way the workout itself is told to have
            // made, and would take its place there (Health Connect counts one record of a kind at a time)
            if (!ownWay) this.distance += distance
            this.energy += energy
        }
    }

    /**
     * The quarter that begins with the minute [quarter] in its parts, by its [minutes] and the [workouts] that lie in
     * it; [waysTold]: the phone writes down the ways of those that carry. None when it is what it is: no workout in it,
     * or all of it in one that has no such way.
     *
     * A minute in which a workout began or ended says itself what of it was the workout's; every other one lies on
     * one side. Two workouts within a minute can't be told apart in it: the one that has more of the minute gets all.
     */
    fun parts(quarter: Long, minutes: List<Minute>, workouts: List<Workout>, waysTold: Boolean = true): List<Part> {
        val begins = quarter * MINUTE_MS
        val ends = begins + QUARTER_MS
        val stretches = ArrayList<Stretch>()
        var at = begins
        for (workout in workouts.sortedBy { it.start }) {
            val from = maxOf(workout.start, at)
            val until = if (workout.running) ends else minOf(workout.end, ends)
            if (until <= from) continue
            if (from > at) stretches += Stretch(at, from, workout = false, ownWay = false)
            stretches += Stretch(from, until, workout = true, ownWay = waysTold && workout.distance > 0 && WorkoutKind.of(workout.kind).motion == Motion.CARRIED)
            at = until
        }
        if (stretches.isEmpty()) return emptyList()
        if (at < ends) stretches += Stretch(at, ends, workout = false, ownWay = false)
        if (stretches.size == 1 && !stretches[0].ownWay) return emptyList()
        for (minute in minutes) {
            val start = minute.minute * MINUTE_MS
            fun most(ofWorkout: Boolean) = stretches.filter { it.workout == ofWorkout && it.within(start) > 0 }.maxByOrNull { it.within(start) }
            val inside = most(ofWorkout = true)
            val outside = most(ofWorkout = false)
            if (inside != null && outside != null) {
                inside.add(minute.workoutSteps, minute.workoutDistance, minute.workoutEnergy)
                outside.add(
                    (minute.steps - minute.workoutSteps).coerceAtLeast(0),
                    (minute.distance - minute.workoutDistance).coerceAtLeast(0),
                    (minute.energy - minute.workoutEnergy).coerceAtLeast(0),
                )
            } else {
                (inside ?: outside)?.add(minute.steps, minute.distance, minute.energy)
            }
        }
        return stretches.filter { it.steps > 0 || it.distance > 0 || it.energy > 0 }
            .map { Part((it.from - begins).toInt(), (it.until - begins).toInt(), it.steps, it.distance, it.energy) }
    }

    /** The pauses of a workout that lasted from [start] to [end], as far as they lie in it, in order. */
    fun pauses(start: Long, end: Long, pauses: List<WorkoutPause>): List<Clocked> {
        val told = ArrayList<Clocked>()
        var at = start
        for (pause in pauses.sortedBy { it.start }) {
            val from = maxOf(pause.start, at)
            // 0: it was still in it
            val until = if (pause.until == 0L) end else minOf(pause.until, end)
            if (until <= from) continue
            told += Clocked(from, until)
            at = until
        }
        return told
    }

    /**
     * The sets of a strength training by the clock: they are kept in the workout's own time, which stands still in its
     * [paused] stretches ([pauses]) – a set with a pause in it comes out as what was before it and what was after.
     */
    fun sets(start: Long, end: Long, paused: List<Clocked>, sets: List<WorkoutSet>): List<Clocked> {
        val told = ArrayList<Clocked>()
        // A stretch between two pauses, by the clock and with the workout's own time at its start
        var from = start
        var own = 0L
        for (until in paused.map { it.from } + end) {
            val length = until - from
            for (set in sets.sortedBy { it.start }) {
                val begun = maxOf(set.start, own)
                val done = minOf(set.until, own + length)
                if (done > begun) told += Clocked(from + begun - own, from + done - own)
            }
            own += length
            from = paused.firstOrNull { it.from == until }?.until ?: end
        }
        return told
    }
}
