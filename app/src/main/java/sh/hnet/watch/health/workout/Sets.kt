package sh.hnet.watch.health.workout

/** What a strength training is to be (design SPEC §4.7): nothing set beforehand, a time, or so many sets. */
sealed interface Plan {
    /** As the database keeps it, for good: "free", "time 1800000", "sets 5 4 60000 120000". */
    val written: String
        get() = when (this) {
            Free -> "free"
            is Lasting -> "time $ms"
            is Counted -> "sets $exercises $sets $betweenSets $betweenExercises"
        }

    /** "Szybki start": the sets are counted, and that is all. */
    data object Free : Plan

    /** "Cel: czas": it is to last [ms]. */
    data class Lasting(val ms: Long) : Plan

    /** "Cel: serie": [exercises] of [sets] sets each, with a rest of [betweenSets] and of [betweenExercises], in milliseconds. */
    data class Counted(val exercises: Int, val sets: Int, val betweenSets: Long, val betweenExercises: Long) : Plan {
        val all: Int get() = exercises * sets
    }

    companion object {
        /** What was [written]; what can't be read – by a later version, perhaps – is a training without a goal. */
        fun of(written: String): Plan {
            val words = written.split(' ')
            val numbers = words.drop(1).map { it.toLongOrNull()?.takeIf { number -> number > 0 } ?: return Free }
            return when {
                words[0] == "time" && numbers.size == 1 -> Lasting(numbers[0])
                words[0] == "sets" && numbers.size == 4 -> Counted(numbers[0].toInt(), numbers[1].toInt(), numbers[2], numbers[3])
                else -> Free
            }
        }
    }
}

/**
 * What the strength training's own pages were last set to, offered the next time (design SPEC §4.7): the time in
 * minutes – [custom]: chosen with the picker, "Własne" –, and the four numbers of the sets, the rests in seconds.
 */
data class StrengthChoice(
    val minutes: Int = 30,
    val custom: Int = 0,
    val own: Boolean = false,
    val exercises: Int = 5,
    val sets: Int = 4,
    val betweenExercises: Int = 120,
    val betweenSets: Int = 60,
) {
    /** The time goal chosen, in minutes. */
    val time: Int get() = if (own) custom else minutes

    val lasting: Plan.Lasting get() = Plan.Lasting(time * 60_000L)
    val counted: Plan.Counted get() = Plan.Counted(exercises, sets, betweenSets * 1000L, betweenExercises * 1000L)

    fun written(): String = listOf(minutes, custom, if (own) 1 else 0, exercises, sets, betweenExercises, betweenSets).joinToString(" ")

    companion object {
        /** The times offered, in minutes, besides one's own. */
        val TIMES = listOf(10, 15, 30, 60)
        const val MOST_HOURS = 5
        const val STEP_MINUTES = 5
        val EXERCISES = 1..20
        val SETS = 1..10

        /** The rests there can be, in seconds, by [REST_STEP]. */
        val RESTS = 15..600
        const val REST_STEP = 15

        /** What was [written]; anything it can't have written is as nothing was. */
        fun of(written: String?): StrengthChoice {
            val n = written.orEmpty().split(' ').mapNotNull { it.toIntOrNull() }
            if (n.size != 7) return StrengthChoice()
            val choice = StrengthChoice(n[0], n[1], n[2] == 1, n[3], n[4], n[5], n[6])
            val times = choice.minutes in TIMES && choice.custom in 0..MOST_HOURS * 60 + 55 && (!choice.own || choice.custom > 0)
            return choice.takeIf { times && it.exercises in EXERCISES && it.sets in SETS && it.betweenExercises in RESTS && it.betweenSets in RESTS } ?: StrengthChoice()
        }
    }
}

/** A set that was ended: its [number] from 1, and its time, in milliseconds of the workout's own time – its pauses left out. */
data class Done(val number: Int, val from: Long, val until: Long)

/**
 * Where a strength training stands: [done] sets are ended, and the one on top began, or will begin after a rest, at
 * [from] of the workout's own time. What the screens show follows from it and from the time alone.
 */
data class SetsNow(val plan: Plan, val done: Int, val from: Long) {
    /** The set on top, counted from 1. */
    val number: Int get() = done + 1

    /** Every set of the plan is ended. */
    val allDone: Boolean get() = plan is Plan.Counted && done >= plan.all

    /** How much of the rest before the set on top is left at [time]; 0: it has begun. */
    fun rest(time: Long): Long = (from - time).coerceAtLeast(0)

    /** For how long the set on top has gone on at [time]. */
    fun set(time: Long): Long = (time - from).coerceAtLeast(0)
}

/** A moment that is told with a haptic, at [at] of the workout's own time; [long]: a longer one. */
data class Cue(val at: Long, val long: Boolean)

/**
 * The sets of a strength training as they are made (design SPEC §4.7). [end] always counts the set on top, also while
 * the rest before it goes on, and what comes next begins: the rest the plan has there, or the next set at once. A rest
 * over, the set begins by itself. All in the workout's own time, on whole seconds of it, so that the times on the
 * screen change together. Pure.
 */
class Sets(val plan: Plan, before: List<Done> = emptyList()) {
    private val ended = ArrayList(before)
    val done: List<Done> get() = ended
    private var from = after(ended.lastOrNull())

    val now: SetsNow get() = SetsNow(plan, ended.size, from)

    /** The set on top is done at [time]; false when there is none left to do. */
    fun end(time: Long): Boolean {
        if (now.allDone) return false
        val at = time / SECOND_MS * SECOND_MS
        // Done before its rest was over: it took no time of its own that anyone could know
        ended += Done(ended.size + 1, minOf(from, at), at)
        from = after(ended.last())
        return true
    }

    private fun after(last: Done?): Long = when {
        last == null -> 0
        plan !is Plan.Counted || last.number >= plan.all -> last.until
        last.number % plan.sets == 0 -> last.until + plan.betweenExercises
        else -> last.until + plan.betweenSets
    }

    /** The next moment after [time] that is told: a rest is over, the time set is reached, and five minutes more have passed. */
    fun next(time: Long): Cue? = when (plan) {
        Plan.Free -> null
        is Plan.Lasting -> listOf(Cue(plan.ms, long = true), Cue(plan.ms + LATE_MS, long = true)).firstOrNull { it.at > time }
        is Plan.Counted -> Cue(from, long = false).takeIf { !now.allDone && it.at > time }
    }

    companion object {
        /** So long over a time goal is a lot (design SPEC §4.7). */
        const val LATE_MS = 5 * 60_000L
        private const val SECOND_MS = 1_000L
    }
}
