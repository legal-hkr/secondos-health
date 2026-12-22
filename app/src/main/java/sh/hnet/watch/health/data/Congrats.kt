package sh.hnet.watch.health.data

/**
 * Congratulations for a goal reached (design SPEC §1.3, §3.4; LOGIKA §37): once for each goal a day, and nothing, ever, for
 * one that was missed. What a day was congratulated for is kept with the day, as bits ([Day.congratulated]): one for each goal,
 * and one for the day that has all three.
 *
 * Pure Kotlin, so it is unit-tested: what a day is to be congratulated for by what it has reached, which of that is news,
 * and what is shown for it.
 */
object Congrats {
    const val STEPS = 1
    const val ENERGY = 2
    const val MOVE = 4

    /**
     * All three at once: a thing of its own to say – the day in bloom –, so that it goes by what the day has now,
     * not by what it was congratulated for. A goal raised after it was congratulated leaves its bit behind (the design: it
     * isn't congratulated again): going by the bits, the day would be told complete with that goal open (review).
     */
    const val EVERY = 8

    private const val GOALS = STEPS or ENERGY or MOVE

    /**
     * What is shown on the whole screen: a goal's own moment, or the one for all three; and the two of an hour on
     * the move ([sh.hnet.watch.health.move.MoveReminder]) – the reminder, and that the hour then counted.
     */
    enum class Moment { STEPS, ENERGY, MOVE, ALL, TIME_TO_MOVE, HOUR_COUNTED }

    /** What [day] has to be congratulated for, by the goals it has itself: each goal reached, and all three together. */
    fun earned(day: Day): Int {
        val goals = (if (day.reached) STEPS else 0) or (if (day.burned) ENERGY else 0) or (if (day.moved) MOVE else 0)
        return if (goals == GOALS) goals or EVERY else goals
    }

    /** What of that is news: what [day] wasn't congratulated for yet. */
    fun due(day: Day): Int = earned(day) and day.congratulated.inv()

    /** [day] as it is kept once that was looked at: congratulated for everything it has earned, and for what it was congratulated for before. */
    fun marked(day: Day): Day = day.copy(congratulated = day.congratulated or earned(day))

    /**
     * What to show for what is [due]: each goal's own moment, in the goals' order – or, when the day has all three,
     * the one moment for all of them in place of whatever completed them (the design: "three in a row would be a
     * lot").
     */
    fun moments(due: Int): List<Moment> = when {
        due and EVERY != 0 -> listOf(Moment.ALL)
        else -> listOfNotNull(Moment.STEPS.takeIf { due and STEPS != 0 }, Moment.ENERGY.takeIf { due and ENERGY != 0 }, Moment.MOVE.takeIf { due and MOVE != 0 })
    }

    /**
     * What is shown once someone looks, when [waiting] moments nobody has seen yet and [more] came: one after another
     * as they were reached – or the one for all three alone, which says the rest.
     */
    fun together(waiting: List<Moment>, more: List<Moment>): List<Moment> = (waiting + more).distinct().let { if (Moment.ALL in it) listOf(Moment.ALL) else it }

    /**
     * What is shown one after another: the [goals]' moments, then the [hour]'s – not where the day's goal of hours
     * is among the goals: that hour is what reached it, and one congratulation says it (the design: one, not two).
     */
    fun line(goals: List<Moment>, hour: Moment?): List<Moment> = goals + listOfNotNull(hour.takeIf { Moment.MOVE !in goals && Moment.ALL !in goals })
}
