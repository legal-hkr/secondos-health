package sh.hnet.watch.health.move

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

/**
 * Whether the watch is on a wrist: Android's own off-body sensor, in the variant that wakes the watch – as the
 * watch's lock asks for it (measured: research/sensors.md; the other variant would tell of a watch taken off only
 * when something else woke it) –, listened to from the app's start to its end. It tells only when that changes,
 * and once when it is first listened to. A watch without the sensor – an emulator – counts as worn.
 */
class Wrist(context: Context) {
    private val manager = context.getSystemService(SensorManager::class.java)

    /** False once the sensor has said the watch was taken off, until it says it is back. */
    @Volatile
    var worn = true
        private set

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            worn = event.values[0] != OFF_BODY
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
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
