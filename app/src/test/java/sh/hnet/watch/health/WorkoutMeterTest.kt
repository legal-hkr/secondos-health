package sh.hnet.watch.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.watch.health.workout.Beat
import sh.hnet.watch.health.workout.Body
import sh.hnet.watch.health.workout.Carried
import sh.hnet.watch.health.workout.Fix
import sh.hnet.watch.health.workout.Halt
import sh.hnet.watch.health.workout.Pause
import sh.hnet.watch.health.workout.Signal
import sh.hnet.watch.health.workout.WorkoutKind
import sh.hnet.watch.health.workout.WorkoutMeter

class WorkoutMeterTest {
    private val body = Body(weightG = 80_000, strideMm = 800, runMm = 1000, restingKcalPerDay = 1800, age = 40, female = false)

    /** The watch started at a full minute: a minute of the clock is one after the start. */
    private fun meter(kind: WorkoutKind, carried: Carried = Carried()) = WorkoutMeter(kind, body, clock = 60_000L * 1000, carried = carried)

    private val s = 1000L

    /** A position [east] metres east of the first, [speed] metres a second. */
    private fun fix(at: Long, east: Double, speed: Float, accuracy: Float = 5f) = Fix(at, 0.0, east / 111_195.0, null, accuracy, speed)

    /** Two steps a second from [from] to [until], the counter at [count] before the first; gives back where it stands. */
    private fun WorkoutMeter.walk(from: Long, until: Long, count: Long, everyMs: Long = 500): Long {
        var now = count
        var at = from + everyMs
        while (at <= until) {
            steps(++now, at)
            at += everyMs
        }
        return now
    }

    @Test fun theTimeLeavesItsPausesOut() {
        val meter = meter(WorkoutKind.YOGA)
        assertEquals(0, meter.activeMs(5 * s))
        meter.go(10 * s)
        assertEquals(20 * s, meter.activeMs(30 * s))
        meter.pause(40 * s)
        assertEquals(30 * s, meter.activeMs(100 * s))
        meter.go(100 * s)
        assertEquals(35 * s, meter.activeMs(105 * s))
        assertEquals(listOf(Pause(40 * s, 100 * s, Halt.BY_HAND)), meter.pauses)
        // What happened in the pause didn't happen in the workout
        assertEquals(false, meter.active(50 * s))
        assertEquals(true, meter.active(39 * s))
        assertEquals(true, meter.active(101 * s))
    }

    @Test fun withoutPositionsTheStepsMakeTheWay() {
        val meter = meter(WorkoutKind.WALK)
        // The counter ran before the workout: those steps only say where it stood
        meter.steps(500, 5 * s)
        meter.go(10 * s)
        meter.walk(10 * s, 70 * s, 500, everyMs = 600)
        val figures = meter.figures(71 * s)
        assertEquals(100, figures.steps)
        assertEquals(80_000, figures.distance)
        assertEquals(Signal.SEARCHING, figures.gps)
        // 100 steps a minute, 0.8 m each
        assertEquals(1333, figures.speed)
    }

    @Test fun theFirstStepOfACounterNobodyKnewIsOne() {
        val meter = meter(WorkoutKind.WALK)
        meter.go(10 * s)
        meter.steps(48_213, 12 * s)
        meter.steps(48_214, 13 * s)
        assertEquals(2, meter.figures(14 * s).steps)
    }

    @Test fun positionsMakeTheWayAndStepsBeforeThemStay() {
        val meter = meter(WorkoutKind.WALK)
        meter.steps(0, 0)
        meter.go(0)
        // A minute on steps alone, then positions a second apart at 1.5 m/s for a minute, with steps all along
        val count = meter.walk(0, 60 * s, 0)
        assertEquals(120 * 800L, meter.figures(61 * s).distance)
        for (second in 60..120) meter.fix(fix(second * s, (second - 60) * 1.5, 1.5f))
        meter.walk(60 * s, 120 * s, count)
        val figures = meter.figures(121 * s)
        assertEquals(240, figures.steps)
        // 120 steps of the first minute, now by the length the positions showed – 90 m in 120 steps –, and 90 m
        assertEquals(120 * 750L + 90_000, figures.distance)
        assertEquals(Signal.FOUND, figures.gps)
        assertEquals(1500, figures.speed)
    }

    @Test fun whereThePositionsAreLostTheStepsGoOn() {
        val meter = meter(WorkoutKind.WALK)
        meter.steps(0, 0)
        meter.go(0)
        for (second in 0..60) meter.fix(fix(second * s, second * 1.6, 1.6f))
        var count = meter.walk(0, 60 * s, 0)
        // Under a roof for a minute, out again
        count = meter.walk(60 * s, 120 * s, count)
        assertEquals(Signal.LOST, meter.figures(120 * s).gps)
        for (second in 120..180) meter.fix(fix(second * s, second * 1.6, 1.6f))
        meter.walk(120 * s, 180 * s, count)
        // 96 m by positions, 120 steps of 0.8 m – as the positions showed them –, 96 m
        assertEquals(3 * 96_000L, meter.figures(190 * s).distance, 100L)
    }

    @Test fun aStepToldLateIsCoveredByThePositionsOfItsTime() {
        val meter = meter(WorkoutKind.WALK)
        meter.steps(0, 0)
        meter.go(0)
        for (second in 0..60) meter.fix(fix(second * s, second * 1.0, 1f))
        assertEquals(60_000, meter.figures(60 * s).distance)
        // The counter hands over the whole minute's steps after it: nothing is added to the way
        meter.walk(0, 59 * s, 0)
        assertEquals(60_000, meter.figures(61 * s).distance)
        assertEquals(118, meter.figures(61 * s).steps)
    }

    @Test fun aRideHasNoStepsAndJoinsWhatTheReceiverMissed() {
        val meter = meter(WorkoutKind.BIKE)
        meter.steps(0, 0)
        meter.go(0)
        for (second in 0..60) meter.fix(fix(second * s, second * 5.0, 5f))
        meter.walk(0, 60 * s, 0)
        assertEquals(0, meter.figures(61 * s).steps)
        // A tunnel of half a minute: the straight line over it, in the minutes it lies in
        for (second in 90..120) meter.fix(fix(second * s, second * 5.0, 5f))
        val figures = meter.figures(121 * s)
        assertEquals(600_000L, figures.distance, 500L)
        assertEquals(5000, figures.speed)
        assertEquals(5000, figures.fastest, 10)
        // Its way isn't the day's, which is one on foot (owner's D160)
        assertEquals(listOf(0L, 0L), meter.minutes(121 * s, 0).take(2).map { it.distance })
        assertEquals(listOf(60, 60, 1), meter.minutes(121 * s, 0).map { it.seconds })
    }

    @Test fun anInexactPositionMakesNoWay() {
        val meter = meter(WorkoutKind.BIKE)
        meter.go(0)
        for (second in 0..30) meter.fix(fix(second * s, second * 5.0, 5f, accuracy = 60f))
        assertEquals(0, meter.figures(31 * s).distance)
        assertEquals(Signal.SEARCHING, meter.figures(31 * s).gps)
        assertEquals(emptyList<Fix>(), meter.takeRoute())
    }

    @Test fun aPauseIsNoPartOfTheWay() {
        val meter = meter(WorkoutKind.BIKE)
        meter.go(0)
        for (second in 0..10) meter.fix(fix(second * s, second * 5.0, 5f))
        meter.pause(10 * s + 1)
        for (second in 11..20) meter.fix(fix(second * s, second * 5.0, 5f))
        assertEquals(50_000, meter.figures(20 * s).distance)
        assertEquals(0, meter.figures(20 * s).speed)
        meter.go(20 * s + 1)
        for (second in 20..30) meter.fix(fix(second * s + 1, second * 5.0, 5f))
        assertEquals(100_000, meter.figures(30 * s).distance)
        // Nor of the route
        assertEquals(22, meter.takeRoute().size)
    }

    @Test fun standingStillAddsNothingToTheRoute() {
        val meter = meter(WorkoutKind.WALK)
        meter.go(0)
        for (second in 0..5) meter.fix(fix(second * s, second * 1.0, 1f))
        for (second in 6..60) meter.fix(fix(second * s, 5.0, 0f))
        assertEquals(6, meter.takeRoute().size)
    }

    @Test fun anEndCanBeTakenBackAsIfItHadNotBeen() {
        val meter = meter(WorkoutKind.WALK)
        meter.steps(0, 0)
        meter.go(0)
        val count = meter.walk(0, 30 * s, 0)
        meter.end(30 * s)
        // Running on: a finger slipped
        meter.walk(30 * s, 36 * s, count)
        meter.heart(33 * s, 120f, 3)
        assertEquals(60, meter.figures(36 * s).steps)
        assertEquals(30 * s, meter.activeMs(36 * s))
        assertEquals(0, meter.figures(36 * s).averageHeart)
        meter.undoEnd()
        assertEquals(72, meter.figures(36 * s).steps)
        assertEquals(36 * s, meter.activeMs(36 * s))
        assertEquals(120, meter.figures(36 * s).averageHeart)
        assertEquals(emptyList<Pause>(), meter.pauses)
    }

    @Test fun anEndInAPauseTakenBackIsStillAPause() {
        val meter = meter(WorkoutKind.WALK)
        meter.go(0)
        meter.pause(10 * s)
        meter.end(20 * s)
        assertEquals(listOf(Pause(10 * s, null, Halt.BY_HAND)), meter.pauses)
        meter.undoEnd()
        assertTrue(meter.paused)
        assertEquals(10 * s, meter.activeMs(30 * s))
    }

    @Test fun theHeartRateHasAMeanAndTheHighestItHeld() {
        val meter = meter(WorkoutKind.YOGA)
        assertEquals(Signal.SEARCHING, meter.figures(0).heartSignal)
        // Warming up; then a reading from before the start: it shows, and counts for nothing
        meter.heart(1 * s, 0f, 0)
        assertEquals(Signal.SEARCHING, meter.figures(1 * s).heartSignal)
        meter.heart(2 * s, 70f, 2)
        meter.go(3 * s)
        assertEquals(70, meter.figures(3 * s).heart)
        assertEquals(0, meter.figures(3 * s).averageHeart)
        for (second in 4..13) meter.heart(second * s, 100f, 2)
        for (second in 14..23) meter.heart(second * s, 120f, 2)
        // One wild reading isn't the highest
        meter.heart(24 * s, 190f, 1)
        meter.heart(25 * s, 120f, 2)
        val figures = meter.figures(25 * s)
        assertEquals(120, figures.heart)
        assertEquals(120, figures.highestHeart)
        assertEquals(114, figures.averageHeart)
        assertEquals(22, meter.takeBeats().size)
        assertEquals(emptyList<Beat>(), meter.takeBeats())
        // Off the skin: no value, and none that stays on the screen
        meter.heart(26 * s, 0f, -1)
        assertEquals(Signal.LOST, meter.figures(26 * s).heartSignal)
        assertEquals(0, meter.figures(26 * s).heart)
    }

    @Test fun onlyWhatGoesUpIsClimbed() {
        val meter = meter(WorkoutKind.HIKE)
        meter.go(0)
        meter.climb(1 * s, 2.5f)
        meter.climb(2 * s, -4f)
        meter.climb(3 * s, 0.5f)
        assertEquals(3000, meter.figures(4 * s).climbed)
        // Indoors nothing is
        val yoga = meter(WorkoutKind.YOGA)
        yoga.go(0)
        yoga.climb(1 * s, 2.5f)
        assertEquals(0, yoga.figures(4 * s).climbed)
    }

    @Test fun aRunIsToldByItsStepsAndCostsTwice() {
        // 170 steps a minute for two minutes, nothing but steps: a running step's length
        val run = meter(WorkoutKind.WALK)
        run.steps(0, 0)
        run.go(0)
        run.walk(0, 120 * s, 0, everyMs = 353)
        val figures = run.figures(121 * s)
        assertEquals(339_000L, figures.distance, 2000L)
        // 1 kcal for each kilogram and kilometre
        assertEquals(80.0 * figures.distance / 1000, figures.energy.toDouble(), 700.0)
    }

    @Test fun theDayGetsEveryMinuteOnce() {
        val meter = meter(WorkoutKind.WALK)
        meter.steps(0, 0)
        meter.go(30 * s)
        meter.walk(30 * s, 210 * s, 0)
        // The clock began at minute 1000: the workout at half past it
        val first = meter.minutes(215 * s, 0, until = 1002)
        assertEquals(listOf(1000L, 1001L), first.map { it.minute })
        assertEquals(listOf(30, 60), first.map { it.seconds })
        assertEquals(listOf(60 * 800L, 120 * 800L), first.map { it.distance }, 2)
        val rest = meter.minutes(215 * s, 1002)
        assertEquals(listOf(1002L, 1003L), rest.map { it.minute })
        // All of it is the workout's own way
        assertEquals(meter.figures(215 * s).distance, (first + rest).sumOf { it.distance })
    }

    @Test fun aWorkoutGoneOnWithKeepsWhatItHad() {
        val meter = meter(WorkoutKind.WALK, Carried(activeMs = 600_000, steps = 1000, distance = 800_000, energy = 32_000, climbed = 4000, fastest = 1500, heartSum = 60_000, heartCount = 600, highestHeart = 140))
        meter.counterStood(2000)
        meter.go(0)
        meter.steps(2010, 20 * s)
        meter.heart(21 * s, 100f, 2)
        val figures = meter.figures(30 * s)
        assertEquals(1010, figures.steps)
        assertEquals(808_000, figures.distance)
        assertEquals(630_000, meter.activeMs(30 * s))
        assertEquals(100, figures.averageHeart)
        assertEquals(140, figures.highestHeart)
        assertEquals(4000, figures.climbed)
        assertEquals(1500, figures.fastest)
    }

    @Test fun aPauseTheWatchMadeCountsBackAndSoDoesItsEnd() {
        val meter = meter(WorkoutKind.WALK)
        meter.steps(0, 0)
        meter.go(0)
        val count = meter.walk(0, 60 * s, 0)
        // Fifteen seconds later it is known: nobody moved since then
        meter.pause(60 * s, Halt.STILL)
        assertEquals(60 * s, meter.activeMs(75 * s))
        assertEquals(Halt.STILL, meter.halt)
        // On again: the ten steps that told are the workout's
        meter.walk(100 * s, 105 * s, count)
        assertEquals(120, meter.figures(105 * s).steps)
        meter.go(100 * s)
        assertEquals(130, meter.figures(105 * s).steps)
        assertEquals(65 * s, meter.activeMs(105 * s))
        assertEquals(null, meter.halt)
        assertEquals(listOf(Pause(60 * s, 100 * s, Halt.STILL)), meter.pauses)
    }

    @Test fun theStepsOfAnAutomaticPauseAreTheDaysOnly() {
        val meter = meter(WorkoutKind.WALK)
        meter.steps(0, 0)
        meter.go(0)
        val count = meter.walk(0, 60 * s, 0)
        meter.pause(60 * s, Halt.STILL)
        // A shuffle at a counter: three steps
        meter.steps(count + 1, 70 * s)
        meter.steps(count + 2, 75 * s)
        meter.steps(count + 3, 80 * s)
        meter.go(180 * s)
        assertEquals(120, meter.figures(181 * s).steps)
        assertEquals(120 * 800L, meter.figures(181 * s).distance)
        val day = meter.minutes(181 * s, 0)
        assertEquals(listOf(1000L, 1001L, 1003L), day.map { it.minute })
        assertEquals(listOf(120 * 800L, 3 * 800L, 0L), day.map { it.distance }, 1)
        assertEquals(listOf(60, 0, 1), day.map { it.seconds })
        assertTrue(day[1].energy > 0)
        // The workout answers for them all: nobody else has to tell which they were
        assertEquals(listOf(0L to 60 * s, 180 * s to null, 60 * s to 180 * s), meter.stretches)
    }

    @Test fun aPauseByHandTakesTheWatchsOver() {
        val meter = meter(WorkoutKind.WALK)
        meter.go(0)
        meter.pause(60 * s, Halt.STILL)
        meter.pause(90 * s, Halt.BY_HAND)
        assertEquals(Halt.BY_HAND, meter.halt)
        assertEquals(listOf(Pause(60 * s, 90 * s, Halt.STILL), Pause(90 * s, null, Halt.BY_HAND)), meter.pauses)
        meter.go(120 * s)
        assertEquals(70 * s, meter.activeMs(130 * s))
    }

    @Test fun whatCameAfterAForgottenEndIsNotInIt() {
        val meter = meter(WorkoutKind.WALK)
        meter.steps(0, 0)
        meter.go(0)
        val count = meter.walk(0, 120 * s, 0)
        for (second in 1..180) meter.heart(second * s, 100f, 2)
        meter.walk(190 * s, 210 * s, count)
        assertEquals(120 * s, meter.cut(120 * s))
        val figures = meter.figures(240 * s)
        assertEquals(240, figures.steps)
        assertEquals(240 * 800L, figures.distance)
        assertEquals(120 * s, meter.activeMs(240 * s))
        assertEquals(120, meter.takeBeats().size)
        assertEquals(emptyList<Pause>(), meter.pauses)
        // The forty steps after it are the day's
        assertEquals(40 * 800L, meter.minutes(240 * s, 0).first { it.minute == 1003L }.distance)
    }

    @Test fun theStepsOfAForgottenRideAreTheDays() {
        val meter = meter(WorkoutKind.BIKE)
        meter.steps(0, 0)
        meter.go(0)
        meter.walk(0, 240 * s, 0)
        meter.blind(200 * s)
        assertEquals(100 * s, meter.cut(100 * s))
        // Those of the minutes after the one it ended in: no part of the ride, and never told to the day
        assertEquals(listOf(120, 120), meter.returned.map { it.steps }.take(2))
        assertEquals(0, meter.figures(300 * s).steps)
        assertEquals(100 * s, meter.figures(300 * s).wayMs)
    }

    @Test fun theMinutesThatWaitAreAsTheyStand() {
        val meter = meter(WorkoutKind.WALK)
        meter.steps(0, 0)
        meter.go(0)
        meter.walk(0, 150 * s, 0)
        val told = meter.minutes(170 * s, 0, meter.minuteAt(60 * s))
        val waiting = meter.waiting(170 * s, meter.minuteAt(60 * s))
        assertEquals(170, (told + waiting).sumOf { it.seconds })
        assertEquals(300 * 800L, (told + waiting).sumOf { it.distance })
        assertEquals(waiting, meter.minutes(170 * s, meter.minuteAt(60 * s)))
        assertEquals(emptyList<Any>(), meter.waiting(170 * s, Long.MAX_VALUE))
    }

    @Test fun aForgottenEndLiesInThePauseBeforeIt() {
        val meter = meter(WorkoutKind.WALK)
        meter.go(0)
        meter.pause(60 * s, Halt.STILL)
        meter.pause(300 * s, Halt.OFF_WRIST)
        assertEquals(60 * s, meter.cut(300 * s))
        assertEquals(60 * s, meter.activeMs(4000 * s))
        assertEquals(emptyList<Pause>(), meter.pauses)
    }

    @Test fun withoutGpsARideKeepsItsWayAndItsSpeed() {
        val meter = meter(WorkoutKind.BIKE)
        meter.go(0)
        for (second in 0..100) meter.fix(fix(second * s, second * 5.0, 5f))
        meter.blind(100 * s)
        val figures = meter.figures(400 * s)
        assertEquals(Signal.OFF, figures.gps)
        assertEquals(500_000, figures.distance)
        assertEquals(100 * s, figures.wayMs)
        assertEquals(5000, figures.average(400 * s))
        // On foot the steps go on with the way: nothing ends with the positions
        val walk = meter(WorkoutKind.WALK)
        walk.steps(0, 0)
        walk.go(0)
        walk.blind(10 * s)
        walk.walk(0, 60 * s, 0)
        assertEquals(null, walk.figures(61 * s).wayMs)
        assertEquals(120 * 800L, walk.figures(61 * s).distance)
    }

    private fun assertEquals(expected: Long, actual: Long, give: Long) = assertTrue("$actual is not $expected ± $give", actual in expected - give..expected + give)
    private fun assertEquals(expected: Int, actual: Int, give: Int) = assertTrue("$actual is not $expected ± $give", actual in expected - give..expected + give)
    private fun assertEquals(expected: List<Long>, actual: List<Long>, steps: Int) = expected.zip(actual).forEach { (a, b) -> assertEquals(a, b, steps * 800L) }
}
