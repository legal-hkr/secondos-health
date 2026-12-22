package sh.hnet.watch.health.workout

import sh.hnet.watch.health.data.Energy

/**
 * Whose workout it is, as far as its energy and its way ask: the weight in grams, the length of a walking step and of
 * a running one ([runMm]) in millimetres, what the body uses at rest in a day, and – null where the profile doesn't
 * say – the age and the sex.
 */
data class Body(val weightG: Int, val strideMm: Int, val runMm: Int, val restingKcalPerDay: Int, val age: Int?, val female: Boolean?)

/**
 * What a stretch of a workout – a minute of it, or the part of a minute it lasted – came to. [heart]: the mean of its
 * readings, null for none; [run]: it was run, not walked; [measuredMs]: how long of it GPS measured.
 */
data class Stretch(
    val activeMs: Long,
    val distanceMm: Long = 0,
    val climbedMm: Long = 0,
    val heart: Int? = null,
    val run: Boolean = false,
    val measuredMs: Long = 0,
) {
    /** The mean speed in metres a second; null when GPS didn't measure most of the stretch. */
    val speed: Double? get() = if (measuredMs > 0 && measuredMs * 2 >= activeMs) distanceMm.toDouble() / measuredMs else null

    companion object {
        const val MINUTE_MS = 60_000L
    }
}

/**
 * What a workout adds to rest (design SPEC §4.1: "from speed where there is one, otherwise from the kind and the heart
 * rate"), in calories. An estimate, from public sources:
 *
 * - On foot the same as Zdrowie's ([Energy.active]), and on top of it the climb: the ACSM's equations have a vertical
 *   metre cost 1.8 ml of oxygen for each kilogram walking and half that running, about 9 and 4.5 calories.
 * - The rates of the other kinds (MET: multiples of rest, about 1 kcal for each kilogram and hour) are those of the
 *   2024 Adult Compendium of Physical Activities (pacompendium.com), less the one that is rest itself.
 * - By the heart rate: Keytel and others (2005), "Prediction of energy expenditure from heart rate monitoring during
 *   submaximal exercise", less rest. It wants the age, the sex and the weight; it was made on moderate and vigorous
 *   exercise and says too much of a calm heart, so that below [CALM] beats the line goes straight down to [REST].
 *
 * Pure.
 */
sealed interface Effort {
    /** What [stretch] added to rest, in calories, for whoever has [body]. */
    fun active(stretch: Stretch, body: Body): Long

    data object OnFoot : Effort {
        override fun active(stretch: Stretch, body: Body): Long {
            val way = body.weightG.toLong() * stretch.distanceMm * (if (stretch.run) 2 else 1) / 2_000_000
            return way + body.weightG.toLong() * stretch.climbedMm * (if (stretch.run) 45 else 90) / 10_000_000
        }
    }

    /** By the speed: [points] are speeds in km/h with their rates, between which it goes straight; standing is rest. */
    class BySpeed(private val points: List<Pair<Double, Double>>, private val usual: Double) : Effort {
        override fun active(stretch: Stretch, body: Body): Long {
            val speed = stretch.speed ?: return byHeart(stretch, body) ?: rate(usual, stretch, body)
            return rate(met(speed * KM_PER_H), stretch, body)
        }

        internal fun met(kmPerH: Double): Double {
            var (below, rate) = 0.0 to REST_MET
            for ((speed, met) in points) {
                if (kmPerH <= speed) return rate + (met - rate) * (kmPerH - below) / (speed - below)
                below = speed
                rate = met
            }
            return rate
        }

        companion object {
            /** 01018, 01019, 01020, 01030, 01040, 01050, 01060: the middle of each range of speeds; "general" 01014. */
            val BICYCLE = BySpeed(listOf(8.9 to 3.5, 15.1 to 5.8, 17.6 to 6.8, 20.8 to 8.0, 24.1 to 10.0, 28.2 to 12.0, 33.0 to 16.8), usual = 7.0)

            /** 15400 walk, 15390 trot, 15395 canter, at the speeds a horse has in them; "general" 15370. */
            val HORSE = BySpeed(listOf(6.0 to 3.8, 14.0 to 5.8, 22.0 to 7.3), usual = 5.5)

            /** 15591–15594; "skating, roller" 15590. */
            val SKATES = BySpeed(listOf(14.4 to 7.5, 17.7 to 9.8, 21.4 to 12.3, 24.0 to 15.5), usual = 7.0)

            /** 19020 (up to 9 miles an hour) at the middle of its speeds, 19040 (faster, not in a race) a third over where they begin; "skating, ice, general" 19030. */
            val ICE_SKATES = BySpeed(listOf(7.2 to 5.5, 19.3 to 9.0), usual = 7.0)
        }
    }

    /** By the heart rate; [usual] where that, or the profile, is missing. */
    class ByHeart(private val usual: Double) : Effort {
        override fun active(stretch: Stretch, body: Body): Long = byHeart(stretch, body) ?: rate(usual, stretch, body)
    }

    /** At one rate whatever the heart says: held weights and postures raise it more than they burn. */
    class Steady(private val met: Double) : Effort {
        override fun active(stretch: Stretch, body: Body): Long = rate(met, stretch, body)
    }

    /** Skis: the speed says nothing of the effort. By the heart rate; without it at [usual] on the way down, and next to nothing on a lift or standing (19160: "active time only"). */
    class Downhill(private val usual: Double) : Effort {
        override fun active(stretch: Stretch, body: Body): Long {
            byHeart(stretch, body)?.let { return it }
            val down = (stretch.speed ?: 0.0) * KM_PER_H >= SLOW_KM_PER_H && stretch.climbedMm < LIFT_MM
            return rate(if (down) usual else STANDING_MET, stretch, body)
        }
    }

    companion object {
        /** Rest itself: what the rates are multiples of. */
        const val REST_MET = 1.0
        private const val STANDING_MET = 1.3
        private const val KM_PER_H = 3.6
        private const val SLOW_KM_PER_H = 5.0
        private const val LIFT_MM = 3_000L

        const val CALM = 90
        const val REST = 60
        private const val KCAL_PER_KJ = 1 / 4.184
        private const val MINUTES_OF_DAY = 1440

        private fun rate(met: Double, stretch: Stretch, body: Body): Long = Math.round((met - REST_MET) * body.weightG * stretch.activeMs / HOUR_MS)

        /** Null without a heart rate, or without the age and the sex. */
        private fun byHeart(stretch: Stretch, body: Body): Long? {
            val heart = stretch.heart ?: return null
            val age = body.age ?: return null
            val female = body.female ?: return null
            fun net(bpm: Int): Double {
                val kg = body.weightG / 1000.0
                val kj = if (female) -20.4022 + 0.4472 * bpm - 0.1263 * kg + 0.074 * age else -55.0969 + 0.6309 * bpm + 0.1988 * kg + 0.2017 * age
                return (kj * KCAL_PER_KJ - body.restingKcalPerDay.toDouble() / MINUTES_OF_DAY).coerceAtLeast(0.0)
            }
            val perMinute = if (heart >= CALM) net(heart) else net(CALM) * (heart - REST).coerceAtLeast(0) / (CALM - REST)
            return Math.round(perMinute * Energy.CAL_PER_KCAL * stretch.activeMs / Stretch.MINUTE_MS)
        }

        private const val HOUR_MS = 3_600_000.0
    }
}

/** The heart rate's five zones (design SPEC §4.2): tenths of the greatest rate, 220 less the age, from a half of it up. */
object HeartZones {
    const val COUNT = 5

    /** The greatest heart rate at [age]; null for an age not said. */
    fun greatest(age: Int?): Int? = age?.let { 220 - it }

    /** The zone of [bpm], 1 to 5; 0 below the first. */
    fun of(bpm: Int, greatest: Int): Int = if (greatest <= 0) 0 else (bpm * 10 / greatest - 4).coerceIn(0, COUNT)
}
