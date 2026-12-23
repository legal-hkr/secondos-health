package sh.hnet.watch.health

import org.junit.Assert.assertEquals
import org.junit.Test
import sh.hnet.watch.health.workout.Movement

class MovementTest {
    private val s = 1000L

    private fun Movement.walk(from: Long, steps: Int, everyMs: Long = 550): Long {
        repeat(steps) { steps(1, from + it * everyMs) }
        return from + (steps - 1) * everyMs
    }

    @Test fun fifteenSecondsWithoutAStepAreStandingStill() {
        val movement = Movement(onFoot = true)
        movement.goes(0)
        val last = movement.walk(1 * s, 50)
        assertEquals(null, movement.stillSince(last + 14 * s))
        // Since the last step, not since it was noticed
        assertEquals(last, movement.stillSince(last + 15 * s))
        // The steps of now may not have been handed over yet
        assertEquals(null, movement.stillSince(last))
    }

    @Test fun aSpeedIsMovementToo() {
        val movement = Movement(onFoot = true)
        movement.goes(0)
        val last = movement.walk(1 * s, 20)
        // A tray in both hands: the counter hears nothing
        movement.fix(last + 10 * s, 1.2f, 5f)
        assertEquals(null, movement.stillSince(last + 20 * s))
        // The receiver's own noise isn't, nor what it says when it hardly sees the sky
        movement.fix(last + 12 * s, 0.4f, 5f)
        movement.fix(last + 13 * s, 2f, 60f)
        assertEquals(last + 10 * s, movement.stillSince(last + 25 * s))
    }

    @Test fun tenStepsInARowGoOnFromTheFirst() {
        val movement = Movement(onFoot = true)
        movement.goes(0)
        movement.walk(1 * s, 20)
        movement.halts()
        assertEquals(null, movement.goesSince)
        // A shuffle, then a walk
        movement.walk(100 * s, 4)
        movement.walk(110 * s, 9)
        assertEquals(null, movement.goesSince)
        assertEquals(110 * s, movement.openSince(115 * s, halted = true))
        val last = movement.walk(130 * s, 10)
        assertEquals(130 * s, movement.goesSince)
        assertEquals(last, movement.steady)
    }

    @Test fun aRideIsToldByItsSpeedAlone() {
        val movement = Movement(onFoot = false)
        movement.goes(0)
        // Nothing is known without positions: no pause, and no doubt
        movement.steps(5, 10 * s)
        assertEquals(null, movement.stillSince(60 * s))
        assertEquals(null, movement.openSince(60 * s, halted = false))
        for (second in 60..90) movement.fix(second * s, 5f, 5f)
        for (second in 91..105) movement.fix(second * s, 0.2f, 5f)
        assertEquals(90 * s, movement.stillSince(105 * s))
        movement.halts()
        // One speed alone may be the receiver's mistake
        movement.fix(120 * s, 3f, 5f)
        movement.fix(121 * s, 0f, 5f)
        assertEquals(null, movement.goesSince)
        for (second in 130..132) movement.fix(second * s, 3f, 5f)
        assertEquals(130 * s, movement.goesSince)
    }

    @Test fun aTunnelIsNoStandingStill() {
        val movement = Movement(onFoot = false)
        movement.goes(0)
        for (second in 0..10) movement.fix(second * s, 5f, 5f)
        // Out of it a minute later, at a red light
        for (second in 70..84) movement.fix(second * s, 0f, 5f)
        assertEquals(null, movement.stillSince(84 * s))
        movement.fix(85 * s, 0f, 5f)
        assertEquals(70 * s, movement.stillSince(85 * s))
    }

    @Test fun whatCarriesIsSeenByPositionsAlone() {
        val ride = Movement(onFoot = false)
        ride.goes(0)
        assertEquals(false, ride.sees(1_000))
        ride.fix(1_000, 0f, 5f)
        assertEquals(true, ride.sees(4_000))
        assertEquals(false, ride.sees(60_000))
        assertEquals(true, Movement(onFoot = true).sees(60_000))
    }
}
