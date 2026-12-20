package sh.hnet.watch.health.steps

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener2
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log

/**
 * The watch's step counter (LOGIKA §2, §4; measured: research/sensors.md): Android's standard one, read the way that
 * doesn't wake the processor – the sensor hub counts while the watch sleeps and hands its steps over in batches when
 * the watch is awake anyway, each with the moment it was made. It counts only while someone listens: this listens
 * from the app's start to its end.
 *
 * [onReadings] gets each batch on the sensor's own thread, in the order the steps were made.
 */
class StepSensor(
    context: Context,
    private val onReadings: (List<StepReading>) -> Unit,
    /**
     * The counter has handed over everything it held when it was asked (milliseconds after the watch's start): told
     * on the sensor's thread, after the readings themselves. For whoever must know that no step told of before then
     * is still on its way. The hub tells of a step about half a second after it is made: whoever counts to the
     * second allows for that.
     */
    private val onKnown: (Long) -> Unit = {},
) {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val thread = HandlerThread("health-steps")
    private val batch = ArrayList<StepReading>()

    // When each handing-over still under way was asked for, oldest first
    private val asked = ArrayDeque<Long>()

    private val listener = object : SensorEventListener2 {
        override fun onFlushCompleted(sensor: Sensor) {
            val at = synchronized(asked) { asked.removeFirstOrNull() } ?: return
            // First the batch this handing-over brought, then the word of it: both here, on the sensor's thread – a
            // posted batch could be put off behind the word by a step that comes right after (review)
            handler.removeCallbacks(deliver)
            deliver.run()
            onKnown(at)
        }

        override fun onSensorChanged(event: SensorEvent) {
            // The moment of the step: the event's own time, on the clock that runs while the watch sleeps
            batch += StepReading(event.values[0].toLong(), event.timestamp / 1_000_000)
            // The events of one batch come one after another without a pause: handed on once the queue is empty
            handler.removeCallbacks(deliver)
            handler.post(deliver)
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }
    private val handler: Handler by lazy {
        thread.start()
        Handler(thread.looper)
    }
    private var listening = false
    private val deliver = Runnable {
        if (batch.isNotEmpty()) {
            val readings = ArrayList(batch)
            batch.clear()
            onReadings(readings)
        }
    }

    /**
     * Starts listening, if it isn't listened to yet; false on a watch without the counter, or when it can't be
     * listened to now – it may be tried again (the permission may come later).
     */
    @Synchronized
    fun start(): Boolean {
        if (listening) return true
        // The one that doesn't wake the watch: steps wait in the hub's queue (measured: for up to a quarter of an hour)
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER, false) ?: run {
            Log.w(TAG, "No step counter")
            return false
        }
        listening = try {
            manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL, BATCH_US, handler)
        } catch (e: SecurityException) {
            // The permission isn't there: the system image grants it (secondos-vendor/apps/health)
            false
        }
        if (!listening) Log.w(TAG, "Step counter not listened to")
        return listening
    }

    /**
     * Has the hub hand over what it holds now – for whoever shows the steps as they are made, and for the measuring
     * of the step length; [onKnown] hears when it has. False when it can't be asked – nobody listens, or the counter doesn't take the request: nothing will be told.
     */
    @Synchronized
    fun flush(): Boolean {
        if (!listening) return false
        val at = SystemClock.elapsedRealtime()
        synchronized(asked) { asked.addLast(at) }
        if (manager?.flush(listener) == true) return true
        synchronized(asked) { asked.remove(at) }
        return false
    }

    private companion object {
        const val TAG = "StepSensor"

        /** How long steps may wait in the hub while the watch is awake: whoever needs them sooner – a screen that shows them, a measurement of the step length – asks for them. */
        const val BATCH_US = 5 * 60 * 1_000_000
    }
}
