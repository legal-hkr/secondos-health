package sh.hnet.watch.health.move

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.Log
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import sh.hnet.watch.health.HealthActivity
import sh.hnet.watch.health.HealthApplication
import sh.hnet.watch.health.R
import sh.hnet.watch.health.data.Recorder
import sh.hnet.watch.health.notice.Night
import sh.hnet.watch.health.notice.Notices
import sh.hnet.watch.health.profile.ProfileNumber
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import sh.hnet.watch.health.profile.ProfileValues

/**
 * The move reminder and the hour's congratulation (design SPEC §3.4a, board HN16; LOGIKA §40). At ten to every hour
 * an alarm wakes the watch; the counter is asked for the steps it holds, and whoever hasn't moved enough for the
 * hour to count ([MoveRule.remind]) gets "Czas na ruch". From then to the hour's end the watch looks every two
 * minutes – and at once whenever steps are written – whether the hour counts now: then the same notification becomes
 * "Godzina zaliczona", unless that hour reaches the day's goal of hours, which has its own congratulation (one, not
 * two). A reminder whose hour didn't count goes with the hour.
 *
 * One notification, whose every change comes with the channel's short haptic. Nothing of what it knows is logged.
 */
class MoveReminder(private val app: HealthApplication, private val store: HealthApplication.Store, private val wrist: Wrist) {
    private val alarms = app.getSystemService(AlarmManager::class.java)
    private val notifications = app.getSystemService(NotificationManager::class.java)

    /** One look at a time: the alarm's and the one that follows written steps don't cross. */
    private val mutex = Mutex()

    /** The hour a reminder is showing for and nothing was made of yet – its first minute, minutes since 1970; null: none. */
    @Volatile
    private var reminded: Long? = null

    /** Since the reminder showing was posted, the day's goal of hours was congratulated on: the reminder's hour has nothing more to say (one congratulation, not two). */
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
                // A reminder shown before the process began again is still this one's to make something of
                reminded = showing()
                // Begun in an hour's last ten minutes – the process again, or the watch unlocked only now: the hour's
                // reminder is still due
                try {
                    val now = ZonedDateTime.now()
                    if (reminded == null && now.minute >= MoveRule.AT_MINUTE) decide(now)
                } catch (e: Exception) {
                    Log.w(TAG, "Move reminder: ${e.javaClass.simpleName}")
                }
                schedule()
            }
            // Turned off: what it shows goes with it. Turned on: from the next ten to the hour. The nights' switch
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

    /** Whether to remind for the hour of [now], decided once. */
    private suspend fun decide(now: ZonedDateTime) {
        val hour = hourOf(now)
        if (decided == hour) return
        decided = hour
        val profile = store.values.value
        // Whether a reminder could come at all, whatever was walked: if not, the counter isn't even asked for its steps
        if (!wanted(profile, now, hourSteps = 0, hours = 0, hoursGoal = 1)) return
        app.settle()
        val day = store.database.steps().day(Recorder.dayOf(hour, now.zone))
        if (!wanted(profile, now, steps(hour, now.zone), day?.hours ?: 0, day?.hoursGoal ?: profile[ProfileNumber.GOAL_HOURS])) return
        remind(now)
        reminded = hour
    }

    /** [MoveRule.remind] with what the watch knows of itself this moment. */
    private fun wanted(profile: ProfileValues, now: ZonedDateTime, hourSteps: Int, hours: Int, hoursGoal: Int): Boolean = MoveRule.remind(
        on = profile.moveReminder,
        hourSteps = hourSteps,
        hours = hours,
        hoursGoal = hoursGoal,
        worn = wrist.worn,
        undisturbed = notifications.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL,
        night = profile.quietNights && Night.at(now.toLocalTime()),
    )

    /**
     * Makes of the reminder showing what its hour has come to. Counted: the congratulation on it – or nothing, where
     * the day's goal was congratulated on instead, and where the hour's day is over by now (a congratulation is for
     * its day: the last hour's steps may be written only after midnight). Over without counting: gone.
     */
    private suspend fun look(now: ZonedDateTime) {
        val hour = reminded ?: return
        val zone = now.zone
        if (steps(hour, zone) >= Recorder.MOVE_STEPS) {
            val day = Recorder.dayOf(hour, zone)
            val row = store.database.steps().day(day)
            if (goalTold || day != Recorder.dayOf(hourOf(now), zone)) {
                clear()
            } else {
                reminded = null
                counted(row?.hours ?: 0, row?.hoursGoal ?: store.values.value[ProfileNumber.GOAL_HOURS], now)
            }
        } else if (hourOf(now) != hour) {
            clear()
        }
    }

    /** Nothing is showing any more, and nothing is waited for. */
    private fun clear() {
        reminded = null
        goalTold = false
        notifications.cancel(ID)
    }

    /** Everything was deleted: what is showing is of a day that is no longer there. */
    fun forget() {
        app.scope.launch { mutex.withLock { clear() } }
    }

    /**
     * The steps of the hour of the clock that begins with the minute [hour], as the day's hours are counted
     * ([Recorder.stepsByHour]): by the clock in [zone] – the hour that comes twice when the clocks go back is one
     * hour there, with the steps of both.
     */
    private suspend fun steps(hour: Long, zone: ZoneId): Int {
        val minutes = Recorder.minutesOf(Recorder.dayOf(hour, zone), zone)
        return Recorder.stepsByHour(store.database.steps().minutes(minutes.first, minutes.last + 1), zone)[Instant.ofEpochSecond(hour * MINUTE_S).atZone(zone).hour]
    }

    private fun hourOf(time: ZonedDateTime): Long = time.truncatedTo(ChronoUnit.HOURS).toEpochSecond() / MINUTE_S

    /** The hour a reminder on the list is showing for, if it is the hour under way. */
    private fun showing(): Long? {
        val hour = notifications.activeNotifications.firstOrNull { it.id == ID }?.notification?.extras?.getLong(EXTRA_HOUR, NONE)
        return hour?.takeIf { it != NONE && it == hourOf(ZonedDateTime.now()) }
    }

    /** The alarm for what comes next: the look that follows a reminder, or the next ten to the hour; none while the reminder is turned off. */
    private fun schedule() {
        alarms.cancel(alarm)
        if (!store.values.value.moveReminder) return
        val now = ZonedDateTime.now()
        val at = if (reminded != null) MoveRule.nextLook(now) else MoveRule.nextReminder(now, store.values.value.quietNights)
        // At that moment also while the system idles: a reminder that comes late is none. From Android 12 on the
        // exact moment takes a permission that can be taken away: without it, as near to it as the system allows
        val time = maxOf(at.toInstant().toEpochMilli(), System.currentTimeMillis() + AHEAD_MS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarms.canScheduleExactAlarms()) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, alarm)
        } else {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, alarm)
        }
    }

    private fun remind(now: ZonedDateTime) {
        goalTold = false
        val sky = app.getColor(R.color.health_move)
        post(
            app.getString(R.string.notif_move_nudge_title),
            app.getString(R.string.notif_move_nudge_text),
            Notices.picture(app, R.drawable.ic_directions_walk, sky),
            Notification.CATEGORY_REMINDER,
            // Gone with its hour also if nobody is there to take it away then
            until = MoveRule.hourOver(now).plusMinutes(1),
            hour = hourOf(now),
            now = now,
        )
    }

    private fun counted(hours: Int, goal: Int, now: ZonedDateTime) {
        post(
            app.getString(R.string.notif_hour_counted_title),
            app.getString(R.string.notif_hour_counted_text, hours, goal),
            Notices.picture(app, R.drawable.ic_directions_walk, app.getColor(R.color.health_move_on), disc = app.getColor(R.color.health_move)),
            Notification.CATEGORY_STATUS,
            // A congratulation is for its day; the next reminder takes its place before that
            until = now.toLocalDate().plusDays(1).atStartOfDay(now.zone),
            hour = NONE,
            now = now,
        )
    }

    private fun post(title: String, text: String, picture: Icon, category: String, until: ZonedDateTime, hour: Long, now: ZonedDateTime) {
        Notices.channels(app, notifications)
        val open = PendingIntent.getActivity(
            app,
            0,
            Intent(app, HealthActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = Notification.Builder(app, Notices.MOVE_REMINDERS)
            .setSmallIcon(R.drawable.ic_directions_walk)
            .setLargeIcon(picture)
            .setColor(app.getColor(R.color.health_move))
            .setContentTitle(title)
            .setContentText(text)
            .setWhen(now.toInstant().toEpochMilli())
            .setShowWhen(true)
            .setCategory(category)
            .setLocalOnly(true)
            .setAutoCancel(true)
            .setContentIntent(open)
            .setTimeoutAfter((until.toInstant().toEpochMilli() - now.toInstant().toEpochMilli()).coerceAtLeast(MINUTE_S * 1000))
            .addExtras(Bundle().apply { putLong(EXTRA_HOUR, hour) })
            .build()
        notifications.notify(ID, notification)
    }

    private companion object {
        const val TAG = "Health"
        const val ID = 2
        const val EXTRA_HOUR = "sh.hnet.watch.health.hour"
        const val NONE = -1L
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
