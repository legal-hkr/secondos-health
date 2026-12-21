package sh.hnet.watch.health.notice

import java.time.LocalTime

/**
 * The night Zdrowie keeps quiet in when "Wyłącz powiadomienia w nocy" is on (owner, 21 Dec 2026; LOGIKA §40): from
 * ten in the evening to eight in the morning by the watch's own clock – the last move reminder comes at 21:50, the
 * first at 8:50. Fixed hours until the watch knows sleep. Pure Kotlin, so it is unit-tested.
 *
 * It is for whoever wears the watch at night: the design holds the reminder back only in "Nie przeszkadzać", and a
 * watch without such a schedule would stir at ten to every hour of the night. Congratulations are held back too –
 * steps made before bed may be handed over by the counter in the middle of the night, and the goal they reach would
 * stir then.
 */
object Night {
    val FROM: LocalTime = LocalTime.of(22, 0)
    val UNTIL: LocalTime = LocalTime.of(8, 0)

    /** Whether [time] lies in the night. */
    fun at(time: LocalTime): Boolean = !time.isBefore(FROM) || time.isBefore(UNTIL)
}
