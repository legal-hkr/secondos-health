package sh.hnet.watch.health.notice

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Icon
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.core.graphics.createBitmap
import sh.hnet.watch.health.R

/**
 * What Zdrowie's notifications share (design SPEC §3.4 and §3.4a, revision 5): the channels, and the picture a notification
 * carries – the symbol of what it is about, in its measure's color, which the launcher shows in place of the app's
 * icon.
 */
object Notices {
    /** "Gratulacje": a goal reached while the screen was off. */
    const val CONGRATULATIONS = "congratulations"

    /** "Przypomnienia o ruchu": the reminder at ten to the hour, and the congratulation on the hour that then counts (SPEC §3.4a). */
    const val MOVE_REMINDERS = "move_reminders"

    /**
     * The channels as they are to be: made again whenever something is posted – their names follow the language.
     * Default importance, so that the launcher shows them as it shows notifications, and one short stir instead of
     * the system's own, longer pattern: "a short haptic" (SPEC §3.4). The watch has nothing to sound with. What a
     * channel is made with stays: importance and vibration are the user's to change from then on, not the app's.
     */
    fun channels(context: Context, manager: NotificationManager) {
        for ((id, name) in listOf(CONGRATULATIONS to R.string.channel_congrats, MOVE_REMINDERS to R.string.channel_move_reminders)) {
            manager.createNotificationChannel(
                NotificationChannel(id, context.getString(name), NotificationManager.IMPORTANCE_DEFAULT).apply {
                    enableVibration(true)
                    vibrationPattern = SHORT
                    setSound(null, null)
                },
            )
        }
        // What congratulations were first posted on, silent, while they were called praise (image secondos-99). Asked
        // for first: deleting writes the system's notification settings anew every time, also for a channel long gone
        if (manager.getNotificationChannel(LEGACY) != null) manager.deleteNotificationChannel(LEGACY)
    }

    /**
     * [symbol] in [color] as a notification's large icon; on a disc of [disc] when one is given. Drawn here: an icon
     * of a resource can't be given a color of its own.
     */
    fun picture(context: Context, @DrawableRes symbol: Int, @ColorInt color: Int, @ColorInt disc: Int? = null): Icon {
        val side = (PICTURE_DP * context.resources.displayMetrics.density).toInt()
        val bitmap = createBitmap(side, side)
        val canvas = Canvas(bitmap)
        if (disc != null) canvas.drawCircle(side / 2f, side / 2f, side / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = disc })
        // On a disc the symbol takes its middle; alone it keeps clear of the round edge the launcher cuts pictures to
        val inset = (side * if (disc != null) ON_DISC else ALONE).toInt()
        context.getDrawable(symbol)?.mutate()?.apply {
            setTint(color)
            setBounds(inset, inset, side - inset, side - inset)
            draw(canvas)
        }
        return Icon.createWithBitmap(bitmap)
    }

    private const val LEGACY = "praise"
    /** One stir of a tenth of a second. A channel keeps what it was made with: another length takes another channel. */
    private val SHORT = longArrayOf(0, 100)
    private const val PICTURE_DP = 48
    private const val ON_DISC = 0.22f
    private const val ALONE = 0.08f
}
