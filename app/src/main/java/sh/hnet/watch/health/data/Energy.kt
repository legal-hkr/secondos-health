package sh.hnet.watch.health.data

/**
 * Energy (LOGIKA §12, §33): what the body uses at rest, and what walking and running add to it. Public formulas,
 * worked out from the steps and the profile – nothing optical measures anything. An estimate: whole kilocalories
 * where it is shown, no decimals and no "±" (design SPEC §6).
 *
 * What is added up minute by minute is kept in calories (a thousandth of a kilocalorie): a minute of a slow walk is a
 * few kilocalories, and whole ones would lose a third of it.
 *
 * - At rest: Mifflin–St Jeor (1990) from the weight, the height, the age and the sex; with the body fat said,
 *   Katch–McArdle from the lean mass.
 * - Moving: the ACSM's equations for level ground, net of rest – walking costs about half a kilocalorie for each
 *   kilogram and kilometre, running about one. A minute is one of running by its cadence. Slopes come with the
 *   floors; effort without steps, and with the heart rate, with the workouts.
 */
object Energy {
    /** What the design takes for someone who hasn't said (SPEC §3.5): 70 kg, 40 years; the height is `Stride`'s 170 cm. */
    const val DEFAULT_WEIGHT_G = 70_000
    const val DEFAULT_AGE = 40

    /** Steps in a minute from which the minute is one of running: a walk stays under it, a jog is well over. */
    const val RUN_CADENCE = 140

    /**
     * More steps than anyone runs in a minute: a lump the counter handed over at once – steps of a longer while that
     * could not be timed, and that the ledger puts into one minute. They are priced as the walk they most likely
     * were (review).
     */
    const val LUMP_CADENCE = 240

    /** The energy goal's range and its step, in kilocalories (SPEC §3.5). */
    val GOAL_RANGE_KCAL = 100..2000
    const val GOAL_STEP_KCAL = 50

    const val CAL_PER_KCAL = 1000L

    /**
     * What the body uses at rest in a day, in kilocalories. [weightG], [heightCm] and [age] as they are known – the
     * caller puts the defaults in for what wasn't said. [female]: true, false, or null for not said – the average of
     * the two then. [bodyFatPercent]: 0 for not said; said, it alone decides with the weight.
     */
    fun restingKcalPerDay(weightG: Int, heightCm: Int, age: Int, female: Boolean?, bodyFatPercent: Int): Int {
        val kg = weightG / 1000.0
        if (bodyFatPercent in 1..99) return (370 + 21.6 * kg * (100 - bodyFatPercent) / 100).toInt()
        val bySex = when (female) {
            true -> -161.0
            false -> 5.0
            null -> -78.0
        }
        return (10 * kg + 6.25 * heightCm - 5 * age + bySex).toInt()
    }

    /**
     * What a minute's [steps] added to rest, in calories: they covered [distanceMm], carrying [weightG]. Walking
     * costs 0.5 kcal for each kilogram and kilometre, running – from [RUN_CADENCE] steps in the minute, and no more
     * than [LUMP_CADENCE] – twice that.
     */
    fun active(steps: Int, distanceMm: Long, weightG: Int): Long {
        if (steps <= 0 || distanceMm <= 0 || weightG <= 0) return 0
        // kcal = 0.5 × kg × km, twice that running; in calories, grams and millimetres: g × mm / 2 000 000
        return weightG.toLong() * distanceMm * (if (steps in RUN_CADENCE..LUMP_CADENCE) 2 else 1) / 2_000_000
    }

    /**
     * A minute's energy once steps were added to it: worked out from all its [steps] together – whether it was a
     * minute of running shows only in their sum –, and never less than the minute [had]. Steps that come late add
     * to a minute; a weight lowered meanwhile, or a sum that turns out to be a lump, takes nothing back from it –
     * what the phone took of the minute would stay the greater, and Health Connect keeps the greater (review).
     */
    fun grown(had: Long, steps: Int, distanceMm: Long, weightG: Int): Long = maxOf(had, active(steps, distanceMm, weightG))

    /**
     * The energy goal for someone who hasn't chosen one (owner's D122): what walking their steps goal uses – [goalSteps]
     * steps of [strideMm], carrying [weightG] –, to the nearest [GOAL_STEP_KCAL]. A quarter of the resting energy, as
     * the design has it, asks for nearly twice the steps goal while steps are all the watch counts energy from.
     */
    fun defaultGoalKcal(goalSteps: Int, strideMm: Int, weightG: Int): Int {
        val kcal = weightG.toLong() * goalSteps * strideMm / 2_000_000 / CAL_PER_KCAL
        return (((kcal + GOAL_STEP_KCAL / 2) / GOAL_STEP_KCAL) * GOAL_STEP_KCAL).toInt().coerceIn(GOAL_RANGE_KCAL)
    }

    /**
     * Calories as whole kilocalories: the ones that are full. What is shown is never more than was spent, so a value
     * that stands beside its goal and equals it has reached it (review: to the nearest, "200 kcal, cel: 200" stood
     * there for the last twenty steps before the goal).
     */
    fun kcal(calories: Long): Int = (calories / CAL_PER_KCAL).toInt()

    /**
     * What the body has used at rest since the day began, in calories: [restingKcalPerDay] of a day, for the
     * [minuteOfDay] minutes gone of the day's [minutesInDay].
     */
    fun restingSoFar(restingKcalPerDay: Int, minuteOfDay: Int, minutesInDay: Int): Long =
        if (minutesInDay <= 0) 0 else restingKcalPerDay * CAL_PER_KCAL * minuteOfDay.coerceIn(0, minutesInDay) / minutesInDay
}
