package sh.hnet.watch.health.notice

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator

/**
 * One short stir of the watch, for what is said on the whole screen only and has no notification to stir with: as
 * long as that of Zdrowie's notifications, and as strong as notifications are set to be in Settings – or none, if
 * that is what is set.
 */
object Stir {
    fun once(context: Context) = stir(context, Notices.STIR_MS)

    /** Longer: the countdown is over, the workout runs (design SPEC §4.1). */
    fun long(context: Context) = stir(context, LONG_MS)

    private const val LONG_MS = 400L

    private fun stir(context: Context, ms: Long) {
        val vibrator = context.getSystemService(Vibrator::class.java) ?: return
        // A pattern of one stir, as a notification's, not a one-shot: Android 11 keeps the watch awake until a pattern
        // is over, but not for a one-shot – a watch that fell asleep meanwhile went on stirring until it next woke
        val effect = VibrationEffect.createWaveform(longArrayOf(0, ms), -1)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_NOTIFICATION))
        } else {
            // Android 11 (SecondOS on the Summit 3) is told what a vibration is for in audio's words only
            @Suppress("DEPRECATION")
            vibrator.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build())
        }
    }
}
