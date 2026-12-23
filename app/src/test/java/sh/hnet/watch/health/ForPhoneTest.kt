package sh.hnet.watch.health

import org.junit.Assert.assertEquals
import org.junit.Test
import sh.hnet.watch.health.data.Clocked
import sh.hnet.watch.health.data.ForPhone
import sh.hnet.watch.health.data.Minute
import sh.hnet.watch.health.data.Part
import sh.hnet.watch.health.data.Workout
import sh.hnet.watch.health.data.WorkoutPause
import sh.hnet.watch.health.data.WorkoutSet

class ForPhoneTest {
    /** A quarter's first minute, and the same in milliseconds. */
    private val quarter = 29_700_000L
    private val begins = quarter * 60_000

    /** A minute of walking [at] minutes into the quarter; [ofWorkout] of its hundred steps made in one. */
    private fun walked(at: Int, ofWorkout: Int = 0) = Minute(
        quarter + at, 100, 80_000, energy = 2800, walked = 80_000,
        workoutSteps = ofWorkout, workoutSeconds = ofWorkout * 60 / 100, workoutDistance = ofWorkout * 800L, workoutEnergy = ofWorkout * 28L,
    )

    private fun workout(from: Long, until: Long, kind: String = "walk", running: Boolean = false, distance: Long = 5_000_000) =
        Workout(id = 1, kind = kind, start = begins + from, end = begins + until, running = running, clock = 0, distance = distance)

    @Test fun aQuarterWithoutAWorkoutIsWhole() {
        val minutes = (0..14).map { walked(it) }
        assertEquals(emptyList<Part>(), ForPhone.parts(quarter, minutes, emptyList()))
        // Nor is one parted that a workout only touches, or that lies wholly in one
        assertEquals(emptyList<Part>(), ForPhone.parts(quarter, minutes, listOf(workout(-600_000, 0), workout(900_000, 1_800_000))))
        assertEquals(emptyList<Part>(), ForPhone.parts(quarter, minutes, listOf(workout(-600_000, 1_800_000))))
        assertEquals(emptyList<Part>(), ForPhone.parts(quarter, minutes, listOf(workout(0, 900_000))))
    }

    @Test fun aQuarterIsPartedWhereAWorkoutBegins() {
        // Two minutes to the shop, then from 10 min 24 s on a workout: 60 of that minute's 100 steps are its own
        val minutes = listOf(walked(0), walked(1), walked(10, ofWorkout = 60)) + (11..14).map { walked(it, ofWorkout = 100) }
        val parts = ForPhone.parts(quarter, minutes, listOf(workout(624_000, 3_000_000)))
        assertEquals(listOf(Part(0, 624_000, 240, 192_000, 6720), Part(624_000, 900_000, 460, 368_000, 12_880)), parts)
        // Nothing is lost or made
        assertEquals(minutes.sumOf { it.steps }, parts.sumOf { it.steps })
        assertEquals(minutes.sumOf { it.distance }, parts.sumOf { it.distance })
        assertEquals(minutes.sumOf { it.energy }, parts.sumOf { it.energy })
        // The one under way has no end yet
        assertEquals(parts, ForPhone.parts(quarter, minutes, listOf(workout(624_000, 660_000, running = true))))
    }

    @Test fun nothingBeforeTheWorkoutIsNoPart() {
        val minutes = (10..14).map { walked(it, ofWorkout = 100) }
        assertEquals(listOf(Part(600_000, 900_000, 500, 400_000, 14_000)), ForPhone.parts(quarter, minutes, listOf(workout(600_000, 3_000_000))))
    }

    @Test fun whatIsWalkedInAPauseLiesWithinTheWorkout() {
        // Paused from minute 4 to 7: those steps aren't the workout's, but there is no other time they were made in
        val minutes = (2..3).map { walked(it, ofWorkout = 100) } + (4..6).map { walked(it) } + (7..14).map { walked(it, ofWorkout = 100) }
        assertEquals(listOf(Part(120_000, 900_000, 1300, 1_040_000, 36_400)), ForPhone.parts(quarter, minutes, listOf(workout(120_000, 3_000_000))))
    }

    @Test fun twoWorkoutsInAQuarter() {
        val minutes = (0..14).map { walked(it, ofWorkout = if (it in 5..8) 0 else 100) }
        val parts = ForPhone.parts(quarter, minutes, listOf(workout(540_000, 3_000_000), workout(-900_000, 300_000)))
        assertEquals(listOf(Part(0, 300_000, 500, 400_000, 14_000), Part(300_000, 540_000, 400, 320_000, 11_200), Part(540_000, 900_000, 600, 480_000, 16_800)), parts)
        // One begun within the minute the other ended in: what the minute has of workouts goes to the one that had more of it
        val close = ForPhone.parts(quarter, minutes, listOf(workout(-900_000, 310_000), workout(325_000, 3_000_000)))
        assertEquals(1500, close.sumOf { it.steps })
        assertEquals(listOf(0 to 310_000, 310_000 to 325_000, 325_000 to 900_000), close.map { it.from to it.until })
        assertEquals(listOf(500, 100, 900), close.map { it.steps })
    }

    @Test fun aRidesWayIsItsOwnAndNotTheQuarters() {
        // A minute beside the bicycle in the middle of the ride: its steps and its energy, not its way – the ride's
        // own lies over all of that time. The energy of the ride is the quarter's
        val minutes = (0..14).map { if (it == 7) walked(it) else Minute(quarter + it, 0, 0, energy = 7000, workoutSeconds = 60, workoutEnergy = 7000) }
        assertEquals(listOf(Part(0, 900_000, 100, 0, 14 * 7000L + 2800)), ForPhone.parts(quarter, minutes, listOf(workout(-60_000, 3_000_000, kind = "bike"))))
        // On foot before it: that way stays
        val before = listOf(walked(0)) + (5..14).map { Minute(quarter + it, 0, 0, energy = 7000, workoutSeconds = 60, workoutEnergy = 7000) }
        assertEquals(listOf(Part(0, 300_000, 100, 80_000, 2800), Part(300_000, 900_000, 0, 0, 70_000)), ForPhone.parts(quarter, before, listOf(workout(300_000, 3_000_000, kind = "bike"))))
    }

    @Test fun whatIsWalkedInARideWithoutAWayOfItsOwnKeepsIts() {
        val minutes = (0..14).map { if (it == 7) walked(it) else Minute(quarter + it, 0, 0, energy = 7000, workoutSeconds = 60, workoutEnergy = 7000) }
        val indoors = workout(-60_000, 3_000_000, kind = "indoor_bike", distance = 0)
        // Nothing else is told of that time's way: the quarter is whole
        assertEquals(emptyList<Part>(), ForPhone.parts(quarter, minutes, listOf(indoors)))
        // Nor is a ride's way told to a phone that doesn't write workouts down
        assertEquals(emptyList<Part>(), ForPhone.parts(quarter, minutes, listOf(workout(-60_000, 3_000_000, kind = "bike")), waysTold = false))
        assertEquals(listOf(80_000L), ForPhone.parts(quarter, minutes, listOf(workout(60_000, 3_000_000, kind = "bike")), waysTold = false).drop(1).map { it.distance })
    }

    @Test fun pausesLieWithinTheirWorkout() {
        fun pause(start: Long, until: Long) = WorkoutPause(1, start, until)
        assertEquals(listOf(Clocked(200, 300), Clocked(500, 1000)), ForPhone.pauses(100, 1000, listOf(pause(500, 0), pause(200, 300), pause(400, 400))))
        assertEquals(listOf(Clocked(100, 300), Clocked(900, 1000)), ForPhone.pauses(100, 1000, listOf(pause(50, 300), pause(900, 1200))))
        assertEquals(listOf(Clocked(200, 400), Clocked(400, 450)), ForPhone.pauses(100, 1000, listOf(pause(200, 400), pause(350, 450))))
    }

    @Test fun setsAreToldByTheClock() {
        val sets = listOf(WorkoutSet(1, 1, 0, 40), WorkoutSet(1, 2, 100, 160), WorkoutSet(1, 3, 200, 230))
        assertEquals(listOf(Clocked(1000, 1040), Clocked(1100, 1160), Clocked(1200, 1230)), ForPhone.sets(1000, 1400, emptyList(), sets))
        // A pause of 50 between the first two, and one of 70 in the middle of the second: that is two stretches
        val paused = listOf(Clocked(1060, 1110), Clocked(1180, 1250))
        assertEquals(listOf(Clocked(1000, 1040), Clocked(1150, 1180), Clocked(1250, 1280), Clocked(1320, 1350)), ForPhone.sets(1000, 1400, paused, sets))
        // Nothing after the end
        assertEquals(listOf(Clocked(1000, 1040), Clocked(1100, 1120)), ForPhone.sets(1000, 1120, emptyList(), sets))
        // Ended in a pause
        assertEquals(listOf(Clocked(1000, 1040)), ForPhone.sets(1000, 1120, listOf(Clocked(1050, 1120)), sets))
    }
}
