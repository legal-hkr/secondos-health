package sh.hnet.watch.health.provider

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import androidx.core.net.toUri
import kotlinx.coroutines.runBlocking
import sh.hnet.watch.health.HealthApplication
import sh.hnet.watch.health.data.Energy
import sh.hnet.watch.health.data.Heart
import sh.hnet.watch.health.data.HeartDay
import sh.hnet.watch.health.data.Kinds
import sh.hnet.watch.health.data.Quarter
import sh.hnet.watch.health.data.Recorder
import sh.hnet.watch.health.data.Sent
import sh.hnet.watch.health.data.StepDao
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
 *   and the [GOAL_STEPS]; its active [ENERGY] and the [GOAL_ENERGY], in kilocalories.
 * - [METHOD_PENDING] ([LIMIT], [PHONE] and [KINDS] in the extras): the closed quarters of an hour that phone hasn't
 *   taken, or took with other sums, the oldest first – [QUARTERS] (each by its first minute, minutes since 1970 UTC),
 *   [STEPS_OF], [DISTANCES] and [ENERGIES] (calories) side by side. To a phone that takes the heart rate also the
 *   measurements it hasn't got – [HEART_AT] (seconds since 1970) and [HEART_BPM] – and the days' resting rates it
 *   hasn't got as they are now – [RESTING_DAYS] (days since 1970, the watch's own) and [RESTING_OF]. [LIMIT] is for
 *   each of the three, and [MORE] says that there are others beyond it. [PHONE] names the phone (a digest of its key, as the bridge gives it): another phone than the last has
 *   taken nothing yet. [KINDS]: the kinds of data the phone takes ([Kinds], as bits) – one that takes a kind more
 *   than it did gets what is kept of that kind.
 * - [METHOD_TAKEN] (the same arrays but [HEART_BPM], [PHONE] and [KINDS] in the extras): the phone has written those
 *   down, as they were sent. Null when it wasn't recorded.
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
                val profile = store.profile.now()
                Bundle().apply {
                    putInt(STEPS, today?.steps ?: 0)
                    putLong(DISTANCE, today?.distance ?: 0)
                    putInt(GOAL_STEPS, profile[ProfileNumber.GOAL_STEPS])
                    putInt(ENERGY, Energy.kcal(today?.energy ?: 0))
                    putInt(GOAL_ENERGY, profile.energyGoalKcal)
                }
            }
            METHOD_PENDING -> runBlocking {
                val phone = extras?.getString(PHONE)?.takeIf { PHONE_ID.matches(it) } ?: return@runBlocking null
                val kinds = extras.getInt(KINDS).takeIf { it and ALL_KINDS != 0 } ?: return@runBlocking null
                // What the counter still holds belongs to the quarters asked for: written first
                app.settle()
                // One more than asked for tells whether there are more
                val limit = (extras.getInt(LIMIT)).coerceIn(1, MAX_LIMIT)
                val dao = store.database.steps()
                dao.forPhone(phone, kinds and ALL_KINDS)
                // A phone that may write the heart rate alone gets no quarters: nothing would come of them (review)
                val pending = if (kinds and Kinds.OF_QUARTERS != 0) Recorder.pending(closedQuarters(dao), dao.sent(), limit + 1) else emptyList()
                val wantsHeart = kinds and Kinds.HEART != 0
                val heart = if (wantsHeart) unsentHeart(dao, limit + 1) else emptyList()
                val resting = if (wantsHeart) unsentResting(dao, limit + 1) else emptyList()
                Bundle().apply {
                    putLongArray(QUARTERS, LongArray(minOf(pending.size, limit)) { pending[it].quarter })
                    putIntArray(STEPS_OF, IntArray(minOf(pending.size, limit)) { pending[it].steps })
                    putLongArray(DISTANCES, LongArray(minOf(pending.size, limit)) { pending[it].distance })
                    putLongArray(ENERGIES, LongArray(minOf(pending.size, limit)) { pending[it].energy })
                    putLongArray(HEART_AT, LongArray(minOf(heart.size, limit)) { heart[it].at })
                    putIntArray(HEART_BPM, IntArray(minOf(heart.size, limit)) { heart[it].bpm })
                    putLongArray(RESTING_DAYS, LongArray(minOf(resting.size, limit)) { resting[it].day })
                    putIntArray(RESTING_OF, IntArray(minOf(resting.size, limit)) { resting[it].resting })
                    putBoolean(MORE, pending.size > limit || heart.size > limit || resting.size > limit)
                }
            }
            METHOD_TAKEN -> runBlocking {
                val phone = extras?.getString(PHONE)?.takeIf { PHONE_ID.matches(it) } ?: return@runBlocking null
                val kinds = extras.getInt(KINDS).takeIf { it and ALL_KINDS != 0 } ?: return@runBlocking null
                val quarters = extras.getLongArray(QUARTERS) ?: return@runBlocking null
                val steps = extras.getIntArray(STEPS_OF) ?: return@runBlocking null
                val distances = extras.getLongArray(DISTANCES) ?: return@runBlocking null
                val energies = extras.getLongArray(ENERGIES) ?: return@runBlocking null
                if (quarters.size > MAX_LIMIT || steps.size != quarters.size || distances.size != quarters.size || energies.size != quarters.size) return@runBlocking null
                val heart = extras.getLongArray(HEART_AT) ?: return@runBlocking null
                val restingDays = extras.getLongArray(RESTING_DAYS) ?: return@runBlocking null
                val resting = extras.getIntArray(RESTING_OF) ?: return@runBlocking null
                if (heart.size > MAX_LIMIT || restingDays.size > MAX_LIMIT || resting.size != restingDays.size) return@runBlocking null
                // Only what a quarter can be: its own first minute, and nothing below nothing
                val taken = quarters.indices
                    .filter { Recorder.quarterOf(quarters[it]) == quarters[it] && steps[it] >= 0 && distances[it] >= 0 && energies[it] >= 0 }
                    .map { Sent(quarters[it], steps[it], distances[it], energies[it]) }
                if (taken.isNotEmpty() || heart.isNotEmpty() || restingDays.isNotEmpty()) {
                    val restingOf = restingDays.indices.associate { restingDays[it] to resting[it] }
                    store.database.steps().taken(taken, heart.asList(), restingOf, System.currentTimeMillis(), phone, kinds and ALL_KINDS)
                    context?.contentResolver?.notifyChange(URI, null)
                }
                Bundle()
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
        app.heartRate?.dump(writer)
        app.workouts?.dump(writer, numbers)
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
                writer.println("Today: ${today?.steps ?: 0} steps, ${(today?.distance ?: 0) / 1000} m; goal ${profile[ProfileNumber.GOAL_STEPS]}; hours on the move ${hours.sorted()}, goal ${profile[ProfileNumber.GOAL_HOURS]}; active energy ${Energy.kcal(today?.energy ?: 0)} kcal, goal ${profile.energyGoalKcal} (chosen ${profile[ProfileNumber.GOAL_ENERGY_KCAL]})")
                writer.println("Step length in use: ${profile.strideMm} mm (${profile.strideSource}; typed ${profile[ProfileNumber.STRIDE_MM]}, measured ${profile.measuredStrideMm}, height ${profile[ProfileNumber.HEIGHT_CM]} cm)")
                writer.println("Kept: ${dao.minuteCount()} minutes, ${dao.dayCount()} days")
                val quarters = closedQuarters(dao)
                writer.println("For the phone: ${quarters.size} closed quarters, ${Recorder.pending(quarters, dao.sent(), Int.MAX_VALUE).size} of them not taken yet; of the heart rate ${unsentHeart(dao, Int.MAX_VALUE).size} measurements and ${unsentResting(dao, Int.MAX_VALUE).size} resting rates")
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

    /** The quarters of an hour that are over, of the minutes still kept, as the minutes have them now. */
    private suspend fun closedQuarters(dao: StepDao): List<Quarter> {
        val now = System.currentTimeMillis() / StepLedger.MINUTE_MS
        // A workout's minutes are written a little after they are over: until then their quarter isn't closed
        val until = minOf(now, (context?.applicationContext as? HealthApplication)?.workouts?.writtenUntil ?: now)
        return dao.quarters(from = Recorder.keptFrom(now), until = Recorder.quarterOf(until))
    }

    /** The heart rate's measurements the phone hasn't got, of the time the minutes are kept for. */
    private suspend fun unsentHeart(dao: StepDao, limit: Int): List<Heart> {
        val now = System.currentTimeMillis() / StepLedger.MINUTE_MS
        return dao.unsentHeart(from = Recorder.keptFrom(now), until = now + 1, limit)
    }

    /** The days whose resting heart rate the phone hasn't got as it is now: those that lie whole within that time. */
    private suspend fun unsentResting(dao: StepDao, limit: Int): List<HeartDay> {
        val now = System.currentTimeMillis() / StepLedger.MINUTE_MS
        return dao.unsentResting(after = Recorder.dayOf(Recorder.keptFrom(now), ZoneId.systemDefault()), today = today(), limit)
    }

    companion object {
        val URI: Uri = "content://sh.hnet.watch.health.data/".toUri()
        const val METHOD_TODAY = "today"
        const val STEPS = "steps"
        const val DISTANCE = "distance"
        const val GOAL_STEPS = "goal_steps"
        const val ENERGY = "energy"
        const val GOAL_ENERGY = "goal_energy"
        const val METHOD_PENDING = "pending"
        const val METHOD_TAKEN = "taken"
        const val LIMIT = "limit"
        const val QUARTERS = "quarters"
        const val STEPS_OF = "steps_of"
        const val DISTANCES = "distances"
        const val ENERGIES = "energies"
        const val HEART_AT = "heart_at"
        const val HEART_BPM = "heart_bpm"
        const val RESTING_DAYS = "resting_days"
        const val RESTING_OF = "resting_of"
        const val KINDS = "kinds"
        const val MORE = "more"
        const val PHONE = "phone"

        /** A phone as the bridge names it: the digest of its key written out. */
        private val PHONE_ID = Regex("[0-9a-f]{64}")

        /** Every kind of data there is to send ([Kinds]). */
        private const val ALL_KINDS = Kinds.STEPS or Kinds.ENERGY or Kinds.HEART

        /** The most quarters one call gives or takes, about two days of them; the most of the heart rate as well. */
        const val MAX_LIMIT = 200
    }
}
