package sh.hnet.watch.health.workout

import android.app.AlarmManager
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.io.PrintWriter
import java.time.Year
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import sh.hnet.watch.health.HealthApplication
import sh.hnet.watch.health.data.Workout
import sh.hnet.watch.health.data.WorkoutHeart
import sh.hnet.watch.health.data.WorkoutPause
import sh.hnet.watch.health.data.WorkoutPosition
import sh.hnet.watch.health.notice.Stir
import sh.hnet.watch.health.profile.ProfileNumber
import sh.hnet.watch.health.profile.ProfileValues
import sh.hnet.watch.health.profile.Sex
import sh.hnet.watch.health.steps.StepReading

/** Where a workout stands: counted down to, running, paused by its owner, or over – and still to be gone on with for a moment (design SPEC §4.6). */
enum class Phase { COUNTDOWN, RUNNING, PAUSED, ENDED }

/**
 * The workout under way, for the screens. [count]: the countdown's number; [id]: its row in the database, 0 before it
 * began; [start]: when it began, ms since 1970. It has lasted [activeMs], and goes on since [since] (elapsedRealtime;
 * null: it stands). [savedAt]: when an ended one is written down for good (elapsedRealtime).
 */
data class Session(
    val kind: WorkoutKind,
    val phase: Phase,
    val count: Int = 0,
    val id: Long = 0,
    val start: Long = 0,
    val activeMs: Long = 0,
    val since: Long? = null,
    val savedAt: Long = 0,
    val figures: Figures = Figures(),
) {
    /** How long it has lasted at [now] (elapsedRealtime), its pauses left out. */
    fun time(now: Long): Long = activeMs + (since?.let { now - it } ?: 0).coerceAtLeast(0)
}

/**
 * Trening's workout (design SPEC §4; LOGIKA §52): one at a time, from the tap that starts its countdown to the
 * moment it is written down for good. It runs in Zdrowie's one process, which the system never ends, and needs no
 * screen: the sensors are listened to here ([WorkoutSensors]), what they say is worked out by a [WorkoutMeter], and
 * every minute what there is is written down – every two or three of a watch asleep, which an alarm wakes for it –: a
 * process that begins again goes on with it, and a watch whose battery ran out loses no more than that.
 *
 * One job does all of it, in the order things come: what the sensors say, what the person asks for, the clock.
 * Nothing of what is measured is logged.
 */
class Workouts(private val app: HealthApplication, private val store: HealthApplication.Store) {
    private val power = app.getSystemService(PowerManager::class.java)
    private val notice = WorkoutNotice(app)

    private val current = MutableStateFlow<Session?>(null)

    /** The workout under way; null for none. Told anew every second while a screen shows it, seldom otherwise. */
    val session: StateFlow<Session?> = current.asStateFlow()

    /** Whether there is one – also while it is counted down to. */
    val underWay: Boolean get() = current.value != null

    /** The first minute whose part of the workout under way isn't written yet (minutes since 1970); null without one. */
    @Volatile
    var writtenUntil: Long? = null
        private set

    /**
     * When the workout ended that may still be gone on with (elapsedRealtime), null otherwise: whose the steps made
     * since are isn't known yet, and nobody writes them before it is ([decided]) – gone on with, it would count them
     * a second time (review).
     */
    val undecidedSince: Long? get() = ending.value
    private val ending = MutableStateFlow<Long?>(null)

    /** Returns once an ended workout is over for good, or gone on with. */
    suspend fun decided() {
        ending.first { it == null }
    }

    internal sealed interface Event {
        class Steps(val readings: List<StepReading>) : Event
        class At(val fix: Fix) : Event
        class Heart(val at: Long, val bpm: Float, val accuracy: Int) : Event
        class Climb(val at: Long, val metres: Float) : Event

        /** The heart rate and the height are known up to then: the hub held nothing more ([WorkoutSensors.flush]). */
        class Known(val until: Long) : Event

        /** The same of the steps. */
        class StepsKnown(val until: Long) : Event

        /** The countdown's next number; 0: the start. */
        class Count(val left: Int) : Event
        data object Tick : Event

        /** A tick that woke the watch. */
        data object Alarm : Event
        data object Pause : Event
        data object Resume : Event
        data object End : Event
        data object Undo : Event
        data object Save : Event
        data object Cancel : Event
    }
    private val events = Channel<Event>(Channel.UNLIMITED)
    private val watchers = MutableStateFlow(0)

    /** Stretches of workouts, for the steps made in them ([motionAt]): from – until (null: it goes on), elapsedRealtime. */
    private class Moved(val from: Long, val until: Long?, val motion: Motion)
    @Volatile private var moved: List<Moved> = emptyList()

    /** Goes on with a workout the app stopped in the middle of, if that was just now; else it ended where it was last written. Before any step is written. */
    suspend fun start() {
        val dao = store.database.workouts()
        try {
            val row = dao.unfinished()
            if (row == null) {
                notice.cancel()
                return
            }
            val clock = System.currentTimeMillis() - SystemClock.elapsedRealtime()
            val away = System.currentTimeMillis() - row.end
            if (abs(clock - row.clock) <= SAME_CLOCK_MS && away in 0..AWAY_MS) {
                val paused = dao.pauses(row.id).any { it.until == 0L }
                moved = listOf(Moved(row.end - row.clock, if (paused) row.end - row.clock else null, WorkoutKind.of(row.kind).motion))
                course(WorkoutKind.of(row.kind), row)
            } else {
                // Its notification outlived the app (review)
                notice.cancel()
                dao.endAll()
                dao.endPauses()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Workout not gone on with: ${e.javaClass.simpleName}")
            moved = emptyList()
            notice.cancel()
        }
    }

    /** Begins a workout of [kind] with its countdown; nothing while there is one. One that is over is written down for good first. */
    @Synchronized
    fun begin(kind: WorkoutKind) {
        when (current.value?.phase) {
            null -> course(kind, null)
            Phase.ENDED -> {
                next = kind
                save()
            }
            else -> Unit
        }
    }

    /** The kind to begin once the workout that is over has been written down. */
    private var next: WorkoutKind? = null

    @Synchronized
    private fun over() {
        writtenUntil = null
        val waiting = next
        next = null
        if (waiting == null) current.value = null else course(waiting, null)
    }

    /** The countdown is given up: nothing is recorded. */
    fun cancel() = ask(Event.Cancel)
    fun pause() = ask(Event.Pause)
    fun resume() = ask(Event.Resume)

    /** The workout is over: [undo] goes on with it for a moment, [save] doesn't wait for that. */
    fun end() = ask(Event.End)
    fun undo() = ask(Event.Undo)
    fun save() = ask(Event.Save)

    private fun ask(event: Event) {
        if (underWay) events.trySend(event)
    }

    /** A screen shows the workout from now until [unwatch]. */
    fun watch() = watchers.update { it + 1 }
    fun unwatch() = watchers.update { (it - 1).coerceAtLeast(0) }

    /** The step counter's readings: also those from before the start, which say where it stood. */
    fun steps(readings: List<StepReading>) {
        if (underWay) events.trySend(Event.Steps(readings))
    }

    /** The step counter has handed over every step made until [until]. */
    fun stepsKnown(until: Long) {
        if (underWay) events.trySend(Event.StepsKnown(until))
    }

    /** One that is over is written down for good now, and nothing of it comes after this. */
    suspend fun finish() {
        if (current.value?.phase != Phase.ENDED) return
        save()
        session.first { it?.phase != Phase.ENDED }
    }

    /** What moved whoever made a step at [elapsed] (elapsedRealtime): null outside of workouts, and in their pauses. */
    fun motionAt(elapsed: Long): Motion? = moved.firstOrNull { elapsed >= it.from && (it.until == null || elapsed < it.until) }?.motion

    private fun course(kind: WorkoutKind, row: Workout?) {
        // Whatever was asked of the one before it is over with it
        var left = events.tryReceive()
        while (left.isSuccess) left = events.tryReceive()
        current.value = Session(kind, if (row == null) Phase.COUNTDOWN else Phase.RUNNING, count = COUNTDOWN, id = row?.id ?: 0, start = row?.start ?: 0, activeMs = row?.active ?: 0)
        app.scope.launch {
            try {
                Course(kind, row).run()
            } finally {
                over()
            }
        }
    }

    /**
     * What sensors hold back until they are asked: [ask] asks them – false: they have nothing to say –, [known] is up
     * to when they have told everything (elapsedRealtime).
     */
    private class Held(private val ask: () -> Boolean) {
        var known = 0L
            private set
        private var asked: Long? = null
        private var since = 0L
        val waiting: Boolean get() = asked != null

        fun ask(now: Long) {
            asked?.let {
                // Awake for so long and no answer: there won't be one
                if (SystemClock.uptimeMillis() - since < PATIENCE_MS) return
                known = it
            }
            asked = now
            since = SystemClock.uptimeMillis()
            if (!ask()) told(now)
        }

        fun told(until: Long) {
            known = maxOf(known, until)
            if (asked.let { it != null && until >= it }) asked = null
        }
    }

    /** One workout's course: its meter, its sensors, what is to be written yet. Lives in one job. */
    private inner class Course(private val kind: WorkoutKind, private val row: Workout?) {
        private val dao = store.database.workouts()
        private val sensors = WorkoutSensors(app, kind) { events.trySend(it) }
        private val clock = row?.clock ?: (System.currentTimeMillis() - SystemClock.elapsedRealtime())
        private val body = store.values.value.body()
        private val lock: PowerManager.WakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SecondOSHealth:workout").apply { setReferenceCounted(false) }
        private lateinit var meter: WorkoutMeter
        private var id = row?.id ?: 0L
        private var began = 0L
        private var ended: Long? = null
        private var savedAt = 0L

        private val heldSteps = Held { app.askForSteps() }
        private val heldReadings = Held { sensors.flush() }

        // Asleep the clock of the ticks stands still: without this a workout that needs no positions would go unwritten
        // for as long as nobody looks (review)
        private val alarms = app.getSystemService(AlarmManager::class.java)
        private val alarm = AlarmManager.OnAlarmListener {
            awake()
            events.trySend(Event.Alarm)
        }

        private val beats = ArrayList<Beat>()
        private val route = ArrayList<Fix>()

        /** Stretches of this workout before the app stopped, and of those before it, whose steps may still come. */
        private val before = moved.filter { it.until != null && it.until > SystemClock.elapsedRealtime() - LATE_MS }

        suspend fun run() = coroutineScope {
            val jobs = ArrayList<Job>()
            var saving: Job? = null
            try {
                meter = WorkoutMeter(kind, body, clock, row?.let { carried(it) } ?: Carried())
                sensors.start()
                // Where the counter stands: the steps from before the start are on their way with this
                app.askForSteps()
                if (row == null) {
                    awake()
                    jobs += launch {
                        for (left in COUNTDOWN downTo 1) {
                            events.trySend(Event.Count(left))
                            delay(SECOND_MS)
                        }
                        events.trySend(Event.Count(0))
                    }
                } else {
                    goOn(row)
                }
                jobs += launch {
                    watchers.map { it > 0 }.distinctUntilChanged().collectLatest { watched ->
                        while (true) {
                            events.trySend(Event.Tick)
                            delay(if (watched) SECOND_MS else SELDOM_MS)
                        }
                    }
                }
                while (true) {
                    val event = events.receive()
                    val now = SystemClock.elapsedRealtime()
                    when (event) {
                        is Event.Count -> if (event.left > 0) {
                            Stir.once(app)
                            current.value = Session(kind, Phase.COUNTDOWN, count = event.left, figures = meter.figures(now))
                        } else {
                            Stir.long(app)
                            begin(now)
                        }
                        Event.Cancel -> if (id == 0L) return@coroutineScope
                        Event.Pause -> if (id != 0L && ended == null && !meter.paused) {
                            meter.pause(now)
                            changed(now)
                        }
                        Event.Resume -> if (id != 0L && ended == null && meter.paused) {
                            meter.go(now)
                            changed(now)
                        }
                        Event.End -> if (id != 0L && ended == null) {
                            meter.end(now)
                            ended = now
                            savedAt = now + UNDO_MS
                            awake()
                            moves()
                            notice.cancel()
                            // The summary is read from what is written: the last steps first
                            lastSteps()
                            write(now)
                            tell(now)
                            saving = launch {
                                delay(savedAt - SystemClock.elapsedRealtime())
                                events.trySend(Event.Save)
                            }
                        }
                        Event.Undo -> if (ended != null) {
                            saving?.cancel()
                            ended = null
                            meter.undoEnd()
                            // Ended in a pause: "Wznów" means going on, not standing on
                            if (meter.paused) meter.go(now)
                            changed(now)
                        }
                        Event.Save -> if (ended != null) {
                            save(now)
                            return@coroutineScope
                        }
                        Event.Tick -> if (id != 0L && ended == null) tick(now) else if (id == 0L) app.askForSteps()
                        Event.Alarm -> {
                            wakeLater()
                            if (id != 0L && ended == null) tick(now)
                        }
                        is Event.Known -> {
                            heldReadings.told(event.until)
                            known(now)
                        }
                        is Event.StepsKnown -> {
                            heldSteps.told(event.until)
                            known(now)
                        }
                        else -> take(event)
                    }
                }
            } finally {
                saving?.cancel()
                jobs.forEach { it.cancel() }
                alarms.cancel(alarm)
                sensors.stop()
                // Never begun, or broken off: no stretch of it stays open, or every step from now on would be its own (review)
                val now = SystemClock.elapsedRealtime()
                moved = if (id == 0L) before else moved.map { if (it.until == null) Moved(it.from, now, it.motion) else it }
                ending.value = null
                notice.cancel()
                if (lock.isHeld) lock.release()
            }
        }

        /** What a sensor said. */
        private fun take(event: Event) {
            when (event) {
                is Event.Steps -> event.readings.forEach { meter.steps(it.count, it.elapsed) }
                is Event.At -> meter.fix(event.fix)
                is Event.Heart -> meter.heart(event.at, event.bpm, event.accuracy)
                is Event.Climb -> meter.climb(event.at, event.metres)
                else -> Unit
            }
        }

        /** The countdown is over: the workout runs, from 0:00. */
        private suspend fun begin(now: Long) {
            meter.go(now)
            began = now
            moves()
            writtenUntil = meter.minuteAt(now)
            id = dao.begin(Workout(kind = kind.key, start = clock + now, end = clock + now, running = true, clock = clock))
            wakeLater()
            changed(now)
        }

        /** The app stopped in the middle of the workout: it goes on from where [row] was written, what happened since is part of it. */
        private suspend fun goOn(row: Workout) {
            began = row.start - clock
            store.database.steps().ledger()?.let { meter.counterStood(it.count) }
            val pause = dao.pauses(row.id).firstOrNull { it.until == 0L }
            val at = (pause?.start ?: row.end) - clock
            meter.go(at)
            if (pause != null) meter.pause(at)
            writtenUntil = meter.minuteAt(row.end - clock)
            wakeLater()
            changed(SystemClock.elapsedRealtime())
        }

        private suspend fun carried(row: Workout): Carried {
            val heart = dao.heartSum(row.id)
            return Carried(row.active, row.steps, row.distance, row.energy, row.climbed, row.fastest, heart.sum, heart.count, row.highestHeart)
        }

        /** Begun, paused, gone on with: written and shown at once. */
        private suspend fun changed(now: Long) {
            moves()
            if (kind.gps && !meter.paused) awake() else if (lock.isHeld) lock.release()
            write(now)
            tell(now)
            current.value?.let { notice.show(it) }
        }

        private var ticks = 0

        private suspend fun tick(now: Long) {
            val watched = watchers.value > 0
            if (kind.gps && !meter.paused) awake()
            // The steps as they are made while someone looks, else often enough for a minute to have them soon
            if (!watched || ticks++ % 2 == 0) {
                heldSteps.ask(now)
                heldReadings.ask(now)
            }
            known(now)
            if (watched) tell(now)
        }

        /**
         * Writes the minutes that are known by [now]: once the sensors have handed over what they held after a
         * minute's end – a watch asleep has them hold minutes of it –, and the last of its steps can no longer be
         * covered by a position. With that done a watch that was woken for it may sleep again.
         */
        private suspend fun known(now: Long) {
            if (id == 0L || ended != null) return
            val known = meter.minuteAt(minOf(heldSteps.known - STEP_TOLD_MS, heldReadings.known, now - SETTLED_MS))
            if (known > (writtenUntil ?: 0)) {
                write(now, known)
                tell(now)
                current.value?.let { notice.show(it) }
            }
            if (!heldSteps.waiting && !heldReadings.waiting && !(kind.gps && !meter.paused) && lock.isHeld) lock.release()
        }

        /** The next time the watch is woken to write, should it sleep. */
        private fun wakeLater() = alarms.setWindow(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + ALARM_MS, ALARM_WINDOW_MS, "$TAG:workout", alarm, null)

        private fun tell(now: Long) {
            val phase = if (ended != null) Phase.ENDED else if (meter.paused) Phase.PAUSED else Phase.RUNNING
            current.value = Session(
                kind = kind,
                phase = phase,
                id = id,
                start = row?.start ?: (clock + began),
                activeMs = meter.activeMs(now),
                since = if (phase == Phase.RUNNING) now else null,
                savedAt = savedAt,
                // With Location turned off there is nothing to search for
                figures = meter.figures(now).let { if (it.gps == Signal.SEARCHING && !sensors.locationOn) it.copy(gps = Signal.LOST) else it },
            )
        }

        /**
         * Writes the workout down as it stands at [now], and its part of the day's minutes before [until] that aren't
         * written yet: a minute goes once, when all of it is known. The workout first: the app stopped between the two
         * loses the minute, the other way round it would count it twice. What can't be written waits for the next
         * time; false then.
         */
        private suspend fun write(now: Long, until: Long? = null): Boolean {
            beats += meter.takeBeats()
            route += meter.takeRoute()
            val figures = meter.figures(now)
            try {
                dao.write(
                    Workout(
                        id = id,
                        kind = kind.key,
                        start = row?.start ?: (clock + began),
                        end = clock + (ended ?: now),
                        // Ended, it isn't gone on with by an app that begins again (review)
                        running = ended == null,
                        clock = clock,
                        active = meter.activeMs(now),
                        steps = figures.steps,
                        distance = figures.distance,
                        energy = figures.energy,
                        climbed = figures.climbed,
                        fastest = figures.fastest,
                        averageHeart = figures.averageHeart,
                        highestHeart = figures.highestHeart,
                    ),
                    meter.pauses.map { (from, to) -> WorkoutPause(id, clock + from, (to ?: ended)?.let { clock + it } ?: 0) },
                    beats.map { WorkoutHeart(id, clock + it.at, it.bpm) },
                    route.map { WorkoutPosition(id, clock + it.at, it.latitude, it.longitude, it.altitude, it.accuracy) },
                )
                beats.clear()
                route.clear()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Workout not written: ${e.javaClass.simpleName}")
                return false
            }
            if (until == null) return true
            val minutes = meter.minutes(now, writtenUntil ?: 0, until)
            if (minutes.isNotEmpty() && !app.writeWorkout(minutes)) return false
            writtenUntil = until
            return true
        }

        /** The counter's steps so far, taken before the workout is written: it hands them over when asked. */
        private suspend fun lastSteps() {
            app.settle()
            // They are in the queue now, with whatever else has come. What was asked for meanwhile waits its turn
            val later = ArrayList<Event>()
            while (true) {
                val event = events.tryReceive().getOrNull() ?: break
                if (event is Event.Steps || event is Event.At || event is Event.Heart || event is Event.Climb) take(event) else later += event
            }
            later.forEach { events.trySend(it) }
        }

        /** The workout is written down for good, with its highest heart rate in the day's measurements and, from a run, the length of a running step. */
        private suspend fun save(now: Long) {
            // It isn't gone on with: the steps made since its end are the day's own
            ending.value = null
            // Steps that wait for a position to cover them wait no longer
            val far = now + UNDO_MS
            // There is no next time: tried again before it is given up
            for (wait in AGAIN_MS) {
                delay(wait)
                if (write(far, Long.MAX_VALUE)) break
            }
            try {
                val highest = meter.figures(far).highestHeart
                if (highest > 0) dao.heartReached(id, highest)?.let { app.heartRate?.keepHighest(it / SECOND_MS, highest, began) }
                meter.measuredRunMm(far)?.let { store.profile.setMeasuredRun(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Workout's highest not written: ${e.javaClass.simpleName}")
            }
        }

        /** The stretches this workout has moved in, for the steps ([motionAt]). */
        private fun moves() {
            moved = before + meter.stretches.map { (from, until) -> Moved(from, until, kind.motion) }
            ending.value = ended
        }

        /** Kept awake for so long at most, and again with every tick: satellite positions reach only a watch that is awake. */
        private fun awake() = lock.acquire(AWAKE_MS)
    }

    fun dump(writer: PrintWriter, numbers: Boolean) {
        val session = current.value
        writer.println("Workout: ${session?.phase?.name?.lowercase() ?: "none"}${if (session != null) ", ${session.kind.key}, positions ${session.figures.gps.name.lowercase()}, heart rate ${session.figures.heartSignal.name.lowercase()}" else ""}")
        if (numbers && session != null) writer.println("Workout: ${session.time(SystemClock.elapsedRealtime()) / SECOND_MS} s, ${session.figures}")
    }

    private companion object {
        const val TAG = "Health"
        const val COUNTDOWN = 3
        const val SECOND_MS = 1_000L

        /** How often the workout looks at itself while nobody else does. */
        const val SELDOM_MS = 20_000L

        /** How long after the end "Wznów" goes on with it (design SPEC §4.6). */
        const val UNDO_MS = 10_000L

        /** How often a sleeping watch is woken to write the workout down, and how exact that is. */
        const val ALARM_MS = 2 * 60_000L
        const val ALARM_WINDOW_MS = 30_000L

        /** How long a sensor's answer is waited for while the watch is awake. */
        const val PATIENCE_MS = 10_000L

        /** How long after it was made the hub tells of a step, and a little more ([sh.hnet.watch.health.steps.StepSensor]). */
        const val STEP_TOLD_MS = 1_000L

        /** After how long the last writing is tried, and tried again. */
        val AGAIN_MS = longArrayOf(0, 2_000, 10_000)

        /** How long a step may wait for a position to cover it ([WorkoutMeter]), and a little more. */
        const val SETTLED_MS = 10_000L
        const val AWAKE_MS = 60_000L

        /** How late a step may be told of: the counter's queue, and a watch asleep. */
        const val LATE_MS = 60 * 60_000L

        /** The app was away for so long at most: a workout goes on. */
        const val AWAY_MS = 10 * 60_000L

        /** The wall clock is set by less than this while a watch runs; more is another start of it. */
        const val SAME_CLOCK_MS = 30_000L
    }
}

/** Whose workout it is ([Body]), as the profile has them now. */
private fun ProfileValues.body(): Body {
    val year = Year.now().value
    return Body(
        weightG = weightForEnergyG,
        strideMm = strideMm,
        runMm = runStrideMm,
        restingKcalPerDay = restingKcalPerDay(year),
        age = this[ProfileNumber.BIRTH_YEAR].takeIf { it > 0 }?.let { year - it },
        female = when (sex) {
            Sex.FEMALE -> true
            Sex.MALE -> false
            else -> null
        },
    )
}
