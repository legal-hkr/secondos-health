package sh.hnet.watch.health

import org.junit.Assert.assertEquals
import org.junit.Test
import sh.hnet.watch.health.move.MoveRule
import java.time.ZoneId
import java.time.ZonedDateTime

class MoveRuleTest {
    private val warsaw = ZoneId.of("Europe/Warsaw")
    private fun at(time: String, zone: ZoneId = warsaw) = ZonedDateTime.of(java.time.LocalDateTime.parse(time), zone)

    /** As [MoveRule.remind], everything in favour unless said otherwise: 100 steps this hour, 4 hours of 10. */
    private fun remind(on: Boolean = true, hourSteps: Int = 100, hours: Int = 4, hoursGoal: Int = 10, worn: Boolean = true, undisturbed: Boolean = true) =
        MoveRule.remind(on, hourSteps, hours, hoursGoal, worn, undisturbed)

    @Test fun anHourThatDoesNotCountYetIsRemindedOf() {
        assertEquals(true, remind())
        assertEquals(true, remind(hourSteps = 0))
        assertEquals(true, remind(hourSteps = 249))
        // The hour counts already
        assertEquals(false, remind(hourSteps = 250))
        assertEquals(false, remind(hourSteps = 3000))
    }

    @Test fun theReminderComesAlsoWhenTheGoalIsOutOfReach() {
        // Nine hours short at ten to midnight: what matters is the moving
        assertEquals(true, remind(hours = 1, hoursGoal = 10))
        // Not once the day's goal is reached
        assertEquals(false, remind(hours = 10, hoursGoal = 10))
        assertEquals(false, remind(hours = 12, hoursGoal = 10))
    }

    @Test fun nobodyIsRemindedWhoIsNotToBe() {
        assertEquals(false, remind(on = false))
        // The watch lies on a table
        assertEquals(false, remind(worn = false))
        // "Nie przeszkadzać", which a bedtime is too
        assertEquals(false, remind(undisturbed = false))
    }

    @Test fun theReminderComesAtTenToTheHour() {
        assertEquals(at("2026-12-21T10:50:00"), MoveRule.nextReminder(at("2026-12-21T10:12:30")))
        assertEquals(at("2026-12-21T10:50:00"), MoveRule.nextReminder(at("2026-12-21T10:49:59")))
        // At ten to, and after: the next hour's
        assertEquals(at("2026-12-21T11:50:00"), MoveRule.nextReminder(at("2026-12-21T10:50:00")))
        assertEquals(at("2026-12-21T11:50:00"), MoveRule.nextReminder(at("2026-12-21T10:57:00")))
        // Over midnight
        assertEquals(at("2026-12-22T00:50:00"), MoveRule.nextReminder(at("2026-12-21T23:55:00")))
        // By the clock on the wrist, wherever its zone stands to the others: ten to the hour in Kathmandu
        val kathmandu = ZoneId.of("Asia/Kathmandu")
        assertEquals(at("2026-12-21T10:50:00", kathmandu), MoveRule.nextReminder(at("2026-12-21T10:05:00", kathmandu)))
        // The night the clocks go back the hour comes twice, and so does its ten to
        val first = ZonedDateTime.of(java.time.LocalDateTime.parse("2026-10-25T02:10:00"), warsaw).withEarlierOffsetAtOverlap()
        assertEquals(40 * 60L, java.time.Duration.between(first, MoveRule.nextReminder(first)).seconds)
        assertEquals(60 * 60L, java.time.Duration.between(MoveRule.nextReminder(first), MoveRule.nextReminder(MoveRule.nextReminder(first))).seconds)
    }

    @Test fun aReminderIsLookedAfterUntilItsHourIsOver() {
        // Every two minutes, on the minute
        assertEquals(at("2026-12-21T10:52:00"), MoveRule.nextLook(at("2026-12-21T10:50:03")))
        assertEquals(at("2026-12-21T10:58:00"), MoveRule.nextLook(at("2026-12-21T10:56:40")))
        // The last time just after the hour: its last steps are in by then
        assertEquals(at("2026-12-21T11:00:05"), MoveRule.nextLook(at("2026-12-21T10:58:01")))
        assertEquals(at("2026-12-21T11:00:05"), MoveRule.hourOver(at("2026-12-21T10:50:03")))
        assertEquals(at("2026-12-22T00:00:05"), MoveRule.hourOver(at("2026-12-21T23:59:59")))
    }

    @Test fun theTimesAreAlwaysAheadWhateverTheClocksDo() {
        // The night the clocks go forward: ten to two, then the hour that follows is three o'clock's
        val before = at("2026-03-29T01:20:00")
        assertEquals(at("2026-03-29T01:50:00"), MoveRule.nextReminder(before))
        assertEquals(at("2026-03-29T03:50:00"), MoveRule.nextReminder(at("2026-03-29T01:50:00")))
        assertEquals(at("2026-03-29T03:00:05"), MoveRule.hourOver(at("2026-03-29T01:55:00")))
        // Lord Howe Island sets its clocks by half an hour: through that night no time asked for lies behind
        val island = ZoneId.of("Australia/Lord_Howe")
        var now = ZonedDateTime.of(java.time.LocalDateTime.parse("2026-04-05T00:00:00"), island)
        repeat(4 * 60) {
            assertEquals(true, MoveRule.nextReminder(now).isAfter(now))
            assertEquals(true, MoveRule.nextLook(now).isAfter(now))
            assertEquals(true, MoveRule.hourOver(now).isAfter(now))
            now = now.plusMinutes(1)
        }
    }
}
