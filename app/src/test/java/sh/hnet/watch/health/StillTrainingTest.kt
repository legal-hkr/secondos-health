package sh.hnet.watch.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.watch.health.workout.Doubt
import sh.hnet.watch.health.workout.Halt
import sh.hnet.watch.health.workout.Question
import sh.hnet.watch.health.workout.StillTraining
import sh.hnet.watch.health.workout.WorkoutKind

class StillTrainingTest {
    private val s = 1000L
    private val min = 60_000L

    private fun StillTraining.beats(from: Long, until: Long, bpm: Int) {
        for (at in from until until step s) beat(at, bpm)
    }

    /** Asked at every full second of the stretch: when it first was a question. */
    private fun StillTraining.asked(from: Long, until: Long): Long? = (from..until step s).firstOrNull { look(it, it) != null }

    @Test fun aCalmHeartIsAskedAboutAfterFifteenMinutes() {
        val training = StillTraining(WorkoutKind.STRENGTH, resting = 60)
        training.goes(0)
        training.beats(0, 10 * min, 120)
        training.beats(10 * min, 30 * min, 75)
        // The middle of fifteen readings: calm eight seconds in
        val question = training.look(30 * min, 30 * min)!!
        assertEquals(Doubt.CALM, question.why)
        assertEquals(10 * min + 7 * s, question.since)
        assertEquals(15, Question(WorkoutKind.STRENGTH, Doubt.CALM, since = 10 * min, askedAt = 25 * min).minutes(26 * min))
    }

    @Test fun aHeartAboveThatIsTraining() {
        val training = StillTraining(WorkoutKind.STRENGTH, resting = 60)
        training.goes(0)
        training.beats(0, 60 * min, 76)
        assertEquals(null, training.look(60 * min, 60 * min))
    }

    @Test fun whoeverWalksCalmlyIsTraining() {
        val training = StillTraining(WorkoutKind.WALK, resting = 60)
        training.goes(0)
        training.beats(0, 40 * min, 70)
        training.moved(last = 40 * min, steady = 40 * min)
        assertEquals(null, training.look(40 * min, 40 * min))
        // Stopped: fifteen minutes from the last of the walking
        training.beats(40 * min, 56 * min, 70)
        assertEquals(40 * min, training.look(56 * min, 56 * min)?.since)
    }

    @Test fun goneOnWithACalmHeartIsAskedAboutAgainOnlyAfterItRose() {
        val training = StillTraining(WorkoutKind.YOGA, resting = 60)
        training.goes(0)
        training.beats(0, 20 * min, 70)
        assertTrue(training.look(20 * min, 20 * min) != null)
        training.answered(20 * min)
        training.beats(20 * min, 60 * min, 70)
        assertEquals(null, training.look(60 * min, 60 * min))
        training.beats(60 * min, 65 * min, 110)
        training.beats(65 * min, 81 * min, 70)
        assertEquals(Doubt.CALM, training.look(81 * min, 81 * min)?.why)
    }

    @Test fun aQuestionGoesWhenTheHeartRises() {
        val training = StillTraining(WorkoutKind.YOGA, resting = 60)
        training.goes(0)
        training.beats(0, 16 * min, 70)
        assertTrue(training.look(16 * min, 16 * min) != null)
        // A sensor that loses the skin takes nothing back
        training.beat(17 * min, null)
        assertTrue(training.look(17 * min, 17 * min) != null)
        training.beats(17 * min, 18 * min, 120)
        assertEquals(null, training.look(18 * min, 18 * min))
    }

    @Test fun withoutARestingRateTheMovementTells() {
        val training = StillTraining(WorkoutKind.WALK, resting = null)
        training.goes(0)
        training.moved(last = 10 * min, steady = 10 * min)
        training.beats(0, 39 * min, 65)
        assertEquals(40 * min, training.asked(10 * min, 45 * min))
        assertEquals(Doubt.STILL, training.question?.why)
        assertEquals(30, training.question?.minutes(40 * min))
        // Again after another half an hour
        training.answered(41 * min)
        assertEquals(71 * min, training.asked(41 * min, 80 * min))
        assertEquals(60, training.question?.minutes(71 * min))
        // Where nothing can be seen to move nothing is asked
        val yoga = StillTraining(WorkoutKind.YOGA, resting = null)
        yoga.goes(0)
        assertEquals(null, yoga.look(180 * min, 180 * min))
    }

    @Test fun aLongPauseIsAskedAbout() {
        for (halt in listOf(Halt.BY_HAND, Halt.OFF_WRIST)) {
            val training = StillTraining(WorkoutKind.YOGA, resting = 60)
            training.goes(0)
            training.halts(halt, 10 * min)
            assertEquals(40 * min, training.asked(10 * min, 60 * min))
            assertEquals(Question(WorkoutKind.YOGA, Doubt.PAUSED, 10 * min, 40 * min), training.question)
            // On again: no question any more
            training.goes(41 * min)
            assertEquals(null, training.look(41 * min, 41 * min))
        }
    }

    @Test fun nobodyAnsweringForAnHourEndsIt() {
        val training = StillTraining(WorkoutKind.WALK, resting = 60)
        training.goes(0)
        training.halts(Halt.STILL, 5 * min)
        assertEquals(35 * min, training.asked(5 * min, 60 * min))
        assertEquals(Doubt.STILL, training.question?.why)
        assertFalse(training.over(94 * min))
        assertTrue(training.over(95 * min))
        assertEquals(5 * min, training.question?.since)
    }

    @Test fun aSetEndedIsASignOfLife() {
        val training = StillTraining(WorkoutKind.STRENGTH, resting = 60)
        training.goes(0)
        training.beats(0, 14 * min, 70)
        training.touched(14 * min)
        training.beats(14 * min, 28 * min, 70)
        assertEquals(null, training.look(28 * min, 28 * min))
        training.beats(28 * min, 30 * min, 70)
        assertEquals(14 * min, training.look(30 * min, 30 * min)?.since)
    }

    @Test fun aCalmPauseIsNoReasonToAskOnceItGoesOn() {
        val training = StillTraining(WorkoutKind.STRENGTH, resting = 60)
        training.goes(0)
        training.halts(Halt.BY_HAND, min)
        training.beats(min, 26 * min, 70)
        training.goes(26 * min)
        training.beats(26 * min, 40 * min, 70)
        assertEquals(null, training.look(40 * min, 40 * min))
        // Fifteen minutes of it in the workout itself are
        training.beats(40 * min, 42 * min, 70)
        assertEquals(26 * min, training.look(42 * min, 42 * min)?.since)
    }

    @Test fun whatCarriesStandsStillOnlyWhereItCanBeSeen() {
        val training = StillTraining(WorkoutKind.BIKE, resting = null)
        training.goes(0)
        for (at in 0..60 * min step s) training.unseen(at)
        assertEquals(null, training.look(60 * min, 60 * min))
        assertEquals(60 * min, training.openSince(60 * min))
        assertEquals(60 * min, training.look(90 * min, 90 * min)?.since)
    }

    @Test fun theMinutesOfACalmHeartWaitWhileTheSensorIsSilentForAMoment() {
        val training = StillTraining(WorkoutKind.STRENGTH, resting = 60)
        training.goes(0)
        training.beats(0, 5 * min, 70)
        training.beat(5 * min, null)
        training.look(5 * min + 30 * s, 5 * min + 30 * s)
        assertEquals(14 * s, training.openSince(5 * min + 30 * s))
        // Silent for longer, nothing is known any more, and nothing waits
        training.look(7 * min, 7 * min)
        assertEquals(null, training.openSince(7 * min))
    }
}
