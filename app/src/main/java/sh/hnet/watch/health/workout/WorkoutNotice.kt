package sh.hnet.watch.health.workout

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import sh.hnet.watch.health.R
import sh.hnet.watch.health.WorkoutActivity
import sh.hnet.watch.health.notice.Notices
import sh.hnet.watch.health.ui.Format

/**
 * The workout under way as an ongoing notification of Android's (launcher SPEC §3.7.7): the launcher pins it on its
 * list, shows by it that there is a workout, and leads back to it. Its time is a chronometer – whoever draws it counts
 * on by itself –, its text follows once a minute. It stirs nothing.
 */
class WorkoutNotice(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun show(session: Session) {
        val locale = context.resources.configuration.locales[0]
        val time = session.time(SystemClock.elapsedRealtime())
        val figures = session.figures
        val heart = figures.heart.takeIf { it > 0 }?.let { context.getString(R.string.notif_workout_heart, Format.number(it, locale)) }
        val distance = figures.distance.takeIf { session.kind.hasDistance && it > 0 }?.let { Format.together(Format.distance(it, locale)) }
        val text = when {
            session.halt != null -> context.getString(session.halt.label)
            heart != null && distance != null -> context.getString(R.string.notif_workout_heart_distance, heart, distance)
            else -> heart ?: distance?.let { context.getString(R.string.notif_workout_distance, it) }
        }
        Notices.channels(context, manager)
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, WorkoutActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.notify(
            ID,
            Notification.Builder(context, Notices.WORKOUT)
                .setSmallIcon(session.kind.icon)
                .setLargeIcon(Notices.picture(context, session.kind.icon, context.getColor(R.color.workout_accent)))
                // Standing, the time is part of the title; running, whoever draws the chronometer puts it there
                .setContentTitle(context.getString(session.kind.label).let { if (session.since == null) context.getString(R.string.notif_workout_title, it, Format.clock(time)) else it })
                .setContentText(text)
                .setCategory(CATEGORY)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setLocalOnly(true)
                .setWhen(System.currentTimeMillis() - time)
                .setShowWhen(true)
                .setUsesChronometer(session.since != null)
                .setContentIntent(open)
                .build(),
        )
    }

    fun cancel() = manager.cancel(ID)

    /** A workout of [kind] that lasted [time] has ended by itself: "Zakończono trening", "Trening siłowy, 52:30" (design SPEC §4.3, §4.6). It opens Trening, where the history is. */
    fun ended(kind: WorkoutKind, time: Long) {
        Notices.channels(context, manager)
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, WorkoutActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.notify(
            ENDED_ID,
            Notification.Builder(context, Notices.WORKOUT_ENDED)
                .setSmallIcon(kind.icon)
                .setLargeIcon(Notices.picture(context, kind.icon, context.getColor(R.color.workout_accent)))
                .setContentTitle(context.getString(R.string.notif_workout_ended))
                .setContentText(context.getString(R.string.notif_workout_title, context.getString(kind.label), Format.clock(time)))
                .setCategory(Notification.CATEGORY_STATUS)
                .setLocalOnly(true)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build(),
        )
    }

    private companion object {
        /** Others than the congratulations' card's. */
        const val ID = 3
        const val ENDED_ID = 4

        /** `Notification.CATEGORY_WORKOUT`, which Android names from version 12 on. */
        const val CATEGORY = "workout"
    }
}
