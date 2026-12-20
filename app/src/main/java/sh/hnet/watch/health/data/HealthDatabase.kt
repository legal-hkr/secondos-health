package sh.hnet.watch.health.data

import android.content.Context
import androidx.room3.AutoMigration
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

/**
 * What the phone has taken of a quarter of an hour (LOGIKA §29): the quarter by its first minute (minutes since 1970,
 * UTC) with its steps and their distance as they were when the phone said it had written them down. A quarter whose
 * minutes now add up to something else is the phone's to get again.
 */
@Entity(tableName = "sent")
data class Sent(@PrimaryKey val quarter: Long, val steps: Int, val distance: Long)

/**
 * One row: when the phone last took anything (the wall clock's milliseconds), for "Przesłano: dziś, 10:40", and which
 * phone that was, as the bridge names it ([phone]: a digest of the phone's key) – [Sent] is what that phone has, and
 * another phone starts with nothing taken.
 */
@Entity(tableName = "sync")
data class Sync(@PrimaryKey val id: Int = 0, val takenAt: Long, val phone: String)

/** A quarter of an hour's steps and distance, added up from its minutes. */
data class Quarter(val quarter: Long, val steps: Int, val distance: Long)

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
        // What the phone took are steps too. When it last took any is not, and stays
        forgetSent()
    }

    // For the phone: the quarters as the minutes have them – from [from], a quarter's first minute: minutes left over
    // from before, written under a clock that was wrong, are nobody's to send – and what the phone took of them
    @Query("SELECT (minute / 15) * 15 AS quarter, SUM(steps) AS steps, SUM(distance) AS distance FROM minute WHERE minute >= :from AND minute < :until GROUP BY minute / 15 ORDER BY minute / 15")
    suspend fun quarters(from: Long, until: Long): List<Quarter>

    @Query("SELECT * FROM sent")
    suspend fun sent(): List<Sent>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putSent(sent: List<Sent>)

    @Query("DELETE FROM sent WHERE quarter < :before")
    suspend fun forgetSentBefore(before: Long)

    @Query("DELETE FROM sent")
    suspend fun forgetSent()

    /** What was taken of quarters that have no minutes left: nothing to compare it with, and steps kept for nothing. */
    @Query("DELETE FROM sent WHERE NOT EXISTS (SELECT 1 FROM minute WHERE minute.minute >= sent.quarter AND minute.minute < sent.quarter + 15)")
    suspend fun forgetSentWithoutMinutes()

    @Query("SELECT * FROM sync WHERE id = 0")
    suspend fun sync(): Sync?

    @Query("DELETE FROM sync")
    suspend fun forgetSync()

    /**
     * The quarters are asked for by [phone]. Another phone than the one that took the last has taken nothing: it
     * gets everything kept (owner's D117), and "Przesłano" starts anew.
     */
    @Transaction
    suspend fun forPhone(phone: String) {
        val sync = sync() ?: return
        if (sync.phone != phone) {
            forgetSent()
            forgetSync()
        }
    }

    @Query("SELECT * FROM sync WHERE id = 0")
    fun observeSync(): Flow<Sync?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(sync: Sync)

    /**
     * [phone] has written [taken] down, at [at]: remembered as it was sent – what came since is to be sent again.
     * Not of quarters whose minutes are gone meanwhile: everything was deleted while the answer was on its way
     * (review) – their sums would be steps kept after "Usuń wszystkie dane".
     */
    @Transaction
    suspend fun taken(taken: List<Sent>, at: Long, phone: String) {
        forPhone(phone)
        putSent(taken)
        forgetSentWithoutMinutes()
        put(Sync(takenAt = at, phone = phone))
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
        // What the phone took of minutes no longer kept has nothing left to be compared with. [forgetBefore] is a
        // quarter's first minute: a quarter goes whole, or it would be the phone's to get again, shrunken (review)
        forgetSentBefore(forgetBefore)
    }
}

// 2: what the phone has taken (sent, sync)
@Database(entities = [Minute::class, Day::class, Ledger::class, Sent::class, Sync::class], version = 2, autoMigrations = [AutoMigration(from = 1, to = 2)])
abstract class HealthDatabase : RoomDatabase() {
    abstract fun steps(): StepDao

    companion object {
        /** Opens the database: in the user's own storage, so only once the watch has been unlocked since its start. */
        fun open(context: Context): HealthDatabase = Room.databaseBuilder<HealthDatabase>(context.applicationContext, "health.db")
            .setDriver(AndroidSQLiteDriver())
            .build()
    }
}
