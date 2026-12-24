package sh.hnet.watch.health.workout

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import sh.hnet.watch.health.R

/** What moves someone during a workout, and with it what the step counter's steps are (owner's D160). */
enum class Motion {
    /** Their own feet: the steps make the way, unless GPS does. */
    ON_FOOT,

    /** Nothing, or not far: a gym's floor, a mat. What steps there are belong to the day, not to the workout. */
    IN_PLACE,

    /** A bicycle, a horse, wheels, blades, skis: what the counter takes for steps are none. They count neither in the workout nor in the day. */
    CARRIED,
}

/** A value a workout shows (design SPEC §4.1, §4.2). [SPEED] and [PACE] are those of the moment, the averages those of the whole. */
enum class Figure { TIME, DISTANCE, PACE, SPEED, STEPS, HEART, ENERGY, CLIMB, FLOORS, AVERAGE_PACE, AVERAGE_SPEED }

/**
 * The kinds of workouts (design SPEC §4.1), in the order the list has them. [key]: what the database, and later the
 * phone, know a kind by – for good. [first]: the values of the first page, the first of them larger; [more]: the rest
 * of what the kind measures, on the page after the heart rate – none, no page. A strength training has the page of its
 * sets first ([Sets]); [first] is what follows it.
 */
enum class WorkoutKind(
    val key: String,
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
    val motion: Motion,
    /** Whether the way is measured with GPS, and kept as the workout's route. */
    val gps: Boolean,
    /** Whether the climb is measured (owner's D159: outdoors, and in "Inny"; ice is flat). */
    val climbs: Boolean,
    val effort: Effort,
    val first: List<Figure>,
    val more: List<Figure>,
) {
    WALK(
        "walk", R.string.kind_walk, R.drawable.ic_directions_walk, Motion.ON_FOOT, gps = true, climbs = true, Effort.OnFoot,
        first = listOf(Figure.TIME, Figure.DISTANCE, Figure.PACE, Figure.STEPS),
        more = listOf(Figure.AVERAGE_PACE, Figure.ENERGY, Figure.CLIMB, Figure.FLOORS),
    ),
    RUN(
        "run", R.string.kind_run, R.drawable.ic_sprint, Motion.ON_FOOT, gps = true, climbs = true, Effort.OnFoot,
        first = listOf(Figure.TIME, Figure.PACE, Figure.DISTANCE, Figure.HEART),
        more = listOf(Figure.AVERAGE_PACE, Figure.ENERGY, Figure.STEPS, Figure.CLIMB),
    ),
    HIKE(
        "hike", R.string.kind_hike, R.drawable.ic_hiking, Motion.ON_FOOT, gps = true, climbs = true, Effort.OnFoot,
        first = listOf(Figure.TIME, Figure.DISTANCE, Figure.CLIMB, Figure.HEART),
        more = listOf(Figure.PACE, Figure.ENERGY, Figure.STEPS, Figure.FLOORS),
    ),
    BIKE(
        "bike", R.string.kind_bike, R.drawable.ic_directions_bike, Motion.CARRIED, gps = true, climbs = true, Effort.BySpeed.BICYCLE,
        first = listOf(Figure.TIME, Figure.SPEED, Figure.DISTANCE, Figure.HEART),
        more = listOf(Figure.AVERAGE_SPEED, Figure.ENERGY, Figure.CLIMB),
    ),
    STRENGTH(
        "strength", R.string.kind_strength, R.drawable.ic_fitness_center, Motion.IN_PLACE, gps = false, climbs = false, Effort.Steady(3.5),
        first = listOf(Figure.TIME, Figure.HEART, Figure.ENERGY),
        more = emptyList(),
    ),
    RIDING(
        "riding", R.string.kind_riding, R.drawable.ic_horse_riding, Motion.CARRIED, gps = true, climbs = true, Effort.BySpeed.HORSE,
        first = listOf(Figure.TIME, Figure.SPEED, Figure.DISTANCE, Figure.HEART),
        more = listOf(Figure.AVERAGE_SPEED, Figure.ENERGY, Figure.CLIMB),
    ),
    TREADMILL(
        "treadmill", R.string.kind_treadmill, R.drawable.ic_directions_run, Motion.ON_FOOT, gps = false, climbs = false, Effort.OnFoot,
        first = listOf(Figure.TIME, Figure.PACE, Figure.DISTANCE, Figure.HEART),
        more = listOf(Figure.AVERAGE_PACE, Figure.ENERGY, Figure.STEPS),
    ),
    INDOOR_BIKE(
        "indoor_bike", R.string.kind_indoor_bike, R.drawable.ic_pedal_bike, Motion.CARRIED, gps = false, climbs = false, Effort.ByHeart(6.8),
        first = listOf(Figure.TIME, Figure.HEART, Figure.ENERGY),
        more = emptyList(),
    ),
    YOGA(
        "yoga", R.string.kind_yoga, R.drawable.ic_self_improvement, Motion.IN_PLACE, gps = false, climbs = false, Effort.Steady(2.3),
        first = listOf(Figure.TIME, Figure.HEART, Figure.ENERGY),
        more = emptyList(),
    ),
    SKATING(
        "skating", R.string.kind_skating, R.drawable.ic_roller_skating, Motion.CARRIED, gps = true, climbs = true, Effort.BySpeed.SKATES,
        first = listOf(Figure.TIME, Figure.SPEED, Figure.DISTANCE, Figure.HEART),
        more = listOf(Figure.AVERAGE_SPEED, Figure.ENERGY, Figure.CLIMB),
    ),
    ICE_SKATING(
        "ice_skating", R.string.kind_ice_skating, R.drawable.ic_ice_skating, Motion.CARRIED, gps = true, climbs = false, Effort.BySpeed.ICE_SKATES,
        first = listOf(Figure.TIME, Figure.SPEED, Figure.DISTANCE, Figure.HEART),
        more = listOf(Figure.AVERAGE_SPEED, Figure.ENERGY),
    ),
    SKIING(
        "skiing", R.string.kind_skiing, R.drawable.ic_downhill_skiing, Motion.CARRIED, gps = true, climbs = true, Effort.Downhill(6.3),
        first = listOf(Figure.TIME, Figure.SPEED, Figure.DISTANCE, Figure.CLIMB),
        more = listOf(Figure.AVERAGE_SPEED, Figure.ENERGY),
    ),
    OTHER(
        "other", R.string.kind_other, R.drawable.ic_sports, Motion.ON_FOOT, gps = false, climbs = true, Effort.ByHeart(5.5),
        first = listOf(Figure.TIME, Figure.HEART, Figure.ENERGY),
        more = listOf(Figure.STEPS, Figure.DISTANCE, Figure.CLIMB, Figure.FLOORS),
    ),
    ;

    /** Whether it pauses by itself while nothing moves (owner's D170). */
    val autoPause: Boolean get() = this == WALK || this == RUN || this == HIKE || this == BIKE

    /** Whether how fast it goes is told as a speed (km/h) and not as a pace (min/km). */
    val bySpeed: Boolean get() = motion == Motion.CARRIED

    /** Whether the floors are told beside the metres climbed (owner's D159: on foot). */
    val floors: Boolean get() = climbs && motion == Motion.ON_FOOT

    /** Whether the workout has a way of its own: made on foot, or measured with GPS. */
    val hasDistance: Boolean get() = gps || motion == Motion.ON_FOOT

    companion object {
        /** The kind [key] stands for; a key this version doesn't know – written by a later one – is "Inny". */
        fun of(key: String): WorkoutKind = entries.firstOrNull { it.key == key } ?: OTHER

        /** How many of the kinds used last come first (design SPEC §4.1). */
        const val RECENT = 3

        /** All the kinds, those used last ([recent], by their keys) before the others. */
        fun usedFirst(recent: List<String>): List<WorkoutKind> = recent.map(::of).distinct().let { first -> first + (entries - first.toSet()) }
    }
}
