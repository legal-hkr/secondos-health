package sh.hnet.watch.health.congrats

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.os.SystemClock
import android.text.format.DateFormat
import androidx.core.content.ContextCompat
import sh.hnet.watch.health.HealthActivity
import sh.hnet.watch.health.R
import sh.hnet.watch.health.data.Day
import sh.hnet.watch.health.data.Energy
import sh.hnet.watch.health.data.Congrats
import sh.hnet.watch.health.notice.Notices
import sh.hnet.watch.health.ui.Format
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The goals a day had when it reached them, as the congratulations name them: steps, kilocalories, hours. */
data class CongratsGoals(val steps: Int, val energyKcal: Int, val hours: Int) {
    constructor(day: Day) : this(day.goal, day.energyGoal, day.hoursGoal)
}

/**
 * Tells of goals reached (design SPEC §3.4, revision 5; LOGIKA §37, §40, §45). With the screen on: the moment on
 * screen ([CongratsActivity]), over whatever is there – the owner's D128: a tap sends it away. With the screen off,
 * or the watch locked: a notification with a short haptic (the owner: congratulations are never silent) – one card
 * of Zdrowie on the list, which the next goal takes over (D130), gone at midnight –, **and the moment itself when
 * the watch is next looked at**, within [WAIT_MS]: whoever felt the haptic raises the wrist to see what it was
 * (owner, 22 Dec 2026: there was the player, and only a card on the list behind it). Never both: what is told on
 * screen takes the card away with it, which would say less than was just said. Nothing of what it tells is logged.
 */
class Congratulator(private val context: Context, private val scope: CoroutineScope) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)

    /** Moments nobody has seen yet, of a day with [goals], the last reached at [at]; [since]: when that was known (elapsedRealtime). */
    private class Waiting(val moments: List<Congrats.Moment>, val goals: CongratsGoals, val at: Long, val since: Long)

    private var waiting: Waiting? = null
    private var listening = false

    /** The screen came on, or the watch was unlocked: someone looks. Listened for only while something waits. */
    private val looked = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // The launcher answers the same waking with what it puts in front – the face, the player –: the moment
            // comes over that, and the wrist has arrived by then
            scope.launch {
                delay(AFTER_WAKING_MS)
                showWaiting()
            }
        }
    }

    /**
     * [moments] for goals a day has just reached – the day had [goals] –, reached at [at] (ms since the epoch).
     * [quiet]: it is the night Zdrowie keeps quiet in ([Night]) – the moment is still shown to whoever looks at the
     * watch, but no notification is posted: nothing stirs, and nothing waits. False when nothing was told: there was
     * nothing to tell, or it was kept quiet.
     */
    fun congratulate(moments: List<Congrats.Moment>, goals: CongratsGoals, at: Long, quiet: Boolean): Boolean {
        if (moments.isEmpty()) return false
        if (onScreen()) {
            show(Congrats.together(take()?.moments.orEmpty(), moments), goals, at, quiet)
        } else if (!quiet) {
            later(moments, goals, at)
        } else {
            return false
        }
        return true
    }

    /** Nobody can see [moments] now: the card, with its haptic – it names the last of them, where the day has got to –, and the moments when the watch is next looked at. */
    @Synchronized
    fun later(moments: List<Congrats.Moment>, goals: CongratsGoals, at: Long) {
        val all = Congrats.together(waiting?.moments.orEmpty(), moments)
        waiting = Waiting(all, goals, at, SystemClock.elapsedRealtime())
        if (!listening) {
            // The unlocking is told by the system's lock screen, an app of its own: only the system may send either
            val filter = IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_USER_PRESENT) }
            ContextCompat.registerReceiver(context, looked, filter, ContextCompat.RECEIVER_EXPORTED)
            listening = true
        }
        card(all.last(), goals, at)
    }

    private fun showWaiting() {
        // Off again, or locked: it goes on waiting
        if (!onScreen()) return
        val seen = take() ?: return
        // Reached too long ago to be news: the card on the list says it
        if (SystemClock.elapsedRealtime() - seen.since > WAIT_MS) return
        show(seen.moments, seen.goals, seen.at, quiet = false)
    }

    /** What waits, waiting no more. */
    @Synchronized
    private fun take(): Waiting? {
        val taken = waiting
        waiting = null
        if (listening) {
            context.unregisterReceiver(looked)
            listening = false
        }
        return taken
    }

    private fun show(moments: List<Congrats.Moment>, goals: CongratsGoals, at: Long, quiet: Boolean) {
        notifications.cancel(ID)
        context.startActivity(CongratsActivity.intent(context, moments, goals, at, quiet).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Whether a moment can be shown now: the screen is on and the watch isn't locked. */
    fun onScreen(): Boolean = power.isInteractive && !keyguard.isKeyguardLocked

    /** The card is taken off the list, and nothing waits to be shown: it is no longer so – everything was deleted, congratulations were turned off. */
    fun withdraw() {
        take()
        notifications.cancel(ID)
    }

    /** The notification for [moment]: in place of the card there was, if there was one. */
    private fun card(moment: Congrats.Moment, goals: CongratsGoals, at: Long) {
        val locale = context.resources.configuration.locales[0]
        Notices.channels(context, notifications)
        val time = DateFormat.getTimeFormat(context).format(Date(at))
        val target = target(context, moment, goals, locale)
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, HealthActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val zone = ZoneId.systemDefault()
        val midnight = Instant.ofEpochMilli(at).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val notification = Notification.Builder(context, Notices.CONGRATULATIONS)
            .setSmallIcon(icon(moment))
            .setLargeIcon(Notices.picture(context, icon(moment), context.getColor(color(moment))))
            .setContentTitle(context.getString(title(moment)))
            .setContentText(if (target == null) time else context.getString(R.string.value_join, target, time))
            .setWhen(at)
            .setShowWhen(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .setLocalOnly(true)
            .setAutoCancel(true)
            .setContentIntent(open)
            // A congratulation is for its day: gone with it
            .setTimeoutAfter((midnight - System.currentTimeMillis()).coerceAtLeast(MINUTE_MS))
            .build()
        notifications.notify(ID, notification)
    }

    companion object {
        private const val ID = 1
        private const val MINUTE_MS = 60_000L

        /** How long a moment waits for someone to look at the watch (the design's hour). */
        private const val WAIT_MS = 60 * MINUTE_MS
        private const val AFTER_WAKING_MS = 500L

        /** "Cel kroków osiągnięty", and the like. */
        fun title(moment: Congrats.Moment): Int = when (moment) {
            Congrats.Moment.STEPS -> R.string.congrats_steps
            Congrats.Moment.ENERGY -> R.string.congrats_energy
            Congrats.Moment.MOVE -> R.string.congrats_move
            Congrats.Moment.ALL -> R.string.congrats_all
        }

        /** The color of what [moment] is about; all three together have the hours', which close the day's ring. */
        fun color(moment: Congrats.Moment): Int = when (moment) {
            Congrats.Moment.STEPS -> R.color.health_steps
            Congrats.Moment.ENERGY -> R.color.health_energy
            Congrats.Moment.MOVE, Congrats.Moment.ALL -> R.color.health_move
        }

        fun icon(moment: Congrats.Moment): Int = when (moment) {
            Congrats.Moment.STEPS -> R.drawable.ic_footprint
            Congrats.Moment.ENERGY -> R.drawable.ic_local_fire_department
            Congrats.Moment.MOVE -> R.drawable.ic_directions_walk
            Congrats.Moment.ALL -> R.drawable.ic_celebration
        }

        /** The goal reached, written out: "8 000 kroków", "450 kcal", "10 godz."; null for all three, which name none. */
        fun target(context: Context, moment: Congrats.Moment, goals: CongratsGoals, locale: Locale): String? = when (moment) {
            Congrats.Moment.STEPS -> Format.together(context.resources.getQuantityString(R.plurals.count_steps, goals.steps, Format.number(goals.steps, locale)))
            Congrats.Moment.ENERGY -> Format.kcal(goals.energyKcal * Energy.CAL_PER_KCAL, locale, context.getString(R.string.unit_kcal))
            Congrats.Moment.MOVE -> Format.together(context.resources.getQuantityString(R.plurals.unit_hours, goals.hours, goals.hours))
            Congrats.Moment.ALL -> null
        }
    }
}
