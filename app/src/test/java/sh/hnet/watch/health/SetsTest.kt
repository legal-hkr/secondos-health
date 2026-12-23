package sh.hnet.watch.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.watch.health.workout.Cue
import sh.hnet.watch.health.workout.Done
import sh.hnet.watch.health.workout.Plan
import sh.hnet.watch.health.workout.Sets
import sh.hnet.watch.health.workout.StrengthChoice

class SetsTest {
    private val s = 1000L
    private val min = 60_000L

    /** Two exercises of two sets, a minute between the sets, two between the exercises. */
    private val plan = Plan.Counted(exercises = 2, sets = 2, betweenSets = min, betweenExercises = 2 * min)

    @Test fun aPlanIsReadAsItWasWritten() {
        for (plan in listOf(Plan.Free, Plan.Lasting(30 * min), plan)) assertEquals(plan, Plan.of(plan.written))
        for (other in listOf("", "time", "time x", "time -5", "sets 1 2 3", "distance 5000")) assertEquals(Plan.Free, Plan.of(other))
    }

    @Test fun aChoiceIsReadAsItWasWritten() {
        val choice = StrengthChoice(minutes = 15, custom = 75, own = true, exercises = 7, sets = 3, betweenExercises = 90, betweenSets = 45)
        assertEquals(choice, StrengthChoice.of(choice.written()))
        assertEquals(75 * min, choice.lasting.ms)
        assertEquals(Plan.Counted(7, 3, 45 * s, 90 * s), choice.counted)
        // Not one of what can be chosen
        for (other in listOf(null, "", "30 0 0 5 4 120", "17 0 0 5 4 120 60", "30 0 1 5 4 120 60", "30 0 0 0 4 120 60")) assertEquals(StrengthChoice(), StrengthChoice.of(other))
    }

    @Test fun withoutAPlanTheNextSetBeginsAtOnce() {
        val sets = Sets(Plan.Free)
        assertEquals(1, sets.now.number)
        assertEquals(90 * s, sets.now.set(90 * s))
        // On whole seconds: the set's time and the workout's change together
        assertTrue(sets.end(90 * s + 700))
        assertEquals(listOf(Done(1, 0, 90 * s)), sets.done)
        assertEquals(2, sets.now.number)
        assertEquals(0, sets.now.rest(91 * s))
        assertEquals(1 * s, sets.now.set(91 * s))
        assertFalse(sets.now.allDone)
        assertEquals(null, sets.next(0))
    }

    @Test fun aRestComesAfterASetAndALongerOneAfterAnExercise() {
        val sets = Sets(plan)
        sets.end(1 * min)
        assertEquals(40 * s, sets.now.rest(80 * s))
        assertEquals(Cue(2 * min, long = false), sets.next(80 * s))
        // The rest over, the set begins by itself
        assertEquals(0, sets.now.rest(2 * min))
        assertEquals(null, sets.next(2 * min))
        assertEquals(30 * s, sets.now.set(2 * min + 30 * s))
        sets.end(3 * min)
        assertEquals(2 * min, sets.now.rest(3 * min))
        sets.end(6 * min)
        sets.end(8 * min)
        assertTrue(sets.now.allDone)
        assertFalse(sets.end(9 * min))
        assertEquals(null, sets.next(9 * min))
        assertEquals(listOf(Done(1, 0, 1 * min), Done(2, 2 * min, 3 * min), Done(3, 5 * min, 6 * min), Done(4, 7 * min, 8 * min)), sets.done)
    }

    @Test fun aSetDoneInItsRestIsDone() {
        val sets = Sets(plan)
        sets.end(1 * min)
        sets.end(1 * min + 20 * s)
        assertEquals(Done(2, 80 * s, 80 * s), sets.done.last())
        // The rest after it is the one between the exercises, from now
        assertEquals(2 * min, sets.now.rest(80 * s))
    }

    @Test fun aTimeIsToldWhenItIsReachedAndFiveMinutesLater() {
        val sets = Sets(Plan.Lasting(30 * min))
        assertEquals(Cue(30 * min, long = true), sets.next(0))
        sets.end(10 * min)
        assertEquals(Cue(30 * min, long = true), sets.next(29 * min))
        assertEquals(Cue(35 * min, long = true), sets.next(30 * min))
        assertEquals(null, sets.next(35 * min))
    }

    @Test fun aTrainingGoneOnWithStandsWhereItStood() {
        val before = Sets(plan)
        before.end(1 * min)
        before.end(3 * min)
        val after = Sets(plan, before.done)
        assertEquals(before.now, after.now)
        assertEquals(3, after.now.number)
    }
}
