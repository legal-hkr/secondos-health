package sh.hnet.watch.health

import org.junit.Assert.assertEquals
import org.junit.Test
import sh.hnet.watch.health.data.Day
import sh.hnet.watch.health.data.Energy
import sh.hnet.watch.health.data.Kinds
import sh.hnet.watch.health.data.Minute
import sh.hnet.watch.health.data.Quarter
import sh.hnet.watch.health.data.Recorder
import sh.hnet.watch.health.data.Sent
import sh.hnet.watch.health.data.Sum
import sh.hnet.watch.health.data.burned
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class EnergyTest {
    private val warsaw = ZoneId.of("Europe/Warsaw")

    @Test fun restIsMifflinStJeor() {
        // 10 × kg + 6.25 × cm − 5 × years, +5 for a man, −161 for a woman
        assertEquals(1608, Energy.restingKcalPerDay(71_000, 175, 40, female = false, bodyFatPercent = 0))
        assertEquals(1295, Energy.restingKcalPerDay(60_000, 165, 35, female = true, bodyFatPercent = 0))
        // Not said: the average of the two
        assertEquals(1484, Energy.restingKcalPerDay(Energy.DEFAULT_WEIGHT_G, 170, Energy.DEFAULT_AGE, female = null, bodyFatPercent = 0))
    }

    @Test fun withTheBodyFatSaidRestIsKatchMcArdle() {
        // 370 + 21.6 × the lean mass: 80 kg with a fifth of fat is 64 kg lean, whatever the height, the age and the sex
        assertEquals(1752, Energy.restingKcalPerDay(80_000, 180, 40, female = false, bodyFatPercent = 20))
        assertEquals(1752, Energy.restingKcalPerDay(80_000, 160, 70, female = true, bodyFatPercent = 20))
    }

    @Test fun walkingCostsHalfAKilocalorieForEachKilogramAndKilometre() {
        // 100 steps of 70 cm, carrying 70 kg: 70 m, 0.5 × 70 × 0.07 = 2.45 kcal
        assertEquals(2450, Energy.active(100, 70_000, 70_000))
        // A kilometre at a walk for 80 kg, minute by minute: 40 kcal
        assertEquals(40_000, (1..10).sumOf { Energy.active(120, 100_000, 80_000) })
        assertEquals(0, Energy.active(0, 0, 70_000))
        assertEquals(0, Energy.active(100, 70_000, 0))
    }

    @Test fun aMinuteOfRunningCostsTwiceThat() {
        // The cadence tells a run: 139 steps in a minute are a brisk walk, 140 a run
        assertEquals(2 * Energy.active(139, 100_000, 70_000), Energy.active(140, 100_000, 70_000))
        assertEquals(7000, Energy.active(160, 100_000, 70_000))
        // More than anyone runs in a minute is a lump of steps the counter handed over at once: a walk's price
        assertEquals(2 * Energy.active(241, 100_000, 70_000), Energy.active(240, 100_000, 70_000))
        assertEquals(35_000, Energy.active(2000, 1_000_000, 70_000))
    }

    @Test fun aMinutesEnergyGrowsWithLateStepsAndNeverGoesDown() {
        // 100 steps were a walk; 60 more that came late make the minute one of running: all of it at a run's price
        val walked = Energy.active(100, 70_000, 70_000)
        assertEquals(2450, walked)
        assertEquals(7840, Energy.grown(walked, Energy.active(160, 112_000, 70_000)))
        // A weight lowered since takes nothing back from what the minute had
        assertEquals(walked, Energy.grown(walked, Energy.active(101, 70_700, 50_000)))
        // Nor does a sum that turns out to be a lump: 200 steps at a run's price, 300 at a walk's would be less
        val run = Energy.active(200, 140_000, 70_000)
        assertEquals(run, Energy.grown(run, Energy.active(300, 210_000, 70_000)))
        // A new minute has nothing yet
        assertEquals(walked, Energy.grown(0, Energy.active(100, 70_000, 70_000)))
    }

    @Test fun aPhoneThatTakesANewKindGetsWhatIsKeptOfIt() {
        // It took steps and now takes the energy too; or only the energy, and now the steps
        assertEquals(Kinds.ENERGY, Kinds.added(Kinds.STEPS or Kinds.ENERGY, Kinds.STEPS))
        assertEquals(Kinds.STEPS, Kinds.added(Kinds.STEPS, Kinds.ENERGY))
        // The heart rate alone is new: nothing of a quarter's kinds, so that no quarter goes again
        assertEquals(Kinds.HEART, Kinds.added(Kinds.OF_QUARTERS or Kinds.HEART, Kinds.OF_QUARTERS))
        assertEquals(0, Kinds.HEART and Kinds.OF_QUARTERS)
        // The same as before, or less: what it has lacks nothing
        assertEquals(0, Kinds.added(Kinds.STEPS or Kinds.ENERGY, Kinds.STEPS or Kinds.ENERGY))
        assertEquals(0, Kinds.added(Kinds.STEPS, Kinds.STEPS or Kinds.ENERGY))
    }

    @Test fun theGoalNotChosenIsWhatTheStepsGoalUses() {
        // 8000 steps of 70.5 cm carrying 70 kg: 197 kcal, to the nearest fifty
        assertEquals(200, Energy.defaultGoalKcal(8000, 705, Energy.DEFAULT_WEIGHT_G))
        // 12 000 longer steps of someone heavier: 0.5 × 90 × 9.96 km = 448 kcal
        assertEquals(450, Energy.defaultGoalKcal(12_000, 830, 90_000))
        // Never outside what the goal may be
        assertEquals(100, Energy.defaultGoalKcal(1000, 400, 30_000))
        assertEquals(2000, Energy.defaultGoalKcal(30_000, 1200, 250_000))
    }

    @Test fun caloriesAreShownAsTheKilocaloriesThatAreFull() {
        assertEquals(0, Energy.kcal(999))
        assertEquals(1, Energy.kcal(1000))
        // Never a goal's number before the goal is reached: 199.6 kcal of 200 are 199
        assertEquals(199, Energy.kcal(199_600))
        assertEquals(200, Energy.kcal(200_000))
    }

    @Test fun restSoFarIsTheDaysShare() {
        // At noon of an ordinary day half of it; on the day the clocks go back the day has 25 hours
        assertEquals(800_000, Energy.restingSoFar(1600, 720, 1440))
        assertEquals(0, Energy.restingSoFar(1600, 0, 1440))
        assertEquals(1_600_000, Energy.restingSoFar(1600, 2000, 1440))
        assertEquals(1600 * 1000L * 720 / 1500, Energy.restingSoFar(1600, 720, 1500))
    }

    @Test fun anHourHoldsItsMinutesEnergy() {
        val nine = LocalDateTime.parse("2026-12-20T09:00").atZone(warsaw).toEpochSecond() / 60
        val hours = Recorder.byHour(listOf(Minute(nine, 100, 70_000, 2450), Minute(nine + 5, 100, 70_000, 2450), Minute(nine + 60, 50, 35_000, 1225)), warsaw)
        assertEquals(Sum(200, 140_000, 4900), hours[9])
        assertEquals(Sum(50, 35_000, 1225), hours[10])
    }

    @Test fun aDayBurnedEnoughWhenItsEnergyReachedItsGoal() {
        val today = LocalDate.parse("2026-12-20").toEpochDay()
        // The goal is in kilocalories, the energy in calories
        assertEquals(true, Day(today, 9000, 7_200_000, 8000, energy = 250_000, energyGoal = 250).burned)
        assertEquals(false, Day(today, 9000, 7_200_000, 8000, energy = 249_999, energyGoal = 250).burned)
        // A day without a goal – an empty one filled in for a chart – has none to have met
        assertEquals(false, Day(today, 9000, 7_200_000, 8000).burned)
        val days = listOf(
            Day(today - 2, 9000, 7_200_000, 8000, energy = 300_000, energyGoal = 250),
            Day(today - 1, 4000, 3_200_000, 8000, energy = 100_000, energyGoal = 250),
            Day(today, 8000, 6_400_000, 8000, energy = 200_000, energyGoal = 200),
        )
        val week = Recorder.span(days, today, 7, firstDay = today - 2)
        assertEquals(2, week.burned)
        assertEquals(200_000, week.averageEnergy)
    }

    @Test fun aQuarterWhoseEnergyChangedGoesToThePhoneAgain() {
        val quarters = listOf(Quarter(900, 120, 96_000, 3400), Quarter(915, 300, 240_000, 8400))
        // The same steps and way, but the energy differs: a minute turned out to be one of running
        val sent = listOf(Sent(900, 120, 96_000, 3400), Sent(915, 300, 240_000, 4200))
        assertEquals(listOf(Quarter(915, 300, 240_000, 8400)), Recorder.pending(quarters, sent, 10))
    }
}
