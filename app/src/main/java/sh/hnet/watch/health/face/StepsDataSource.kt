package sh.hnet.watch.health.face

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.PowerManager
import android.os.RemoteException
import android.util.Log
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceService
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import sh.hnet.watch.health.HealthActivity
import sh.hnet.watch.health.HealthApplication
import sh.hnet.watch.health.R
import sh.hnet.watch.health.data.Recorder
import sh.hnet.watch.health.profile.ProfileNumber
import sh.hnet.watch.health.steps.StepLedger
import sh.hnet.watch.health.ui.Format

/**
 * Today's steps for a slot of a watch face: Wear's own kind of source (androidx's data source service), so any host
 * of faces can ask it – on SecondOS the launcher, which gives the answer to the face. As a value in a range – the
 * steps against the day's goal, which a face draws as it likes – or as a short text; a tap on it opens Zdrowie.
 *
 * Asked, it first has the counter hand over what it holds ([HealthApplication.settle]): a face is looked at for a
 * moment, and the steps on it are the ones made up to that moment. Nothing of what is told is logged.
 *
 * The plain service, not androidx's coroutine wrapper: there whatever is thrown while answering – also the asker
 * having gone before its answer – ends the process, and this one is the watch's whole health app (review).
 */
class StepsDataSource : ComplicationDataSourceService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onComplicationRequest(request: ComplicationRequest, listener: ComplicationRequestListener) {
        shown = true
        scope.launch {
            answering.incrementAndGet()
            val data = try {
                answer(request.complicationType)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Nothing new is told; the next asking tries again
                Log.w(TAG, "Steps not told: ${e.javaClass.simpleName}")
                null
            } finally {
                answering.decrementAndGet()
            }
            try {
                listener.onComplicationData(data)
            } catch (e: RemoteException) {
                // Whoever asked is gone
            }
        }
    }

    private suspend fun answer(type: ComplicationType): ComplicationData {
        val app = applicationContext as HealthApplication
        // The storage opens a moment after the process starts (a face may ask that soon: both start with the watch);
        // one that stays closed – the watch never unlocked – has nothing to read: no data, said as such
        val store = withTimeoutOrNull(STORE_MS) { app.stores.filterNotNull().first() } ?: return NoDataComplicationData()
        app.settle()
        val day = store.database.steps().day(Recorder.dayOf(System.currentTimeMillis() / StepLedger.MINUTE_MS, ZoneId.systemDefault()))
        // A day keeps the goal it had; one without steps yet has the goal set now
        return data(type, day?.steps ?: 0, day?.goal ?: store.profile.now()[ProfileNumber.GOAL_STEPS])
    }

    /** What a face's editor shows of this source before it is chosen: a day well on its way. */
    override fun getPreviewData(type: ComplicationType): ComplicationData? = data(type, PREVIEW_STEPS, ProfileNumber.GOAL_STEPS.unset).takeIf { it !is NoDataComplicationData }

    override fun onComplicationActivated(complicationInstanceId: Int, type: ComplicationType) {
        shown = true
    }

    override fun onComplicationDeactivated(complicationInstanceId: Int) {
        shown = false
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun data(type: ComplicationType, steps: Int, goal: Int): ComplicationData {
        val written = Format.number(steps, resources.configuration.locales[0])
        val number = PlainComplicationText.Builder(written).build()
        val said = PlainComplicationText.Builder(getString(R.string.label_steps) + " " + written).build()
        val icon = MonochromaticImage.Builder(Icon.createWithResource(this, R.drawable.ic_footprint)).build()
        val open = PendingIntent.getActivity(this, 0, Intent(this, HealthActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        return when (type) {
            // The steps as they are, also past the goal: a face that writes the number itself reads it from here
            // (from Android 13 on the library refuses a value above its range; the watch is Android 11)
            ComplicationType.RANGED_VALUE ->
                RangedValueComplicationData.Builder(steps.toFloat(), 0f, goal.coerceAtLeast(1).toFloat(), said).setText(number).setMonochromaticImage(icon).setTapAction(open).build()
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(number, said).setMonochromaticImage(icon).setTapAction(open).build()
            else -> NoDataComplicationData()
        }
    }

    companion object {
        private const val TAG = "StepsDataSource"
        private const val PREVIEW_STEPS = 6200

        /** How long an asking waits for the storage to open; whoever asks waits a few seconds for its answer. */
        private const val STORE_MS = 2_000L

        /** A face shows the steps (it asked for them, and hasn't said it stopped): changes are worth telling. */
        @Volatile private var shown = false

        /** Askings being answered now: the steps they bring out of the counter are in their answers already. */
        private val answering = AtomicInteger()

        /**
         * Today's steps, or their goal, changed: whoever shows them on a face is told to ask again. Not for what an
         * asking itself brought out of the counter (it would be asked a second time for nothing), and not on a
         * sleeping watch, where nobody looks – a face is given its data anew when the watch wakes (review).
         */
        fun changed(context: Context) {
            if (!shown || answering.get() > 0 || context.getSystemService(PowerManager::class.java)?.isInteractive != true) return
            ComplicationDataSourceUpdateRequester.create(context, ComponentName(context, StepsDataSource::class.java)).requestUpdateAll()
        }
    }
}
