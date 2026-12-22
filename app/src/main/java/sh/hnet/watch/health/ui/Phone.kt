package sh.hnet.watch.health.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import sh.hnet.watch.health.HealthApplication
import sh.hnet.watch.health.R
import sh.hnet.watch.health.data.Recorder
import sh.hnet.watch.health.steps.StepLedger
import java.time.ZoneId
import java.util.Date
import java.util.Locale

/**
 * Whether what the watch measured goes to the phone, as the bridge (`sh.hnet.watch.bridge`) has it: a phone is
 * paired, and the watch's switch "Dane o zdrowiu" (Settings › Telefon) is on. From the bridge's own provider, behind
 * the signature permission `sh.hnet.watch.permission.BRIDGE`; false when the bridge can't be asked, null until it has
 * answered. Followed for as long as the app is on screen, read once for all its screens (as the day's numbers are):
 * a row that first says "Wyłączone" and then something else would change under the finger.
 */
@Composable
fun rememberSendingToPhone(): Boolean? {
    val context = LocalContext.current.applicationContext
    val sending by produceState<Boolean?>(initialValue = null, context) {
        callbackFlow {
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    trySend(Unit)
                }
            }
            context.contentResolver.registerContentObserver(BRIDGE_STATE, false, observer)
            trySend(Unit)
            awaitClose { context.contentResolver.unregisterContentObserver(observer) }
        }.conflate().map { sendingToPhone(context) }
            // An image without the bridge has no provider to observe (registering throws): nothing goes anywhere
            .catch { emit(false) }
            .flowOn(Dispatchers.IO)
            .collect { value = it }
    }
    return sending
}

private fun sendingToPhone(context: Context): Boolean = try {
    val state = context.contentResolver.call(BRIDGE, "state", null, null)
    state != null && state.getBoolean("paired") && state.getBoolean("from_phone_health", true)
} catch (e: Exception) {
    // An image without the bridge, or one that doesn't answer: nothing goes anywhere
    false
}

/**
 * The value of the settings' row "Telefon" (design SPEC §7.1): "Wyłączone" while nothing goes to the phone;
 * "Przesłano: dziś, 10:40" once the phone has taken something; nothing while it hasn't yet, or while [sending] isn't
 * known.
 */
@Composable
fun phoneSummary(store: HealthApplication.Store, sending: Boolean?, locale: Locale): String? {
    val context = LocalContext.current
    val sync by remember(store) { store.database.steps().observeSync() }.collectAsStateWithLifecycle(initialValue = null)
    if (sending == null) return null
    if (!sending) return stringResource(R.string.label_phone_off)
    val at = sync?.takenAt?.takeIf { it > 0 } ?: return null
    return stringResource(R.string.label_phone_sent, onDay(at, DateFormat.getTimeFormat(context).format(Date(at)), locale))
}

/** [text] – a time, or what there was – after the day [at] (ms since 1970) lies in: "dziś, 10:40", "wczoraj, 52 min", "12 gru, 10:40". */
@Composable
fun onDay(at: Long, text: String, locale: Locale): String = when {
    DateUtils.isToday(at) -> stringResource(R.string.date_today_at, text)
    DateUtils.isToday(at + DateUtils.DAY_IN_MILLIS) -> stringResource(R.string.date_yesterday_at, text)
    else -> stringResource(R.string.value_join, Format.dayOfMonth(Recorder.dayOf(at / StepLedger.MINUTE_MS, ZoneId.systemDefault()), locale), text)
}

/** Opens the page "Telefon" of the watch's Settings, where the switch "Dane o zdrowiu" is. Nothing on an image without it. */
fun openPhoneSettings(context: Context) {
    try {
        // Settings alone: no other app answers this action in its place
        context.startActivity(Intent(PHONE_SETTINGS).setPackage(SETTINGS_PACKAGE))
    } catch (_: ActivityNotFoundException) {
    }
}

private val BRIDGE = "content://sh.hnet.watch.bridge.link/".toUri()
private val BRIDGE_STATE = "content://sh.hnet.watch.bridge.link/state".toUri()
private const val PHONE_SETTINGS = "sh.hnet.watch.settings.action.PHONE"
private const val SETTINGS_PACKAGE = "sh.hnet.watch.settings"
