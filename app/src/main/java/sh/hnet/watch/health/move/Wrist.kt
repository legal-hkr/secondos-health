package sh.hnet.watch.health.move

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock

/**
 * Whether the watch is on a wrist: Android's own off-body sensor, in the variant that wakes the watch – as the
 * watch's lock asks for it (measured: research/sensors.md; the other variant would tell of a watch taken off only
 * when something else woke it) –, listened to from the app's start to its end. It tells only when that changes,
 * and once when it is first listened to. A watch without the sensor – an emulator – counts as worn, and so does any
 * until the sensor has said its first word ([heard]).
 */
class Wrist(context: Context) {
    private val manager = context.getSystemService(SensorManager::class.java)

    /** False once the sensor has said the watch was taken off, until it says it is back. */
    @Volatile
    var worn = true
        private set

    @Volatile
    var heard = false
        private set

    /**
     * Told on the main thread, the watch awake for as long as that takes, that the watch was put on or taken off –
     * and when (elapsedRealtime) –, and how it is when that is first known: for the workout under way.
     */
    @Volatile
    var changed: (worn: Boolean, at: Long) -> Unit = { _, _ -> }

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) = tell(event.values[0] != OFF_BODY, event.timestamp / 1_000_000)

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }

    private fun tell(worn: Boolean, at: Long) {
        if (heard && worn == this.worn) return
        // The first word says how it is now, not when that began
        val since = if (heard) at else SystemClock.elapsedRealtime()
        heard = true
        this.worn = worn
        changed(worn, since)
    }

    fun start() {
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT, true) ?: return
        manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
    }

    private companion object {
        /** The sensor's value for "not on a body"; on one it is 1. */
        const val OFF_BODY = 0f
    }
}
