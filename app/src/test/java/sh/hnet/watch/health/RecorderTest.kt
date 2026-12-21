package sh.hnet.watch.health

import org.junit.Assert.assertEquals
import org.junit.Test
import sh.hnet.watch.health.data.Day
import sh.hnet.watch.health.data.Minute
import sh.hnet.watch.health.data.Quarter
import sh.hnet.watch.health.data.Recorder
import sh.hnet.watch.health.data.Sent
import sh.hnet.watch.health.data.Sum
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
        // Each with the goals of now; the hours on the move are counted where the day is written, from all its minutes
        assertEquals(listOf(Day(day19, 10, 8000, 8000, hours = 0, hoursGoal = 12, energyGoal = 300), Day(day19 + 1, 25, 20_000, 8000, hours = 0, hoursGoal = 12, energyGoal = 300)), Recorder.days(minutes, warsaw, goal = 8000, hoursGoal = 12, energyGoal = 300))
    }

    @Test fun aDayHasTheMinutesOfItsOwnZone() {
        val day = LocalDate.parse("2026-12-20").toEpochDay()
        val minutes = Recorder.minutesOf(day, warsaw)
        assertEquals(minuteAt("2026-12-20", "00:00", warsaw), minutes.first)
        assertEquals(24 * 60, minutes.count())
        // The night the clocks go forward has an hour less
        assertEquals(23 * 60, Recorder.minutesOf(LocalDate.parse("2026-03-29").toEpochDay(), warsaw).count())
    }

    @Test fun anHourOnTheMoveHasItsStepsHoweverTheyFall() {
        val nine = minuteAt("2026-12-20", "09:00", warsaw)
        val ten = minuteAt("2026-12-20", "10:00", warsaw)
        val eleven = minuteAt("2026-12-20", "11:00", warsaw)
        val minutes =
            // 250 steps at nine, ten at a time over the hour – moving about a home: on the move
            (0 until 25).map { Minute(nine + it * 2, 10, 0) } +
                // 249 at ten in three minutes of a walk: one step short
                listOf(Minute(ten, 100, 0), Minute(ten + 1, 100, 0), Minute(ten + 2, 49, 0)) +
                // One long walk at eleven
                (0 until 20).map { Minute(eleven + it, 110, 0) }
        assertEquals(setOf(9, 11), Recorder.hoursOnTheMove(minutes, warsaw))
        assertEquals(emptySet<Int>(), Recorder.hoursOnTheMove(emptyList(), warsaw))
        // The hour is the watch's own: the same minutes are eight and ten o'clock in UTC
        assertEquals(setOf(8, 10), Recorder.hoursOnTheMove(minutes, ZoneId.of("UTC")))
        // Hour by hour
        val steps = Recorder.stepsByHour(minutes, warsaw)
        assertEquals(24, steps.size)
        assertEquals(250, steps[9])
        assertEquals(249, steps[10])
        assertEquals(2200, steps[11])
        assertEquals(2699, steps.sum())
    }

    @Test fun anHourIsOnItsWayWithEveryStepUntilItIsOnTheMove() {
        val steps = List(24) { if (it == 9) 250 else if (it == 10) 200 else if (it == 11) 1 else if (it == 12) 900 else 0 }
        // Four fifths of the steps it takes; one step; none
        assertEquals(0.8f, Recorder.onTheWay(steps, 10), 0.0001f)
        assertEquals(0.004f, Recorder.onTheWay(steps, 11), 0.0001f)
        assertEquals(0f, Recorder.onTheWay(steps, 13), 0f)
        // An hour that is one on the move already is on its way nowhere, however many steps it has
        assertEquals(0f, Recorder.onTheWay(steps, 9), 0f)
        assertEquals(0f, Recorder.onTheWay(steps, 12), 0f)
        assertEquals(0f, Recorder.onTheWay(emptyList(), 9), 0f)
    }

    @Test fun aRunOfDaysCountsTheDaysThatMovedEnough() {
        val today = LocalDate.parse("2026-12-20").toEpochDay()
        val days = listOf(
            // Ten hours against a goal of ten; nine against ten; six against a goal of six that day; none
            Day(today - 3, 9000, 7_200_000, 8000, hours = 10, hoursGoal = 10),
            Day(today - 2, 4000, 3_200_000, 8000, hours = 9, hoursGoal = 10),
            Day(today - 1, 100, 80_000, 8000, hours = 6, hoursGoal = 6),
            Day(today, 8000, 6_400_000, 8000, hours = 0, hoursGoal = 10),
        )
        val week = Recorder.span(days, today, 7, firstDay = today - 3)
        assertEquals(4, week.counted)
        // A day is measured against the goal it had
        assertEquals(2, week.moved)
        // 25 hours in four days: six and a quarter, to the nearest hour
        assertEquals(6, week.averageHours)
        assertEquals(7, Recorder.span(days.map { if (it.day == today) it.copy(hours = 2) else it }, today, 7, firstDay = today - 3).averageHours)
        // A day the watch didn't count on has no goal to have met
        assertEquals(0, Recorder.span(emptyList(), today, 7, firstDay = null).moved)
    }

    @Test fun theHoursGoalIsAlwaysSet() {
        assertEquals(10, ProfileNumber.GOAL_HOURS.unset)
        assertEquals(ProfileNumber.GOAL_HOURS, ProfileNumber.of("health_goal_hours"))
        assertEquals(true, ProfileNumber.GOAL_HOURS.takes(1, 2026))
        assertEquals(true, ProfileNumber.GOAL_HOURS.takes(18, 2026))
        assertEquals(false, ProfileNumber.GOAL_HOURS.takes(19, 2026))
        // No "not said": a goal is always there
        assertEquals(false, ProfileNumber.GOAL_HOURS.takes(0, 2026))
    }

    @Test fun theMinutesOfAMonthAreKept() {
        // Thirty days, from the first minute of the quarter of an hour that falls in: a quarter is kept whole or not at all
        assertEquals(956_790L, Recorder.keptFrom(1_000_000))
        assertEquals(956_790L, Recorder.keptFrom(1_000_004))
        assertEquals(956_805L, Recorder.keptFrom(1_000_005))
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

    @Test fun theHoursOfTheClockHoldTheirMinutes() {
        val minutes = listOf(
            Minute(minuteAt("2026-12-20", "00:00", warsaw), 10, 8_000),
            Minute(minuteAt("2026-12-20", "07:59", warsaw), 20, 16_000),
            Minute(minuteAt("2026-12-20", "08:00", warsaw), 30, 24_000),
            Minute(minuteAt("2026-12-20", "08:30", warsaw), 5, 4_000),
            Minute(minuteAt("2026-12-20", "23:59", warsaw), 1, 800),
        )
        val hours = Recorder.byHour(minutes, warsaw)
        assertEquals(24, hours.size)
        assertEquals(Sum(10, 8_000), hours[0])
        assertEquals(Sum(20, 16_000), hours[7])
        assertEquals(Sum(35, 28_000), hours[8])
        assertEquals(Sum(1, 800), hours[23])
        assertEquals(Sum(0, 0), hours[12])
    }

    @Test fun theHourThatComesTwiceHoldsBoth() {
        // 25 Oct 2026 in Warsaw: the clocks go back at 3:00, and 2:30 comes twice, an hour apart
        val first = LocalDateTime.parse("2026-10-25T00:30").atZone(ZoneId.of("UTC")).toEpochSecond() / 60
        val hours = Recorder.byHour(listOf(Minute(first, 100, 80_000), Minute(first + 60, 50, 40_000)), warsaw)
        assertEquals(Sum(150, 120_000), hours[2])
    }

    @Test fun aRunOfDaysCountsFromTheFirstDayCounted() {
        val today = LocalDate.parse("2026-12-20").toEpochDay()
        // Counting began three days ago; yesterday nothing was counted at all
        val days = listOf(Day(today - 3, 9000, 7_200_000, 8000), Day(today - 2, 4000, 3_200_000, 8000), Day(today, 8000, 6_400_000, 8000))
        val week = Recorder.span(days, today, 7, firstDay = today - 3)
        assertEquals(7, week.days.size)
        assertEquals(today - 6, week.days.first().day)
        assertEquals(Day(today - 1, 0, 0, 0, hoursGoal = 0), week.days[5])
        assertEquals(4, week.counted)
        // The first and the last met their goal; the empty day and the short one didn't
        assertEquals(2, week.reached)
        assertEquals(21_000 / 4, week.averageSteps)
        assertEquals(16_800_000L / 4, week.averageDistance)
    }

    @Test fun aRunOfDaysIsItsWholeLengthOnceCountingIsOlder() {
        val today = LocalDate.parse("2026-12-20").toEpochDay()
        val days = listOf(Day(today - 6, 7000, 5_600_000, 7000), Day(today, 700, 560_000, 8000))
        val week = Recorder.span(days, today, 7, firstDay = today - 400)
        assertEquals(7, week.counted)
        // A day is measured against the goal it had, not against today's
        assertEquals(1, week.reached)
        assertEquals(1100, week.averageSteps)
    }

    @Test fun aRunOfDaysBeforeAnythingWasCountedIsEmpty() {
        val today = LocalDate.parse("2026-12-20").toEpochDay()
        val week = Recorder.span(emptyList(), today, 7, firstDay = null)
        assertEquals(7, week.days.size)
        assertEquals(0, week.counted)
        assertEquals(0, week.reached)
        assertEquals(0, week.averageSteps)
        assertEquals(0L, week.averageDistance)
    }

    @Test fun aQuarterIsTheClocksInEveryZone() {
        val minute = minuteAt("2026-12-20", "13:44", warsaw)
        assertEquals(minuteAt("2026-12-20", "13:30", warsaw), Recorder.quarterOf(minute))
        // Also where the clock is three quarters of an hour off the next zone's
        val kathmandu = ZoneId.of("Asia/Kathmandu")
        assertEquals(minuteAt("2026-12-20", "13:30", kathmandu), Recorder.quarterOf(minuteAt("2026-12-20", "13:44", kathmandu)))
        assertEquals(minute + 1, Recorder.quarterOf(minute + 1))
    }

    @Test fun thePhoneGetsWhatItHasNotTakenAndWhatChangedSince() {
        val quarters = listOf(Quarter(900, 120, 96_000), Quarter(915, 300, 240_000), Quarter(945, 40, 32_000), Quarter(960, 10, 8_000))
        // The first was taken as it is; the second with fewer steps – the counter handed more over since; the third never
        val sent = listOf(Sent(900, 120, 96_000), Sent(915, 280, 224_000), Sent(600, 50, 40_000))
        assertEquals(listOf(Quarter(915, 300, 240_000), Quarter(945, 40, 32_000), Quarter(960, 10, 8_000)), Recorder.pending(quarters, sent, 10))
        // The oldest first, no more than asked for
        assertEquals(listOf(Quarter(915, 300, 240_000), Quarter(945, 40, 32_000)), Recorder.pending(quarters, sent, 2))
        assertEquals(emptyList<Quarter>(), Recorder.pending(quarters, quarters.map { Sent(it.quarter, it.steps, it.distance) }, 10))
        // A distance alone that differs is a difference too
        assertEquals(listOf(Quarter(900, 120, 96_000)), Recorder.pending(quarters.take(1), listOf(Sent(900, 120, 90_000)), 10))
    }
}
