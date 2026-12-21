package sh.hnet.watch.health.congrats

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.text.format.DateFormat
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

/** The goals a day had when it reached them, as the congratulations name them: steps, kilocalories, hours. */
data class CongratsGoals(val steps: Int, val energyKcal: Int, val hours: Int) {
    constructor(day: Day) : this(day.goal, day.energyGoal, day.hoursGoal)
}

/**
 * Tells of goals reached (design SPEC §3.4, revision 5; LOGIKA §37, §40). With the screen on: the moment on screen
 * ([CongratsActivity]), over whatever is there – the owner's D128: a tap sends it away. With the screen off, or the
 * watch locked: a notification with a short haptic (the owner: congratulations are never silent), which the
 * launcher shows as it shows notifications – one card of Zdrowie on the list, which the next goal takes over
 * (D130), gone at midnight. Never both: what is told on screen takes an older card away with it, which would say
 * less than was just said. Nothing of what it tells is logged.
 */
class Congratulator(private val context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)

    /**
     * [moments] for goals a day has just reached – the day had [goals] –, reached at [at] (ms since the epoch).
     * [quiet]: it is the night Zdrowie keeps quiet in ([Night]) – the moment is still shown to whoever looks at the
     * watch, but no notification is posted: nothing stirs, and nothing waits for the morning. False when nothing was
     * told: there was nothing to tell, or it was kept quiet.
     */
    fun congratulate(moments: List<Congrats.Moment>, goals: CongratsGoals, at: Long, quiet: Boolean): Boolean {
        if (moments.isEmpty()) return false
        if (onScreen()) {
            withdraw()
            context.startActivity(CongratsActivity.intent(context, moments, goals, at, quiet).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else if (!quiet) {
            // The last of them: the card says where the day has got to
            card(moments.last(), goals, at)
        } else {
            return false
        }
        return true
    }

    /** Whether a moment can be shown now: the screen is on and the watch isn't locked. */
    fun onScreen(): Boolean = power.isInteractive && !keyguard.isKeyguardLocked

    /** The card is taken off the list: what it says is no longer so – everything was deleted, congratulations were turned off –, or was just said on screen. */
    fun withdraw() {
        notifications.cancel(ID)
    }

    /** The notification for [moment]: in place of the card there was, if there was one. */
    fun card(moment: Congrats.Moment, goals: CongratsGoals, at: Long) {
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
