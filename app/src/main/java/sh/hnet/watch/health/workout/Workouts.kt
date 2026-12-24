package sh.hnet.watch.health.workout

import android.app.AlarmManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.io.PrintWriter
import java.time.Year
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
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
import sh.hnet.watch.health.data.Recorder
import sh.hnet.watch.health.data.Workout
import sh.hnet.watch.health.data.WorkoutHeart
import sh.hnet.watch.health.data.WorkoutPause
import sh.hnet.watch.health.data.WorkoutPosition
import sh.hnet.watch.health.data.WorkoutSet
import sh.hnet.watch.health.heart.HeartMeasure
import sh.hnet.watch.health.notice.Stir
import sh.hnet.watch.health.profile.ProfileNumber
import sh.hnet.watch.health.profile.ProfileValues
import sh.hnet.watch.health.profile.Sex
import sh.hnet.watch.health.provider.HealthProvider
import sh.hnet.watch.health.steps.StepReading

/** Where a workout stands: counted down to, running, paused, or over – and still to be gone on with for a moment (design SPEC §4.6). */
enum class Phase { COUNTDOWN, RUNNING, PAUSED, ENDED }

/**
 * The workout under way, for the screens. [count]: the countdown's number; [id]: its row in the database, 0 before it
 * began; [start]: when it began, ms since 1970. It has lasted [activeMs], and goes on since [since] (elapsedRealtime;
 * null: it stands – for [halt]). [sets]: where a strength training's sets are; null for the other kinds. [savedAt]:
 * when an ended one is written down for good (elapsedRealtime).
 */
data class Session(
    val kind: WorkoutKind,
    val phase: Phase,
    val count: Int = 0,
    val id: Long = 0,
    val start: Long = 0,
    val activeMs: Long = 0,
    val since: Long? = null,
    val halt: Halt? = null,
    val sets: SetsNow? = null,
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
    private val batteries = app.getSystemService(BatteryManager::class.java)
    private val notice = WorkoutNotice(app)

    private val current = MutableStateFlow<Session?>(null)
    private val asked = MutableStateFlow<Question?>(null)
    private val low = MutableStateFlow<LowBattery?>(null)

    /** What is asked of the workout under way – whether it still is one –, for as long as there is reason to ask ([StillTraining]). Told on the whole screen ([sh.hnet.watch.health.congrats.Congratulator]). */
    val question: StateFlow<Question?> = asked.asStateFlow()

    /** GPS was just turned off in a workout of [kind], the battery being down to [percent]. */
    data class LowBattery(val kind: WorkoutKind, val percent: Int)

    /** Until that was seen. */
    val lowBattery: StateFlow<LowBattery?> = low.asStateFlow()

    fun lowBatterySeen() {
        low.value = null
    }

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

        /** The set on top is done. */
        data object SetDone : Event

        /** A moment of the sets has come ([Cue]), or is so near that the watch stays awake until it does. */
        data object Due : Event

        /** The watch was put on, or taken off, at [at]; [OffWrist]: and is off for long enough to mean it. */
        class Wrist(val worn: Boolean, val at: Long) : Event
        class OffWrist(val at: Long) : Event

        /** Something moved that a pause watches for ([WorkoutSensors.lookOut]). */
        data object Moved : Event

        /** What was asked is answered with "go on", or was sent away ([goOn] false). */
        class Answer(val goOn: Boolean) : Event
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
            // Minutes that waited to be told to the day when the app stopped: they are told now, each once – forgotten
            // first, a stop in between loses them rather than counting them twice
            val waited = dao.waitingMinutes()
            if (waited.isNotEmpty()) {
                dao.forgetWaitingMinutes()
                app.scope.launch { app.writeWorkout(waited) }
            }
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
                course(WorkoutKind.of(row.kind), Plan.of(row.plan), row)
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

    /** Begins a workout of [kind] – a strength training as [plan] has it – with its countdown; nothing while there is one. One that is over is written down for good first. */
    @Synchronized
    fun begin(kind: WorkoutKind, plan: Plan = Plan.Free) {
        when (current.value?.phase) {
            null -> course(kind, plan, null)
            Phase.ENDED -> {
                next = kind to plan
                save()
            }
            else -> Unit
        }
    }

    /** What to begin once the workout that is over has been written down. */
    private var next: Pair<WorkoutKind, Plan>? = null

    @Synchronized
    private fun over() {
        writtenUntil = null
        asked.value = null
        low.value = null
        val waiting = next
        next = null
        val written = current.value?.id ?: 0
        if (waiting == null) current.value = null else course(waiting.first, waiting.second, null)
        // Over for good: the phone's to get now
        if (written != 0L) app.contentResolver.notifyChange(HealthProvider.WORKOUTS, null)
    }

    /** The countdown is given up: nothing is recorded. */
    fun cancel() = ask(Event.Cancel)
    fun pause() = ask(Event.Pause)
    fun resume() = ask(Event.Resume)

    /** The workout is over: [undo] goes on with it for a moment, [save] doesn't wait for that. */
    fun end() = ask(Event.End)
    fun undo() = ask(Event.Undo)
    fun save() = ask(Event.Save)

    /** The set on top is done. */
    fun setDone() = ask(Event.SetDone)

    /** The [question] is answered: the workout goes on, also after a pause. */
    fun goOn() = ask(Event.Answer(goOn = true))

    /** The [question] was sent away: a workout goes on as it was, a pause stays one. */
    fun leaveIt() = ask(Event.Answer(goOn = false))

    private fun ask(event: Event) {
        if (underWay) events.trySend(event)
    }

    /** A screen shows the workout from now until [unwatch]. */
    fun watch() = watchers.update { it + 1 }
    fun unwatch() = watchers.update { (it - 1).coerceAtLeast(0) }

    /**
     * Whether the watch sleeps with the workout on its always-on screen: while it runs the watch is then kept awake,
     * for the time there to go on by the second (owner, 23 Dec 2026).
     */
    fun dimmed(on: Boolean) {
        if (dimmed == on) return
        dimmed = on
        if (underWay) events.trySend(Event.Tick)
    }
    @Volatile private var dimmed = false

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

    private fun course(kind: WorkoutKind, plan: Plan, row: Workout?) {
        // Whatever was asked of the one before it is over with it
        var left = events.tryReceive()
        while (left.isSuccess) left = events.tryReceive()
        current.value = Session(kind, if (row == null) Phase.COUNTDOWN else Phase.RUNNING, count = COUNTDOWN, id = row?.id ?: 0, start = row?.start ?: 0, activeMs = row?.active ?: 0)
        app.scope.launch {
            try {
                Course(kind, plan, row).run()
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
    private inner class Course(private val kind: WorkoutKind, private val plan: Plan, private val row: Workout?) {
        private val dao = store.database.workouts()
        private val sensors = WorkoutSensors(app, kind, onMoved = { wake(Event.Moved) }) { events.trySend(it) }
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
        private val alarm = AlarmManager.OnAlarmListener { wake(Event.Alarm) }
        private val near = AlarmManager.OnAlarmListener { wake(Event.Due) }

        /** Told while the watch may be asleep: it is awake until this has been looked at, and what it asks for has come. */
        private fun wake(event: Event) {
            lock.acquire(AWAKE_MS)
            events.trySend(event)
        }

        // Whether it still goes on, and whether whoever trains moves
        private val movement = Movement(onFoot = kind.motion == Motion.ON_FOOT)
        private lateinit var still: StillTraining

        /** Since when it has stood, as far as that was known: GPS goes off after a while. */
        private var haltedAt: Long? = null

        /** Until then GPS looks whether something that carries is on its way again. */
        private var lookUntil = 0L

        /** Since when the watch is off the wrist, until that has been acted on. */
        private var offAt: Long? = null

        // The battery: whether the workout began with all but nothing in it, when it was last asked for, and whether GPS stays off for it
        private var beganEmpty = false
        private var levelAt = 0L
        private var blind = false

        // A strength training's sets, how many of them are written, and the next moment that is told: when (elapsedRealtime), and by what
        private var sets: Sets? = null
        private var setsWritten = 0
        private var cue: Cue? = null
        private var cueAt = 0L
        private var cueTold: Cue? = null
        private var counting: Job? = null

        private val beats = ArrayList<Beat>()
        private val route = ArrayList<Fix>()

        /** Stretches of this workout before the app stopped, and of those before it, whose steps may still come. */
        private val before = moved.filter { it.until != null && it.until > SystemClock.elapsedRealtime() - LATE_MS }

        suspend fun run() = coroutineScope {
            val jobs = ArrayList<Job>()
            var saving: Job? = null
            try {
                meter = WorkoutMeter(kind, body, clock, row?.let { carried(it) } ?: Carried())
                still = StillTraining(kind, resting())
                if (kind == WorkoutKind.STRENGTH) sets = Sets(plan, row?.let { dao.sets(it.id) }.orEmpty().map { Done(it.number, it.start, it.until) }).also { setsWritten = it.done.size }
                val level = battery()
                beganEmpty = row == null && level <= LAST_PERCENT
                sensors.start()
                blind = kind.gps && level in 1..LOW_PERCENT
                if (blind) meter.blind(SystemClock.elapsedRealtime())
                sensors.positions(!blind)
                app.wrist.changed = { worn, at -> wake(Event.Wrist(worn, at)) }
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
                            current.value = Session(kind, Phase.COUNTDOWN, count = event.left, figures = meter.figures(now), sets = sets?.now)
                        } else {
                            Stir.long(app)
                            begin(now)
                        }
                        Event.Cancel -> if (id == 0L) return@coroutineScope
                        Event.Pause -> if (runs && meter.halt != Halt.BY_HAND) halt(now, Halt.BY_HAND, now)
                        Event.Resume -> if (runs && meter.paused) go(now, now)
                        Event.SetDone -> if (runs) {
                            val sets = sets
                            if (sets != null && sets.end(meter.activeMs(now))) {
                                if (sets.now.allDone) Stir.once(app)
                                still.touched(now)
                                changed(now)
                            }
                        }
                        // Looked at below, whatever time it is by now
                        Event.Due -> cueAt = 0
                        is Event.Wrist -> if (!event.worn) {
                            offAt = event.at
                            jobs += launch {
                                delay(OFF_MS)
                                events.trySend(Event.OffWrist(event.at))
                            }
                        } else {
                            offAt = null
                            if (runs && meter.halt == Halt.OFF_WRIST) go(event.at, now)
                        }
                        is Event.OffWrist -> if (offAt == event.at) {
                            offAt = null
                            if (runs && meter.halt != Halt.BY_HAND && meter.halt != Halt.OFF_WRIST) halt(event.at, Halt.OFF_WRIST, now)
                        }
                        Event.Moved -> {
                            lookUntil = now + LOOK_MS
                            heldSteps.ask(now)
                        }
                        is Event.Answer -> if (runs && asked.value != null) {
                            still.answered(now)
                            asked.value = null
                            if (event.goOn && meter.paused) go(now, now)
                        }
                        Event.End -> if (id != 0L && ended == null) {
                            meter.end(now)
                            ended = now
                            savedAt = now + UNDO_MS
                            asked.value = null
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
                            // Ended out of a question: it is answered with this
                            still.answered(now)
                            // Ended in a pause: "Wznów" means going on, not standing on
                            if (meter.paused) go(now, now) else changed(now)
                        }
                        Event.Save -> if (ended != null) {
                            save(now)
                            return@coroutineScope
                        }
                        Event.Tick -> if (runs) tick(now) else if (id == 0L) app.askForSteps()
                        Event.Alarm -> {
                            wakeLater()
                            if (runs) tick(now)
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
                    if (runs) {
                        pauseOrGo(now)
                        val over = doubts(now)
                        if (over != null || spent(now)) {
                            endBy(over)
                            return@coroutineScope
                        }
                        count(now)
                        steer(now)
                    }
                }
            } finally {
                saving?.cancel()
                jobs.forEach { it.cancel() }
                counting?.cancel()
                alarms.cancel(alarm)
                alarms.cancel(near)
                app.wrist.changed = { _, _ -> }
                sensors.stop()
                // Never begun, or broken off: no stretch of it stays open, or every step from now on would be its own (review)
                val now = SystemClock.elapsedRealtime()
                moved = if (id == 0L) before else moved.map { if (it.until == null) Moved(it.from, now, it.motion) else it }
                ending.value = null
                notice.cancel()
                if (lock.isHeld) lock.release()
            }
        }

        private var stepCount: Long? = null

        /** It has begun, and isn't over: running, or paused. */
        private val runs: Boolean get() = id != 0L && ended == null

        /** What a sensor said. */
        private fun take(event: Event) {
            when (event) {
                is Event.Steps -> event.readings.forEach {
                    // The counter tells of the steps from before too, and of where it stood
                    val made = stepCount?.let { before -> (it.count - before).coerceIn(1, Movement.EVEN_STEPS.toLong()).toInt() } ?: 1
                    stepCount = it.count
                    if (began > 0 && it.elapsed >= began) movement.steps(made, it.elapsed)
                    meter.steps(it.count, it.elapsed)
                }
                is Event.At -> {
                    movement.fix(event.fix.at, event.fix.speed, event.fix.accuracy)
                    meter.fix(event.fix)
                }
                is Event.Heart -> {
                    meter.heart(event.at, event.bpm, event.accuracy)
                    val bpm = Math.round(event.bpm)
                    if (event.accuracy == HeartMeasure.NO_CONTACT) {
                        still.beat(event.at, null)
                    } else if (event.accuracy > HeartMeasure.UNRELIABLE && bpm in HeartMeasure.RANGE) {
                        still.beat(event.at, bpm)
                    }
                }
                is Event.Climb -> meter.climb(event.at, event.metres)
                else -> Unit
            }
        }

        /** The countdown is over: the workout runs, from 0:00. */
        private suspend fun begin(now: Long) {
            meter.go(now)
            movement.goes(now)
            still.goes(now)
            began = now
            moves()
            writtenUntil = meter.minuteAt(now)
            wroteIn = meter.minuteAt(now)
            id = dao.begin(Workout(kind = kind.key, start = clock + now, end = clock + now, running = true, clock = clock, plan = if (sets != null) plan.written else ""))
            wakeLater()
            changed(now)
            if (blind) warn(battery())
        }

        /** The app stopped in the middle of the workout: it goes on from where [row] was written, what happened since is part of it. */
        private suspend fun goOn(row: Workout) {
            began = row.start - clock
            store.database.steps().ledger()?.let { meter.counterStood(it.count) }
            val pause = dao.pauses(row.id).firstOrNull { it.until == 0L }
            val at = (pause?.start ?: row.end) - clock
            meter.go(at)
            movement.goes(at)
            still.goes(at)
            if (pause != null) {
                val why = Halt.of(pause.halt)
                meter.pause(at, why)
                still.halts(why, at)
                haltedAt = at
            }
            writtenUntil = meter.minuteAt(row.end - clock)
            wroteIn = meter.minuteAt(row.end - clock)
            wakeLater()
            val now = SystemClock.elapsedRealtime()
            changed(now)
            // Whether the watch is on the wrist may have been said before anyone here listened
            if (app.wrist.heard) events.trySend(Event.Wrist(app.wrist.worn, now))
        }

        private suspend fun carried(row: Workout): Carried {
            val heart = dao.heartSum(row.id)
            return Carried(row.active, row.steps, row.distance, row.energy, row.climbed, row.fastest, heart.sum, heart.count, row.highestHeart, row.measured)
        }

        /** The resting heart rate of the last days, the latest one known; null for none. */
        private suspend fun resting(): Int? {
            val today = Recorder.dayOf(System.currentTimeMillis() / Stretch.MINUTE_MS, ZoneId.systemDefault())
            return store.database.heart().observeDays(today - RESTING_DAYS, today).first().lastOrNull { it.resting > 0 }?.resting
        }

        /** It stands since [at], for [why]. */
        private suspend fun halt(at: Long, why: Halt, now: Long) {
            meter.pause(at, why)
            movement.halts()
            still.halts(why, at)
            haltedAt = now
            lookUntil = 0
            changed(now)
        }

        /** It goes on since [at]. */
        private suspend fun go(at: Long, now: Long) {
            meter.go(at)
            movement.goes(at)
            still.goes(at)
            haltedAt = null
            changed(now)
        }

        /** Whether it pauses by itself: this kind does, and Trening's settings have it so. */
        private val pausesItself: Boolean get() = kind.autoPause && store.values.value.autoPause

        /** Whether it did when that was last looked at: turned on in the middle, standing still counts from then. */
        private var pausing = false

        /** Pauses while nothing moves, and goes on with whoever moves again: from when it was so, which is known a moment later. */
        private suspend fun pauseOrGo(now: Long) {
            if (!kind.autoPause) return
            val on = pausesItself
            if (on && !pausing) movement.goes(now)
            pausing = on
            when (meter.halt) {
                null -> if (on && !(kind.motion == Motion.CARRIED && blind)) movement.stillSince(heldSteps.known - STEP_TOLD_MS)?.let { halt(it, Halt.STILL, now) }
                Halt.STILL -> {
                    val since = movement.goesSince
                    // Nothing would tell of a bicycle that goes on once there are no positions any more
                    if (since != null) go(since, now) else if (!on || (kind.motion == Motion.CARRIED && (blind || !sensors.locationOn))) go(now, now)
                }
                else -> Unit
            }
        }

        /** Asks whether it still goes on, or takes that back; when nobody has answered for too long, gives back since when it hasn't. */
        private fun doubts(now: Long): Long? {
            still.moved(movement.last, movement.steady)
            if (!movement.sees(now)) still.unseen(now)
            val question = still.look(now, minOf(heldSteps.known - STEP_TOLD_MS, heldReadings.known))
            val before = asked.value
            asked.value = question
            if (question != null && question != before) app.congratulator.ofWorkout()
            return question?.since?.takeIf { still.over(now) }
        }

        /** The battery's level in percent; not above 0: not known. */
        private fun battery(): Int = batteries.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)

        /** Looks at the battery now and then: low, it does without GPS; true when it is all but empty, and the workout is better written down. */
        private suspend fun spent(now: Long): Boolean {
            if (levelAt != 0L && now - levelAt < SELDOM_MS) return false
            levelAt = now
            val level = battery()
            if (level <= 0) return false
            if (kind.gps && !blind && level <= LOW_PERCENT) {
                blind = true
                meter.blind(now)
                changed(now)
                warn(level)
            }
            return level <= LAST_PERCENT && !beganEmpty
        }

        /** The battery is low, and there is no GPS any more in this workout: said on the whole screen, once. */
        private fun warn(level: Int) {
            low.value = LowBattery(kind, level)
            app.congratulator.ofWorkout()
        }

        /** What is on, as things stand: GPS, what wakes the watch in a pause, and the watch itself. */
        private fun steer(now: Long) {
            val halt = meter.halt
            // A pause is not worth the battery GPS takes for longer than a while (owner's D165)
            sensors.positions(kind.gps && !blind && sensors.locationOn && (haltedAt.let { it == null || now - it < GPS_IN_PAUSE_MS } || now < lookUntil))
            // Asked for in vain – Location off in Settings, not allowed –, they keep nobody awake (review: the watch didn't sleep for the whole workout)
            val positions = sensors.positioning
            sensors.lookOut(halt == Halt.STILL && !positions)
            // Positions reach only a watch that is awake
            val positioned = positions && (halt == null || halt == Halt.STILL)
            if (positioned || (dimmed && halt == null) || offAt != null || (cue != null && cueAt - now <= NEAR_MS)) {
                awake()
            } else if (!heldSteps.waiting && !heldReadings.waiting && lock.isHeld) {
                lock.release()
            }
        }

        /**
         * Sees to it that the next moment of the sets is told to the second, also by a watch asleep: an alarm wakes it
         * a little before, and from then on it stays awake. (An alarm alone may come up to seconds late, and none can
         * be set for sooner than five.) Whatever is seen to first when the moment has come – a step, a tap –, it is
         * told then, and once.
         */
        private fun CoroutineScope.count(now: Long) {
            val sets = sets ?: return
            val time = meter.activeMs(now)
            cue?.takeIf { it != cueTold && time >= it.at }?.let {
                if (it.long) Stir.long(app) else Stir.once(app)
                cueTold = it
                tell(now)
            }
            val next = if (meter.paused) null else sets.next(time)?.takeIf { it != cueTold }
            val at = if (next == null) 0 else now + next.at - time
            if (next == cue && at == cueAt) return
            counting?.cancel()
            alarms.cancel(near)
            cue = next
            cueAt = at
            if (next == null) return
            if (at - now <= NEAR_MS) {
                awake()
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarms.canScheduleExactAlarms()) {
                alarms.setWindow(AlarmManager.ELAPSED_REALTIME_WAKEUP, at - NEAR_MS / 2, NEAR_MS / 2, "$TAG:sets", near, null)
            } else {
                alarms.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, at - NEAR_MS / 2, "$TAG:sets", near, null)
            }
            counting = launch {
                delay(at - SystemClock.elapsedRealtime())
                events.trySend(Event.Due)
            }
        }

        /**
         * The workout ends by itself, for good, and a notification says so: the battery is all but empty – or it was
         * over at [at] already, and nobody has said a word since.
         */
        private suspend fun endBy(at: Long?) {
            awake()
            asked.value = null
            val now = SystemClock.elapsedRealtime()
            lastSteps()
            val over = if (at != null) meter.cut(at) else now.also { meter.end(it) }
            ended = over
            savedAt = now
            moves()
            notice.cancel()
            write(now, cut = at != null)
            tell(now)
            save(now)
            notice.ended(kind, meter.activeMs(now))
        }

        /** Begun, paused, gone on with: written and shown at once. */
        private suspend fun changed(now: Long) {
            moves()
            write(now)
            tell(now)
            current.value?.let { notice.show(it) }
        }

        private var ticks = 0

        private suspend fun tick(now: Long) {
            val watched = watchers.value > 0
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
         * covered by a position. With that done a watch that was woken for it may sleep again ([steer]). A minute that
         * may yet turn out to have been a pause waits, and so does one the workout may have been over in already: the
         * workout itself is written every minute all the same, and what waits with it.
         */
        private suspend fun known(now: Long) {
            if (!runs) return
            val told = minOf(heldSteps.known - STEP_TOLD_MS, heldReadings.known, now - SETTLED_MS)
            val halted = meter.halt == Halt.STILL
            val open = if (halted || (pausesItself && meter.halt == null)) movement.openSince(told, halted) else null
            val known = meter.minuteAt(minOf(told, open ?: told, still.openSince(told) ?: told))
            if (known > (writtenUntil ?: 0)) {
                write(now, known)
                tell(now)
                current.value?.let { notice.show(it) }
            } else if (meter.minuteAt(told) > wroteIn) {
                write(now)
            } else {
                return
            }
            wroteIn = meter.minuteAt(told)
        }

        /** The minute up to which all was known when the workout was last written for the time that had passed (minutes since 1970). */
        private var wroteIn = 0L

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
                halt = meter.halt.takeIf { phase == Phase.PAUSED },
                sets = sets?.now,
                savedAt = savedAt,
                // With Location turned off there is nothing to search for
                figures = meter.figures(now).let { if (it.gps == Signal.SEARCHING && !sensors.locationOn) it.copy(gps = Signal.LOST) else it },
            )
        }

        /**
         * Writes the workout down as it stands at [now], and its part of the day's minutes before [until] that aren't
         * written yet: a minute goes once, when all of it is known; those after it are kept with the workout, for an
         * app that begins again without it. The workout first: the app stopped between the two loses the minute, the
         * other way round it would count it twice. What can't be written waits for the next time; false then. [cut]:
         * it was over a while ago, and what was written since goes.
         */
        private suspend fun write(now: Long, until: Long? = null, cut: Boolean = false): Boolean {
            beats += meter.takeBeats()
            route += meter.takeRoute()
            if (cut) {
                val over = ended ?: now
                beats.removeAll { it.at > over }
                route.removeAll { it.at > over }
            }
            val figures = meter.figures(now)
            val workout = Workout(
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
                plan = if (sets != null) plan.written else "",
                measured = figures.wayMs,
            )
            val pauses = meter.pauses.map { WorkoutPause(id, clock + it.from, (it.until ?: ended)?.let { at -> clock + at } ?: 0, it.halt.key) }
            val heart = beats.map { WorkoutHeart(id, clock + it.at, it.bpm) }
            val positions = route.map { WorkoutPosition(id, clock + it.at, it.latitude, it.longitude, it.altitude, it.accuracy) }
            val made = sets?.done.orEmpty()
            val done = made.drop(setsWritten).map { WorkoutSet(id, it.number, it.from, it.until) }
            val waits = meter.waiting(now, until ?: writtenUntil ?: 0)
            try {
                if (cut) dao.cut(workout, pauses, heart, positions, done, waits) else dao.write(workout, pauses, heart, positions, done, waits)
                setsWritten = made.size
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
            val steps = meter.returned.toList()
            if ((minutes.isNotEmpty() || steps.isNotEmpty()) && !app.writeWorkout(minutes, steps)) return false
            meter.returned.clear()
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

        /** Kept awake for so long at most, and again for as long as there is reason to ([steer]). */
        private fun awake() {
            val now = SystemClock.elapsedRealtime()
            if (lock.isHeld && now - heldAt < AWAKE_MS / 3) return
            heldAt = now
            lock.acquire(AWAKE_MS)
        }
        private var heldAt = 0L
    }

    fun dump(writer: PrintWriter, numbers: Boolean) {
        val session = current.value
        // Which workout it is, and why it stands still, is for whoever asks for it: a bug report gets the plain form (review)
        writer.println("Workout: ${session?.phase?.name?.lowercase() ?: "none"}")
        if (!numbers || session == null) return
        writer.println("Workout: ${session.kind.key}, positions ${session.figures.gps.name.lowercase()}, heart rate ${session.figures.heartSignal.name.lowercase()}${session.halt?.let { ", paused: ${it.name.lowercase()}" } ?: ""}${asked.value?.let { ", asked: ${it.why.name.lowercase()}" } ?: ""}${if (dimmed) ", on the always-on screen" else ""}")
        writer.println("Workout: ${session.time(SystemClock.elapsedRealtime()) / SECOND_MS} s, ${session.figures}")
    }

    companion object {
        private const val TAG = "Health"
        private const val COUNTDOWN = 3
        private const val SECOND_MS = 1_000L

        /** How often the workout looks at itself while nobody else does. */
        private const val SELDOM_MS = 20_000L

        /** How long after the end "Wznów" goes on with it (design SPEC §4.6). */
        private const val UNDO_MS = 10_000L

        /** How often a sleeping watch is woken to write the workout down, and how exact that is. */
        private const val ALARM_MS = 2 * 60_000L
        private const val ALARM_WINDOW_MS = 30_000L

        /** How long a sensor's answer is waited for while the watch is awake. */
        private const val PATIENCE_MS = 10_000L

        /** How long after it was made the hub tells of a step, and a little more ([sh.hnet.watch.health.steps.StepSensor]). */
        private const val STEP_TOLD_MS = 1_000L

        /** After how long the last writing is tried, and tried again. */
        private val AGAIN_MS = longArrayOf(0, 2_000, 10_000)

        /** How long a step may wait for a position to cover it ([WorkoutMeter]), and a little more. */
        private const val SETTLED_MS = 10_000L
        private const val AWAKE_MS = 60_000L

        /** How late a step may be told of: the counter's queue, and a watch asleep. */
        private const val LATE_MS = 60 * 60_000L

        /** Off the wrist for so long, it was taken off (design SPEC §4.3). */
        private const val OFF_MS = 5_000L

        /** How long into a pause GPS stays on (owner's D165), and how long it looks once something has moved in one. */
        private const val GPS_IN_PAUSE_MS = 2 * 60_000L
        private const val LOOK_MS = 60_000L

        /** So near to a moment that is told to the second the watch no longer sleeps. */
        private const val NEAR_MS = 10_000L

        /** The battery's levels, in percent, at which GPS goes off and at which the workout ends (design SPEC §4.3). */
        const val LOW_PERCENT = 10
        private const val LAST_PERCENT = 5

        /** How far back a resting heart rate is taken from, in days. */
        private const val RESTING_DAYS = 30L

        /** The app was away for so long at most: a workout goes on. */
        private const val AWAY_MS = 10 * 60_000L

        /** The wall clock is set by less than this while a watch runs; more is another start of it. */
        private const val SAME_CLOCK_MS = 30_000L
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
