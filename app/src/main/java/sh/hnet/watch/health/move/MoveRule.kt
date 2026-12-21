package sh.hnet.watch.health.move

import sh.hnet.watch.health.data.Recorder
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * The move reminder's rules (design SPEC §3.4a, revision 5; LOGIKA §40): ten minutes before an hour of the clock
 * ends, whoever hasn't moved enough for it to count is reminded – and, the hour counted after that, congratulated on
 * it. Pure Kotlin, so it is unit-tested.
 */
object MoveRule {
    /** The minute of the hour the reminder comes at. */
    const val AT_MINUTE = 50

    /**
     * Whether to remind now: the reminder is [on]; the hour under way doesn't count yet ([hourSteps]); the day's
     * goal of hours isn't reached ([hours] of [hoursGoal]) – whether it still can be today doesn't matter (owner:
     * what matters most is that people move); the watch is [worn]; and nothing asks for quiet ([undisturbed]: no
     * "Nie przeszkadzać", which is also what a bedtime is on this watch).
     */
    fun remind(on: Boolean, hourSteps: Int, hours: Int, hoursGoal: Int, worn: Boolean, undisturbed: Boolean): Boolean =
        on && worn && undisturbed && hourSteps < Recorder.MOVE_STEPS && hours < hoursGoal

    /** The next time it is ten to the hour, after [now], by the watch's own clock. */
    fun nextReminder(now: ZonedDateTime): ZonedDateTime {
        val thisHour = now.truncatedTo(ChronoUnit.HOURS).plusMinutes(AT_MINUTE.toLong())
        return if (thisHour.isAfter(now)) thisHour else thisHour.plusHours(1)
    }

    /**
     * While a reminder is showing: when to look next whether its hour counts – the counter hands its steps over only
     * when asked, or when the watch is awake anyway. Every [LOOK_MINUTES] minutes, and a last time just after the
     * hour of [now] has ended, for the steps of its last minutes.
     */
    fun nextLook(now: ZonedDateTime): ZonedDateTime {
        val over = hourOver(now)
        val next = now.truncatedTo(ChronoUnit.MINUTES).plusMinutes(LOOK_MINUTES)
        return if (next.isBefore(over.minusSeconds(AFTER_SECONDS))) next else over
    }

    /**
     * When the hour of [now] is over and its last steps have had their moment to arrive: what a reminder still
     * showing then is taken away at. Always ahead of [now]: where the clocks are set by half an hour (Lord Howe
     * Island), an hour's beginning counted on by an hour can lie behind – then it is the hour after (review).
     */
    fun hourOver(now: ZonedDateTime): ZonedDateTime {
        val end = now.truncatedTo(ChronoUnit.HOURS).plusHours(1)
        return (if (end.isAfter(now)) end else end.plusHours(1)).plusSeconds(AFTER_SECONDS)
    }

    private const val LOOK_MINUTES = 2L
    private const val AFTER_SECONDS = 5L
}
