package sh.hnet.watch.health.calibration

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import sh.hnet.watch.health.data.Recorder
import sh.hnet.watch.health.profile.Profile
import sh.hnet.watch.health.profile.ProfileValues
import sh.hnet.watch.health.steps.StepLedger
import sh.hnet.watch.health.steps.StepReading
import java.io.PrintWriter
import java.time.ZoneId
import java.util.concurrent.Executor

/**
 * Keeps the step length measured (LOGIKA §5, §23; SPEC §3.5; owner's rules of 19 and 20 Dec 2026). Two ways:
 *
 * - **For free**, whenever the positioning runs anyway – a workout, another app: the watch hears from the system that
 *   the satellites' receiver has started, listens to what it finds for whoever asked (the passive provider) until it
 *   stops, and measures the walk in that stretch. Taken whenever it comes, once a day at most.
 * - **By itself, seldom**: while there are fewer than [FIRST_MEASUREMENTS] measurements, or the last is older than
 *   [STALE_DAYS] – once a day at most,
 *   once a steady walk is seen in the steps, with the battery at [BATTERY_PERCENT] or more, not saving power and not
 *   on the charger. GPS is on for [FIX_WAIT_MS] at most without a position, and for [MEASURE_MS] at most from the
 *   first one – less if three steady minutes come sooner. An attempt that found nothing was still that day's.
 *
 * Only while "automatic" is the step length chosen, Location is on and the app may use it. Positions are listened to only
 * while the receiver runs: the app isn't one that "uses location" the rest of the time. Of a position it reads the
 * speed, its time and how exact it was: where the watch is isn't read, kept, sent or logged – nor is anything
 * measured ever logged.
 *
 * One job does everything, in the order things come ([run]); the rest of the app only hands it steps and reads
 * [calibrating] and [locationOn]. Nothing runs on a timer but an attempt of its own.
 */
class StrideCalibrator(
    private val context: Context,
    private val scope: CoroutineScope,
    private val profile: Profile,
    private val values: StateFlow<ProfileValues>,
    /** Has the step counter hand over what it holds ([stepsKnown] hears when it has); false if it can't be asked. */
    private val flushSteps: () -> Boolean,
) {
    private val locations = context.getSystemService(LocationManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)

    private sealed interface Event
    private class Steps(val readings: List<StepReading>) : Event
    private class Known(val until: Long) : Event
    private class Speed(val sample: SpeedSample) : Event

    /** The satellites' receiver has started, or stopped: for anyone. */
    private data object Started : Event
    private data object Stopped : Event

    /** The receiver has said something while nothing was listened to: it runs, though its start wasn't heard. */
    private data object Seen : Event

    /** The choice of "automatic" or Location may have changed. */
    private data object Changed : Event
    private data object Tick : Event
    private val events = Channel<Event>(Channel.UNLIMITED)

    private val attempting = MutableStateFlow(false)

    /** The watch has turned GPS on to measure: the step length's line says "Kalibracja…" (SPEC §3.5 – the only sign of it on that page). */
    val calibrating: StateFlow<Boolean> = attempting.asStateFlow()

    private val located = MutableStateFlow(false)

    /** Location is on and the app may use it: else "automatic" can measure nothing, and says so. */
    val locationOn: StateFlow<Boolean> = located.asStateFlow()

    private val direct = Executor { it.run() }

    // Whether the receiver runs: from the system, without asking for a single position
    private val receiver = object : GnssStatus.Callback() {
        override fun onStarted() {
            aliveAt = SystemClock.elapsedRealtime()
            events.trySend(Started)
        }

        override fun onStopped() {
            events.trySend(Stopped)
        }

        // A word a second while the receiver runs: it is alive. And where nothing is listened to, it shows a receiver
        // whose start wasn't heard – it ran already when this began to hear, or its start got lost
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            aliveAt = SystemClock.elapsedRealtime()
            if (!hearing) events.trySend(Seen)
        }
    }

    // What the positioning finds, for whoever asked: the speed of a satellite fix and nothing else of it
    private val passive = LocationListener { location ->
        if (location.provider == LocationManager.GPS_PROVIDER && location.hasSpeed() && location.hasAccuracy()) {
            events.trySend(Speed(SpeedSample(location.elapsedRealtimeNanos / 1_000_000, location.speed, location.accuracy)))
        }
    }

    // The watch's own request only makes the positioning run: what it finds comes through [passive], as everyone's does
    private val own = LocationListener { }

    /** An attempt of the watch's own: GPS is on until [until] at the latest; [fixed]: a position has come. */
    private class Attempt(var until: Long, val lock: PowerManager.WakeLock, var fixed: Boolean = false)

    // The job's own, touched by nothing else – but [hearing], which the receiver's callback reads, and [aliveAt],
    // which it writes: when the receiver last said anything
    private val measure = StrideMeasure()
    private var standingBy = false
    @Volatile private var hearing = false
    @Volatile private var aliveAt = 0L
    private var attempt: Attempt? = null
    private var ticker: Job? = null

    // The stretch under way, or just over: when its last speed came (on this watch's clock, not the fix's own)
    private var lastSpeedAt = Long.MIN_VALUE

    // The receiver has stopped and the stretch waits to be measured: for the steps made in it to have all come –
    // those the counter held when it was asked, at [closingSince]
    private var closing = false
    private var closingSince = 0L

    // When the receiver was last heard to stop, 0 before any (the watch's clock since its start is never below it,
    // and can be subtracted from): a word of it that comes right after is an echo, not a new start
    private var stoppedAt = 0L

    // The days (since 1970) of the last result taken and the last attempt made, as this job knows them: what is
    // written reaches [values] a moment later
    private var takenDay = Long.MIN_VALUE
    private var attemptedDay = Long.MIN_VALUE

    // For the diagnostic dump: read on another thread
    @Volatile private var state = "not started"
    @Volatile private var lastVerdicts: Map<Verdict, Int> = emptyMap()
    @Volatile private var kept = 0

    /** The counter's readings, as they come: they tell when a walk is under way, and they are what a measurement counts. */
    fun steps(readings: List<StepReading>) {
        events.trySend(Steps(readings))
    }

    /** The counter has handed over everything it held at [until] (milliseconds after the watch's start). */
    fun stepsKnown(until: Long) {
        events.trySend(Known(until))
    }

    /**
     * Does the calibrating, for as long as the process lives. What goes wrong with one thing doesn't end it; and
     * however it ends, GPS is asked for no longer, nothing is listened to and nothing ticks.
     */
    suspend fun run() {
        val changes = scope.launch { values.map { it.autoCalibration }.distinctUntilChanged().collect { events.trySend(Changed) } }
        val mode = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                events.trySend(Changed)
            }
        }
        ContextCompat.registerReceiver(context, mode, IntentFilter(LocationManager.MODE_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            events.trySend(Changed)
            while (true) {
                val event = events.receive()
                try {
                    handle(event)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // What went wrong, never what was measured
                    Log.w(TAG, "Calibration: ${e.javaClass.simpleName}")
                }
            }
        } finally {
            try {
                changes.cancel()
                context.unregisterReceiver(mode)
            } finally {
                standDown()
            }
        }
    }

    private suspend fun handle(event: Event) {
        val now = SystemClock.elapsedRealtime()
        when (event) {
            Changed -> standBy()
            Started -> if (standingBy && !hearing) hear()
            // Its last words may come after the word that it stopped: those are no new start
            Seen -> if (standingBy && !hearing && now - stoppedAt > ECHO_MS) hear()
            Stopped -> if (hearing) stopped(now)
            is Speed -> if (hearing) {
                measure.speed(event.sample)
                lastSpeedAt = now
                aliveAt = now
                kept = measure.speedCount
                // From the first position an attempt has its minutes to measure in
                attempt?.let {
                    if (!it.fixed) {
                        it.fixed = true
                        it.until = minOf(it.until, now) + MEASURE_MS
                    }
                }
            }
            is Steps -> {
                measure.steps(event.readings)
                known(now, event.readings.lastOrNull()?.elapsed ?: Long.MIN_VALUE)
            }
            is Known -> {
                measure.stepsKnown(event.until - TOLD_MS)
                known(now, event.until)
            }
            Tick -> {
                val running = attempt
                when {
                    running == null -> tick(on = false)
                    // The time is up when it is up: before anything else is tried
                    now >= running.until -> {
                        endAttempt()
                        take(measure.outcome())
                    }
                    silent(now) -> stopped(now)
                    // The steps as they are made; a counter that can't be asked has nothing to measure by
                    else -> if (!flushSteps()) endAttempt()
                }
            }
        }
    }

    /**
     * Nothing of the receiver for a while, though it is listened to: it has stopped, and its word of that never came.
     * Not an attempt still waiting for its first position: that has its own time to wait, and a receiver that finds
     * nothing need not say anything.
     */
    private fun silent(now: Long): Boolean = hearing && now - aliveAt > SILENT_MS && attempt?.fixed != false

    /**
     * The receiver has stopped – it said so, or it has gone silent: the stretch is over, and an attempt of the
     * watch's own with it. It is measured once its steps have all come.
     */
    private suspend fun stopped(now: Long) {
        locations.removeUpdates(passive)
        hearing = false
        stoppedAt = now
        endAttempt()
        if (lastSpeedAt == Long.MIN_VALUE) {
            state = "standing by"
        } else {
            closing = true
            closingSince = now
            state = "waiting for the last steps"
            if (!flushSteps()) close()
        }
    }

    /** The steps made until [until] are known to have come: what waited for them goes on. */
    private suspend fun known(now: Long, until: Long) {
        when {
            silent(now) -> stopped(now)
            closing -> if (until >= closingSince) close()
            attempt != null -> {
                val outcome = measure.outcome()
                lastVerdicts = outcome.verdicts
                // Three steady minutes are enough to turn GPS off again
                if (outcome.strideMm != null) {
                    endAttempt()
                    take(outcome)
                }
            }
            standingBy && !hearing -> attemptIfDue()
        }
    }

    /** Begins to hear when the receiver runs, or stops: as the switch and Location have it now – and the permission, looked at on those occasions. */
    private fun standBy() {
        located.value = locationUsable()
        val wanted = values.value.autoCalibration && located.value
        if (wanted && !standingBy) {
            // Checked in [locationUsable] already; said again where the linter looks for it
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
            locations.registerGnssStatusCallback(direct, receiver)
            standingBy = true
            state = "standing by"
        } else if (!wanted) {
            standDown()
        }
    }

    /** Lets go of everything: nothing is heard, listened to or asked for, and what was being measured is dropped. */
    private fun standDown() {
        try {
            endAttempt()
        } finally {
            if (hearing) locations.removeUpdates(passive)
            hearing = false
            if (standingBy) locations.unregisterGnssStatusCallback(receiver)
            standingBy = false
            measure.endStretch()
            lastSpeedAt = Long.MIN_VALUE
            closing = false
            stoppedAt = 0L
            kept = 0
            tick(on = false)
            state = "off"
        }
    }

    /** The receiver runs: its positions are listened to. A stretch still waiting for its steps is measured as it is. */
    private suspend fun hear() {
        if (closing) close()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        locations.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 0L, 0f, direct, passive)
        aliveAt = SystemClock.elapsedRealtime()
        hearing = true
        if (attempt == null) state = "listening"
    }

    /** The stretch that is over: measured as a whole, and forgotten. */
    private suspend fun close() {
        closing = false
        val ended = lastSpeedAt
        lastSpeedAt = Long.MIN_VALUE
        val outcome = measure.outcome()
        measure.endStretch()
        kept = 0
        if (!hearing && attempt == null) state = "standing by"
        // Dated by when the stretch ended: this may be done long after, once the watch is awake again
        take(outcome, dayOf(ended))
    }

    /** Turns GPS on to measure, if it is time for it and a steady walk is under way. */
    private suspend fun attemptIfDue() {
        val now = SystemClock.elapsedRealtime()
        val known = values.value
        val today = dayOf(now)
        // Until there are a few, a measurement is wanted every day: one alone can be well off (owner's D116)
        val stale = known.measurements < FIRST_MEASUREMENTS || today - known.measuredStrideDay > STALE_DAYS
        if (!stale || takenDay == today || attemptedDay == today || known.attemptDay == today) return
        if (!measure.walkingSteadily(now) || !powerAllows()) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        // Today's attempt, whatever comes of it: written before GPS goes on, so that nothing can turn it on twice
        attemptedDay = today
        profile.setAttemptDay(today)
        // Its minutes begin with its own first position, whatever was kept before
        measure.endStretch()
        // The lock keeps this job's clock running for as long as an attempt may last, and lets go by itself after
        val lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "health:calibration")
        lock.acquire(FIX_WAIT_MS + MEASURE_MS + LOCK_MARGIN_MS)
        try {
            locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, FIX_MS, 0f, direct, own)
        } catch (e: Exception) {
            // GPS didn't go on: nothing is held for it
            if (lock.isHeld) lock.release()
            throw e
        }
        attempt = Attempt(until = now + FIX_WAIT_MS, lock = lock)
        attempting.value = true
        state = "measuring by itself"
        tick(on = true)
        // The receiver is being started by this very request: its positions are listened to without waiting for its word
        if (!hearing) hear()
    }

    /** Ends the watch's own attempt, if one runs: GPS is asked for no longer, the lock is let go, the clock stops. */
    private fun endAttempt() {
        val running = attempt ?: return
        attempt = null
        try {
            locations.removeUpdates(own)
        } finally {
            if (running.lock.isHeld) running.lock.release()
            attempting.value = false
            tick(on = false)
            state = if (hearing) "listening" else if (standingBy) "standing by" else "off"
        }
    }

    /** A measurement's result: written down, once a day at most. */
    private suspend fun take(outcome: Outcome, day: Long = dayOf(SystemClock.elapsedRealtime())) {
        lastVerdicts = outcome.verdicts
        val stride = outcome.strideMm ?: return
        val known = values.value
        if (takenDay == day || (known.measuredStrideMm != 0 && known.measuredStrideDay == day)) return
        profile.addMeasuredStride(stride, day)
        takenDay = day
    }

    /** The clock of an attempt: a tick every few seconds while one runs, none otherwise. */
    private fun tick(on: Boolean) {
        if (on == (ticker != null)) return
        ticker?.cancel()
        ticker = if (on) {
            scope.launch {
                while (true) {
                    delay(TICK_MS)
                    events.trySend(Tick)
                }
            }
        } else {
            null
        }
    }

    private fun locationUsable(): Boolean =
        locations.isLocationEnabled && ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** The battery at [BATTERY_PERCENT] or more (owner's D111), not on the charger, the watch not saving power. */
    private fun powerAllows(): Boolean {
        if (power.isPowerSaveMode) return false
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0 || battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) return false
        return level * 100 >= BATTERY_PERCENT * scale
    }

    /** The day (days since 1970, the watch's zone) of the moment [elapsed] milliseconds after the watch's start. */
    private fun dayOf(elapsed: Long): Long {
        val at = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - elapsed)
        return Recorder.dayOf(Math.floorDiv(at, StepLedger.MINUTE_MS), ZoneId.systemDefault())
    }

    /** For `dumpsys`: the state; with [numbers], what is set and how the last measurement's minutes were judged – counts, never a position. */
    fun dump(writer: PrintWriter, numbers: Boolean) {
        writer.println("Calibration: $state")
        if (!numbers) return
        val known = values.value
        writer.println("Calibration: automatic ${known.autoCalibration}, location ${located.value}; measured ${known.measuredStrideMm} mm (${known.measurements} measurements) on day ${known.measuredStrideDay}; own attempt last on day ${known.attemptDay}; today is day ${dayOf(SystemClock.elapsedRealtime())}")
        writer.println("Calibration: speeds kept $kept; minutes of the last measurement ${lastVerdicts.entries.sortedBy { it.key }.joinToString { "${it.key} ${it.value}" }.ifEmpty { "none" }}")
    }

    private companion object {
        const val TAG = "Health"

        /** How old the last measurement must be for the watch to measure by itself (owner: two weeks). */
        const val STALE_DAYS = 14L

        /**
         * How many measurements are gathered day after day before that: on the owner's recorded walk single
         * three-minute measurements ranged from 821 to 908 mm around the whole walk's 843 (owner's D116).
         */
        const val FIRST_MEASUREMENTS = 3

        /** The battery's least for an attempt by itself (owner's D111). */
        const val BATTERY_PERCENT = 20

        /** How long an attempt waits for its first position (measured: 85 s outdoors, without assistance). */
        const val FIX_WAIT_MS = 2 * 60_000L

        /**
         * How long an attempt measures from its first position: a minute more than the three it needs – with none to
         * spare, half the attempts replayed over a recorded walk found nothing, one minute of three failing (review).
         */
        const val MEASURE_MS = 4 * 60_000L
        const val LOCK_MARGIN_MS = 30_000L

        /** A position a second, as the measurement expects them. */
        const val FIX_MS = 1_000L

        /** How often, during an attempt, the steps are asked for and the time is looked at. */
        const val TICK_MS = 4_000L

        /**
         * How long a receiver that is listened to may say nothing – no word of its satellites, which comes each
         * second, and no position – before it is taken to have stopped: its word of stopping can get lost (review).
         * Looked at when steps come and at an attempt's ticks: nothing runs for it.
         */
        const val SILENT_MS = 30_000L

        /** How long after the receiver stopped its words are still echoes of the stretch that ended. */
        const val ECHO_MS = 5_000L

        /** How long after a step is made the counter tells of it, at most (measured: about half a second). */
        const val TOLD_MS = 1_000L
    }
}
