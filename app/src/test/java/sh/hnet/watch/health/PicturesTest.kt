package sh.hnet.watch.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.watch.health.data.Workout
import sh.hnet.watch.health.data.WorkoutHeart
import sh.hnet.watch.health.data.WorkoutPosition
import sh.hnet.watch.health.workout.At
import sh.hnet.watch.health.workout.Pictures

class PicturesTest {
    private fun position(at: Long, latitude: Double, longitude: Double) = WorkoutPosition(1, at, latitude, longitude, null, 5f)

    @Test fun anHourOfReadingsIsAFewDots() {
        val hour = Workout(id = 1, kind = "walk", start = 1000, end = 3_601_000, running = false, clock = 0)
        val dots = Pictures.heart(hour, (0 until 3600).map { WorkoutHeart(1, 1000 + it * 1000L, if (it < 1800) 100 else 120) }, parts = 4)
        assertEquals(listOf(At(0.125f, 100f), At(0.375f, 100f), At(0.625f, 120f), At(0.875f, 120f)), dots)
        // A stretch without a reading has no dot; one from the very end belongs to the last
        assertEquals(listOf(At(0.875f, 90f)), Pictures.heart(hour, listOf(WorkoutHeart(1, 3_601_000, 90)), parts = 4))
        assertEquals(emptyList<At>(), Pictures.heart(hour, emptyList()))
    }

    @Test fun aRouteKeepsItsShape() {
        // Two hundredths of a degree to the east at 60° north are as far as one to the north: a square's two sides, up is north
        val shape = Pictures.route(listOf(position(0, 60.0, 20.0), position(1, 60.01, 20.0), position(2, 60.01, 20.02)))
        val expected = listOf(0f to 1f, 0f to 0f, 1f to 0f)
        shape.zip(expected).forEach { (a, b) -> assertTrue("$a is not $b", Math.abs(a.first - b.first) < 0.001 && Math.abs(a.second - b.second) < 0.001) }
        assertEquals(3, shape.size)
        // A way straight to the north stands in the middle
        assertTrue(Pictures.route(listOf(position(0, 60.0, 20.0), position(1, 60.01, 20.0))).all { it.first == 0.5f })
    }

    @Test fun aLongRouteIsThinnedAndStaysWhole() {
        val route = (0..5000).map { position(it.toLong(), 50.0 + it * 0.00001, 20.0) }
        val shape = Pictures.route(route)
        assertTrue("${shape.size}", shape.size <= 240)
        assertEquals(1f, shape.first().second)
        assertEquals(0f, shape.last().second)
    }

    @Test fun standingAboutIsNoRoute() {
        assertEquals(emptyList<Pair<Float, Float>>(), Pictures.route(listOf(position(0, 50.0, 20.0))))
        assertEquals(emptyList<Pair<Float, Float>>(), Pictures.route((0..50).map { position(it.toLong(), 50.0 + it % 3 * 0.00001, 20.0) }))
    }
}
