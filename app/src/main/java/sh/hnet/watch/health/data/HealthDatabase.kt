package sh.hnet.watch.health.data

import android.content.Context
import androidx.room3.AutoMigration
import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.ProvidedAutoMigrationSpec
import androidx.room3.Query
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.Transaction
import androidx.room3.migration.AutoMigrationSpec
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import kotlinx.coroutines.flow.Flow
import sh.hnet.watch.health.heart.HeartRule
import java.time.ZoneId

/**
 * One minute someone walked in (LOGIKA §4): its start in minutes since 1970 (UTC), the steps made in it and the
 * distance they covered, in millimetres – worked out when the minute was written, from the step length the watch had
 * then (§5: a later calibration doesn't rewrite what was walked). Minutes without a step have no row. Kept for
 * [Recorder.KEPT_DAYS] days.
 *
 * A workout says itself how far its minutes went and what they took (LOGIKA §52): where one ran, [distance] and
 * [energy] are made up of its part – [workoutDistance], [workoutEnergy] – and of what the minute's other steps made
 * ([Recorder.minute]). A minute of a workout without steps has a row too.
 */
@Entity(tableName = "minute")
data class Minute(
    @PrimaryKey val minute: Long,
    val steps: Int,
    val distance: Long,
    /** What the minute added to rest, in calories: its steps ([Energy.active]), from the weight the profile had when the minute was written, or its workout. */
    @ColumnInfo(defaultValue = "0") val energy: Long = 0,
    /** The way all the minute's steps make by the step length, those of a workout too. */
    @ColumnInfo(defaultValue = "0") val walked: Long = 0,
    /** How many of the steps were made in a workout. */
    @ColumnInfo(defaultValue = "0") val workoutSteps: Int = 0,
    /** For how many seconds of the minute a workout ran, its pauses left out. */
    @ColumnInfo(defaultValue = "0") val workoutSeconds: Int = 0,
    @ColumnInfo(defaultValue = "0") val workoutDistance: Long = 0,
    @ColumnInfo(defaultValue = "0") val workoutEnergy: Long = 0,
)

/**
 * One day's sums: the day as the watch's own time zone had it when its minutes were written (days since 1970), its
 * steps, their distance in millimetres and the steps goal the day had when it was last written – a goal changed
 * later doesn't change which days reached theirs. The same for the hours on the move: [hours] of them, counted from
 * the day's minutes each time some are written, and [hoursGoal], the goal the day had; and for the active energy:
 * [energy] in calories, the sum of its minutes', and [energyGoal] in kilocalories. [congratulated]: what the day was
 * congratulated for ([Congrats]'s bits) – marked when it is reached, so that each thing is congratulated once. Kept for good: the
 * minutes go after a month, the days stay.
 */
@Entity(tableName = "day")
data class Day(
    @PrimaryKey val day: Long,
    val steps: Int,
    val distance: Long,
    val goal: Int,
    @ColumnInfo(defaultValue = "0") val hours: Int = 0,
    // The days from before the goal could be chosen had ten: written out, here and in the column – it stays what it
    // was whatever a later version makes of the goal one starts with
    @ColumnInfo(defaultValue = "10") val hoursGoal: Int = 10,
    @ColumnInfo(defaultValue = "0") val energy: Long = 0,
    @ColumnInfo(defaultValue = "0") val energyGoal: Int = 0,
    // The column keeps the name it got first, when this was called praise: it is on watches already
    @ColumnInfo(name = "praised", defaultValue = "0") val congratulated: Int = 0,
)

/** What the step ledger must remember between runs of the app: the last reading accounted for – its count, and its time since the watch started. One row. */
@Entity(tableName = "ledger")
data class Ledger(@PrimaryKey val id: Int = 0, val count: Long, val elapsed: Long)

/**
 * What the phone has taken of a quarter of an hour (LOGIKA §29): the quarter by its first minute (minutes since 1970,
 * UTC) with its steps, their distance and their energy (calories) as they were when the phone said it had written
 * them down. A quarter whose minutes now add up to something else is the phone's to get again. [parts]: in how many
 * parts it got it ([ForPhone.parts]; 0: whole).
 */
@Entity(tableName = "sent")
data class Sent(
    @PrimaryKey val quarter: Long,
    val steps: Int,
    val distance: Long,
    @ColumnInfo(defaultValue = "0") val energy: Long = 0,
    @ColumnInfo(defaultValue = "0") val parts: Int = 0,
)

/**
 * One row: when the phone last took anything (the wall clock's milliseconds), for "Przesłano: dziś, 10:40", and which
 * phone that was, as the bridge names it ([phone]: a digest of the phone's key) – [Sent] is what that phone has, and
 * another phone starts with nothing taken.
 * [kinds]: the kinds of data the phone took then ([Kinds]): a phone that takes a kind more gets what is kept of that
 * kind, from the beginning ([StepDao.forPhone]).
 */
@Entity(tableName = "sync")
data class Sync(@PrimaryKey val id: Int = 0, val takenAt: Long, val phone: String, @ColumnInfo(defaultValue = "1") val kinds: Int = Kinds.STEPS)

/** The kinds of data a phone takes, as bits: what the phone can write down where it keeps them. */
object Kinds {
    /** Steps and their distance. */
    const val STEPS = 1

    /** Active energy. */
    const val ENERGY = 2

    /** The heart rate: its measurements, and the days' resting one. */
    const val HEART = 4

    /** Workouts, with how high they climbed. */
    const val WORKOUTS = 8

    /** The ways of workouts measured with GPS: they go with their workouts. */
    const val ROUTES = 16

    const val ALL = STEPS or ENERGY or HEART or WORKOUTS or ROUTES

    /** The kinds a quarter of an hour is made of: it goes whole, or not at all. */
    const val OF_QUARTERS = STEPS or ENERGY

    /** The kinds a workout has something of: of the steps, the way of one that carries; the energy is in the quarters. */
    const val OF_WORKOUTS = STEPS or HEART or WORKOUTS or ROUTES

    /**
     * The kinds a phone that takes [asked] didn't take when it [had] what it has: what is kept of those is its to get
     * again – the quarters lack the kind, or it has nothing of it. One that takes less than before lacks nothing.
     */
    fun added(asked: Int, had: Int): Int = asked and had.inv()
}

/**
 * One measurement of the heart rate (LOGIKA §43): when, in seconds since 1970, the beats a minute, and whether it was
 * taken at rest ([still]: no step in the minutes before it). [steady]: the sensor's readings agreed on it; one that
 * isn't was shown to whoever asked for it and doesn't count in the day. [sent]: the phone has it. Kept as long as
 * the minutes.
 */
@Entity(tableName = "heart")
data class Heart(@PrimaryKey val at: Long, val bpm: Int, val still: Boolean, val steady: Boolean = true, @ColumnInfo(defaultValue = "0") val sent: Boolean = false)

/**
 * What a day's measurements of the heart rate came to: the [resting] one (0: too few taken at rest), the [lowest]
 * and the [highest] with their times (seconds since 1970). The day as the watch's time zone had it when it was
 * written. [sentResting]: the resting one the phone has of that day (0: none) – another than the day's is the
 * phone's to get again. Kept for good, as the days.
 */
@Entity(tableName = "heartday")
data class HeartDay(
    @PrimaryKey val day: Long,
    val resting: Int,
    val lowest: Int,
    val lowestAt: Long,
    val highest: Int,
    val highestAt: Long,
    @ColumnInfo(defaultValue = "0") val sentResting: Int = 0,
)

/** A quarter of an hour's steps, distance and active energy, added up from its minutes. */
data class Quarter(val quarter: Long, val steps: Int, val distance: Long, val energy: Long = 0)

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

    @Query("SELECT MIN(minute) FROM minute")
    suspend fun firstMinute(): Long?

    /** The first minute (UTC) of the oldest among the last [Recorder.KEPT_DAYS] days that have minutes; null: there are fewer. */
    @Query("SELECT minute / 1440 * 1440 FROM minute GROUP BY minute / 1440 ORDER BY minute / 1440 DESC LIMIT 1 OFFSET ${Recorder.KEPT_DAYS - 1}")
    suspend fun firstOfKeptDays(): Long?

    /** The minutes from [from] up to, not with, [until], in order. */
    @Query("SELECT * FROM minute WHERE minute >= :from AND minute < :until ORDER BY minute")
    suspend fun minutes(from: Long, until: Long): List<Minute>

    /** The days from [from] to [to], both with, in order. */
    @Query("SELECT * FROM day WHERE day >= :from AND day <= :to ORDER BY day")
    suspend fun days(from: Long, to: Long): List<Day>

    /** The steps goal changed: [day], if it has a row, has the new one. */
    @Query("UPDATE day SET goal = :goal WHERE day = :day")
    suspend fun setGoal(day: Long, goal: Int)

    /** The same for the goal of hours on the move. */
    @Query("UPDATE day SET hoursGoal = :goal WHERE day = :day")
    suspend fun setHoursGoal(day: Long, goal: Int)

    /** And for the goal of active energy, in kilocalories. */
    @Query("UPDATE day SET energyGoal = :goal WHERE day = :day")
    suspend fun setEnergyGoal(day: Long, goal: Int)

    @Query("UPDATE day SET praised = :congratulated WHERE day = :day")
    suspend fun setCongratulated(day: Long, congratulated: Int)

    /**
     * A goal of [day] is changed by [change]. A goal that the day's sums reach by that alone – it was set below what
     * the day has – is marked as congratulated and nobody is told (owner's D129): it wasn't reached by walking, and must
     * not be congratulated later either.
     */
    @Transaction
    suspend fun changeGoal(day: Long, change: suspend StepDao.(Long) -> Unit) {
        change(day)
        val row = day(day) ?: return
        if (Congrats.due(row) != 0) setCongratulated(day, Congrats.marked(row).congratulated)
    }

    @Query("DELETE FROM minute")
    suspend fun forgetMinutes()

    @Query("DELETE FROM day")
    suspend fun forgetDays()

    @Query("DELETE FROM heart")
    suspend fun forgetHeart()

    /** The heart rate's measurements go with the minutes, also on a watch that measures it no more; [before]: a minute. */
    @Query("DELETE FROM heart WHERE at < :before * 60")
    suspend fun forgetHeartBefore(before: Long)

    @Query("DELETE FROM heartday")
    suspend fun forgetHeartDays()

    @Query("DELETE FROM workout WHERE running = 0")
    suspend fun forgetWorkouts()

    @Query("DELETE FROM workoutpause WHERE workout NOT IN (SELECT id FROM workout)")
    suspend fun forgetWorkoutPauses()

    @Query("DELETE FROM workoutheart WHERE workout NOT IN (SELECT id FROM workout)")
    suspend fun forgetWorkoutHeart()

    @Query("DELETE FROM workoutroute WHERE workout NOT IN (SELECT id FROM workout)")
    suspend fun forgetWorkoutRoutes()

    @Query("DELETE FROM workoutset WHERE workout NOT IN (SELECT id FROM workout)")
    suspend fun forgetWorkoutSets()

    @Query("DELETE FROM workoutminute")
    suspend fun forgetWaitingMinutes()

    /**
     * "Usuń wszystkie dane" (SPEC §7.1): everything measured goes. The ledger stays: the counter's steps so far are
     * accounted for, and must not come back as new ones.
     */
    @Transaction
    suspend fun forgetAll() {
        forgetMinutes()
        forgetDays()
        forgetHeart()
        forgetHeartDays()
        // The workouts too, but the one under way: it isn't over yet
        forgetWorkouts()
        forgetWorkoutPauses()
        forgetWorkoutHeart()
        forgetWorkoutRoutes()
        forgetWorkoutSets()
        forgetWaitingMinutes()
        // What the phone took are steps too. When it last took any is not, and stays
        forgetSent()
    }

    // For the phone: the quarters as the minutes have them – from [from], a quarter's first minute: minutes left over
    // from before, written under a clock that was wrong, are nobody's to send – and what the phone took of them. Those
    // without steps, the energy of a workout alone, only [all] told: a phone that knows no workouts takes such a quarter
    // for nothing to write, and would never get its energy (LOGIKA §52, piece 5)
    @Query("SELECT (minute / 15) * 15 AS quarter, SUM(steps) AS steps, SUM(distance) AS distance, SUM(energy) AS energy FROM minute WHERE minute >= :from AND minute < :until GROUP BY minute / 15 HAVING SUM(steps) > 0 OR (:all AND SUM(energy) > 0) ORDER BY minute / 15")
    suspend fun quarters(from: Long, until: Long, all: Boolean): List<Quarter>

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

    // The heart rate for the phone (LOGIKA §51): what it hasn't got of the measurements the readings agreed on, and
    // of the days' resting rates; [from]: the first minute still kept, [after]: the day that lies in. Up to now –
    // [until], a minute, and [today]: what was written under a clock that ran ahead waits for its time here, instead
    // of going to a phone that can't write it, again and again (review)
    @Query("SELECT * FROM heart WHERE sent = 0 AND steady = 1 AND at >= :from * 60 AND at < :until * 60 ORDER BY at LIMIT :limit")
    suspend fun unsentHeart(from: Long, until: Long, limit: Int): List<Heart>

    @Query("SELECT * FROM heartday WHERE day > :after AND day <= :today AND resting > 0 AND resting != sentResting ORDER BY day LIMIT :limit")
    suspend fun unsentResting(after: Long, today: Long, limit: Int): List<HeartDay>

    @Query("UPDATE heart SET sent = 1 WHERE at IN (:at)")
    suspend fun setHeartSent(at: List<Long>)

    @Query("UPDATE heartday SET sentResting = :resting WHERE day = :day")
    suspend fun setRestingSent(day: Long, resting: Int)

    @Query("UPDATE heart SET sent = 0 WHERE sent != 0")
    suspend fun forgetHeartSent()

    @Query("UPDATE heartday SET sentResting = 0 WHERE sentResting != 0")
    suspend fun forgetRestingSent()

    @Query("UPDATE workout SET sent = :kinds WHERE id = :workout")
    suspend fun setWorkoutSent(workout: Long, kinds: Int)

    @Query("UPDATE workout SET sent = 0 WHERE sent != 0")
    suspend fun forgetWorkoutsSent()

    @Query("SELECT * FROM sync WHERE id = 0")
    suspend fun sync(): Sync?

    @Query("DELETE FROM sync")
    suspend fun forgetSync()

    /**
     * The data are asked for by [phone], which takes [kinds] of them. Another phone than the one that took the last
     * has taken nothing: it gets everything kept (owner's D117), and "Przesłano" starts anew. The same phone taking a
     * kind it didn't take before gets what is kept of that kind – for one of a quarter's kinds the quarters again,
     * whole; the heart rate brings none of them back (owner: there is more and more to send). A workout remembers
     * itself which kinds it went with ([WorkoutDao.unsent]).
     */
    @Transaction
    suspend fun forPhone(phone: String, kinds: Int) {
        val sync = sync() ?: return
        val another = sync.phone != phone
        val added = Kinds.added(kinds, sync.kinds)
        if (another || added and Kinds.OF_QUARTERS != 0) forgetSent()
        if (another || added and Kinds.HEART != 0) {
            forgetHeartSent()
            forgetRestingSent()
        }
        if (another) {
            forgetWorkoutsSent()
            forgetSync()
        }
    }

    @Query("SELECT * FROM sync WHERE id = 0")
    fun observeSync(): Flow<Sync?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(sync: Sync)

    /**
     * [phone] has written [taken] down, at [at], and of the heart rate the measurements of the times in [heart] and
     * the days with their resting rates in [resting]: remembered as it was sent – what came since is to be sent again.
     * Not of quarters whose minutes are gone meanwhile: everything was deleted while the answer was on its way
     * (review) – their sums would be steps kept after "Usuń wszystkie dane". The heart rate's marks are in its own
     * rows, and gone with them.
     */
    @Transaction
    suspend fun taken(taken: List<Sent>, heart: List<Long>, resting: Map<Long, Int>, at: Long, phone: String, kinds: Int) {
        forPhone(phone, kinds)
        putSent(taken)
        forgetSentWithoutMinutes()
        if (heart.isNotEmpty()) setHeartSent(heart)
        for ((day, bpm) in resting) setRestingSent(day, bpm)
        put(Sync(takenAt = at, phone = phone, kinds = kinds))
    }

    /** [phone] has written [workout] down, at [at], with [with] of the [kinds] of data it takes. Deleted meanwhile, there is nothing to remember. */
    @Transaction
    suspend fun workoutTaken(workout: Long, with: Int, at: Long, phone: String, kinds: Int) {
        forPhone(phone, kinds)
        setWorkoutSent(workout, with)
        put(Sync(takenAt = at, phone = phone, kinds = kinds))
    }

    @Query("SELECT COUNT(*) FROM minute")
    suspend fun minuteCount(): Int

    @Query("SELECT COUNT(*) FROM day")
    suspend fun dayCount(): Int

    /**
     * Adds steps to their minutes and days, and what a workout was to its own ([workout]: each
     * minute of it told once), and moves the ledger on – null: it stays –, as one: a stop between them must
     * neither lose steps nor count them twice when the counter is read again. [days]: the days these are in, each with
     * the steps added to it and the goals of now. [zone]: where they are days – their hours on the move are counted
     * from their minutes there. [weightG]: what the steps carried – a minute's energy is worked out from all its steps
     * together (whether it was one of running is told by how many there were), and its day gets what that changed.
     *
     * A goal that a day reaches with these is marked as congratulated in the same step: once a day, whatever becomes
     * of the congratulation itself. What is given back is [today]'s row as it stood before that mark, when it has goals to
     * be congratulated for ([Congrats.due]), else null – a past day that late steps complete is marked and nobody is told.
     */
    @Transaction
    suspend fun add(minutes: List<Walked>, workout: List<WorkoutMinute>, days: List<Day>, ledger: Ledger?, forgetBefore: Long, zone: ZoneId, weightG: Int, today: Long): Day? {
        var earned: Day? = null
        val distance = HashMap<Long, Long>()
        val energy = HashMap<Long, Long>()
        val walked = minutes.associateBy { it.minute }
        val ran = workout.associateBy { it.minute }
        for (minute in walked.keys + ran.keys) {
            val had = minute(minute)
            val now = Recorder.minute(minute, had, walked[minute], ran[minute], weightG)
            put(now)
            val day = Recorder.dayOf(minute, zone)
            distance.merge(day, now.distance - (had?.distance ?: 0), Long::plus)
            energy.merge(day, now.energy - (had?.energy ?: 0), Long::plus)
        }
        for (added in days) {
            val had = day(added.day)
            val further = distance[added.day] ?: 0
            val more = energy[added.day] ?: 0
            // Counted anew from the day's minutes: what makes an hour one on the move is what its minutes hold, not
            // what a batch adds to them. Never fewer than the day had: its first minutes may be gone by now
            val of = Recorder.minutesOf(added.day, zone)
            val hours = Recorder.hoursOnTheMove(minutes(of.first, of.last + 1), zone).size
            // A day there already keeps its goals: steps that come late don't bring a later day's goals with them (review)
            val row = if (had == null) {
                added.copy(distance = further, hours = hours, energy = more)
            } else {
                had.copy(steps = had.steps + added.steps, distance = had.distance + further, hours = maxOf(had.hours, hours), energy = had.energy + more)
            }
            if (row.day == today && Congrats.due(row) != 0) earned = row
            put(Congrats.marked(row))
        }
        if (ledger != null) put(ledger)
        // Looked at only when something is old enough to go
        val before = if ((firstMinute() ?: forgetBefore) < forgetBefore) Recorder.forgetBefore(forgetBefore, firstOfKeptDays()) else forgetBefore
        if (before == null) return earned
        forgetMinutesBefore(before)
        // What the phone took of minutes no longer kept has nothing left to be compared with. [before] is a
        // quarter's first minute: a quarter goes whole, or it would be the phone's to get again, shrunken (review)
        forgetSentBefore(before)
        forgetHeartBefore(before)
        return earned
    }
}

@Dao
interface HeartDao {
    /** The measurements from [from] up to, not with, [until] (seconds since 1970), in order. */
    @Query("SELECT * FROM heart WHERE at >= :from AND at < :until ORDER BY at")
    suspend fun measured(from: Long, until: Long): List<Heart>

    @Query("SELECT * FROM heart WHERE at >= :from AND at < :until ORDER BY at")
    fun observe(from: Long, until: Long): Flow<List<Heart>>

    @Query("SELECT * FROM heartday WHERE day >= :from AND day <= :to ORDER BY day")
    fun observeDays(from: Long, to: Long): Flow<List<HeartDay>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(heart: Heart)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(day: HeartDay)

    @Query("SELECT * FROM heartday WHERE day = :day")
    suspend fun day(day: Long): HeartDay?

    /** [before]: a minute (minutes since 1970). */
    @Query("DELETE FROM heart WHERE at < :before * 60")
    suspend fun forgetBefore(before: Long)

    @Query("SELECT MIN(at) / 60 FROM heart")
    suspend fun firstMinute(): Long?

    /** As [StepDao.firstOfKeptDays], of the days with measurements. */
    @Query("SELECT at / 86400 * 1440 FROM heart GROUP BY at / 86400 ORDER BY at / 86400 DESC LIMIT 1 OFFSET ${Recorder.KEPT_DAYS - 1}")
    suspend fun firstOfKeptDays(): Long?

    /** Adds a measurement, and works its day out anew from all the day has in [zone] ([HeartRule.day]). [forgetBefore]: the first minute still kept. */
    @Transaction
    suspend fun add(heart: Heart, zone: ZoneId, forgetBefore: Long) {
        put(heart)
        val day = Recorder.dayOf(heart.at / 60, zone)
        val minutes = Recorder.minutesOf(day, zone)
        HeartRule.day(day, measured(minutes.first * 60, (minutes.last + 1) * 60), day(day))?.let { put(it) }
        if ((firstMinute() ?: forgetBefore) < forgetBefore) Recorder.forgetBefore(forgetBefore, firstOfKeptDays())?.let { forgetBefore(it) }
    }
}

/**
 * 2 → 3: the days there are get their hours on the move from the minutes still kept – a month of them –, as the
 * watch's time zone has them now; older days keep none, their minutes are gone, and the oldest of the month has those
 * of the part of it still kept. Every day gets the hours goal there was before one could be chosen (the column's
 * default).
 */
class HoursOfDays : AutoMigrationSpec {
    override suspend fun onPostMigrate(connection: SQLiteConnection) {
        val zone = ZoneId.systemDefault()
        val minutes = ArrayList<Minute>()
        connection.prepare("SELECT minute, steps, distance FROM minute ORDER BY minute").use { rows ->
            while (rows.step()) minutes += Minute(rows.getLong(0), rows.getInt(1), rows.getLong(2))
        }
        connection.prepare("UPDATE day SET hours = ? WHERE day = ?").use { update ->
            for ((day, of) in minutes.groupBy { Recorder.dayOf(it.minute, zone) }) {
                update.bindInt(1, Recorder.hoursOnTheMove(of, zone).size)
                update.bindLong(2, day)
                update.step()
                update.reset()
            }
        }
    }
}

/**
 * 3 → 4: the minutes still kept get their active energy, from the weight the profile has now ([weightG]) – nothing
 * says what it was when they were walked –, their days the sum of it and the energy goal of now ([goalKcal]); what
 * the phone took of each quarter is taken to have had the quarter's energy, so that nothing is sent again for the
 * column's sake: a phone that starts taking energy asks for everything itself ([StepDao.forPhone]). The profile isn't
 * in the database: whoever opens it hands the two values over.
 */
@ProvidedAutoMigrationSpec
class EnergyOfMinutes(private val weightG: Int, private val goalKcal: Int) : AutoMigrationSpec {
    override suspend fun onPostMigrate(connection: SQLiteConnection) {
        val zone = ZoneId.systemDefault()
        // Each minute by the one formula there is (Energy.active), not by a second one written in SQL: thirty days of
        // minutes at most, once
        val minutes = ArrayList<Pair<Long, Long>>()
        val days = HashMap<Long, Long>()
        connection.prepare("SELECT minute, steps, distance FROM minute").use { rows ->
            while (rows.step()) {
                val energy = Energy.active(rows.getInt(1), rows.getLong(2), weightG)
                minutes += rows.getLong(0) to energy
                days.merge(Recorder.dayOf(rows.getLong(0), zone), energy, Long::plus)
            }
        }
        connection.prepare("UPDATE minute SET energy = ? WHERE minute = ?").use { update ->
            for ((minute, energy) in minutes) {
                update.bindLong(1, energy)
                update.bindLong(2, minute)
                update.step()
                update.reset()
            }
        }
        connection.prepare("UPDATE day SET energyGoal = ?").use { update ->
            update.bindInt(1, goalKcal)
            update.step()
        }
        connection.prepare("UPDATE day SET energy = ? WHERE day = ?").use { update ->
            for ((day, energy) in days) {
                update.bindLong(1, energy)
                update.bindLong(2, day)
                update.step()
                update.reset()
            }
        }
        connection.prepare("UPDATE sent SET energy = (SELECT COALESCE(SUM(energy), 0) FROM minute WHERE minute.minute >= sent.quarter AND minute.minute < sent.quarter + 15)").use { it.step() }
    }
}

/**
 * 4 → 5: every goal a day has reached counts as congratulated – what was reached before there were congratulations isn't news, today's
 * goals least of all. By the one rule there is ([Congrats.earned]), not by a second one written in SQL.
 */
class CongratulatedDays : AutoMigrationSpec {
    override suspend fun onPostMigrate(connection: SQLiteConnection) = markCongratulated(connection)
}

/**
 * What makes an hour count has changed ([Recorder.MOVE_STEPS]): 5 → 6, so many steps instead of five minutes of
 * walking (owner's D131); 7 → 8, 100 of them instead of 250. The days whose minutes are still kept – a month of them – get their hours counted anew, never fewer
 * than they had; then every goal a day has reached is marked as congratulated once more: a goal reached by this
 * counting alone isn't news.
 */
class HoursBySteps : AutoMigrationSpec {
    override suspend fun onPostMigrate(connection: SQLiteConnection) {
        val zone = ZoneId.systemDefault()
        val minutes = ArrayList<Minute>()
        connection.prepare("SELECT minute, steps, distance FROM minute ORDER BY minute").use { rows ->
            while (rows.step()) minutes += Minute(rows.getLong(0), rows.getInt(1), rows.getLong(2))
        }
        connection.prepare("UPDATE day SET hours = MAX(hours, ?) WHERE day = ?").use { update ->
            for ((day, of) in minutes.groupBy { Recorder.dayOf(it.minute, zone) }) {
                update.bindInt(1, Recorder.hoursOnTheMove(of, zone).size)
                update.bindLong(2, day)
                update.step()
                update.reset()
            }
        }
        markCongratulated(connection)
    }
}

/** 9 → 10: what the kept minutes' steps made of the way becomes a column of its own, beside what workouts make of it. */
class WayOfSteps : AutoMigrationSpec {
    override suspend fun onPostMigrate(connection: SQLiteConnection) {
        connection.prepare("UPDATE minute SET walked = distance").use { it.step() }
    }
}

/** Every day is marked as congratulated for what it has earned ([Congrats.earned]), on top of what it was marked for. */
private fun markCongratulated(connection: SQLiteConnection) {
    val earned = ArrayList<Pair<Long, Int>>()
    connection.prepare("SELECT day, steps, distance, goal, hours, hoursGoal, energy, energyGoal FROM day").use { rows ->
        while (rows.step()) {
            val day = Day(rows.getLong(0), rows.getInt(1), rows.getLong(2), rows.getInt(3), rows.getInt(4), rows.getInt(5), rows.getLong(6), rows.getInt(7))
            Congrats.earned(day).takeIf { it != 0 }?.let { earned += day.day to it }
        }
    }
    connection.prepare("UPDATE day SET praised = praised | ? WHERE day = ?").use { update ->
        for ((day, goals) in earned) {
            update.bindInt(1, goals)
            update.bindLong(2, day)
            update.step()
            update.reset()
        }
    }
}

// 2: what the phone has taken (sent, sync); 3: a day's hours on the move and their goal; 4: active energy; 5: the goals
// a day was congratulated for; 6: nothing new to keep – the hours on the move are counted by another rule; 7: the heart
// rate (heart, heartday); 8: nothing new to keep – fewer steps make an hour on the move; 9: what
// the phone has of the heart rate; 10: the workouts (workout, workoutpause, workoutheart, workoutroute) and their part
// of the minutes; 11: why a workout was paused, what a strength training was to be and its sets (workoutset), minutes of the one under way that wait (workoutminute);
// 12: what the phone has of the workouts, and in how many parts it got a quarter
@Database(
    entities = [Minute::class, Day::class, Ledger::class, Sent::class, Sync::class, Heart::class, HeartDay::class, Workout::class, WorkoutPause::class, WorkoutHeart::class, WorkoutPosition::class, WorkoutSet::class, WorkoutMinute::class],
    version = 12,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3, spec = HoursOfDays::class),
        AutoMigration(from = 3, to = 4, spec = EnergyOfMinutes::class),
        AutoMigration(from = 4, to = 5, spec = CongratulatedDays::class),
        AutoMigration(from = 5, to = 6, spec = HoursBySteps::class),
        AutoMigration(from = 6, to = 7),
        AutoMigration(from = 7, to = 8, spec = HoursBySteps::class),
        AutoMigration(from = 8, to = 9),
        AutoMigration(from = 9, to = 10, spec = WayOfSteps::class),
        AutoMigration(from = 10, to = 11),
        AutoMigration(from = 11, to = 12),
    ],
)
abstract class HealthDatabase : RoomDatabase() {
    abstract fun steps(): StepDao
    abstract fun heart(): HeartDao
    abstract fun workouts(): WorkoutDao

    companion object {
        /**
         * Opens the database: in the user's own storage, so only once the watch has been unlocked since its start.
         * [weightG] and [energyGoalKcal]: the profile's of now, for a database from before energy was kept
         * ([EnergyOfMinutes]).
         */
        fun open(context: Context, weightG: Int, energyGoalKcal: Int): HealthDatabase = Room.databaseBuilder<HealthDatabase>(context.applicationContext, "health.db")
            .setDriver(AndroidSQLiteDriver())
            .addAutoMigrationSpec(EnergyOfMinutes(weightG, energyGoalKcal))
            .build()
    }
}
