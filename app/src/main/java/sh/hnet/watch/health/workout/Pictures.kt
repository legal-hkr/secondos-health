package sh.hnet.watch.health.workout

import kotlin.math.cos
import sh.hnet.watch.health.data.Workout
import sh.hnet.watch.health.data.WorkoutHeart
import sh.hnet.watch.health.data.WorkoutPosition

/** A value at a part of a picture's width, 0 to 1. */
data class At(val at: Float, val value: Float)

/**
 * What a workout's summary draws, made small enough for a watch's screen: an hour has thousands of readings and
 * positions, a picture there some two hundred points. Pure.
 */
object Pictures {
    /** [heart] over the time of [workout], each of at most [parts] stretches of it as the mean of its readings; one without any is left out. */
    fun heart(workout: Workout, heart: List<WorkoutHeart>, parts: Int = 48): List<At> {
        val length = (workout.end - workout.start).coerceAtLeast(1)
        return heart
            .groupBy { ((it.at - workout.start) * parts / length).toInt().coerceIn(0, parts - 1) }
            .toSortedMap()
            .map { (part, of) -> At((part + 0.5f) / parts, of.map { it.bpm }.average().toFloat()) }
    }

    /**
     * The shape of [route]: its points within a square, x to the east and y to the south, both 0 to 1, as large as
     * fits and in the middle; at most [points] of them, the first and the last always. Fewer than two positions, or
     * ones that never left the first's own few metres, are no route.
     */
    fun route(route: List<WorkoutPosition>, points: Int = 240): List<Pair<Float, Float>> {
        if (route.size < 2) return emptyList()
        val step = maxOf(1, (route.size + points - 2) / (points - 1))
        val kept = route.filterIndexed { index, _ -> index % step == 0 || index == route.lastIndex }
        val narrow = cos(Math.toRadians(kept.first().latitude))
        val x = kept.map { (it.longitude - kept.first().longitude) * narrow }
        val y = kept.map { kept.first().latitude - it.latitude }
        val width = x.max() - x.min()
        val height = y.max() - y.min()
        val size = maxOf(width, height)
        if (size < LEAST_DEGREES) return emptyList()
        return kept.indices.map { ((x[it] - x.min() + (size - width) / 2) / size).toFloat() to ((y[it] - y.min() + (size - height) / 2) / size).toFloat() }
    }

    /** Some thirty metres. */
    private const val LEAST_DEGREES = 0.0003
}
