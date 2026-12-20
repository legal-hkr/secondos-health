package sh.hnet.watch.health.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import sh.hnet.watch.health.data.Recorder
import sh.hnet.watch.health.steps.StepLedger
import java.time.Instant
import java.time.ZoneId

/** The time the screens show: the [minute] (minutes since 1970) in the watch's [zone]. */
data class Moment(val minute: Long, val zone: ZoneId) {
    /** The day it is: days since 1970, in the zone. */
    val day: Long get() = Recorder.dayOf(minute, zone)

    /** The time of day in hours, 0 to 24. */
    val hours: Float get() = Instant.ofEpochSecond(minute * 60).atZone(zone).let { it.hour + it.minute / 60f }

    companion object {
        fun now() = Moment(System.currentTimeMillis() / StepLedger.MINUTE_MS, ZoneId.systemDefault())
    }
}

/**
 * The minute it is, for as long as the screen is on: told again by the system's own tick each minute, when the clock
 * is set and when the zone changes – nothing of its own runs (design SPEC §1.3: nothing redraws while idle; §10: a
 * day that changes while a screen is open moves the screen on).
 */
@Composable
fun rememberMoment(): Moment {
    val context = LocalContext.current.applicationContext
    var moment by remember { mutableStateOf(Moment.now()) }
    LifecycleStartEffect(context) {
        moment = Moment.now()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                moment = Moment.now()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onStopOrDispose { context.unregisterReceiver(receiver) }
    }
    return moment
}
