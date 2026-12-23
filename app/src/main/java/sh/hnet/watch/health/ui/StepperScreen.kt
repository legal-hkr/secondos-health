package sh.hnet.watch.health.ui

import android.os.SystemClock
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.LevelIndicator
import androidx.wear.compose.material3.LocalContentColor
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Stepper
import kotlin.math.abs
import sh.hnet.watch.health.R

/**
 * A full-screen `Stepper` for a number that is set and then confirmed (Settings' own stepper, copied, with Wear M3's
 * documented variant of it: a button in the middle – `StepperWithButtonSample`). The button shows the [value] with
 * what it is the value of – its name ([title]) and its symbol ([icon], as on Wear's own screens; owner: not a check
 * mark). A tap confirms ([onDone]); a swipe to the right leaves without – as "Gotowe" under the year's picker
 * (owner, 20 Dec 2026: with nothing to confirm with, one couldn't tell that a height was set).
 *
 * A [LevelIndicator] on the edge; the crown steps too, one step per 48 px (Wear M3's `Stepper` has no crown of its
 * own, as the launcher's).
 */
@Composable
fun StepperScreen(
    title: String,
    step: Int,
    steps: IntRange,
    value: String,
    onStep: (Int) -> Unit,
    onDone: () -> Unit,
    @DrawableRes icon: Int,
    iconTint: Color = Color.Unspecified,
) {
    val focus = remember { FocusRequester() }
    // A tap within the system's double-tap time of the one that opened this screen is the second half of a double
    // tap, not a confirmation: a row tapped twice would open its stepper and confirm, unseen, the value it opens on (review)
    val shownAt = remember { SystemClock.uptimeMillis() }
    val doubleTap = LocalViewConfiguration.current.doubleTapTimeoutMillis
    var turned by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun set(next: Int) {
        val clamped = next.coerceIn(steps.first, steps.last)
        if (clamped != step) onStep(clamped)
    }
    // Without the time: the stepper's "+" takes the screen's top, and the time would lie on it (owner, 20 Dec 2026;
    // Wear's own pictures of the stepper show none either)
    ScreenScaffold(timeText = {}) {
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .onRotaryScrollEvent { event ->
                    turned += event.verticalScrollPixels
                    if (abs(turned) >= ROTARY_STEP_PX) {
                        set(step + if (turned > 0) 1 else -1)
                        turned = 0f
                    }
                    true
                }
                .focusRequester(focus)
                .focusable(),
        ) {
            // As the launcher's: the first step shows a sliver, the last a full bar
            LevelIndicator(value = { (step - steps.first + 1).toFloat() / (steps.last - steps.first + 1) }, modifier = Modifier.align(Alignment.CenterStart))
            Stepper(
                value = step,
                onValueChange = ::set,
                valueProgression = steps,
                decreaseIcon = { Icon(painterResource(R.drawable.ic_remove), contentDescription = null) },
                increaseIcon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
            ) {
                Button(
                    onClick = { if (SystemClock.uptimeMillis() - shownAt >= doubleTap) onDone() },
                    // As wide as there is room, whatever it says: Wear's button is as wide as its text, and would
                    // grow and shrink with every step ("71 kg", "71,5 kg") (review)
                    modifier = Modifier.padding(horizontal = SIDE).fillMaxWidth(),
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    // In the button's own color, or in its measure's (design SPEC §1.4: icons beside values)
                    icon = { Icon(painterResource(icon), contentDescription = null, tint = if (iconTint == Color.Unspecified) LocalContentColor.current else iconTint) },
                    // Both in one line each: a long name ("Tkanka tłuszczowa") is set smaller, not cut
                    secondaryLabel = { FittedText(title, textAlign = TextAlign.Start) },
                    label = { FittedText(value, textAlign = TextAlign.Start) },
                )
            }
        }
    }
}

/** Beside the button in the middle: it keeps clear of the level indicator on the edge. */
private val SIDE = 24.dp

/** The crown's rotation per step: about a notch (the launcher's value). */
private const val ROTARY_STEP_PX = 48f
