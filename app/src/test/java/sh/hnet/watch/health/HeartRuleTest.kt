package sh.hnet.watch.health

import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import sh.hnet.watch.health.data.Heart
import sh.hnet.watch.health.heart.HeartMeasure
import sh.hnet.watch.health.heart.HeartResult
import sh.hnet.watch.health.heart.HeartRule

class HeartRuleTest {
    private fun HeartMeasure.all(vararg bpm: Int, accuracy: Int = 2): HeartResult? = bpm.map { take(it.toFloat(), accuracy) }.lastOrNull()

    @Test fun theSensorWarmsUpThenFiveReadingsThatAgreeAreAValue() {
        val measure = HeartMeasure()
        // Twenty seconds of "unreliable", as measured on the watch: not a lost contact
        repeat(20) { assertNull(measure.take(0f, 0)) }
        assertNull(measure.all(91, 93, 90, 92))
        assertEquals(HeartResult.Value(92), measure.take(94f, 1))
    }

    @Test fun readingsThatDisagreeAreWaitedOut() {
        val measure = HeartMeasure()
        assertNull(measure.all(80, 95, 82, 81, 83))
        // The 95 is out of the last five now
        assertNull(measure.take(82f, 2))
        assertEquals(HeartResult.Value(82), measure.take(84f, 2))
    }

    @Test fun offTheSkinIsToldAtOnceAndAMomentWithoutContactStartsOver() {
        assertEquals(HeartResult.NoContact, HeartMeasure().take(0f, -1))
        val measure = HeartMeasure()
        assertNull(measure.all(70, 70, 70, 70))
        assertNull(measure.take(0f, 0))
        // Four from before it and one after aren't five in a row
        assertNull(measure.take(70f, 2))
        // No heart beats so
        assertNull(measure.take(300f, 3))
    }

    @Test fun whenTheTimeIsUpOnlyWhoAskedGetsAnUnsteadyValue() {
        val never = HeartMeasure()
        never.take(0f, 0)
        assertEquals(HeartResult.NoContact, never.timeUp(demanded = true))
        assertEquals(HeartResult.NoContact, never.timeUp(demanded = false))
        val uneven = HeartMeasure().apply { all(70, 80, 90, 100, 110) }
        assertEquals(HeartResult.Value(90, steady = false), uneven.timeUp(demanded = true))
        assertEquals(HeartResult.Unsteady, uneven.timeUp(demanded = false))
        // Hardly any contact: not enough to say anything
        assertEquals(HeartResult.NoContact, HeartMeasure().apply { all(70, 80) }.timeUp(demanded = true))
    }

    private fun next(at: String, interval: Int) = HeartRule.next(ZonedDateTime.parse("2026-12-22T$at+01:00[Europe/Warsaw]"), interval).toLocalDateTime().toString().substring(5)

    @Test fun theNextMeasurementGoesWithTenToTheHour() {
        assertEquals("12-22T11:20", next("11:06:30", 30))
        assertEquals("12-22T11:50", next("11:20:00", 30))
        assertEquals("12-22T12:20", next("11:50:01", 30))
        assertEquals("12-22T11:10", next("11:06:30", 10))
        assertEquals("12-22T11:50", next("11:06:30", 60))
        assertEquals("12-22T12:50", next("11:50:00", 60))
        // At night too, and over midnight
        assertEquals("12-23T00:20", next("23:55:00", 30))
    }

    @Test fun theNextMeasurementIsAlwaysAhead() {
        val start = ZonedDateTime.parse("2026-12-22T00:00:59+01:00[Europe/Warsaw]")
        for (interval in HeartRule.INTERVALS.filter { it > 0 }) for (minute in 0L until 120L) {
            val now = start.plusMinutes(minute)
            val next = HeartRule.next(now, interval)
            assert(next.isAfter(now) && !next.isAfter(now.plusMinutes(interval.toLong()))) { "$interval at $now: $next" }
        }
    }

    @Test fun restingIsTheMeanOfTheThreeLowestAtRest() {
        // The lowest of all was measured on the move: it doesn't count towards the resting one, but it is the lowest
        val measured = listOf(Heart(100, 72, true), Heart(200, 55, false), Heart(300, 61, true), Heart(400, 118, false), Heart(500, 64, true), Heart(600, 60, true))
        val day = HeartRule.day(7, measured)!!
        assertEquals(62, day.resting)
        assertEquals(55 to 200L, day.lowest to day.lowestAt)
        assertEquals(118 to 400L, day.highest to day.highestAt)
    }

    @Test fun aValueTheReadingsDidNotAgreeOnSaysNothingAboutTheDay() {
        val unsure = Heart(100, 48, true, steady = false)
        assertNull(HeartRule.day(7, listOf(unsure)))
        val day = HeartRule.day(7, listOf(unsure, Heart(200, 60, true), Heart(300, 62, true), Heart(400, 64, true)))!!
        assertEquals(62 to 60, day.resting to day.lowest)
    }

    @Test fun whatADayHadStandsWhenItsFirstHoursAreGone() {
        val had = HeartRule.day(7, listOf(Heart(100, 50, true), Heart(200, 52, true), Heart(300, 54, true), Heart(400, 90, false)))!!
        // West of there the day begins later: the night isn't in it any more
        val day = HeartRule.day(7, listOf(Heart(400, 90, false), Heart(500, 70, true), Heart(600, 110, false)), had)!!
        assertEquals(52, day.resting)
        assertEquals(50 to 100L, day.lowest to day.lowestAt)
        assertEquals(110 to 600L, day.highest to day.highestAt)
        // Nothing sure among the new ones: the day stays as it was
        assertEquals(had, HeartRule.day(7, listOf(Heart(700, 40, true, steady = false)), had))
        // What the phone has of the day isn't changed by a measurement: a lower resting rate then differs from it
        val sent = had.copy(sentResting = 52)
        val lower = HeartRule.day(7, listOf(Heart(800, 40, true), Heart(900, 41, true), Heart(950, 42, true)), sent)!!
        assertEquals(41 to 52, lower.resting to lower.sentResting)
    }

    @Test fun tooFewAtRestGiveNoRestingHeartRate() {
        assertNull(HeartRule.day(7, emptyList()))
        val day = HeartRule.day(7, listOf(Heart(100, 60, true), Heart(200, 62, true), Heart(300, 90, false)))!!
        assertEquals(0, day.resting)
        assertEquals(60, day.lowest)
    }
}
