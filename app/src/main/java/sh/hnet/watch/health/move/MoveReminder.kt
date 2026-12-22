package sh.hnet.watch.health.move

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import sh.hnet.watch.health.HealthApplication
import sh.hnet.watch.health.congrats.Congratulator
import sh.hnet.watch.health.data.Congrats
import sh.hnet.watch.health.data.Recorder
import sh.hnet.watch.health.notice.Night
import sh.hnet.watch.health.profile.ProfileNumber
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import sh.hnet.watch.health.profile.ProfileValues

/**
 * The move reminder and the hour's congratulation (design SPEC §3.4a, board HN16; LOGIKA §40). At ten to every hour
 * an alarm wakes the watch; the counter is asked for the steps it holds, and whoever hasn't moved enough for the
 * hour to count ([MoveRule.remind]) gets "Czas na ruch". From then to the hour's end the watch looks every two
 * minutes – and at once whenever steps are written – whether the hour counts now: then "Godzina zaliczona", unless
 * that hour reaches the day's goal of hours, which has its own congratulation (one, not two).
 *
 * Both are said on the whole screen and nowhere else, "Godzina zaliczona" only in an hour that was reminded of, and
 * neither outlives its hour: the next one's beginning takes away what nobody has seen (owner, 22 Dec 2026).
 * [sh.hnet.watch.health.congrats.Congratulator] says them. Nothing of what is known here is logged.
 */
class MoveReminder(private val app: HealthApplication, private val store: HealthApplication.Store, private val wrist: Wrist) {
    private val alarms = app.getSystemService(AlarmManager::class.java)
    private val notifications = app.getSystemService(NotificationManager::class.java)

    /** One look at a time: the alarm's and the one that follows written steps don't cross. */
    private val mutex = Mutex()

    /** The hour that was reminded of and doesn't count yet – its first minute, minutes since 1970; null: none. */
    @Volatile
    private var reminded: Long? = null

    /** Since the reminder, the day's goal of hours was congratulated on: the reminder's hour has nothing more to say (one congratulation, not two). */
    @Volatile
    private var goalTold = false

    /** The hour it was last decided for whether to remind: once an hour, whatever else wakes the watch in its last ten minutes. */
    private var decided: Long? = null

    private val alarm: PendingIntent = PendingIntent.getBroadcast(
        app,
        0,
        Intent(app, MoveReminderReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** The watch's clock or zone was set: ten to the hour is another moment now. */
    private val clock = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            app.scope.launch { mutex.withLock { schedule() } }
        }
    }

    /** From the storage's opening on, for as long as the process lives. */
    fun start() {
        app.registerReceiver(clock, IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        })
        app.scope.launch {
            mutex.withLock {
                try {
                    val now = ZonedDateTime.now()
                    // An hour reminded of before the process began again is still this one's to make something of
                    when (store.profile.remindedHour()) {
                        hourOf(now) -> {
                            reminded = hourOf(now)
                            decided = reminded
                        }
                        -hourOf(now) -> decided = hourOf(now)
                    }
                    // Begun in an hour's last ten minutes – the process again, or the watch unlocked only now: the
                    // hour's reminder is still due
                    if (reminded == null && now.minute >= MoveRule.AT_MINUTE) decide(now)
                } catch (e: Exception) {
                    Log.w(TAG, "Move reminder: ${e.javaClass.simpleName}")
                }
                schedule()
            }
            // Turned off: what waits to be shown goes with it. Turned on: from the next ten to the hour. The nights' switch
            // changes which ten to the hour is the next one an alarm is set for
            store.values.map { it.moveReminder to it.quietNights }.distinctUntilChanged().drop(1).collect { (on, _) ->
                mutex.withLock {
                    if (!on) clear()
                    schedule()
                }
            }
        }
    }

    /** The alarm: ten to the hour, or one of the looks that follow a reminder. Returns when all of it is done. */
    suspend fun onAlarm() {
        mutex.withLock {
            try {
                // What the counter holds, written first: a reminder's hour is judged by all its steps
                if (reminded != null) app.settle()
                val now = ZonedDateTime.now()
                look(now)
                if (reminded == null && now.minute >= MoveRule.AT_MINUTE) decide(now)
            } catch (e: Exception) {
                Log.w(TAG, "Move reminder: ${e.javaClass.simpleName}")
            }
            schedule()
        }
    }

    /**
     * Steps were just written: a reminder's hour may count now. [goalTold]: with them the day's goal of hours was
     * congratulated on – what the hour's own congratulation gives way to. Only then: a goal reached that nobody was
     * told of (it was marked before, the night is quiet, the telling failed) leaves the hour its congratulation
     * (review).
     */
    fun onWritten(goalTold: Boolean) {
        if (reminded == null) return
        if (goalTold) this.goalTold = true
        app.scope.launch {
            mutex.withLock {
                try {
                    look(ZonedDateTime.now())
                } catch (e: Exception) {
                    Log.w(TAG, "Move reminder: ${e.javaClass.simpleName}")
                }
            }
        }
    }

    /** Someone looks at the watch and the reminder is about to be shown: the steps made since may have made its hour count. */
    suspend fun lookNow() {
        if (reminded == null) return
        mutex.withLock {
            try {
                app.settle()
                look(ZonedDateTime.now())
            } catch (e: Exception) {
                Log.w(TAG, "Move reminder: ${e.javaClass.simpleName}")
            }
        }
    }

    /** Whether to remind for the hour of [now], decided once. */
    private suspend fun decide(now: ZonedDateTime) {
        val hour = hourOf(now)
        if (decided == hour) return
        decided = hour
        val profile = store.values.value
        // Whether a reminder could come at all, whatever was walked: if not, the counter isn't even asked for its steps
        if (!wanted(profile, now, hourCounts = false, hours = 0, hoursGoal = 1)) return
        app.settle()
        val day = store.database.steps().day(Recorder.dayOf(hour, now.zone))
        if (!wanted(profile, now, counts(hour, now.zone), day?.hours ?: 0, day?.hoursGoal ?: profile[ProfileNumber.GOAL_HOURS])) return
        goalTold = false
        reminded = hour
        store.profile.setRemindedHour(hour)
        app.congratulator.tell(Congratulator.Hour(Congrats.Moment.TIME_TO_MOVE, until(now)))
    }

    /** [MoveRule.remind] with what the watch knows of itself this moment. */
    private fun wanted(profile: ProfileValues, now: ZonedDateTime, hourCounts: Boolean, hours: Int, hoursGoal: Int): Boolean = MoveRule.remind(
        on = profile.moveReminder,
        hourCounts = hourCounts,
        hours = hours,
        hoursGoal = hoursGoal,
        worn = wrist.worn,
        undisturbed = undisturbed(),
        night = profile.quietNights && Night.at(now.toLocalTime()),
        workingOut = app.workouts?.underWay == true,
    )

    private fun undisturbed(): Boolean = notifications.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL

    private fun until(now: ZonedDateTime): Long = MoveRule.hourEnds(now).toInstant().toEpochMilli()

    /**
     * What the hour that was reminded of has come to. Counted: said so – unless the day's goal was congratulated on
     * instead. Over: nothing is said of it any more.
     */
    private suspend fun look(now: ZonedDateTime) {
        val hour = reminded ?: return
        val zone = now.zone
        if (hourOf(now) != hour) {
            clear()
        } else if (counts(hour, zone)) {
            val told = goalTold
            clear()
            store.profile.setRemindedHour(-hour)
            if (told) return
            val row = store.database.steps().day(Recorder.dayOf(hour, zone))
            app.congratulator.tell(
                Congratulator.Hour(Congrats.Moment.HOUR_COUNTED, until(now), row?.hours ?: 0, row?.hoursGoal ?: store.values.value[ProfileNumber.GOAL_HOURS]),
                stirs = undisturbed(),
            )
        }
    }

    /** No hour is waited for any more, and nothing of one waits to be shown. */
    private fun clear() {
        reminded = null
        goalTold = false
        app.congratulator.hourOver()
    }

    /** Everything was deleted: what waits to be shown is of a day that is no longer there. */
    fun forget() {
        app.scope.launch { mutex.withLock { clear() } }
    }

    /**
     * Whether the hour of the clock that begins with the minute [hour] is one on the move, as the day's hours are
     * counted ([Recorder.byHour]): by the clock in [zone] – the hour that comes twice when the clocks go back is one
     * hour there, with the steps of both.
     */
    private suspend fun counts(hour: Long, zone: ZoneId): Boolean {
        val minutes = Recorder.minutesOf(Recorder.dayOf(hour, zone), zone)
        return Recorder.onTheMove(Recorder.byHour(store.database.steps().minutes(minutes.first, minutes.last + 1), zone)[Instant.ofEpochSecond(hour * MINUTE_S).atZone(zone).hour])
    }

    private fun hourOf(time: ZonedDateTime): Long = time.truncatedTo(ChronoUnit.HOURS).toEpochSecond() / MINUTE_S

    /** The alarm for what comes next: the look that follows a reminder, or the next ten to the hour; none while the reminder is turned off. */
    private fun schedule() {
        alarms.cancel(alarm)
        if (!store.values.value.moveReminder) return
        val now = ZonedDateTime.now()
        val at = (if (reminded != null) MoveRule.nextLook(now) else null) ?: MoveRule.nextReminder(now, store.values.value.quietNights)
        // At that moment also while the system idles: a reminder that comes late is none. From Android 12 on the
        // exact moment takes a permission that can be taken away: without it, as near to it as the system allows
        val time = maxOf(at.toInstant().toEpochMilli(), System.currentTimeMillis() + AHEAD_MS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarms.canScheduleExactAlarms()) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, alarm)
        } else {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, alarm)
        }
    }

    private companion object {
        const val TAG = "Health"
        const val MINUTE_S = 60L

        /** No alarm sooner than this: whatever a clock set in an odd way makes of the times, the watch isn't woken in a loop. */
        const val AHEAD_MS = 5_000L
    }
}

/** The alarm's end: wakes the reminder and keeps the watch awake until it is done. Nothing before the watch was unlocked: the steps are in the user's storage. */
class MoveReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as HealthApplication
        val reminder = app.moveReminder ?: return
        val pending = goAsync()
        app.scope.launch {
            try {
                reminder.onAlarm()
            } finally {
                pending.finish()
            }
        }
    }
}
