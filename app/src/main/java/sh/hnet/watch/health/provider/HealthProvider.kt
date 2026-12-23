package sh.hnet.watch.health.provider

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import androidx.core.net.toUri
import kotlinx.coroutines.runBlocking
import sh.hnet.watch.health.HealthApplication
import sh.hnet.watch.health.data.Energy
import sh.hnet.watch.health.data.ForPhone
import sh.hnet.watch.health.data.HealthDatabase
import sh.hnet.watch.health.data.Heart
import sh.hnet.watch.health.data.HeartDay
import sh.hnet.watch.health.data.Kinds
import sh.hnet.watch.health.data.Part
import sh.hnet.watch.health.data.Quarter
import sh.hnet.watch.health.data.Recorder
import sh.hnet.watch.health.data.Sent
import sh.hnet.watch.health.data.StepDao
import sh.hnet.watch.health.profile.ProfileNumber
import sh.hnet.watch.health.steps.StepLedger
import sh.hnet.watch.health.workout.Floors
import sh.hnet.watch.health.workout.Motion
import sh.hnet.watch.health.workout.WorkoutKind
import java.io.FileDescriptor
import java.io.PrintWriter
import java.time.ZoneId

/**
 * What the watch measured, for the SecondOS apps – the launcher, to show it; the bridge, to take it to the phone –,
 * behind the signature permission `sh.hnet.watch.permission.HEALTH` (LOGIKA §3). By `call`:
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
 *   than it did gets what is kept of that kind. With [IN_PARTS] in the extras the phone knows of workouts: it gets the
 *   quarters without steps too, and those a workout began or ended in in parts ([ForPhone]) – [PARTS_OF] says how many
 *   each quarter has (0: whole), and [PART_FROM], [PART_UNTIL] (milliseconds from the quarter's start), [PART_STEPS],
 *   [PART_DISTANCES] and [PART_ENERGIES] are all of them one after another.
 * - [METHOD_TAKEN] (the same arrays but [HEART_BPM] and the parts', [PHONE] and [KINDS] in the extras): the phone has
 *   written those down, as they were sent. Null when it wasn't recorded.
 * - [METHOD_WORKOUT] ([PHONE] and [KINDS] in the extras, and in [EXCEPT] ids to pass over): the first workout that is
 *   over and that the phone hasn't got, or not with all the kinds of data it takes – its [ID], [KIND] (the kind's key), [START] and [END]
 *   (milliseconds since 1970, as all times of a workout), its pauses ([PAUSE_FROM], [PAUSE_UNTIL]) and sets
 *   ([SET_FROM], [SET_UNTIL]), the way in millimetres where the quarters don't have it (a bicycle's: [DISTANCE]), and
 *   how high it climbed ([CLIMBED], millimetres; [FLOORS]). An empty bundle: there is none.
 * - [METHOD_WORKOUT_TAKEN] ([ID], [PHONE], [KINDS] and [WITH], those of them it was written with): the phone has
 *   written that one down.
 *
 * A workout's rows are read by [query], of [WORKOUTS] and its id: `heart` ([AT], [BPM]) and `route` ([AT],
 * [LATITUDE], [LONGITUDE], [ALTITUDE] – null: not told – and [ACCURACY], metres).
 *
 * A change is told on [URI], and on [WORKOUTS] when a workout is over for good. Nothing is said (null) before the
 * watch has been unlocked since its start.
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
                val inParts = extras.getBoolean(IN_PARTS)
                val quarters = if (kinds and Kinds.OF_QUARTERS != 0) closedQuarters(dao, all = inParts) else emptyList()
                val parts = if (inParts) parts(store.database, quarters, kinds) else emptyMap()
                val pending = Recorder.pending(quarters, dao.sent(), limit + 1, parts)
                val told = pending.take(limit).map { parts[it.quarter].orEmpty() }
                val each = told.flatten()
                val wantsHeart = kinds and Kinds.HEART != 0
                val heart = if (wantsHeart) unsentHeart(dao, limit + 1) else emptyList()
                val resting = if (wantsHeart) unsentResting(dao, limit + 1) else emptyList()
                Bundle().apply {
                    putLongArray(QUARTERS, LongArray(minOf(pending.size, limit)) { pending[it].quarter })
                    putIntArray(STEPS_OF, IntArray(minOf(pending.size, limit)) { pending[it].steps })
                    putLongArray(DISTANCES, LongArray(minOf(pending.size, limit)) { pending[it].distance })
                    putLongArray(ENERGIES, LongArray(minOf(pending.size, limit)) { pending[it].energy })
                    putIntArray(PARTS_OF, IntArray(told.size) { told[it].size })
                    putIntArray(PART_FROM, IntArray(each.size) { each[it].from })
                    putIntArray(PART_UNTIL, IntArray(each.size) { each[it].until })
                    putIntArray(PART_STEPS, IntArray(each.size) { each[it].steps })
                    putLongArray(PART_DISTANCES, LongArray(each.size) { each[it].distance })
                    putLongArray(PART_ENERGIES, LongArray(each.size) { each[it].energy })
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
                val partsOf = extras.getIntArray(PARTS_OF) ?: return@runBlocking null
                if (quarters.size > MAX_LIMIT || steps.size != quarters.size || distances.size != quarters.size || energies.size != quarters.size || partsOf.size != quarters.size) return@runBlocking null
                val heart = extras.getLongArray(HEART_AT) ?: return@runBlocking null
                val restingDays = extras.getLongArray(RESTING_DAYS) ?: return@runBlocking null
                val resting = extras.getIntArray(RESTING_OF) ?: return@runBlocking null
                if (heart.size > MAX_LIMIT || restingDays.size > MAX_LIMIT || resting.size != restingDays.size) return@runBlocking null
                // Only what a quarter can be: its own first minute, and nothing below nothing
                val taken = quarters.indices
                    .filter { Recorder.quarterOf(quarters[it]) == quarters[it] && steps[it] >= 0 && distances[it] >= 0 && energies[it] >= 0 }
                    .map { Sent(quarters[it], steps[it], distances[it], energies[it], partsOf[it]) }
                if (taken.isNotEmpty() || heart.isNotEmpty() || restingDays.isNotEmpty()) {
                    val restingOf = restingDays.indices.associate { restingDays[it] to resting[it] }
                    store.database.steps().taken(taken, heart.asList(), restingOf, System.currentTimeMillis(), phone, kinds and ALL_KINDS)
                    context?.contentResolver?.notifyChange(URI, null)
                }
                Bundle()
            }
            METHOD_WORKOUT -> runBlocking {
                val phone = extras?.getString(PHONE)?.takeIf { PHONE_ID.matches(it) } ?: return@runBlocking null
                val kinds = extras.getInt(KINDS) and ALL_KINDS
                if (kinds and Kinds.WORKOUTS == 0) return@runBlocking Bundle()
                store.database.steps().forPhone(phone, kinds)
                val dao = store.database.workouts()
                // One that was just ended may still be gone on with: not before it is over for good
                val except = extras.getLongArray(EXCEPT)?.toList().orEmpty().take(MAX_LIMIT) + listOfNotNull(app.workouts?.session?.value?.id)
                val workout = dao.unsent(kinds and Kinds.OF_WORKOUTS, except, now = System.currentTimeMillis()) ?: return@runBlocking Bundle()
                val kind = WorkoutKind.of(workout.kind)
                val pauses = ForPhone.pauses(workout.start, workout.end, dao.pauses(workout.id))
                val sets = ForPhone.sets(workout.start, workout.end, pauses, dao.sets(workout.id))
                Bundle().apply {
                    putLong(ID, workout.id)
                    putString(KIND, workout.kind)
                    putLong(START, workout.start)
                    putLong(END, workout.end)
                    putLongArray(PAUSE_FROM, LongArray(pauses.size) { pauses[it].from })
                    putLongArray(PAUSE_UNTIL, LongArray(pauses.size) { pauses[it].until })
                    putLongArray(SET_FROM, LongArray(sets.size) { sets[it].from })
                    putLongArray(SET_UNTIL, LongArray(sets.size) { sets[it].until })
                    // What was made on foot is in the day's minutes, and goes with the quarters
                    putLong(DISTANCE, if (kind.motion == Motion.CARRIED) workout.distance else 0)
                    // As the summary shows them
                    putLong(CLIMBED, if (kind.climbs && workout.climbed >= Floors.LEAST_CLIMB_MM) workout.climbed else 0)
                    putInt(FLOORS, if (kind.floors) Floors.of(workout.climbed) else 0)
                }
            }
            METHOD_WORKOUT_TAKEN -> runBlocking {
                val phone = extras?.getString(PHONE)?.takeIf { PHONE_ID.matches(it) } ?: return@runBlocking null
                val kinds = extras.getInt(KINDS).takeIf { it and ALL_KINDS != 0 } ?: return@runBlocking null
                store.database.steps().workoutTaken(extras.getLong(ID), extras.getInt(WITH) and Kinds.OF_WORKOUTS, System.currentTimeMillis(), phone, kinds and ALL_KINDS)
                context?.contentResolver?.notifyChange(URI, null)
                Bundle()
            }
            else -> null
        }
    }

    /** A workout's heart rate or its route, in order: there can be more of them than one answer to a `call` may hold. */
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val store = (context?.applicationContext as? HealthApplication)?.store ?: return null
        val path = uri.pathSegments
        if (uri.authority != WORKOUTS.authority || path.size != 2) return null
        val workout = path[0].toLongOrNull() ?: return null
        val dao = store.database.workouts()
        return when (path[1]) {
            HEART -> MatrixCursor(arrayOf(AT, BPM)).apply {
                for (reading in runBlocking { dao.heart(workout) }) addRow(arrayOf<Any>(reading.at, reading.bpm))
            }
            ROUTE -> MatrixCursor(arrayOf(AT, LATITUDE, LONGITUDE, ALTITUDE, ACCURACY)).apply {
                for (position in runBlocking { dao.route(workout) }) addRow(arrayOf<Any?>(position.at, position.latitude, position.longitude, position.altitude, position.accuracy))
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
                val quarters = closedQuarters(dao, all = true)
                val parts = parts(store.database, quarters, ALL_KINDS)
                writer.println("For the phone: ${quarters.size} closed quarters, ${parts.size} of them in parts, ${Recorder.pending(quarters, dao.sent(), Int.MAX_VALUE, parts).size} not taken yet; of the workouts ${store.database.workouts().waiting()} not taken; of the heart rate ${unsentHeart(dao, Int.MAX_VALUE).size} measurements and ${unsentResting(dao, Int.MAX_VALUE).size} resting rates")
                writer.println("Ledger: count ${ledger?.count}, ${ledger?.elapsed?.div(1000)} s after the watch's start")
            }
        } catch (e: Exception) {
            writer.println("Not read: ${e.javaClass.simpleName}")
        }
    }

    private fun today(): Long = Recorder.dayOf(System.currentTimeMillis() / StepLedger.MINUTE_MS, ZoneId.systemDefault())

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    /** The quarters of an hour that are over, of the minutes still kept, as the minutes have them now; [all]: also those with the energy of a workout alone. */
    private suspend fun closedQuarters(dao: StepDao, all: Boolean): List<Quarter> {
        val now = System.currentTimeMillis() / StepLedger.MINUTE_MS
        // A workout's minutes are written a little after they are over: until then their quarter isn't closed
        val until = minOf(now, (context?.applicationContext as? HealthApplication)?.workouts?.writtenUntil ?: now)
        return dao.quarters(from = Recorder.keptFrom(now), until = Recorder.quarterOf(until), all)
    }

    /** Those of [quarters] that a workout parts, each in its parts ([ForPhone.parts]), for a phone that takes [kinds]. */
    private suspend fun parts(database: HealthDatabase, quarters: List<Quarter>, kinds: Int): Map<Long, List<Part>> {
        // A ride's own way reaches Health Connect with the workout, as a way: with both kinds, or not at all
        val waysTold = kinds and Kinds.WORKOUTS != 0 && kinds and Kinds.STEPS != 0
        if (quarters.isEmpty()) return emptyMap()
        val first = quarters.first().quarter
        val end = quarters.last().quarter + Recorder.QUARTER_MINUTES
        val workouts = database.workouts().between(first * StepLedger.MINUTE_MS, end * StepLedger.MINUTE_MS)
        return quarters.mapNotNull { quarter ->
            val from = quarter.quarter * StepLedger.MINUTE_MS
            val until = from + Recorder.QUARTER_MINUTES * StepLedger.MINUTE_MS
            val within = workouts.filter { it.start < until && (it.running || it.end > from) }
            if (within.isEmpty()) return@mapNotNull null
            val parts = ForPhone.parts(quarter.quarter, database.steps().minutes(quarter.quarter, quarter.quarter + Recorder.QUARTER_MINUTES), within, waysTold)
            if (parts.isEmpty()) null else quarter.quarter to parts
        }.toMap()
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

        /** An address of its own, not one under [URI]: whoever follows it would hear of every change told there. */
        val WORKOUTS: Uri = "content://sh.hnet.watch.health.workouts/".toUri()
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
        const val IN_PARTS = "in_parts"
        const val PARTS_OF = "parts_of"
        const val PART_FROM = "part_from"
        const val PART_UNTIL = "part_until"
        const val PART_STEPS = "part_steps"
        const val PART_DISTANCES = "part_distances"
        const val PART_ENERGIES = "part_energies"
        const val METHOD_WORKOUT = "workout"
        const val METHOD_WORKOUT_TAKEN = "workout_taken"
        const val ID = "id"
        const val KIND = "kind"
        const val START = "start"
        const val END = "end"
        const val PAUSE_FROM = "pause_from"
        const val PAUSE_UNTIL = "pause_until"
        const val SET_FROM = "set_from"
        const val SET_UNTIL = "set_until"
        const val CLIMBED = "climbed"
        const val FLOORS = "floors"
        const val WITH = "with"
        const val EXCEPT = "except"
        const val HEART = "heart"
        const val ROUTE = "route"
        const val AT = "at"
        const val BPM = "bpm"
        const val LATITUDE = "latitude"
        const val LONGITUDE = "longitude"
        const val ALTITUDE = "altitude"
        const val ACCURACY = "accuracy"

        /** A phone as the bridge names it: the digest of its key written out. */
        private val PHONE_ID = Regex("[0-9a-f]{64}")

        /** Every kind of data there is to send ([Kinds]). */
        private const val ALL_KINDS = Kinds.ALL

        /** The most quarters one call gives or takes, about two days of them; the most of the heart rate as well. */
        const val MAX_LIMIT = 200
    }
}
