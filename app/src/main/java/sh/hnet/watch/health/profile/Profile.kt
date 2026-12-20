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

/** Where the step length in use comes from (SPEC §3.5: "Ze wzrostu", "Z GPS: 12 gru", "Wpisana"). */
enum class StrideSource { HEIGHT, GPS, TYPED }

/** The profile and the goals at one moment. */
data class ProfileValues(
    val numbers: Map<ProfileNumber, Int>,
    val sex: String,
    val autoCalibration: Boolean,
    /** The step length last measured with GPS, in millimetres, and the day it was measured (days since 1970, the watch's zone); 0 before any. */
    val measuredStrideMm: Int,
    val measuredStrideDay: Long,
    /** The profile was shown for filling in, the first time Health opened (design SPEC §3.5: asked once). */
    val asked: Boolean,
) {
    operator fun get(number: ProfileNumber): Int = numbers[number] ?: number.unset

    /** The step length steps are turned into distance with now. */
    val strideMm: Int get() = Stride.inUse(this[ProfileNumber.STRIDE_MM], measuredStrideMm, this[ProfileNumber.HEIGHT_CM], sex == Sex.FEMALE)

    val strideSource: StrideSource
        get() = when {
            this[ProfileNumber.STRIDE_MM] in Stride.RANGE_MM -> StrideSource.TYPED
            measuredStrideMm in Stride.RANGE_MM -> StrideSource.GPS
            else -> StrideSource.HEIGHT
        }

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
            measuredStrideMm = prefs[MEASURED_STRIDE] ?: 0,
            measuredStrideDay = prefs[MEASURED_STRIDE_DAY] ?: 0,
            asked = prefs[ASKED] ?: false,
        )
    }

    suspend fun now(): ProfileValues = values.first()

    /** False for a value the option doesn't take. A step length typed turns the automatic calibration off (SPEC §3.5): the user's own word stands. */
    suspend fun set(number: ProfileNumber, value: Long): Boolean {
        if (!number.takes(value, Year.now().value)) return false
        context.profileStore.edit {
            it[intPreferencesKey(number.key)] = value.toInt()
            if (number == ProfileNumber.STRIDE_MM && value != 0L) it[AUTO_CALIBRATION] = false
        }
        return true
    }

    /**
     * A step length measured with GPS, on [day]. With the automatic calibration on it is the one in use from now on:
     * a typed one gives way to it (SPEC §3.5: turning the switch on again lets the next good measurement replace the
     * typed value).
     */
    suspend fun setMeasuredStride(mm: Int, day: Long) {
        if (mm !in Stride.RANGE_MM) return
        context.profileStore.edit {
            it[MEASURED_STRIDE] = mm
            it[MEASURED_STRIDE_DAY] = day
            if (it[AUTO_CALIBRATION] ?: true) it[intPreferencesKey(ProfileNumber.STRIDE_MM.key)] = 0
        }
    }

    suspend fun setSex(sex: String): Boolean {
        if (sex !in Sex.CHOICES) return false
        context.profileStore.edit { it[SEX] = sex }
        return true
    }

    suspend fun setAutoCalibration(on: Boolean) {
        context.profileStore.edit { it[AUTO_CALIBRATION] = on }
    }

    /** The profile's first showing is over: it isn't put before the user again. */
    suspend fun setAsked() {
        context.profileStore.edit { it[ASKED] = true }
    }

    private companion object {
        const val TAG = "Health"
        val SEX = stringPreferencesKey(Sex.KEY)
        val AUTO_CALIBRATION = booleanPreferencesKey(AUTO_CALIBRATION_KEY)
        val MEASURED_STRIDE = intPreferencesKey("measured_stride_mm")
        val MEASURED_STRIDE_DAY = longPreferencesKey("measured_stride_day")
        val ASKED = booleanPreferencesKey("profile_asked")
    }
}
