package sh.hnet.watch.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.watch.health.workout.Body
import sh.hnet.watch.health.workout.Effort
import sh.hnet.watch.health.workout.HeartZones
import sh.hnet.watch.health.workout.Stretch
import sh.hnet.watch.health.workout.WorkoutKind

class EffortTest {
    private val body = Body(weightG = 80_000, strideMm = 800, runMm = 1000, restingKcalPerDay = 1800, age = 40, female = false)
    private val nobody = body.copy(age = null, female = null)
    private val hour = 3_600_000L

    @Test fun aWalkCostsWhatItCostsInZdrowie() {
        // 80 kg over 5 km: 200 kcal; up 100 m of it 72 more
        assertEquals(200_000, WorkoutKind.WALK.effort.active(Stretch(hour, 5_000_000), body))
        assertEquals(272_000, WorkoutKind.HIKE.effort.active(Stretch(hour, 5_000_000, climbedMm = 100_000), body))
        // Running twice the way's price, half the climb's
        assertEquals(436_000, WorkoutKind.RUN.effort.active(Stretch(hour, 5_000_000, climbedMm = 100_000, run = true), body))
    }

    @Test fun aRideCostsByItsSpeed() {
        val bicycle = Effort.BySpeed.BICYCLE
        assertEquals(1.0, bicycle.met(0.0), 0.001)
        assertEquals(3.5, bicycle.met(8.9), 0.001)
        assertEquals(6.8, bicycle.met(17.6), 0.001)
        // Between two of the table's speeds, and beyond the last
        assertEquals(6.3, bicycle.met((15.1 + 17.6) / 2), 0.001)
        assertEquals(16.8, bicycle.met(60.0), 0.001)
        // An hour at 20.8 km/h: seven times rest on top of it
        assertEquals(560_000.0, bicycle.active(Stretch(hour, 20_800_000, measuredMs = hour), body).toDouble(), 200.0)
        // No positions: by the heart; nor that: the kind's own rate
        assertTrue(bicycle.active(Stretch(hour, heart = 130), body) > 400_000)
        assertEquals(480_000, bicycle.active(Stretch(hour), body))
    }

    @Test fun theHeartRateSaysWhatASpeedCannot() {
        val indoor = WorkoutKind.INDOOR_BIKE.effort
        // Keytel: −55.0969 + 0.6309 × 130 + 0.1988 × 80 + 0.2017 × 40 = 50.892 kJ a minute, 12.16 kcal, less 1.25 of rest
        assertEquals(654_800.0, indoor.active(Stretch(hour, heart = 130), body).toDouble(), 300.0)
        // A calm heart: down to nothing at 60
        val calm = indoor.active(Stretch(hour, heart = 75), body)
        assertEquals(indoor.active(Stretch(hour, heart = 90), body) / 2.0, calm.toDouble(), 2.0)
        assertEquals(0, indoor.active(Stretch(hour, heart = 55), body))
        // Nobody said their age and sex: the kind's rate
        assertEquals(464_000, indoor.active(Stretch(hour, heart = 130), nobody))
    }

    @Test fun weightsAndPosturesHaveOneRate() {
        // 3.5 times rest, 2.3 times: whatever the heart says
        assertEquals(200_000, WorkoutKind.STRENGTH.effort.active(Stretch(hour, heart = 150), body))
        assertEquals(104_000, WorkoutKind.YOGA.effort.active(Stretch(hour), body))
    }

    @Test fun aLiftIsNotSkiing() {
        val skis = WorkoutKind.SKIING.effort
        val minute = 60_000L
        // 30 km/h down; 10 km/h up on a chair; standing
        assertEquals(7067, skis.active(Stretch(minute, 500_000, measuredMs = minute), nobody))
        assertEquals(400, skis.active(Stretch(minute, 166_000, climbedMm = 40_000, measuredMs = minute), nobody))
        assertEquals(400, skis.active(Stretch(minute, 0, measuredMs = minute), nobody))
    }

    @Test fun iceHasItsOwnRates() {
        val ice = WorkoutKind.ICE_SKATING.effort as Effort.BySpeed
        assertEquals(1.0, ice.met(0.0), 0.001)
        assertEquals(5.5, ice.met(7.2), 0.001)
        // The general rate, 7, is that of an easy twelve kilometres an hour
        assertEquals(7.0, ice.met(12.4), 0.05)
        assertEquals(9.0, ice.met(30.0), 0.001)
        // Under a roof, without positions and without a heart rate: the general one
        assertEquals(8000, ice.active(Stretch(60_000), nobody))
    }

    @Test fun theZonesAreTenthsOfTheGreatestRate() {
        val greatest = HeartZones.greatest(40)!!
        assertEquals(180, greatest)
        assertEquals(null, HeartZones.greatest(null))
        assertEquals(0, HeartZones.of(89, greatest))
        assertEquals(1, HeartZones.of(90, greatest))
        assertEquals(1, HeartZones.of(107, greatest))
        assertEquals(2, HeartZones.of(108, greatest))
        assertEquals(3, HeartZones.of(126, greatest))
        assertEquals(4, HeartZones.of(144, greatest))
        assertEquals(5, HeartZones.of(162, greatest))
        assertEquals(5, HeartZones.of(210, greatest))
    }

    @Test fun aKindIsKnownByItsKey() {
        // The keys are for good: the database has them
        assertEquals(
            listOf("walk", "run", "hike", "bike", "strength", "riding", "treadmill", "indoor_bike", "yoga", "skating", "ice_skating", "skiing", "other"),
            WorkoutKind.entries.map { it.key },
        )
        assertEquals(WorkoutKind.RIDING, WorkoutKind.of("riding"))
        assertEquals(WorkoutKind.OTHER, WorkoutKind.of("one from a later version"))
        // Only the feet make steps, and only on them are floors told
        assertEquals(listOf("walk", "run", "hike", "other"), WorkoutKind.entries.filter { it.floors }.map { it.key })
    }
}
