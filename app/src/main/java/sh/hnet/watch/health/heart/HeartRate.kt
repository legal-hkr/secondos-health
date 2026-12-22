package sh.hnet.watch.health.heart

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.io.PrintWriter
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import sh.hnet.watch.health.HealthApplication
import sh.hnet.watch.health.data.Heart
import sh.hnet.watch.health.data.Recorder
import sh.hnet.watch.health.move.Wrist
import sh.hnet.watch.health.steps.StepLedger

/**
 * The heart rate, now and then (design SPEC §3.6; LOGIKA §43): every so often by an alarm, and when someone asks. The
 * optical sensor is on for one measurement – half a minute, [LIMIT_MS] at most – and off again; it never runs on.
 * One measurement at a time: someone asking takes the place of the watch's own.
 *
 * Nothing of what is measured is logged; [dump] tells how measuring went, and values only when asked for them.
 */
class HeartRate(private val app: HealthApplication, private val store: HealthApplication.Store, private val wrist: Wrist) {
    private val alarms = app.getSystemService(AlarmManager::class.java)
    private val power = app.getSystemService(PowerManager::class.java)
    private val sensors = app.getSystemService(SensorManager::class.java)
    private val one = Mutex()

    /** Writing a measurement down and deleting them all don't cross. */
    private val writing = Mutex()
    private var forgottenAt = Long.MIN_VALUE

    /** The watch's own measurement under way, if there is one. */
    @Volatile private var own: Job? = null

    /** How the last measurement went, for [dump]: when, whose, what kind of end, after how long. */
    @Volatile private var last = "none since the app's start"

    private val alarm: PendingIntent = PendingIntent.getBroadcast(app, 0, Intent(app, HeartAlarmReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** The watch's clock or zone was set: the next time is another moment now. */
    private val clock = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = schedule()
    }

    /** From the storage's opening on, for as long as the process lives. */
    fun start() {
        app.registerReceiver(clock, IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        })
        app.scope.launch { store.values.map { it.heartInterval }.distinctUntilChanged().collect { schedule() } }
    }

    /** The alarm: the watch measures by itself, unless it is off the wrist or saves its battery. It is kept awake until that is done. */
    fun onAlarm() {
        schedule()
        if (store.values.value.heartInterval == 0 || !wrist.worn || power.isPowerSaveMode) return
        val awake = awake()
        app.scope.launch {
            try {
                // Someone is measuring already: that one is written down too
                if (one.tryLock()) {
                    try {
                        // Only the one that measures: an alarm that came second must not take its place here (review)
                        own = coroutineContext.job
                        measure(demanded = false)
                    } finally {
                        one.unlock()
                    }
                }
            } finally {
                awake.release()
            }
        }
    }

    /**
     * Someone asks for their heart rate now. Cancelled with whoever asks: the sensor is off again at once. The watch is
     * kept awake until it is: put to sleep in the middle, the processor could otherwise stop before the sensor was
     * switched off, and leave it on until something woke the watch again (review).
     */
    suspend fun measureNow(): HeartResult {
        val awake = awake()
        try {
            own?.cancel()
            return one.withLock { measure(demanded = true) }
        } finally {
            awake.release()
        }
    }

    /**
     * Everything measured until [at] (elapsedRealtime) is about to be deleted: a measurement begun before that isn't
     * written after it. Called before the deletion: what was being written then is written, and deleted with the rest.
     */
    suspend fun forget(at: Long) = writing.withLock { forgottenAt = at }

    /** One measurement, written down when it gave a value. */
    private suspend fun measure(demanded: Boolean): HeartResult {
        val from = SystemClock.elapsedRealtime()
        val result = read(demanded)
        val took = (SystemClock.elapsedRealtime() - from) / 1000
        val end = when (result) {
            is HeartResult.Value -> "a value"
            HeartResult.NoContact -> "no contact"
            HeartResult.Unsteady -> "nothing steady"
        }
        last = "${if (demanded) "asked for" else "by itself"}, $end after $took s, at ${ZonedDateTime.now().toLocalTime().withNano(0)}"
        if (result is HeartResult.Value) {
            try {
                keep(result, from)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Heart rate not written: ${e.javaClass.simpleName}")
            }
        }
        return result
    }

    private suspend fun read(demanded: Boolean): HeartResult {
        val sensor = sensors?.getDefaultSensor(Sensor.TYPE_HEART_RATE)
        if (sensor == null || app.checkSelfPermission(Manifest.permission.BODY_SENSORS) != PackageManager.PERMISSION_GRANTED) return HeartResult.NoContact
        val measure = HeartMeasure()
        val readings = Channel<Pair<Float, Int>>(Channel.UNLIMITED)
        val from = SystemClock.elapsedRealtimeNanos()
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                // A sensor that tells of changes may begin with the last thing it knew: that is of another measurement
                if (event.timestamp >= from) readings.trySend(event.values[0] to event.accuracy)
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }
        try {
            if (!sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)) return HeartResult.NoContact
            return withTimeoutOrNull(LIMIT_MS) {
                var result: HeartResult? = null
                while (result == null) result = readings.receive().let { (bpm, accuracy) -> measure.take(bpm, accuracy) }
                result
            } ?: measure.timeUp(demanded)
        } finally {
            sensors.unregisterListener(listener)
        }
    }

    /**
     * Writes [value] down, of a measurement begun at [from] (elapsedRealtime), and whether it was taken at rest: with no
     * step in the last minutes, those still in the counter included, and no workout.
     */
    private suspend fun keep(value: HeartResult.Value, from: Long) {
        app.settle()
        val now = System.currentTimeMillis()
        val minute = now / StepLedger.MINUTE_MS
        val still = app.workouts?.underWay != true && store.database.steps().minutes(minute - HeartRule.STILL_MINUTES, minute + 1).none { it.steps > 0 || it.workoutSeconds > 0 }
        writing.withLock {
            if (from <= forgottenAt) return
            store.database.heart().add(Heart(now / 1000, value.bpm, still, value.steady), ZoneId.systemDefault(), Recorder.keptFrom(minute))
        }
    }

    /**
     * The highest heart rate of a workout, [bpm] at [at] (seconds since 1970), into its day: the day's highest is
     * that of its workouts too, which measure all the time and keep their readings themselves. [from]: when the
     * workout began (elapsedRealtime).
     */
    suspend fun keepHighest(at: Long, bpm: Int, from: Long) {
        writing.withLock {
            if (from <= forgottenAt) return
            store.database.heart().add(Heart(at, bpm, still = false), ZoneId.systemDefault(), Recorder.keptFrom(System.currentTimeMillis() / StepLedger.MINUTE_MS))
        }
    }

    /**
     * The alarm for the next measurement; none while the watch isn't to measure by itself. Within a few minutes of
     * its time, as suits the system: it can go with whatever else wakes the watch then.
     */
    private fun schedule() {
        alarms.cancel(alarm)
        val interval = store.values.value.heartInterval
        if (interval == 0) return
        alarms.setWindow(AlarmManager.RTC_WAKEUP, HeartRule.next(ZonedDateTime.now(), interval).toInstant().toEpochMilli(), WINDOW_MS, alarm)
    }

    private fun awake(): PowerManager.WakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SecondOSHealth:heart").apply {
        setReferenceCounted(false)
        acquire(LIMIT_MS + AFTER_MS)
    }

    fun dump(writer: PrintWriter) {
        val interval = store.values.value.heartInterval
        writer.println("Heart rate: ${if (interval == 0) "not measured by itself" else "every $interval min, next from ${HeartRule.next(ZonedDateTime.now(), interval).toLocalTime()}"}; permission ${app.checkSelfPermission(Manifest.permission.BODY_SENSORS) == PackageManager.PERMISSION_GRANTED}, worn ${wrist.worn}")
        writer.println("Last measurement: $last")
    }

    companion object {
        private const val TAG = "Health"

        /** How long a measurement may take: about twenty seconds of warming up, and room for a hand that moves. */
        private const val LIMIT_MS = 45_000L

        /** How long one usually takes, in seconds: the warming up and [HeartMeasure.READINGS] readings. */
        const val USUAL_S = 25

        /** What is kept awake after it: the step counter's word and the writing down. */
        private const val AFTER_MS = 10_000L
        private const val WINDOW_MS = 5 * 60_000L
    }
}

/** The alarm's end. Nothing before the watch was unlocked: what is measured goes into the user's storage. */
class HeartAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as HealthApplication).heartRate?.onAlarm()
    }
}
