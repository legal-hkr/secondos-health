package sh.hnet.watch.health.provider

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import androidx.core.net.toUri
import kotlinx.coroutines.runBlocking
import sh.hnet.watch.health.HealthApplication
import sh.hnet.watch.health.data.Recorder
import sh.hnet.watch.health.profile.ProfileNumber
import sh.hnet.watch.health.steps.StepLedger
import java.io.FileDescriptor
import java.io.PrintWriter
import java.time.ZoneId

/**
 * What the watch measured, for the SecondOS apps – the launcher, to show it; the bridge, to take it to the phone –,
 * behind the signature permission `sh.hnet.watch.permission.HEALTH` (LOGIKA §3). `call` only, no rows:
 *
 * - [METHOD_TODAY]: the day so far, as the watch's time zone has it – its [STEPS], their [DISTANCE] in millimetres
 *   and the [GOAL_STEPS].
 *
 * A change is told on [URI]. Nothing is said (null) before the watch has been unlocked since its start.
 */
class HealthProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val app = context?.applicationContext as? HealthApplication ?: return null
        val store = app.store ?: return null
        return when (method) {
            METHOD_TODAY -> runBlocking {
                // What the counter still holds isn't in the day yet: asked for, it is with the next reading
                app.refresh()
                val today = store.database.steps().day(today())
                Bundle().apply {
                    putInt(STEPS, today?.steps ?: 0)
                    putLong(DISTANCE, today?.distance ?: 0)
                    putInt(GOAL_STEPS, store.profile.now()[ProfileNumber.GOAL_STEPS])
                }
            }
            else -> null
        }
    }

    /**
     * `dumpsys activity provider sh.hnet.watch.health/.provider.HealthProvider [--values]`: how the counting stands,
     * for whoever tests the watch on its cradle – the app has no screen of its own yet. What was measured is told
     * only when asked for with `--values`: a bug report runs the plain form on every provider. On demand only:
     * nothing of it is logged.
     */
    override fun dump(fd: FileDescriptor, writer: PrintWriter, args: Array<out String>?) {
        val app = context?.applicationContext as? HealthApplication ?: return
        writer.println("Step counter listened to: ${app.listening}")
        val store = app.store ?: run {
            writer.println("Storage: closed (the watch not unlocked since its start)")
            return
        }
        writer.println("Storage: open")
        val numbers = args?.contains("--values") == true
        store.calibration.dump(writer, numbers)
        if (!numbers) return
        // What the counter still holds isn't written yet (it hands steps over every few minutes): asked for now, it
        // is there when this is run again
        app.refresh()
        writer.println("As written so far; the counter was asked for the rest – run again in a moment:")
        // On the main thread of a process that must not stop: whatever goes wrong is said, not thrown (review)
        try {
            runBlocking {
                val dao = store.database.steps()
                val profile = store.profile.now()
                val today = dao.day(today())
                val ledger = dao.ledger()
                val hours = Recorder.hoursOnTheMove(Recorder.minutesOf(today(), ZoneId.systemDefault()).let { dao.minutes(it.first, it.last + 1) }, ZoneId.systemDefault())
                writer.println("Today: ${today?.steps ?: 0} steps, ${(today?.distance ?: 0) / 1000} m; goal ${profile[ProfileNumber.GOAL_STEPS]}; hours on the move ${hours.sorted()}")
                writer.println("Step length in use: ${profile.strideMm} mm (${profile.strideSource}; typed ${profile[ProfileNumber.STRIDE_MM]}, measured ${profile.measuredStrideMm}, height ${profile[ProfileNumber.HEIGHT_CM]} cm)")
                writer.println("Kept: ${dao.minuteCount()} minutes, ${dao.dayCount()} days")
                writer.println("Ledger: count ${ledger?.count}, ${ledger?.elapsed?.div(1000)} s after the watch's start")
            }
        } catch (e: Exception) {
            writer.println("Not read: ${e.javaClass.simpleName}")
        }
    }

    private fun today(): Long = Recorder.dayOf(System.currentTimeMillis() / StepLedger.MINUTE_MS, ZoneId.systemDefault())

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        val URI: Uri = "content://sh.hnet.watch.health.data/".toUri()
        const val METHOD_TODAY = "today"
        const val STEPS = "steps"
        const val DISTANCE = "distance"
        const val GOAL_STEPS = "goal_steps"
    }
}
