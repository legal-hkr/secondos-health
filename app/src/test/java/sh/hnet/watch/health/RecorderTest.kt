package sh.hnet.watch.health

import org.junit.Assert.assertEquals
import org.junit.Test
import sh.hnet.watch.health.data.Day
import sh.hnet.watch.health.data.Minute
import sh.hnet.watch.health.data.Recorder
import sh.hnet.watch.health.profile.ProfileNumber
import sh.hnet.watch.health.profile.Stride
import sh.hnet.watch.health.steps.MinuteSteps
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class RecorderTest {
    private val warsaw = ZoneId.of("Europe/Warsaw")

    private fun minuteAt(date: String, time: String, zone: ZoneId) = LocalDateTime.parse("${date}T$time").atZone(zone).toEpochSecond() / 60

    @Test fun aMinuteGetsItsDistanceFromTheStepLength() {
        assertEquals(listOf(Minute(5, 100, 85_200), Minute(6, 1, 852)), Recorder.minutes(listOf(MinuteSteps(5, 100), MinuteSteps(6, 1)), strideMm = 852))
    }

    @Test fun aDayIsTheWatchsOwnDay() {
        // Half past midnight in Warsaw is still the day before in UTC: the step belongs to the watch's day
        val late = minuteAt("2026-12-19", "23:59", warsaw)
        val early = minuteAt("2026-12-20", "00:30", warsaw)
        val day19 = LocalDate.parse("2026-12-19").toEpochDay()
        assertEquals(day19, Recorder.dayOf(late, warsaw))
        assertEquals(day19 + 1, Recorder.dayOf(early, warsaw))
        assertEquals(day19, Recorder.dayOf(early, ZoneId.of("UTC")))
        val minutes = listOf(Minute(late, 10, 8000), Minute(early, 20, 16_000), Minute(early + 1, 5, 4000))
        assertEquals(listOf(Day(day19, 10, 8000, 8000), Day(day19 + 1, 25, 20_000, 8000)), Recorder.days(minutes, warsaw, goal = 8000))
    }

    @Test fun aDayHasTheMinutesOfItsOwnZone() {
        val day = LocalDate.parse("2026-12-20").toEpochDay()
        val minutes = Recorder.minutesOf(day, warsaw)
        assertEquals(minuteAt("2026-12-20", "00:00", warsaw), minutes.first)
        assertEquals(24 * 60, minutes.count())
        // The night the clocks go forward has an hour less
        assertEquals(23 * 60, Recorder.minutesOf(LocalDate.parse("2026-03-29").toEpochDay(), warsaw).count())
    }

    @Test fun anHourOnTheMoveHasAFewMinutesOfWalking() {
        val nine = minuteAt("2026-12-20", "09:00", warsaw)
        val ten = minuteAt("2026-12-20", "10:00", warsaw)
        val minutes =
            // Five minutes of walking at nine: on the move
            (0 until 5).map { Minute(nine + it * 3, 80, 0) } +
                // Four at ten, and many with a step or two: not enough
                (0 until 4).map { Minute(ten + it, 100, 0) } + (10 until 40).map { Minute(ten + it, 29, 0) }
        assertEquals(setOf(9), Recorder.hoursOnTheMove(minutes, warsaw))
        assertEquals(emptySet<Int>(), Recorder.hoursOnTheMove(emptyList(), warsaw))
        // The hour is the watch's own: the same minutes are eight o'clock in UTC
        assertEquals(setOf(8), Recorder.hoursOnTheMove(minutes, ZoneId.of("UTC")))
    }

    @Test fun theMinutesOfAMonthAreKept() {
        assertEquals(1_000_000L - 30 * 24 * 60, Recorder.keptFrom(1_000_000))
    }

    @Test fun theStepLengthStartsFromTheHeight() {
        // The rule of thumb: 0.415 of the height, 0.413 for a woman
        assertEquals(768, Stride.fromHeight(185, female = false))
        assertEquals(764, Stride.fromHeight(185, female = true))
        // Nobody said their height: as for 170 cm
        assertEquals(706, Stride.fromHeight(0, female = false))
    }

    @Test fun aTypedStepLengthWinsThenAMeasuredOne() {
        assertEquals(900, Stride.inUse(manualMm = 900, measuredMm = 852, heightCm = 185, female = false))
        assertEquals(852, Stride.inUse(manualMm = 0, measuredMm = 852, heightCm = 185, female = false))
        assertEquals(768, Stride.inUse(manualMm = 0, measuredMm = 0, heightCm = 185, female = false))
        // A length no step has counts as none
        assertEquals(852, Stride.inUse(manualMm = 5000, measuredMm = 852, heightCm = 185, female = false))
        assertEquals(768, Stride.inUse(manualMm = 399, measuredMm = 1201, heightCm = 185, female = false))
    }

    @Test fun anOptionTakesWhatLiesInItsRange() {
        assertEquals(true, ProfileNumber.HEIGHT_CM.takes(185, 2026))
        assertEquals(true, ProfileNumber.HEIGHT_CM.takes(0, 2026))
        assertEquals(false, ProfileNumber.HEIGHT_CM.takes(99, 2026))
        assertEquals(false, ProfileNumber.HEIGHT_CM.takes(251, 2026))
        // The weight in grams: half a kilogram is a step
        assertEquals(true, ProfileNumber.WEIGHT_G.takes(82_500, 2026))
        assertEquals(false, ProfileNumber.WEIGHT_G.takes(82, 2026))
        // Born from 1920 to the year that makes thirteen
        assertEquals(1920..2013, ProfileNumber.BIRTH_YEAR.range(2026))
        assertEquals(true, ProfileNumber.BIRTH_YEAR.takes(2013, 2026))
        assertEquals(false, ProfileNumber.BIRTH_YEAR.takes(2014, 2026))
        assertEquals(false, ProfileNumber.BIRTH_YEAR.takes(1919, 2026))
        // A goal is always set: it has no "not said"
        assertEquals(false, ProfileNumber.GOAL_STEPS.takes(0, 2026))
        assertEquals(true, ProfileNumber.GOAL_STEPS.takes(30_000, 2026))
        assertEquals(ProfileNumber.STRIDE_MM, ProfileNumber.of("health_stride_mm"))
        assertEquals(null, ProfileNumber.of("health_unknown"))
    }
}
