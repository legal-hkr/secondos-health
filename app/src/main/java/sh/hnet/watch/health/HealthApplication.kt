package sh.hnet.watch.health

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.os.UserManager
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import sh.hnet.watch.health.data.HealthDatabase
import sh.hnet.watch.health.data.Ledger
import sh.hnet.watch.health.data.Recorder
import sh.hnet.watch.health.data.StepDao
import sh.hnet.watch.health.profile.Profile
import sh.hnet.watch.health.profile.ProfileNumber
import sh.hnet.watch.health.provider.HealthProvider
import sh.hnet.watch.health.provider.OptionsProvider
import sh.hnet.watch.health.steps.StepLedger
import sh.hnet.watch.health.steps.StepReading
import sh.hnet.watch.health.steps.StepSensor
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Health's one process, persistent (LOGIKA §3, §16): it listens to the step counter from the watch's start – the
 * counter counts only while someone does – and writes the steps down once the user's storage is open. Before the
 * first unlock after a start (a watch with a PIN) the readings wait in memory.
 */
class HealthApplication : Application() {
    // Each job stands alone: one that fails ends by itself, and is said by its class only – never by what it held
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> Log.e(TAG, "Unhandled: ${e.javaClass.simpleName}") })

    /** What lives in the user's storage. */
    class Store(val database: HealthDatabase, val profile: Profile)

    /** There once the watch has been unlocked since its start; null before. */
    @Volatile var store: Store? = null
        private set

    /** Whether the step counter is listened to: false on a watch without one, or without the permission. */
    @Volatile var listening = false
        private set

    // The counter's readings on their way to the database: held here while the storage is closed
    private val readings = Channel<List<StepReading>>(Channel.UNLIMITED)

    // Someone looks at the steps now: what has come is written at once, not gathered first
    private val wanted = AtomicBoolean()
    private lateinit var sensor: StepSensor

    override fun onCreate() {
        super.onCreate()
        sensor = StepSensor(this) { readings.trySend(it) }
        listening = sensor.start()
        scope.launch {
            awaitUnlocked()
            // Not listened to at the start (the permission came later): tried again now
            listen()
            val opened = Store(HealthDatabase.open(this@HealthApplication), Profile(this@HealthApplication))
            store = opened
            // Whoever asked before the storage opened, and got nothing, hears that there is something now
            contentResolver.notifyChange(OptionsProvider.URI, null)
            contentResolver.notifyChange(HealthProvider.URI, null)
            // The profile and the goals changed: whoever follows the options reads them again
            scope.launch { opened.profile.values.distinctUntilChanged().drop(1).collect { contentResolver.notifyChange(OptionsProvider.URI, null) } }
            // The steps goal changed: today has the new one, also with no further step to bring it (review)
            scope.launch {
                opened.profile.values.map { it[ProfileNumber.GOAL_STEPS] }.distinctUntilChanged().drop(1).collect { goal ->
                    opened.database.steps().setGoal(Recorder.dayOf(System.currentTimeMillis() / StepLedger.MINUTE_MS, ZoneId.systemDefault()), goal)
                }
            }
            record(opened)
        }
    }

    /** Asks the counter for the steps it holds, to be written at once: for whoever shows them as they are made. */
    fun refresh() {
        listen()
        wanted.set(true)
        sensor.flush()
    }

    private fun listen() {
        if (!listening) listening = sensor.start()
    }

    /** Writes the counter's readings down as they come, for as long as the process lives. Nothing that goes wrong here ends it. */
    private suspend fun record(store: Store) {
        val dao = store.database.steps()
        var ledger: StepLedger? = null
        while (true) {
            val batch = ArrayList(readings.receive())
            // While the watch is awake the steps come one by one: written together every few seconds, not each in a
            // write of its own (review) – unless someone is looking
            if (!wanted.getAndSet(false)) delay(GATHER_MS)
            while (true) batch += readings.tryReceive().getOrNull() ?: break
            // What the ledger held before this batch: where it goes back to if the batch can't be written
            val before = ledger?.let { it.lastCount to it.lastElapsed }
            try {
                val current = ledger ?: ledger(dao).also { ledger = it }
                val now = SystemClock.elapsedRealtime()
                // The time of day of each step, worked out now: the watch's clock may have been set since the step was made
                val steps = current.take(batch, startedAt = System.currentTimeMillis() - now, now = now)
                val count = current.lastCount ?: continue
                val profile = store.profile.now()
                val minutes = Recorder.minutes(steps, profile.strideMm)
                dao.add(
                    minutes,
                    Recorder.days(minutes, ZoneId.systemDefault(), profile[ProfileNumber.GOAL_STEPS]),
                    Ledger(count = count, elapsed = current.lastElapsed ?: 0),
                    Recorder.keptFrom(System.currentTimeMillis() / StepLedger.MINUTE_MS),
                )
                if (steps.isNotEmpty()) contentResolver.notifyChange(HealthProvider.URI, null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Not written: the ledger goes back to what the database says – or, if that can't be read either, to
                // what it held before – and the counter's next reading brings these steps again. What went wrong is
                // said, never what was counted
                Log.w(TAG, "Steps not written: ${e.javaClass.simpleName}")
                ledger = try {
                    ledger(dao)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    before?.let { StepLedger(it.first, it.second) }
                }
            }
        }
    }

    private suspend fun ledger(dao: StepDao): StepLedger = dao.ledger().let { StepLedger(it?.count, it?.elapsed) }

    /** Returns once the user's storage is open: at once on a watch without a PIN, or already unlocked. */
    private suspend fun awaitUnlocked() {
        val users = getSystemService(UserManager::class.java)
        if (users.isUserUnlocked) return
        val unlocked = CompletableDeferred<Unit>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                unlocked.complete(Unit)
            }
        }
        ContextCompat.registerReceiver(this, receiver, IntentFilter(Intent.ACTION_USER_UNLOCKED), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            // Unlocked between the first look and the registration: the broadcast is past
            if (!users.isUserUnlocked) unlocked.await()
        } finally {
            unregisterReceiver(receiver)
        }
    }

    private companion object {
        const val TAG = "Health"

        /** How long steps are gathered before they are written when nobody is looking. */
        const val GATHER_MS = 10_000L
    }
}
