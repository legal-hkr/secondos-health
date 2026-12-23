package sh.hnet.watch.health.data

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * A workout (LOGIKA §52): its [kind] by the kind's key, its [start] and [end] in milliseconds since 1970 – [end] is
 * that of the last writing while it is still [running] –, how long it lasted without its pauses ([active],
 * milliseconds), and what it came to: the way in millimetres, the active energy in calories, the climb in
 * millimetres, the fastest full minute in millimetres a second (0: not known), the heart rate's mean and highest (0:
 * not measured). [clock]: the time at which the watch had started, as its wall clock had it when the workout began –
 * all its times are counted from there; another one after the app stopped means another start of the watch. [plan]:
 * what a strength training was to be ([sh.hnet.watch.health.workout.Plan.written]; empty for the other kinds).
 * [measured]: for how much of [active] the way was measured, where that ended before the workout did – the battery
 * was low –; null: all along. [sent]: the kinds of data the phone took it with ([Kinds]; 0: it hasn't got it). Kept
 * until it is deleted.
 */
@Entity(tableName = "workout", indices = [Index("start")])
data class Workout(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    val start: Long,
    val end: Long,
    val running: Boolean,
    val clock: Long,
    val active: Long = 0,
    val steps: Int = 0,
    val distance: Long = 0,
    val energy: Long = 0,
    val climbed: Long = 0,
    val fastest: Int = 0,
    val averageHeart: Int = 0,
    val highestHeart: Int = 0,
    @ColumnInfo(defaultValue = "") val plan: String = "",
    val measured: Long? = null,
    @ColumnInfo(defaultValue = "0") val sent: Int = 0,
)

/** A pause of a workout, in milliseconds since 1970; [until] 0: the one it is in. [halt]: why, by [sh.hnet.watch.health.workout.Halt]'s key. */
@Entity(tableName = "workoutpause", primaryKeys = ["workout", "start"])
data class WorkoutPause(val workout: Long, val start: Long, val until: Long, @ColumnInfo(defaultValue = "0") val halt: Int = 0)

/** A set of a strength training, ended: its [number] from 1, from when to when it went on in milliseconds of the workout's own time, its pauses left out. */
@Entity(tableName = "workoutset", primaryKeys = ["workout", "number"])
data class WorkoutSet(val workout: Long, val number: Int, val start: Long, val until: Long)

/** A reading of the heart rate in a workout: when, in milliseconds since 1970, and the beats a minute. One a second. */
@Entity(tableName = "workoutheart", primaryKeys = ["workout", "at"])
data class WorkoutHeart(val workout: Long, val at: Long, val bpm: Int)

/**
 * A position of a workout's route (design SPEC §4.6): when, in milliseconds since 1970, the latitude and longitude in
 * degrees, the altitude in metres over the ellipsoid as the satellites tell it (null: not told) and how exact the
 * position was, in metres. It goes with its workout.
 */
@Entity(tableName = "workoutroute", primaryKeys = ["workout", "at"])
data class WorkoutPosition(val workout: Long, val at: Long, val latitude: Double, val longitude: Double, val altitude: Double?, val accuracy: Float)

/**
 * What a workout is to one minute of its day (minutes since 1970, UTC): for how many [seconds] it ran, the way it made
 * on foot in millimetres, and its active energy in calories. It goes into the day's own minute; kept are only those of
 * the workout under way that wait to be told – they may yet turn out otherwise –, for an app that stops before that.
 */
@Entity(tableName = "workoutminute")
data class WorkoutMinute(@PrimaryKey val minute: Long, val seconds: Int, val distance: Long, val energy: Long)

/** The readings there are of a workout's heart rate, added up. */
data class HeartSum(val sum: Long, val count: Int)

@Dao
interface WorkoutDao {
    @Insert
    suspend fun begin(workout: Workout): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(workout: Workout)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putPauses(pauses: List<WorkoutPause>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putHeart(heart: List<WorkoutHeart>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putRoute(route: List<WorkoutPosition>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putSets(sets: List<WorkoutSet>)

    /** The minutes of a workout the day wasn't told of when the app stopped. */
    @Query("SELECT * FROM workoutminute ORDER BY minute")
    suspend fun waitingMinutes(): List<WorkoutMinute>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putWaitingMinutes(minutes: List<WorkoutMinute>)

    @Query("DELETE FROM workoutminute")
    suspend fun forgetWaitingMinutes()

    /** The workout as it is now, with what was measured since it was last written, and the minutes the day still [waits] for. */
    @Transaction
    suspend fun write(workout: Workout, pauses: List<WorkoutPause>, heart: List<WorkoutHeart>, route: List<WorkoutPosition>, sets: List<WorkoutSet>, waits: List<WorkoutMinute>) {
        put(workout)
        putPauses(pauses)
        putHeart(heart)
        putRoute(route)
        putSets(sets)
        forgetWaitingMinutes()
        putWaitingMinutes(waits)
    }

    /** What was measured of a workout after [end], which turned out to have been its end, goes – and [workout] is as it was then. */
    @Transaction
    suspend fun cut(workout: Workout, pauses: List<WorkoutPause>, heart: List<WorkoutHeart>, route: List<WorkoutPosition>, sets: List<WorkoutSet>, waits: List<WorkoutMinute>) {
        deletePausesFrom(workout.id, workout.end)
        deleteHeartAfter(workout.id, workout.end)
        deleteRouteAfter(workout.id, workout.end)
        write(workout, pauses, heart, route, sets, waits)
    }

    @Query("DELETE FROM workoutpause WHERE workout = :workout AND start >= :at")
    suspend fun deletePausesFrom(workout: Long, at: Long)

    @Query("DELETE FROM workoutheart WHERE workout = :workout AND at > :at")
    suspend fun deleteHeartAfter(workout: Long, at: Long)

    @Query("DELETE FROM workoutroute WHERE workout = :workout AND at > :at")
    suspend fun deleteRouteAfter(workout: Long, at: Long)

    /** The workout that was never ended: the app stopped in the middle of it. */
    @Query("SELECT * FROM workout WHERE running = 1 ORDER BY start DESC LIMIT 1")
    suspend fun unfinished(): Workout?

    /** Workouts nobody goes on with are over where they were last written. */
    @Query("UPDATE workout SET running = 0 WHERE running = 1")
    suspend fun endAll()

    @Query("UPDATE workoutpause SET until = (SELECT `end` FROM workout WHERE id = workoutpause.workout) WHERE until = 0")
    suspend fun endPauses()

    @Query("SELECT * FROM workoutpause WHERE workout = :workout ORDER BY start")
    suspend fun pauses(workout: Long): List<WorkoutPause>

    @Query("SELECT * FROM workoutset WHERE workout = :workout ORDER BY number")
    suspend fun sets(workout: Long): List<WorkoutSet>

    @Query("SELECT COALESCE(SUM(bpm), 0) AS sum, COUNT(*) AS count FROM workoutheart WHERE workout = :workout")
    suspend fun heartSum(workout: Long): HeartSum

    /** When the heart was at its highest in a workout: the first reading of [bpm]; null for none. */
    @Query("SELECT MIN(at) FROM workoutheart WHERE workout = :workout AND bpm >= :bpm")
    suspend fun heartReached(workout: Long, bpm: Int): Long?

    @Query("SELECT * FROM workout WHERE id = :workout")
    fun observe(workout: Long): Flow<Workout?>

    @Query("SELECT * FROM workoutheart WHERE workout = :workout ORDER BY at")
    suspend fun heart(workout: Long): List<WorkoutHeart>

    @Query("SELECT * FROM workoutroute WHERE workout = :workout ORDER BY at")
    suspend fun route(workout: Long): List<WorkoutPosition>

    /** The workouts there have been, the latest first. */
    @Query("SELECT * FROM workout WHERE running = 0 ORDER BY start DESC")
    fun observeAll(): Flow<List<Workout>>

    /**
     * The first workout the phone lacks something of, taking [kinds] of data: one that is over by [now] (written under
     * a clock that ran ahead it waits for its time) and none of [except].
     */
    @Query("SELECT * FROM workout WHERE running = 0 AND id NOT IN (:except) AND `end` <= :now AND (sent & :kinds) != :kinds ORDER BY start LIMIT 1")
    suspend fun unsent(kinds: Int, except: List<Long>, now: Long): Workout?

    /** How many of the workouts that are over the phone hasn't got at all. */
    @Query("SELECT COUNT(*) FROM workout WHERE running = 0 AND sent = 0")
    suspend fun waiting(): Int

    /** The workouts any of which lies between [from] and [until], in milliseconds since 1970. */
    @Query("SELECT * FROM workout WHERE (`end` > :from OR running = 1) AND start < :until ORDER BY start")
    suspend fun between(from: Long, until: Long): List<Workout>

    /** The kinds used last, by their keys, the last first. */
    @Query("SELECT kind FROM workout GROUP BY kind ORDER BY MAX(start) DESC LIMIT :limit")
    fun observeKinds(limit: Int): Flow<List<String>>

    @Query("DELETE FROM workout WHERE id = :workout")
    suspend fun deleteWorkout(workout: Long)

    @Query("DELETE FROM workoutpause WHERE workout = :workout")
    suspend fun deletePauses(workout: Long)

    @Query("DELETE FROM workoutheart WHERE workout = :workout")
    suspend fun deleteHeart(workout: Long)

    @Query("DELETE FROM workoutroute WHERE workout = :workout")
    suspend fun deleteRoute(workout: Long)

    @Query("DELETE FROM workoutset WHERE workout = :workout")
    suspend fun deleteSets(workout: Long)

    /** A workout goes with its route and all that belongs to it (design SPEC §4.6). What it added to its day stays there: it was walked. */
    @Transaction
    suspend fun delete(workout: Long) {
        deleteWorkout(workout)
        deletePauses(workout)
        deleteHeart(workout)
        deleteRoute(workout)
        deleteSets(workout)
    }
}
