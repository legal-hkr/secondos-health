package sh.hnet.watch.health.profile

import android.content.Context
import android.util.Log
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import sh.hnet.watch.health.calibration.StrideMeasure
import sh.hnet.watch.health.data.Energy
import sh.hnet.watch.health.data.Recorder
import sh.hnet.watch.health.heart.HeartRule
import sh.hnet.watch.health.workout.StrengthChoice
import java.io.IOException
import java.time.Year

// A file that can't be read starts over empty: the profile is asked for again, the counting goes on (review)
private val Context.profileStore by preferencesDataStore("profile", corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() })

/**
 * A number of the profile or a goal, by the key the phone and the watch's backup know it by (LOGIKA §16) – the keys
 * are for good –, with the range the design gives it (SPEC §3.5). 0 is "not said", where there is such a thing:
 * every other value lies in the range.
 */
enum class ProfileNumber(val key: String, private val first: Int, private val last: Int, val unset: Int = 0) {
    HEIGHT_CM("health_height_cm", 100, 250),

    /** In grams: the design's editor steps by half a kilogram. */
    WEIGHT_G("health_weight_g", 30_000, 250_000),

    /** 1920 to the year that makes its owner 13. */
    BIRTH_YEAR("health_birth_year", 1920, 0),
    BODY_FAT_PERCENT("health_body_fat_percent", 3, 60),

    /** The step length the user typed; 0: the watch works it out (measured with GPS, or from the height). */
    STRIDE_MM("health_stride_mm", Stride.RANGE_MM.first, Stride.RANGE_MM.last),

    /** A goal is always set (owner's D92): it has no "not said". */
    GOAL_STEPS("health_goal_steps", 1000, 30_000, unset = 8000),

    /** The hours on the move a day is to have (design SPEC §3.5: 1 to 18, 10 unless chosen). */
    GOAL_HOURS("health_goal_hours", 1, 18, unset = Recorder.DEFAULT_GOAL_HOURS),

    /**
     * The active energy a day is to have, in kilocalories. 0: not chosen – the goal is then what the steps goal
     * uses ([ProfileValues.energyGoalKcal]; owner's D122), and follows it.
     */
    GOAL_ENERGY_KCAL("health_goal_energy_kcal", Energy.GOAL_RANGE_KCAL.first, Energy.GOAL_RANGE_KCAL.last),
    ;

    /** The values the option takes in the year [year], besides "not said". */
    fun range(year: Int): IntRange = first..(if (this == BIRTH_YEAR) year - YOUNGEST else last)

    /** Whether the option takes [value] in the year [year]: in its range, or "not said" where there is such a thing. */
    fun takes(value: Long, year: Int): Boolean = range(year).let { value in it.first.toLong()..it.last.toLong() } || (value == 0L && unset == 0)

    companion object {
        /** The youngest age a profile is for. */
        const val YOUNGEST = 13

        fun of(key: String): ProfileNumber? = entries.firstOrNull { it.key == key }
    }
}

/** The profile's biological sex, as the energy formulas ask for it (owner: named so in the UI); empty: not said. */
object Sex {
    const val KEY = "health_sex"
    const val FEMALE = "female"
    const val MALE = "male"
    val CHOICES = arrayOf("", FEMALE, MALE)
}

/** The switch of the automatic step calibration (owner's D97: on by default; it works only while Location is on). */
const val AUTO_CALIBRATION_KEY = "health_auto_calibration"

/** Whether Zdrowie keeps quiet at night – no reminders, no notifications of goals reached ([sh.hnet.watch.health.notice.Night]; owner, 21 Dec 2026). On unless turned off. */
const val QUIET_NIGHTS_KEY = "health_quiet_nights"

/** Whether the move reminder comes at ten to an hour that doesn't count yet, and with it the congratulation on the hour that then does (design SPEC §3.4a). On unless turned off. */
const val MOVE_REMINDER_KEY = "health_move_reminder"

/** Whether a goal reached is congratulated – the moment on screen and the notification (owner, 21 Dec 2026: it can be turned off). On unless turned off. For good, as the other keys. */
const val CONGRATULATIONS_KEY = "health_congratulations"

/** How often the watch measures the heart rate by itself, in minutes – one of [HeartRule.INTERVALS], 0: never (design SPEC §3.6). */
const val HEART_INTERVAL_KEY = "health_heart_interval"

/** Whether a workout on foot or on a bicycle pauses by itself while nothing moves (design SPEC §4.3; owner's D170: one switch for all of them). On unless turned off. */
const val AUTO_PAUSE_KEY = "health_auto_pause"

/** Where the step length in use comes from: worked out from the height, measured with GPS, or typed. */
enum class StrideSource { HEIGHT, GPS, TYPED }

/**
 * Which step length the user has chosen (owner, 20 Dec 2026 – one of three, in place of the design's value, switch
 * and "Wpisz własną"): the one the watch measures with GPS, the one estimated from the height, or their own. Kept in
 * the two options the phone and the backup know: a typed length is [OWN]; without one the automatic calibration's
 * switch tells [AUTOMATIC] from [ESTIMATED].
 */
enum class StrideMode { AUTOMATIC, ESTIMATED, OWN }

/** The profile and the goals at one moment. */
data class ProfileValues(
    val numbers: Map<ProfileNumber, Int>,
    val sex: String,
    val autoCalibration: Boolean,
    /** Whether a goal reached is congratulated. */
    val congratulations: Boolean,
    /** Whether the move reminder comes, and the hour's congratulation after it. */
    val moveReminder: Boolean,
    /** Whether nothing is told at night. */
    val quietNights: Boolean,
    /** How often the watch measures the heart rate by itself, in minutes; 0: never. */
    val heartInterval: Int,
    /** Whether a workout pauses by itself while nothing moves. */
    val autoPause: Boolean,
    /** What a strength training was last set to be. */
    val strength: StrengthChoice,
    /**
     * The step length measured with GPS, in millimetres – the median of the last few measurements –, and the day of
     * the last of them (days since 1970, the watch's zone); 0 before any.
     */
    val measuredStrideMm: Int,
    val measuredStrideDay: Long,
    /** How many measurements that median is taken of. */
    val measurements: Int,
    /** The length of a running step, measured with GPS in the last run that was long enough; 0 before any. */
    val measuredRunMm: Int,
    /** The day the watch last turned GPS on by itself to measure the step length; 0 before any. At most one such attempt a day. */
    val attemptDay: Long,
    /** The profile was shown for filling in, the first time Health opened (design SPEC §3.5: asked once). */
    val asked: Boolean,
) {
    operator fun get(number: ProfileNumber): Int = numbers[number] ?: number.unset

    val strideMode: StrideMode
        get() = when {
            this[ProfileNumber.STRIDE_MM] in Stride.RANGE_MM -> StrideMode.OWN
            autoCalibration -> StrideMode.AUTOMATIC
            else -> StrideMode.ESTIMATED
        }

    /** The step length from the height: what "estimated" uses, and "automatic" until it has measured. */
    val estimatedStrideMm: Int get() = Stride.fromHeight(this[ProfileNumber.HEIGHT_CM], sex == Sex.FEMALE)

    /** The step length steps are turned into distance with now: a measured one counts only while "automatic" is chosen. */
    val strideMm: Int get() = Stride.inUse(this[ProfileNumber.STRIDE_MM], if (autoCalibration) measuredStrideMm else 0, this[ProfileNumber.HEIGHT_CM], sex == Sex.FEMALE)

    /**
     * The length of a running step, in millimetres: the measured one, else a third more than a walking one – what a
     * jog of about nine kilometres an hour makes of it. A start, not a measurement, as [Stride.fromHeight] is.
     */
    val runStrideMm: Int get() = measuredRunMm.takeIf { it > 0 } ?: (strideMm * 4 / 3)

    /** Where the step length in use comes from: with "automatic" the height's until there is a measurement. */
    val strideSource: StrideSource
        get() = when {
            strideMode == StrideMode.OWN -> StrideSource.TYPED
            autoCalibration && measuredStrideMm in Stride.RANGE_MM -> StrideSource.GPS
            else -> StrideSource.HEIGHT
        }

    /** The weight energy is worked out with, in grams: the one said, else the design's for nobody in particular. */
    val weightForEnergyG: Int get() = this[ProfileNumber.WEIGHT_G].takeIf { it > 0 } ?: Energy.DEFAULT_WEIGHT_G

    /** What the body uses at rest in a day, in kilocalories, in the year [year]: from what was said, the design's values for the rest. */
    fun restingKcalPerDay(year: Int): Int = Energy.restingKcalPerDay(
        weightG = weightForEnergyG,
        heightCm = this[ProfileNumber.HEIGHT_CM].takeIf { it > 0 } ?: Stride.DEFAULT_HEIGHT_CM,
        age = this[ProfileNumber.BIRTH_YEAR].takeIf { it > 0 }?.let { year - it } ?: Energy.DEFAULT_AGE,
        female = when (sex) {
            Sex.FEMALE -> true
            Sex.MALE -> false
            else -> null
        },
        bodyFatPercent = this[ProfileNumber.BODY_FAT_PERCENT],
    )

    /** The energy goal in use, in kilocalories: the one chosen, else what walking the steps goal uses (owner's D122). */
    val energyGoalKcal: Int
        get() = this[ProfileNumber.GOAL_ENERGY_KCAL].takeIf { it in Energy.GOAL_RANGE_KCAL } ?: Energy.defaultGoalKcal(this[ProfileNumber.GOAL_STEPS], strideMm, weightForEnergyG)

    /**
     * What confirming [value] in [number]'s editor stores; null: nothing. An energy goal that was never chosen stays
     * so when the goal in use is confirmed as it stands – it goes on following the steps goal and the weight; a look
     * at it would otherwise have frozen it (review).
     */
    fun confirmed(number: ProfileNumber, value: Int): Int? =
        if (number == ProfileNumber.GOAL_ENERGY_KCAL && this[number] == 0 && value == energyGoalKcal) null else value

    /** Whether everything the estimates need was said (SPEC §3.2: else "Profil – niepełny"); the body fat is optional. */
    val complete: Boolean get() = this[ProfileNumber.HEIGHT_CM] > 0 && this[ProfileNumber.WEIGHT_G] > 0 && this[ProfileNumber.BIRTH_YEAR] > 0 && sex.isNotEmpty()
}

/**
 * The user's profile and goals (LOGIKA §6), kept on the watch – in the user's own storage, so there only once the
 * watch has been unlocked since its start. The watch is their source; the phone changes them through the bridge.
 */
class Profile(private val context: Context) {
    // A file that can't be read just now reads as one never written (DataStore's own advice): the counting goes on
    // with the defaults instead of standing still (review). What failed is said by its class
    val values: Flow<ProfileValues> = context.profileStore.data.catch { e ->
        if (e !is IOException) throw e
        Log.w(TAG, "Profile not read: ${e.javaClass.simpleName}")
        emit(emptyPreferences())
    }.map { prefs ->
        ProfileValues(
            numbers = ProfileNumber.entries.associateWith { number -> prefs[intPreferencesKey(number.key)]?.takeIf { number.takes(it.toLong(), Year.now().value) } ?: number.unset },
            sex = prefs[SEX]?.takeIf { it in Sex.CHOICES }.orEmpty(),
            autoCalibration = prefs[AUTO_CALIBRATION] ?: true,
            congratulations = prefs[CONGRATULATIONS] ?: true,
            moveReminder = prefs[MOVE_REMINDER] ?: true,
            quietNights = prefs[QUIET_NIGHTS] ?: true,
            heartInterval = prefs[HEART_INTERVAL]?.takeIf { it in HeartRule.INTERVALS } ?: HeartRule.DEFAULT_INTERVAL,
            autoPause = prefs[AUTO_PAUSE] ?: true,
            strength = StrengthChoice.of(prefs[STRENGTH]),
            measuredStrideMm = prefs[MEASURED_STRIDE] ?: 0,
            measuredStrideDay = prefs[MEASURED_STRIDE_DAY] ?: 0,
            measurements = measurements(prefs[MEASURED_STRIDES]).size,
            measuredRunMm = prefs[MEASURED_RUN] ?: 0,
            attemptDay = prefs[ATTEMPT_DAY] ?: 0,
            asked = prefs[ASKED] ?: false,
        )
    }

    suspend fun now(): ProfileValues = values.first()

    /** False for a value the option doesn't take. A step length typed is the user's own choice of it: the automatic calibration goes off with it. */
    suspend fun set(number: ProfileNumber, value: Long): Boolean {
        if (!number.takes(value, Year.now().value)) return false
        context.profileStore.edit {
            it[intPreferencesKey(number.key)] = value.toInt()
            if (number == ProfileNumber.STRIDE_MM && value != 0L) it[AUTO_CALIBRATION] = false
        }
        return true
    }

    /**
     * A step length measured with GPS, on [day]. The one "automatic" uses is the median of the last [MEASUREMENTS]
     * of them (owner, 19 Dec 2026) – the first stands alone until there are more.
     */
    suspend fun addMeasuredStride(mm: Int, day: Long) {
        if (mm !in Stride.RANGE_MM) return
        context.profileStore.edit {
            val kept = (measurements(it[MEASURED_STRIDES]) + mm).takeLast(MEASUREMENTS)
            it[MEASURED_STRIDES] = kept.joinToString(",")
            it[MEASURED_STRIDE] = StrideMeasure.median(kept)
            it[MEASURED_STRIDE_DAY] = day
        }
    }

    /** The length of a running step as a run has just measured it. */
    suspend fun setMeasuredRun(mm: Int) {
        context.profileStore.edit { it[MEASURED_RUN] = mm }
    }

    /** The watch turned GPS on by itself on [day] to measure the step length: not again that day, whatever came of it. */
    suspend fun setAttemptDay(day: Long) {
        context.profileStore.edit { it[ATTEMPT_DAY] = day }
    }

    private fun measurements(written: String?): List<Int> = written.orEmpty().split(',').mapNotNull { it.toIntOrNull() }.filter { it in Stride.RANGE_MM }

    suspend fun setSex(sex: String): Boolean {
        if (sex !in Sex.CHOICES) return false
        context.profileStore.edit { it[SEX] = sex }
        return true
    }

    /**
     * The automatic calibration's switch, as the phone and the backup set it. On is the choice of "automatic": a
     * typed step length goes with it – the two don't stand together.
     */
    suspend fun setAutoCalibration(on: Boolean) {
        context.profileStore.edit {
            it[AUTO_CALIBRATION] = on
            if (on) it[intPreferencesKey(ProfileNumber.STRIDE_MM.key)] = 0
        }
    }

    /** Chooses the measured step length or the estimated one; the user's own is chosen by typing it ([set]). What was typed is dropped. */
    suspend fun setStrideMode(mode: StrideMode) {
        if (mode == StrideMode.OWN) return
        context.profileStore.edit {
            it[intPreferencesKey(ProfileNumber.STRIDE_MM.key)] = 0
            it[AUTO_CALIBRATION] = mode == StrideMode.AUTOMATIC
        }
    }

    /** Congratulations for a goal reached, on or off. What a day was congratulated for is kept either way: turned on again, old goals aren't news. */
    suspend fun setCongratulations(on: Boolean) {
        context.profileStore.edit { it[CONGRATULATIONS] = on }
    }

    /** Quiet at night, on or off. */
    suspend fun setQuietNights(on: Boolean) {
        context.profileStore.edit { it[QUIET_NIGHTS] = on }
    }

    /** How often the watch measures the heart rate by itself, in minutes; false for an interval there isn't. */
    suspend fun setHeartInterval(minutes: Long): Boolean {
        val interval = HeartRule.INTERVALS.firstOrNull { it.toLong() == minutes } ?: return false
        context.profileStore.edit { it[HEART_INTERVAL] = interval }
        return true
    }

    /** The workouts' automatic pause, on or off. */
    suspend fun setAutoPause(on: Boolean) {
        context.profileStore.edit { it[AUTO_PAUSE] = on }
    }

    /** What a strength training is set to be: offered the next time. */
    suspend fun setStrength(choice: StrengthChoice) {
        context.profileStore.edit { it[STRENGTH] = choice.written() }
    }

    /** The move reminder and its hour's congratulation, on or off. */
    suspend fun setMoveReminder(on: Boolean) {
        context.profileStore.edit { it[MOVE_REMINDER] = on }
    }

    /**
     * The last hour a move reminder came for (its first minute, minutes since 1970; negative once the hour counted
     * and that was said; 0: none): a process that begins again in that hour goes on from there and reminds nobody twice.
     */
    suspend fun remindedHour(): Long = context.profileStore.data.catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }.first()[REMINDED_HOUR] ?: 0

    suspend fun setRemindedHour(hour: Long) {
        context.profileStore.edit { it[REMINDED_HOUR] = hour }
    }

    /** The profile's first showing is over: it isn't put before the user again. */
    suspend fun setAsked() {
        context.profileStore.edit { it[ASKED] = true }
    }

    private companion object {
        const val TAG = "Health"
        val SEX = stringPreferencesKey(Sex.KEY)
        val AUTO_CALIBRATION = booleanPreferencesKey(AUTO_CALIBRATION_KEY)
        val CONGRATULATIONS = booleanPreferencesKey(CONGRATULATIONS_KEY)
        val MOVE_REMINDER = booleanPreferencesKey(MOVE_REMINDER_KEY)
        val QUIET_NIGHTS = booleanPreferencesKey(QUIET_NIGHTS_KEY)
        val HEART_INTERVAL = intPreferencesKey(HEART_INTERVAL_KEY)
        val AUTO_PAUSE = booleanPreferencesKey(AUTO_PAUSE_KEY)
        val STRENGTH = stringPreferencesKey("strength_choice")
        val REMINDED_HOUR = longPreferencesKey("reminded_hour")
        val MEASURED_STRIDE = intPreferencesKey("measured_stride_mm")
        val MEASURED_STRIDE_DAY = longPreferencesKey("measured_stride_day")

        /** The measurements the median is taken of, oldest first, in millimetres with commas between. */
        val MEASURED_STRIDES = stringPreferencesKey("measured_strides")
        val ATTEMPT_DAY = longPreferencesKey("calibration_attempt_day")
        val MEASURED_RUN = intPreferencesKey("measured_run_mm")

        /** How many measurements are remembered. */
        const val MEASUREMENTS = 5
        val ASKED = booleanPreferencesKey("profile_asked")
    }
}
