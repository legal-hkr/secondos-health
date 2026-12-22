package sh.hnet.watch.health

import org.junit.Assert.assertEquals
import org.junit.Test
import sh.hnet.watch.health.data.Day
import sh.hnet.watch.health.data.Congrats
import sh.hnet.watch.health.data.Congrats.Moment

class CongratsTest {
    /** A day with the goals 8000 steps, 200 kcal and 10 hours, unless others are given. */
    private fun day(steps: Int = 0, energy: Long = 0, hours: Int = 0, congratulated: Int = 0, goal: Int = 8000) =
        Day(day = 20_808, steps = steps, distance = steps * 700L, goal = goal, hours = hours, hoursGoal = 10, energy = energy, energyGoal = 200, congratulated = congratulated)

    private val goals = Congrats.STEPS or Congrats.ENERGY or Congrats.MOVE

    @Test fun aGoalIsReachedByTheGoalTheDayHas() {
        assertEquals(0, Congrats.earned(day(7999, 199_999, 9)))
        assertEquals(Congrats.STEPS, Congrats.earned(day(8000, 199_999, 9)))
        // The energy's goal is in kilocalories, the energy in calories
        assertEquals(Congrats.ENERGY, Congrats.earned(day(7999, 200_000, 9)))
        assertEquals(Congrats.MOVE, Congrats.earned(day(7999, 199_999, 10)))
        // All three together are a thing of their own to be congratulated for
        assertEquals(goals or Congrats.EVERY, Congrats.earned(day(9000, 250_000, 12)))
        // A day without goals has reached none: nothing is congratulated for being there
        assertEquals(0, Congrats.earned(Day(20_808, 9000, 6_300_000, goal = 0, hours = 12, hoursGoal = 0, energy = 250_000, energyGoal = 0)))
    }

    @Test fun whatNobodySawIsShownTogetherWithWhatCameSince() {
        assertEquals(listOf(Moment.ENERGY, Moment.STEPS), Congrats.together(listOf(Moment.ENERGY), listOf(Moment.STEPS)))
        // Come back from a screen that went off before anyone saw it: not twice
        assertEquals(listOf(Moment.ENERGY), Congrats.together(listOf(Moment.ENERGY), listOf(Moment.ENERGY)))
        // The day complete: the one moment that says it all
        assertEquals(listOf(Moment.ALL), Congrats.together(listOf(Moment.ENERGY, Moment.STEPS), listOf(Moment.ALL)))
        assertEquals(listOf(Moment.MOVE), Congrats.together(emptyList(), listOf(Moment.MOVE)))
    }

    @Test fun theHourIsSaidAfterTheGoalsUnlessItReachedTheGoalOfHours() {
        assertEquals(listOf(Moment.STEPS, Moment.HOUR_COUNTED), Congrats.line(listOf(Moment.STEPS), Moment.HOUR_COUNTED))
        assertEquals(listOf(Moment.TIME_TO_MOVE), Congrats.line(emptyList(), Moment.TIME_TO_MOVE))
        assertEquals(listOf(Moment.MOVE), Congrats.line(listOf(Moment.MOVE), Moment.HOUR_COUNTED))
        assertEquals(listOf(Moment.ALL), Congrats.line(listOf(Moment.ALL), Moment.HOUR_COUNTED))
        assertEquals(emptyList<Moment>(), Congrats.line(emptyList(), null))
    }

    @Test fun aGoalIsCongratulatedOnceADay() {
        // Reached and not congratulated yet: due
        assertEquals(Congrats.STEPS, Congrats.due(day(8000)))
        // Congratulated already: more steps are no news
        assertEquals(0, Congrats.due(day(9000, congratulated = Congrats.STEPS)))
        assertEquals(Congrats.ENERGY, Congrats.due(day(9000, 200_000, congratulated = Congrats.STEPS)))
        // Nor is the goal raised after it was congratulated and reached once more: at 12 000 steps of 12 000 nothing is due
        assertEquals(0, Congrats.due(day(12_000, congratulated = Congrats.STEPS, goal = 12_000)))
        // Nothing, ever, for a goal missed
        assertEquals(0, Congrats.due(day(7999, 199_999, 9)))
    }

    @Test fun whatADayEarnedIsMarkedWithWhatItWasCongratulatedForBefore() {
        assertEquals(Congrats.STEPS, Congrats.marked(day(8000)).congratulated)
        // The goal was raised since: what the day was congratulated for stays, what it reaches now is added
        assertEquals(Congrats.STEPS or Congrats.ENERGY, Congrats.marked(day(9500, 200_000, congratulated = Congrats.STEPS, goal = 12_000)).congratulated)
        assertEquals(goals or Congrats.EVERY, Congrats.marked(day(9000, 250_000, 12, congratulated = Congrats.STEPS)).congratulated)
        // Nothing reached, nothing marked; and nothing else of the day is touched
        assertEquals(day(100), Congrats.marked(day(100)))
        // Marked, nothing is due any more
        assertEquals(0, Congrats.due(Congrats.marked(day(9000, 250_000, 12))))
    }

    @Test fun allThreeAreToldByWhatTheDayHasNotByWhatItWasCongratulatedFor() {
        // The steps goal was congratulated at 8000 and then raised to 12 000; at 9500 steps the other two goals are reached.
        // The day hasn't all three: each of the two has its own moment, and nothing is said of all
        val open = day(9500, 200_000, 10, congratulated = Congrats.STEPS, goal = 12_000)
        assertEquals(Congrats.ENERGY or Congrats.MOVE, Congrats.due(open))
        assertEquals(listOf(Moment.ENERGY, Moment.MOVE), Congrats.moments(Congrats.due(open)))
        // At 12 000 the day has all three – no goal is news, the day in bloom is
        val complete = day(12_000, 250_000, 11, congratulated = goals, goal = 12_000)
        assertEquals(Congrats.EVERY, Congrats.due(complete))
        assertEquals(listOf(Moment.ALL), Congrats.moments(Congrats.due(complete)))
        // Said once: marked, it isn't due again
        assertEquals(0, Congrats.due(Congrats.marked(complete)))
    }

    @Test fun eachGoalHasItsMomentAndTheLastOneIsForAll() {
        assertEquals(listOf(Moment.STEPS), Congrats.moments(Congrats.STEPS))
        // Two at once, the third still open: one after the other, in the goals' order
        assertEquals(listOf(Moment.STEPS, Moment.ENERGY), Congrats.moments(Congrats.due(day(8000, 200_000, 9))))
        // The third goal brings the moment for all three in place of its own
        assertEquals(listOf(Moment.ALL), Congrats.moments(Congrats.due(day(8000, 200_000, 10, congratulated = Congrats.STEPS or Congrats.ENERGY))))
        // So do two, or all three, that complete the day together: one moment, not a row of them
        assertEquals(listOf(Moment.ALL), Congrats.moments(Congrats.due(day(8000, 200_000, 10, congratulated = Congrats.STEPS))))
        assertEquals(listOf(Moment.ALL), Congrats.moments(Congrats.due(day(8000, 200_000, 10))))
        // Nothing due, nothing shown
        assertEquals(emptyList<Moment>(), Congrats.moments(0))
    }
}
