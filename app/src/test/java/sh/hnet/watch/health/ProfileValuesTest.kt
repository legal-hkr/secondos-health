package sh.hnet.watch.health

import org.junit.Assert.assertEquals
import org.junit.Test
import sh.hnet.watch.health.profile.ProfileNumber
import sh.hnet.watch.health.profile.ProfileValues
import sh.hnet.watch.health.profile.Sex
import sh.hnet.watch.health.profile.StrideMode
import sh.hnet.watch.health.profile.StrideSource

class ProfileValuesTest {
    private fun values(typed: Int = 0, automatic: Boolean = true, measured: Int = 0, height: Int = 185) = ProfileValues(
        numbers = mapOf(ProfileNumber.STRIDE_MM to typed, ProfileNumber.HEIGHT_CM to height),
        sex = Sex.MALE,
        autoCalibration = automatic,
        measuredStrideMm = measured,
        measuredStrideDay = if (measured == 0) 0 else 20_800,
        measurements = if (measured == 0) 0 else 1,
        attemptDay = 0,
        asked = true,
    )

    @Test fun automaticUsesTheMeasurementAndUntilThenTheEstimate() {
        val waiting = values()
        assertEquals(StrideMode.AUTOMATIC, waiting.strideMode)
        assertEquals(StrideSource.HEIGHT, waiting.strideSource)
        // 0.415 of 185 cm
        assertEquals(768, waiting.strideMm)
        val measured = values(measured = 850)
        assertEquals(StrideMode.AUTOMATIC, measured.strideMode)
        assertEquals(StrideSource.GPS, measured.strideSource)
        assertEquals(850, measured.strideMm)
    }

    @Test fun estimatedLeavesTheMeasurementAside() {
        val estimated = values(automatic = false, measured = 850)
        assertEquals(StrideMode.ESTIMATED, estimated.strideMode)
        assertEquals(StrideSource.HEIGHT, estimated.strideSource)
        assertEquals(768, estimated.strideMm)
        assertEquals(768, estimated.estimatedStrideMm)
    }

    @Test fun aTypedLengthIsTheUsersOwn() {
        val own = values(typed = 900, automatic = false, measured = 850)
        assertEquals(StrideMode.OWN, own.strideMode)
        assertEquals(StrideSource.TYPED, own.strideSource)
        assertEquals(900, own.strideMm)
        // One that is no step length is none
        assertEquals(StrideMode.ESTIMATED, values(typed = 2000, automatic = false).strideMode)
    }

    @Test fun withoutAHeightTheEstimateIsAnAverageOne() {
        // As for 170 cm
        assertEquals(706, values(automatic = false, height = 0).strideMm)
    }
}
