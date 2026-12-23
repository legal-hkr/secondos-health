package sh.hnet.watch.health.ui

import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

/**
 * Whether the watch sleeps with this on its always-on screen: Android has the screen in its low-power state then, and
 * leaves what was in front there. (Wear's own word for it comes from its services, which SecondOS doesn't have.)
 */
@Composable
fun rememberDimmed(): Boolean {
    val context = LocalContext.current
    val displays = remember(context) { context.getSystemService(DisplayManager::class.java) }
    fun now() = displays.getDisplay(Display.DEFAULT_DISPLAY)?.state.let { it == Display.STATE_DOZE || it == Display.STATE_DOZE_SUSPEND }
    var dimmed by remember { mutableStateOf(now()) }
    DisposableEffect(displays) {
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayChanged(id: Int) {
                if (id == Display.DEFAULT_DISPLAY) dimmed = now()
            }

            override fun onDisplayAdded(id: Int) = Unit
            override fun onDisplayRemoved(id: Int) = Unit
        }
        displays.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        dimmed = now()
        onDispose { displays.unregisterDisplayListener(listener) }
    }
    return dimmed
}

/** Figures on the always-on screen: thin, so that few points of it are lit (design SPEC §4.5). */
fun TextStyle.thin(): TextStyle = copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Thin)

/** Words there: at their usual size, not in bold. */
fun TextStyle.regular(): TextStyle = copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal)
