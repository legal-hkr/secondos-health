package sh.hnet.watch.health.data

import android.content.Context
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.Transaction
import androidx.sqlite.driver.AndroidSQLiteDriver
import kotlinx.coroutines.flow.Flow

/**
 * One minute someone walked in (LOGIKA §4): its start in minutes since 1970 (UTC), the steps made in it and the
 * distance they covered, in millimetres – worked out when the minute was written, from the step length the watch had
 * then (§5: a later calibration doesn't rewrite what was walked). Minutes without a step have no row. Kept for
 * [Recorder.KEPT_DAYS] days.
 */
@Entity(tableName = "minute")
data class Minute(@PrimaryKey val minute: Long, val steps: Int, val distance: Long)

/**
 * One day's sums: the day as the watch's own time zone had it when its minutes were written (days since 1970), its
 * steps, their distance in millimetres and the steps goal the day had when it was last written – a goal changed
 * later doesn't change which days reached theirs. Kept for good: the minutes go after a month, the days stay.
 */
@Entity(tableName = "day")
data class Day(@PrimaryKey val day: Long, val steps: Int, val distance: Long, val goal: Int)

/** What the step ledger must remember between runs of the app: the last reading accounted for – its count, and its time since the watch started. One row. */
@Entity(tableName = "ledger")
data class Ledger(@PrimaryKey val id: Int = 0, val count: Long, val elapsed: Long)

@Dao
interface StepDao {
    @Query("SELECT * FROM minute WHERE minute = :minute")
    suspend fun minute(minute: Long): Minute?

    @Query("SELECT * FROM day WHERE day = :day")
    suspend fun day(day: Long): Day?

    @Query("SELECT * FROM ledger WHERE id = 0")
    suspend fun ledger(): Ledger?

    // For the screens: each tells again when what it shows changed
    @Query("SELECT * FROM day WHERE day = :day")
    fun observeDay(day: Long): Flow<Day?>

    @Query("SELECT * FROM minute WHERE minute >= :from AND minute < :until ORDER BY minute")
    fun observeMinutes(from: Long, until: Long): Flow<List<Minute>>

    @Query("SELECT * FROM day WHERE day >= :from AND day <= :to ORDER BY day")
    fun observeDays(from: Long, to: Long): Flow<List<Day>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(minute: Minute)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(day: Day)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(ledger: Ledger)

    @Query("DELETE FROM minute WHERE minute < :before")
    suspend fun forgetMinutesBefore(before: Long)

    /** The minutes from [from] up to, not with, [until], in order. */
    @Query("SELECT * FROM minute WHERE minute >= :from AND minute < :until ORDER BY minute")
    suspend fun minutes(from: Long, until: Long): List<Minute>

    /** The days from [from] to [to], both with, in order. */
    @Query("SELECT * FROM day WHERE day >= :from AND day <= :to ORDER BY day")
    suspend fun days(from: Long, to: Long): List<Day>

    /** The steps goal changed: [day], if it has a row, has the new one. */
    @Query("UPDATE day SET goal = :goal WHERE day = :day")
    suspend fun setGoal(day: Long, goal: Int)

    @Query("DELETE FROM minute")
    suspend fun forgetMinutes()

    @Query("DELETE FROM day")
    suspend fun forgetDays()

    /**
     * "Usuń wszystkie dane" (SPEC §7.1): everything measured goes. The ledger stays: the counter's steps so far are
     * accounted for, and must not come back as new ones.
     */
    @Transaction
    suspend fun forgetAll() {
        forgetMinutes()
        forgetDays()
    }

    @Query("SELECT COUNT(*) FROM minute")
    suspend fun minuteCount(): Int

    @Query("SELECT COUNT(*) FROM day")
    suspend fun dayCount(): Int

    /**
     * Adds steps to their minutes and days and moves the ledger on, as one: a stop between them must neither lose
     * steps nor count them twice when the counter is read again.
     */
    @Transaction
    suspend fun add(minutes: List<Minute>, days: List<Day>, ledger: Ledger, forgetBefore: Long) {
        for (added in minutes) {
            val had = minute(added.minute)
            put(if (had == null) added else Minute(added.minute, had.steps + added.steps, had.distance + added.distance))
        }
        for (added in days) {
            val had = day(added.day)
            // A day there already keeps its goal: steps that come late don't bring a later day's goal with them (review)
            put(if (had == null) added else Day(added.day, had.steps + added.steps, had.distance + added.distance, had.goal))
        }
        put(ledger)
        forgetMinutesBefore(forgetBefore)
    }
}

@Database(entities = [Minute::class, Day::class, Ledger::class], version = 1)
abstract class HealthDatabase : RoomDatabase() {
    abstract fun steps(): StepDao

    companion object {
        /** Opens the database: in the user's own storage, so only once the watch has been unlocked since its start. */
        fun open(context: Context): HealthDatabase = Room.databaseBuilder<HealthDatabase>(context.applicationContext, "health.db")
            .setDriver(AndroidSQLiteDriver())
            .build()
    }
}
