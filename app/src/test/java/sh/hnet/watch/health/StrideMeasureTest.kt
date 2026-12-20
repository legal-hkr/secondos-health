package sh.hnet.watch.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.watch.health.calibration.SpeedSample
import sh.hnet.watch.health.calibration.StrideMeasure
import sh.hnet.watch.health.calibration.Verdict
import sh.hnet.watch.health.steps.StepReading

class StrideMeasureTest {
    private val start = 600_000L

    /**
     * A walk from [from] for [seconds]: a step every [stepMs] and a speed each second, the counter going on from
     * [count]. Its steps are then known to have all come – as after the counter was asked for them.
     */
    private fun walk(measure: StrideMeasure, from: Long, seconds: Int, stepMs: Long, speed: Float, accuracy: Float = 8f, count: Long = 1000, speeds: Boolean = true): Long {
        var steps = count
        val readings = ArrayList<StepReading>()
        var at = from
        while (at < from + seconds * 1000L) {
            readings += StepReading(steps++, at)
            at += stepMs
        }
        measure.steps(readings)
        measure.stepsKnown(from + seconds * 1000L)
        if (speeds) for (second in 0 until seconds) measure.speed(SpeedSample(from + second * 1000L, speed, accuracy))
        return steps
    }

    @Test fun aSteadyWalkGivesItsStepLength() {
        val measure = StrideMeasure()
        // 120 steps a minute at 1.5 m/s: 90 m in 120 steps, 0.75 m a step
        walk(measure, start, 300, stepMs = 500, speed = 1.5f)
        val outcome = measure.outcome()
        // The last speed came at 4:59: the fifth minute has all of its speeds but for its last second, which is no gap.
        // The first minute lacks the step that only said where the counter stood – 119 steps, a hair longer
        assertEquals(5, outcome.verdicts[Verdict.STEADY])
        assertEquals(750, outcome.strideMm)
    }

    @Test fun twoMinutesAreNotEnough() {
        val measure = StrideMeasure()
        walk(measure, start, 150, stepMs = 500, speed = 1.5f)
        val outcome = measure.outcome()
        assertNull(outcome.strideMm)
        assertEquals(2, outcome.verdicts[Verdict.STEADY])
    }

    @Test fun theMinutesAreCountedFromTheFirstSpeed() {
        val measure = StrideMeasure()
        // Walking for a while before the first position comes, 85 s in: three minutes fit before 4:25
        walk(measure, start, 265, stepMs = 500, speed = 1.5f, speeds = false)
        for (second in 85 until 265) measure.speed(SpeedSample(start + second * 1000L, 1.5f, 8f))
        assertEquals(750, measure.outcome().strideMm)
    }

    @Test fun aMinuteIsNotJudgedBeforeItsStepsAreKnownToHaveCome() {
        val measure = StrideMeasure()
        // The speeds of four minutes are there, the steps only of the first three and a half: the counter holds the rest
        var count = 1000L
        val readings = ArrayList<StepReading>()
        var at = start
        while (at < start + 210_000) {
            readings += StepReading(count++, at)
            at += 500
        }
        measure.steps(readings)
        for (second in 0 until 240) measure.speed(SpeedSample(start + second * 1000L, 1.5f, 8f))
        // Three minutes are whole; the fourth would look like a long stride with half its steps
        assertEquals(3, measure.outcome().verdicts[Verdict.STEADY])
        assertEquals(750, measure.outcome().strideMm)
        // The counter has handed everything over, and there were no more steps: the fourth is judged, and found wanting
        measure.stepsKnown(start + 240_000)
        val outcome = measure.outcome()
        assertEquals(3, outcome.verdicts[Verdict.STEADY])
        assertEquals(1, outcome.verdicts[Verdict.CADENCE])
    }

    @Test fun aMinuteWithRoughPositionsDoesNotCount() {
        val measure = StrideMeasure()
        var count = walk(measure, start, 60, stepMs = 500, speed = 1.5f)
        count = walk(measure, start + 60_000, 60, stepMs = 500, speed = 1.5f, accuracy = 45f, count = count)
        count = walk(measure, start + 120_000, 60, stepMs = 500, speed = 1.5f, count = count)
        walk(measure, start + 180_000, 60, stepMs = 500, speed = 1.5f, count = count)
        val outcome = measure.outcome()
        assertEquals(1, outcome.verdicts[Verdict.INEXACT])
        assertEquals(3, outcome.verdicts[Verdict.STEADY])
        assertEquals(750, outcome.strideMm)
    }

    @Test fun aMinuteWithAGapDoesNotCount() {
        val measure = StrideMeasure()
        walk(measure, start, 240, stepMs = 500, speed = 1.5f, speeds = false)
        // No speeds from 1:10 to 1:30
        for (second in 0 until 240) if (second !in 70 until 90) measure.speed(SpeedSample(start + second * 1000L, 1.5f, 8f))
        val outcome = measure.outcome()
        assertEquals(1, outcome.verdicts[Verdict.GAPS])
        assertEquals(3, outcome.verdicts[Verdict.STEADY])
    }

    @Test fun aMinuteWhoseSpeedsEndEarlyDoesNotCount() {
        val measure = StrideMeasure()
        walk(measure, start, 300, stepMs = 500, speed = 1.5f, speeds = false)
        // The positioning went quiet at 3:50: the fourth minute's last ten seconds are missing
        for (second in 0 until 230) measure.speed(SpeedSample(start + second * 1000L, 1.5f, 8f))
        val outcome = measure.outcome()
        assertEquals(3, outcome.verdicts[Verdict.STEADY])
        assertNull(outcome.verdicts[Verdict.GAPS])
        // …and with a later speed the fourth and the fifth are there to be judged, and have their gaps
        measure.speed(SpeedSample(start + 299_000, 1.5f, 8f))
        assertEquals(2, measure.outcome().verdicts[Verdict.GAPS])
    }

    @Test fun aRunAStrollAndAStandstillAreNotAWalk() {
        val running = StrideMeasure()
        // 170 steps a minute at 3 m/s: too fast
        walk(running, start, 300, stepMs = 353, speed = 3f)
        val run = running.outcome()
        assertNull(run.strideMm)
        assertEquals(5, run.verdicts[Verdict.SPEED])
        val shuffling = StrideMeasure()
        // A walk's speed with 160 steps a minute: no walk's cadence
        walk(shuffling, start, 300, stepMs = 375, speed = 1.5f)
        assertEquals(5, shuffling.outcome().verdicts[Verdict.CADENCE])
        val striding = StrideMeasure()
        // 75 steps a minute at 1.9 m/s would be a step of a metre and a half
        walk(striding, start, 300, stepMs = 800, speed = 1.9f)
        assertEquals(5, striding.outcome().verdicts[Verdict.STRIDE])
        val standing = StrideMeasure()
        // Positions, and a step now and then
        walk(standing, start, 300, stepMs = 20_000, speed = 0.1f)
        val stood = standing.outcome()
        assertNull(stood.strideMm)
        assertEquals(5, stood.verdicts[Verdict.SPEED])
    }

    @Test fun aMinuteAtAnotherPaceIsLeftOut() {
        val measure = StrideMeasure()
        var count = walk(measure, start, 180, stepMs = 500, speed = 1.5f)
        // A minute of slow steps: 80 a minute at 0.9 m/s – a walk, but another one
        count = walk(measure, start + 180_000, 60, stepMs = 750, speed = 0.9f, count = count)
        walk(measure, start + 240_000, 60, stepMs = 500, speed = 1.5f, count = count)
        val outcome = measure.outcome()
        assertEquals(1, outcome.verdicts[Verdict.UNEVEN])
        assertEquals(4, outcome.verdicts[Verdict.STEADY])
        assertEquals(750, outcome.strideMm)
    }

    @Test fun stepsHandedOverInALumpBelongToNoMinuteTheyMayHaveBeenMadeIn() {
        val measure = StrideMeasure()
        // Three minutes of speeds; the steps of the first, and two of the second, come one by one…
        val count = walk(measure, start, 61, stepMs = 500, speed = 1.5f, speeds = false)
        for (second in 0 until 180) measure.speed(SpeedSample(start + second * 1000L, 1.5f, 8f))
        // …then the counter falls behind, and hands over 150 at once in the third
        measure.steps(listOf(StepReading(count + 149, start + 135_000)))
        measure.stepsKnown(start + 180_000)
        val outcome = measure.outcome()
        // When they were made isn't known: neither the second minute nor the third can be counted
        assertEquals(2, outcome.verdicts[Verdict.STEPS])
        assertEquals(1, outcome.verdicts[Verdict.STEADY])
    }

    @Test fun aCounterThatBeganAgainOnlySaysWhereItStands() {
        val measure = StrideMeasure()
        val count = walk(measure, start, 120, stepMs = 500, speed = 1.5f)
        // The watch's counter starts from nothing: its first reading adds no steps, the ones after it do
        walk(measure, start + 120_000, 180, stepMs = 500, speed = 1.5f, count = 0)
        val outcome = measure.outcome()
        assertEquals(1240L, count)
        assertEquals(5, outcome.verdicts[Verdict.STEADY])
        assertEquals(750, outcome.strideMm)
    }

    @Test fun aNewStretchBeginsItsOwnMinutes() {
        val measure = StrideMeasure()
        var count = walk(measure, start, 100, stepMs = 500, speed = 1.5f)
        measure.endStretch()
        assertNull(measure.outcome().strideMm)
        assertEquals(0, measure.speedCount)
        // The walk goes on; the positioning comes back 40 s later: the minutes are counted from there
        count = walk(measure, start + 100_000, 40, stepMs = 500, speed = 1.5f, count = count, speeds = false)
        walk(measure, start + 140_000, 180, stepMs = 500, speed = 1.5f, count = count)
        val outcome = measure.outcome()
        assertEquals(3, outcome.verdicts[Verdict.STEADY])
        assertEquals(750, outcome.strideMm)
    }

    @Test fun speedsOutOfOrderAreSetInOrder() {
        val measure = StrideMeasure()
        walk(measure, start, 180, stepMs = 500, speed = 1.5f, speeds = false)
        for (second in (0 until 180).reversed()) measure.speed(SpeedSample(start + second * 1000L, 1.5f, 8f))
        assertEquals(750, measure.outcome().strideMm)
    }

    @Test fun aWalkUnderWayIsSeenInTheSteps() {
        val measure = StrideMeasure()
        walk(measure, start, 200, stepMs = 550, speed = 0f, speeds = false)
        // The last step: 363 steps of 550 ms after the first
        val last = start + 363 * 550L
        assertTrue(measure.walkingSteadily(last + StrideMeasure.FRESH_MS))
        // The same steps, heard of too late: the walk may be over
        assertFalse(measure.walkingSteadily(last + StrideMeasure.FRESH_MS + 1))
        val short = StrideMeasure()
        walk(short, start, 100, stepMs = 550, speed = 0f, speeds = false)
        assertFalse(short.walkingSteadily(start + 101_000))
        val strolling = StrideMeasure()
        // A step every two seconds is no walk
        walk(strolling, start, 300, stepMs = 2000, speed = 0f, speeds = false)
        assertFalse(strolling.walkingSteadily(start + 300_000))
        val behind = StrideMeasure()
        // Three minutes' steps in one reading: nothing is known of how even they were
        behind.steps(listOf(StepReading(1000, start), StepReading(1330, start + 180_000)))
        assertFalse(behind.walkingSteadily(start + 181_000))
    }

    @Test fun theMedianIsTheMiddle() {
        assertEquals(0, StrideMeasure.median(emptyList()))
        assertEquals(830, StrideMeasure.median(listOf(850, 800, 830)))
        assertEquals(835, StrideMeasure.median(listOf(850, 800, 830, 840)))
    }
}
