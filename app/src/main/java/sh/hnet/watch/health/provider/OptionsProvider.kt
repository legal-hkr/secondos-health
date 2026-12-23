package sh.hnet.watch.health.provider

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import androidx.core.net.toUri
import kotlinx.coroutines.runBlocking
import sh.hnet.watch.health.HealthApplication
import sh.hnet.watch.health.profile.AUTO_CALIBRATION_KEY
import sh.hnet.watch.health.profile.AUTO_PAUSE_KEY
import sh.hnet.watch.health.profile.CONGRATULATIONS_KEY
import sh.hnet.watch.health.profile.HEART_INTERVAL_KEY
import sh.hnet.watch.health.profile.MOVE_REMINDER_KEY
import sh.hnet.watch.health.profile.QUIET_NIGHTS_KEY
import sh.hnet.watch.health.profile.ProfileNumber
import sh.hnet.watch.health.profile.Sex

/**
 * The profile and the goals for the phone link's bridge (`sh.hnet.watch.bridge`), behind the signature permission
 * `sh.hnet.watch.permission.OPTIONS`: the contract Settings and the launcher speak (bridge LOGIKA-5), so they reach
 * the phone and the watch's backup by their keys, with nothing written for them in the bridge. `call` only, no rows:
 *
 * - [METHOD_GET]: every option, a [Bundle] each in [EXTRA_OPTIONS] with its [KEY] and its value – a [NUMBER] (0: not
 *   said; for the heart rate's interval: never), the [STRING] of the biological sex with the [STRINGS] it may be, the [BOOL] of the automatic calibration,
 *   of the congratulations, of the move reminder, of the quiet nights and of the workouts' automatic pause;
 * - [METHOD_SET]: the option named by the argument takes the value in the extras, if it is one it takes;
 * - [METHOD_WATCH]: what tells that an option changed – [URI], which the bridge follows anyway.
 *
 * Nothing is said (null) before the watch has been unlocked since its start: the profile is in the user's storage.
 */
class OptionsProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        // What to follow is no secret of the storage: said also before it opens, so that whoever asks then hears when it does
        if (method == METHOD_WATCH) {
            return Bundle().apply {
                putParcelableArrayList(EXTRA_URIS, arrayListOf(URI))
                putStringArrayList(EXTRA_ACTIONS, ArrayList())
            }
        }
        val profile = (context?.applicationContext as? HealthApplication)?.store?.profile ?: return null
        return when (method) {
            METHOD_GET -> {
                val values = runBlocking { profile.now() }
                val options = ArrayList<Bundle>()
                ProfileNumber.entries.forEach { number ->
                    options += Bundle().apply {
                        putString(KEY, number.key)
                        putLong(NUMBER, values[number].toLong())
                    }
                }
                options += Bundle().apply {
                    putString(KEY, Sex.KEY)
                    putString(STRING, values.sex)
                    putStringArray(STRINGS, Sex.CHOICES)
                }
                options += Bundle().apply {
                    putString(KEY, AUTO_CALIBRATION_KEY)
                    putBoolean(BOOL, values.autoCalibration)
                }
                options += Bundle().apply {
                    putString(KEY, CONGRATULATIONS_KEY)
                    putBoolean(BOOL, values.congratulations)
                }
                options += Bundle().apply {
                    putString(KEY, MOVE_REMINDER_KEY)
                    putBoolean(BOOL, values.moveReminder)
                }
                options += Bundle().apply {
                    putString(KEY, QUIET_NIGHTS_KEY)
                    putBoolean(BOOL, values.quietNights)
                }
                options += Bundle().apply {
                    putString(KEY, HEART_INTERVAL_KEY)
                    putLong(NUMBER, values.heartInterval.toLong())
                }
                options += Bundle().apply {
                    putString(KEY, AUTO_PAUSE_KEY)
                    putBoolean(BOOL, values.autoPause)
                }
                Bundle().apply { putParcelableArrayList(EXTRA_OPTIONS, options) }
            }
            METHOD_SET -> {
                extras ?: return null
                val taken = runBlocking {
                    when (arg) {
                        Sex.KEY -> extras.getString(STRING)?.let { profile.setSex(it) } ?: false
                        AUTO_CALIBRATION_KEY -> if (extras.containsKey(BOOL)) {
                            profile.setAutoCalibration(extras.getBoolean(BOOL))
                            true
                        } else {
                            false
                        }
                        CONGRATULATIONS_KEY -> if (extras.containsKey(BOOL)) {
                            profile.setCongratulations(extras.getBoolean(BOOL))
                            true
                        } else {
                            false
                        }
                        MOVE_REMINDER_KEY -> if (extras.containsKey(BOOL)) {
                            profile.setMoveReminder(extras.getBoolean(BOOL))
                            true
                        } else {
                            false
                        }
                        QUIET_NIGHTS_KEY -> if (extras.containsKey(BOOL)) {
                            profile.setQuietNights(extras.getBoolean(BOOL))
                            true
                        } else {
                            false
                        }
                        AUTO_PAUSE_KEY -> if (extras.containsKey(BOOL)) {
                            profile.setAutoPause(extras.getBoolean(BOOL))
                            true
                        } else {
                            false
                        }
                        HEART_INTERVAL_KEY -> profile.setHeartInterval(extras.getLong(NUMBER, Long.MIN_VALUE))
                        else -> {
                            val number = arg?.let { ProfileNumber.of(it) }
                            // A value of another kind is no number: not "nothing said", which a 0 would be (review)
                            val value = extras.getLong(NUMBER, Long.MIN_VALUE)
                            if (number != null && value != Long.MIN_VALUE) profile.set(number, value) else false
                        }
                    }
                }
                if (taken) Bundle() else null
            }
            else -> null
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        val URI: Uri = "content://sh.hnet.watch.health.options/".toUri()
        const val METHOD_GET = "get"
        const val METHOD_SET = "set"
        const val METHOD_WATCH = "watch"
        const val EXTRA_OPTIONS = "options"
        const val EXTRA_URIS = "uris"
        const val EXTRA_ACTIONS = "actions"
        const val KEY = "key"
        const val BOOL = "bool"
        const val NUMBER = "number"
        const val STRING = "string"
        const val STRINGS = "strings"
    }
}
