package sh.hnet.watch.health

import sh.hnet.watch.health.profile.ProfileNumber

/** What is measured and has a screen of its own (design SPEC §3.3). */
enum class Measure { STEPS, DISTANCE, MOVE }

/** Health's screens (design SPEC §3, §7.1): the back stack's keys. */
sealed interface Route {
    /** The day's picture and the list of measures. */
    data object Day : Route
    data class Of(val measure: Measure) : Route
    data object Settings : Route
    data object Goals : Route

    /** [first]: put before the user the first time Health opens, with "Gotowe". */
    data class Profile(val first: Boolean = false) : Route

    /** The editor of one number of the profile, or of a goal: a stepper. */
    data class Number(val number: ProfileNumber) : Route
    data object BirthYear : Route
    data object BiologicalSex : Route
    data object StepLength : Route
}
