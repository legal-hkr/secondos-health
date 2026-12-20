package sh.hnet.watch.health

import org.junit.Assert.assertEquals
import org.junit.Test
import sh.hnet.watch.health.steps.MinuteSteps
import sh.hnet.watch.health.steps.StepLedger
import sh.hnet.watch.health.steps.StepReading

class StepLedgerTest {
    private val minute = StepLedger.MINUTE_MS

    // The watch started at the hundredth minute of the wall clock; readings say how long after
    private val startedAt = 100 * minute
    private val far = 100_000 * minute

    @Test fun stepsLandInTheMinutesTheyWereMadeIn() {
        val ledger = StepLedger(null, null)
        // The counter began with the listening: three steps in one minute, two in the next, handed over together
        val steps = ledger.take(listOf(StepReading(1, 10 * minute), StepReading(2, 10 * minute + 500), StepReading(3, 10 * minute + 59_999), StepReading(4, 11 * minute), StepReading(5, 11 * minute + 1)), startedAt, far)
        assertEquals(listOf(MinuteSteps(110, 3), MinuteSteps(111, 2)), steps)
        assertEquals(5L, ledger.lastCount)
        assertEquals(11 * minute + 1, ledger.lastElapsed)
    }

    @Test fun aLaterBatchAddsOnlyWhatIsNew() {
        val ledger = StepLedger(null, null)
        ledger.take(listOf(StepReading(40, 100 * minute)), startedAt, far)
        assertEquals(listOf(MinuteSteps(230, 2)), ledger.take(listOf(StepReading(41, 130 * minute), StepReading(42, 130 * minute + 1000)), startedAt, far))
        // The same reading again (a hub that repeats its last word) adds nothing
        assertEquals(emptyList<MinuteSteps>(), ledger.take(listOf(StepReading(42, 131 * minute)), startedAt, far))
    }

    @Test fun theLedgerGoesOnWhereItStoppedWhileTheWatchRuns() {
        // The app was away and is back – or the system's services were: the watch ran on, the counter kept its count
        val ledger = StepLedger(lastCount = 5000, lastElapsed = 8 * minute)
        assertEquals(listOf(MinuteSteps(109, 12)), ledger.take(listOf(StepReading(5012, 9 * minute)), startedAt, far))
    }

    @Test fun aWatchStartedAnewHasACounterThatBeganAgain() {
        // Its clock since the start went back, though it counted more than before: all of it is new
        val later = StepLedger(lastCount = 5000, lastElapsed = 600 * minute)
        assertEquals(listOf(MinuteSteps(102, 6000)), later.take(listOf(StepReading(6000, 2 * minute)), startedAt, far))
        assertEquals(6000L, later.lastCount)
        // Its count went down, though it has run longer than last time
        val lower = StepLedger(lastCount = 5000, lastElapsed = 1 * minute)
        assertEquals(listOf(MinuteSteps(102, 3)), lower.take(listOf(StepReading(1, 2 * minute), StepReading(3, 2 * minute + 5)), startedAt, far))
    }

    @Test fun timesALittleOutOfOrderAreNoNewStart() {
        val ledger = StepLedger(lastCount = 100, lastElapsed = 50 * minute)
        // Half a minute back: the same run of the watch, one step more
        assertEquals(listOf(MinuteSteps(149, 1)), ledger.take(listOf(StepReading(101, 50 * minute - 30_000)), startedAt, far))
    }

    @Test fun stepsAreNeverTakenBackFromAnEarlierMinute() {
        val ledger = StepLedger(null, null)
        // A reading whose time lies before the last one's counts for the latest minute seen
        val steps = ledger.take(listOf(StepReading(1, 20 * minute), StepReading(2, 19 * minute + 30_000), StepReading(3, 21 * minute)), startedAt, far)
        assertEquals(listOf(MinuteSteps(120, 2), MinuteSteps(121, 1)), steps)
    }

    @Test fun noStepIsLaterThanNow() {
        val ledger = StepLedger(null, null)
        // A time the watch hasn't reached yet: told now, as far as is known
        assertEquals(listOf(MinuteSteps(105, 1)), ledger.take(listOf(StepReading(1, 900 * minute)), startedAt, now = 5 * minute))
    }

    @Test fun theTimeOfDayIsWorkedOutWhenTheStepsAreWritten() {
        // The same readings, with the watch's clock set an hour on meanwhile: the steps follow the clock as it is now
        val readings = listOf(StepReading(7, 3 * minute))
        assertEquals(listOf(MinuteSteps(103, 7)), StepLedger(null, null).take(readings, startedAt, far))
        assertEquals(listOf(MinuteSteps(163, 7)), StepLedger(null, null).take(readings, startedAt + 60 * minute, far))
    }

    @Test fun nothingComesOfNothing() {
        val ledger = StepLedger(null, null)
        assertEquals(emptyList<MinuteSteps>(), ledger.take(emptyList(), startedAt, far))
        assertEquals(null, ledger.lastCount)
        // A counter at nought, and a reading that makes no sense
        assertEquals(emptyList<MinuteSteps>(), ledger.take(listOf(StepReading(0, minute), StepReading(-5, minute)), startedAt, far))
        assertEquals(0L, ledger.lastCount)
    }
}
