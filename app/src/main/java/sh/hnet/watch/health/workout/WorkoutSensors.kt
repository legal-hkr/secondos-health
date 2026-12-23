package sh.hnet.watch.health.workout

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorEventListener2
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.concurrent.Executor

/**
 * What a workout of [kind] listens to, from its countdown to its end: the heart rate, one reading a second; GPS, for
 * the kinds that have a way of their own; and LifeQ's changes of height, for those that climb. (The steps come from
 * the app's own step counter.) All in the variants that don't wake the watch: asleep, the sensors' hub keeps up to
 * ten thousand readings, each with its time. GPS is turned on and off apart from the rest ([positions]), and in a long
 * pause something else wakes the watch once there is movement ([lookOut]).
 *
 * [onEvent] gets them on a thread of their own, or whichever the positioning has; [onMoved] is called on that thread
 * too, the watch awake for as long as the call takes.
 */
internal class WorkoutSensors(
    private val context: Context,
    private val kind: WorkoutKind,
    private val onMoved: () -> Unit,
    private val onEvent: (Workouts.Event) -> Unit,
) {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val locations = context.getSystemService(LocationManager::class.java)
    private val thread = HandlerThread("health-workout")
    private val direct = Executor { it.run() }
    private var from = 0L

    private val readings = object : SensorEventListener2 {
        override fun onSensorChanged(event: SensorEvent) {
            val at = event.timestamp / 1_000_000
            // A sensor may begin with the last thing it knew: that was before this workout
            if (at < from) return
            if (event.sensor.type == Sensor.TYPE_HEART_RATE) {
                onEvent(Workouts.Event.Heart(at, event.values[0], event.accuracy))
            } else {
                onEvent(Workouts.Event.Climb(at, event.values[0]))
            }
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit

        override fun onFlushCompleted(sensor: Sensor) {
            val known = synchronized(asked) {
                val at = asked[sensor.stringType]?.removeFirstOrNull() ?: return
                // Said once all of them have answered that asking
                if (asked.values.any { waiting -> waiting.any { it <= at } }) return
                at
            }
            onEvent(Workouts.Event.Known(known))
        }
    }

    /** By sensor: when it was asked for what it held and hasn't answered yet, the oldest first. */
    private val asked = HashMap<String, ArrayDeque<Long>>()

    private val positioned = LocationListener { location ->
        if (location.hasAccuracy() && location.hasSpeed()) {
            onEvent(
                Workouts.Event.At(
                    Fix(
                        at = location.elapsedRealtimeNanos / 1_000_000,
                        latitude = location.latitude,
                        longitude = location.longitude,
                        altitude = if (location.hasAltitude()) location.altitude else null,
                        accuracy = location.accuracy,
                        speed = location.speed,
                    ),
                ),
            )
        }
    }

    private val handler by lazy {
        thread.start()
        Handler(thread.looper)
    }

    /** Whether GPS is on for this workout. */
    var positioning = false
        private set

    fun start() {
        from = SystemClock.elapsedRealtime()
        if (granted(Manifest.permission.BODY_SENSORS)) {
            sensors?.getDefaultSensor(Sensor.TYPE_HEART_RATE, false)?.let { listen(it, 0, handler) }
        }
        if (kind.climbs) {
            sensors?.getSensorList(Sensor.TYPE_ALL)?.firstOrNull { it.stringType == ELEVATION && !it.isWakeUpSensor }
                ?.let { listen(it, CLIMB_LATENCY_US, handler) }
        }
    }

    /** Turns GPS on or off, for a kind that uses it. */
    fun positions(on: Boolean) {
        if (!kind.gps || on == positioning) return
        if (!on) {
            positioning = false
            locations.removeUpdates(positioned)
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            try {
                locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, FIX_MS, 0f, direct, positioned)
                positioning = true
            } catch (e: Exception) {
                // No receiver on this watch: the way comes from the steps
                Log.w(TAG, "No positions: ${e.javaClass.simpleName}")
            }
        }
    }

    private var lookingOut = false

    /** Steps wake the watch: only while [lookOut] waits for them. */
    private val stepped = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            // The counter begins with where it stands: that is no step, whatever time it bears
            val count = event.values[0]
            val before = stood
            stood = count
            if (before != null && count > before) onMoved()
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }
    @Volatile private var stood: Float? = null

    /** The watch was moved for some seconds: said once for each time it is asked for. */
    private val stirred = object : TriggerEventListener() {
        override fun onTrigger(event: TriggerEvent) {
            lookingOut = false
            onMoved()
        }
    }

    /**
     * While [on] whoever begins to walk – or, carried by something, to move at all – wakes the watch: in a pause it
     * made by itself, once GPS is off and nothing else keeps it awake.
     */
    fun lookOut(on: Boolean) {
        if (on == lookingOut) return
        lookingOut = on
        if (kind.motion == Motion.ON_FOOT) {
            if (!on) {
                sensors?.unregisterListener(stepped)
                return
            }
            stood = null
            sensors?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER, true)?.let { sensors.registerListener(stepped, it, SensorManager.SENSOR_DELAY_NORMAL, STEPS_LATENCY_US, handler) }
        } else {
            val sensor = sensors?.getDefaultSensor(Sensor.TYPE_MOTION_DETECT, true) ?: return
            if (on) sensors.requestTriggerSensor(stirred, sensor) else sensors.cancelTriggerSensor(stirred, sensor)
        }
    }

    private fun listen(sensor: Sensor, latencyUs: Int, handler: Handler) {
        if (sensors.registerListener(readings, sensor, SensorManager.SENSOR_DELAY_NORMAL, latencyUs, handler)) synchronized(asked) { asked[sensor.stringType] = ArrayDeque() }
    }

    /** Whether positions can be had at all: Location is on in Settings. */
    val locationOn: Boolean get() = !kind.gps || locations.isLocationEnabled

    /** Has the sensors' hub hand over what it holds; [Workouts.Event.Known] says when it has. False when there is nothing to wait for. */
    fun flush(): Boolean {
        val at = SystemClock.elapsedRealtime()
        synchronized(asked) {
            if (asked.isEmpty()) return false
            asked.values.forEach { it.addLast(at) }
        }
        if (sensors.flush(readings)) return true
        synchronized(asked) { asked.values.forEach { it.remove(at) } }
        return false
    }

    fun stop() {
        sensors?.unregisterListener(readings)
        lookOut(false)
        positions(false)
        thread.quitSafely()
    }

    private fun granted(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val TAG = "Health"

        /** LifeQ's changes of height in metres, one a second; the raw barometer jumps by metres whenever the watch is touched (measured: research/sensors.md). */
        const val ELEVATION = "com.lifeq.wear.sensor.delta_elevation"
        const val CLIMB_LATENCY_US = 5_000_000

        /** Steps that are to wake the watch wait for so long, to come together. */
        const val STEPS_LATENCY_US = 3_000_000

        /** A position a second. */
        const val FIX_MS = 1_000L
    }
}
