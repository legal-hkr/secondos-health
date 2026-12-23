package sh.hnet.watch.health

import org.junit.Assert.assertEquals
import org.junit.Test
import sh.hnet.watch.health.profile.ProfileNumber
import sh.hnet.watch.health.profile.ProfileValues
import sh.hnet.watch.health.profile.Sex
import sh.hnet.watch.health.profile.StrideMode
import sh.hnet.watch.health.profile.StrideSource
import sh.hnet.watch.health.workout.StrengthChoice

class ProfileValuesTest {
    private fun values(typed: Int = 0, automatic: Boolean = true, measured: Int = 0, height: Int = 185, run: Int = 0) = ProfileValues(
        numbers = mapOf(ProfileNumber.STRIDE_MM to typed, ProfileNumber.HEIGHT_CM to height),
        sex = Sex.MALE,
        autoCalibration = automatic,
        congratulations = true,
        moveReminder = true,
        quietNights = true,
        heartInterval = 30,
        autoPause = true,
        strength = StrengthChoice(),
        measuredStrideMm = measured,
        measuredStrideDay = if (measured == 0) 0 else 20_800,
        measurements = if (measured == 0) 0 else 1,
        measuredRunMm = run,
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

    @Test fun aRunningStepIsLongerUntilARunHasMeasuredIt() {
        // A third more than the walking one of 900 mm
        assertEquals(1200, values(typed = 900, automatic = false).runStrideMm)
        assertEquals(1080, values(typed = 900, automatic = false, run = 1080).runStrideMm)
    }

    /** A profile for the energy: what was said of it, the rest not. */
    private fun profile(vararg said: Pair<ProfileNumber, Int>, sex: String = "") = ProfileValues(
        numbers = mapOf(*said),
        sex = sex,
        autoCalibration = true,
        congratulations = true,
        moveReminder = true,
        quietNights = true,
        heartInterval = 30,
        autoPause = true,
        strength = StrengthChoice(),
        measuredStrideMm = 0,
        measuredStrideDay = 0,
        measurements = 0,
        measuredRunMm = 0,
        attemptDay = 0,
        asked = true,
    )

    @Test fun nobodyInParticularHasTheDesignsBody() {
        // Nothing said: 70 kg, 170 cm, 40 years, the mean of the sexes – 700 + 1062.5 − 200 − 78
        val nobody = profile()
        assertEquals(70_000, nobody.weightForEnergyG)
        assertEquals(1484, nobody.restingKcalPerDay(2026))
        // Said: 71 kg, 175 cm, born 1986, male – 710 + 1093.75 − 200 + 5
        val someone = profile(ProfileNumber.WEIGHT_G to 71_000, ProfileNumber.HEIGHT_CM to 175, ProfileNumber.BIRTH_YEAR to 1986, sex = Sex.MALE)
        assertEquals(71_000, someone.weightForEnergyG)
        assertEquals(1608, someone.restingKcalPerDay(2026))
        // A year on they are a year older: five kilocalories fewer
        assertEquals(1603, someone.restingKcalPerDay(2027))
    }

    @Test fun theEnergyGoalFollowsTheStepsGoalUntilOneIsChosen() {
        // 8000 steps of 70.6 cm (from the height nobody gave) carrying 70 kg: 197 kcal, to the nearest fifty
        assertEquals(200, profile().energyGoalKcal)
        // A higher steps goal, a longer step, more weight: the goal moves with them
        assertEquals(450, profile(ProfileNumber.GOAL_STEPS to 12_000, ProfileNumber.STRIDE_MM to 830, ProfileNumber.WEIGHT_G to 90_000).energyGoalKcal)
        // Chosen, it stays whatever the steps goal is
        assertEquals(300, profile(ProfileNumber.GOAL_ENERGY_KCAL to 300, ProfileNumber.GOAL_STEPS to 12_000).energyGoalKcal)
        // What no goal can be counts as not chosen
        assertEquals(200, profile(ProfileNumber.GOAL_ENERGY_KCAL to 50).energyGoalKcal)
    }

    @Test fun confirmingTheGoalInUseDoesNotChooseIt() {
        // Looked at and confirmed as it stands: still not chosen, so it goes on following the steps goal
        assertEquals(null, profile().confirmed(ProfileNumber.GOAL_ENERGY_KCAL, 200))
        // Another value is a choice; so is the same value once a goal was chosen
        assertEquals(250, profile().confirmed(ProfileNumber.GOAL_ENERGY_KCAL, 250))
        assertEquals(200, profile(ProfileNumber.GOAL_ENERGY_KCAL to 200).confirmed(ProfileNumber.GOAL_ENERGY_KCAL, 200))
        // Every other number is stored as confirmed
        assertEquals(8000, profile().confirmed(ProfileNumber.GOAL_STEPS, 8000))
        assertEquals(0, profile().confirmed(ProfileNumber.BODY_FAT_PERCENT, 0))
    }
}
