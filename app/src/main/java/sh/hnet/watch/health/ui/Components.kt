package sh.hnet.watch.health.ui

import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.foundation.pager.PagerDefaults
import androidx.wear.compose.foundation.pager.PagerState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ConfirmationDialog
import androidx.wear.compose.material3.ConfirmationDialogDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.LocalContentColor
import androidx.wear.compose.material3.LocalTextStyle
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.PagerScaffoldDefaults
import androidx.wear.compose.material3.RadioButton
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.ScreenScaffoldDefaults
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import kotlin.math.sqrt

/**
 * A screen with a list, as Settings' (its `SettingsList`, copied): black, the time, the header (two lines at most,
 * centred), then the rows; [edgeButton] at the bottom when the screen has one.
 */
@Composable
fun HealthList(
    title: String,
    edgeButton: (@Composable BoxScope.() -> Unit)? = null,
    content: TransformingLazyColumnScope.(TransformationSpec) -> Unit,
) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    val body: @Composable BoxScope.(PaddingValues) -> Unit = { padding ->
        TransformingLazyColumn(state = state, contentPadding = padding) {
            item {
                ListHeader(modifier = Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
                    Text(title, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            content(spec)
        }
    }
    val padding = listPadding()
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (edgeButton != null) {
            ScreenScaffold(scrollState = state, timeText = { HealthTimeText() }, edgeButton = edgeButton, content = body)
        } else {
            ScreenScaffold(scrollState = state, contentPadding = padding, timeText = { HealthTimeText() }, content = body)
        }
    }
}

/** The time at the top, in the format chosen in Settings: Wear's `TimeText` takes the format once, so it starts again whenever the setting changes (as Settings'). */
@Composable
fun HealthTimeText() {
    val resolver = LocalContext.current.contentResolver
    val uri = remember { Settings.System.getUriFor(Settings.System.TIME_12_24) }
    var format by remember { mutableStateOf(Settings.System.getString(resolver, Settings.System.TIME_12_24)) }
    DisposableEffect(uri) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean, changed: Uri?) {
                format = Settings.System.getString(resolver, Settings.System.TIME_12_24)
            }
        }
        resolver.registerContentObserver(uri, false, observer)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    key(format) { TimeText() }
}

/**
 * A list's padding: Wear M3's, with the bottom raised on a round screen until a full row (52 dp, the list's width) fits
 * inside the circle where the list ends (as Settings' and the launcher's lists; owner's test of 16 Dec 2026).
 */
@Composable
fun listPadding(): PaddingValues {
    val configuration = LocalConfiguration.current
    val default = ScreenScaffoldDefaults.contentPadding
    val side = default.calculateLeftPadding(LayoutDirection.Ltr)
    val top = default.calculateTopPadding()
    val bottom = if (configuration.isScreenRound) {
        maxOf(default.calculateBottomPadding(), fullRowBottomPadding(configuration.screenHeightDp.toFloat(), side.value, ButtonDefaults.Height.value).dp)
    } else {
        default.calculateBottomPadding()
    }
    return PaddingValues(start = side, top = top, end = side, bottom = bottom)
}

/** The bottom padding (dp) at which a row of [rowHeight] with fully rounded ends, as wide as the [screen] less [side] on each side, rests inside the circle. */
internal fun fullRowBottomPadding(screen: Float, side: Float, rowHeight: Float): Float {
    val radius = rowHeight / 2
    val halfWidth = screen / 2 - side
    val reach = screen / 2 - radius
    val below = sqrt((reach * reach - (halfWidth - radius) * (halfWidth - radius)).coerceAtLeast(0f))
    return screen / 2 - radius - below
}

/**
 * A row that opens something or acts: a tonal `Button` with its icon and the value as the secondary label. The
 * icon's color is the measure's where it stands for one (design SPEC §1.4), else `primary` as in Settings.
 */
@Composable
fun TransformingLazyColumnItemScope.NavRow(
    label: String,
    spec: TransformationSpec,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    @DrawableRes icon: Int? = null,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    labelColor: Color = Color.Unspecified,
    valueLines: Int = 2,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().transformedHeight(this, spec),
        transformation = SurfaceTransformation(spec),
        enabled = enabled,
        colors = ButtonDefaults.filledTonalButtonColors(),
        icon = icon?.let { { Icon(painterResource(it), contentDescription = null, tint = iconTint) } },
        secondaryLabel = value?.let { { Text(it, maxLines = valueLines, overflow = TextOverflow.Ellipsis) } },
        label = { Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis, color = labelColor) },
    )
}

/**
 * How a pager of a few pages comes to rest – the first screen's three, a measure's three pictures: one page at a time,
 * with Wear's spring, and turned already by a slow drag over a tenth of the page (the library's threshold for few
 * pages and for use on the move: its other one, for many, asks for over a third and lets a slow drag fall back).
 */
@Composable
fun pageFling(state: PagerState): TargetedFlingBehavior = PagerDefaults.snapFlingBehavior(
    state = state,
    maxFlingPages = 1,
    snapAnimationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
    snapPositionalThreshold = PagerScaffoldDefaults.LowSnapPositionalThreshold,
)

/**
 * [content] – one thing – in the middle of the room there is, at its own height; set smaller as a whole when that is
 * more than the room, which the largest font makes it on a round screen. Nothing of it is lost to the screen's edge,
 * and there is nothing to scroll. For pictures that stand alone on a screen: a measure's, the moment of congratulation.
 */
@Composable
fun Fitted(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val picture = measurables.single().measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
        val height = if (constraints.hasBoundedHeight) constraints.maxHeight else picture.height
        val scale = if (picture.height > height) height.toFloat() / picture.height else 1f
        layout(constraints.maxWidth, height) {
            picture.placeWithLayer((constraints.maxWidth - picture.width) / 2, (height - picture.height) / 2) {
                scaleX = scale
                scaleY = scale
            }
        }
    }
}

/** An on/off row (Settings' `SwitchRow`): `SwitchButton`. */
@Composable
fun TransformingLazyColumnItemScope.SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, spec: TransformationSpec, value: String? = null) {
    SwitchButton(
        checked = checked,
        onCheckedChange = onChange,
        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
        transformation = SurfaceTransformation(spec),
        // What the switch does, where its name doesn't say it all: as many lines as it takes (design board HN12)
        secondaryLabel = value?.let { { Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis) } },
        // Three lines for the name too: beside the switch "Wyłącz powiadomienia w nocy" takes them
        label = { Text(label, maxLines = 3, overflow = TextOverflow.Ellipsis) },
    )
}

/** One choice of several: `RadioButton`, with what the choice means or gives as its secondary label. */
@Composable
fun TransformingLazyColumnItemScope.RadioRow(label: String, selected: Boolean, onSelect: () -> Unit, spec: TransformationSpec, value: String? = null) {
    RadioButton(
        selected = selected,
        onSelect = onSelect,
        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
        transformation = SurfaceTransformation(spec),
        secondaryLabel = value?.let { { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis) } },
        label = { Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
    )
}

/**
 * One line that has to fit where it stands, in [style]: where it doesn't, it is set smaller until it does. For a
 * word that can't break – Wear's `EdgeButton` would break a long one in the middle at a large font size –, and for
 * what a stepper's button says.
 */
@Composable
fun FittedText(text: String, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current, textAlign: TextAlign = TextAlign.Center) {
    BasicText(
        text = text,
        modifier = modifier,
        style = style.merge(color = LocalContentColor.current, textAlign = textAlign),
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(minFontSize = FITTED_MIN, maxFontSize = style.fontSize, stepSize = 0.5.sp),
    )
}

/**
 * The smallest a fitted line is set, before the font scale: the longest name on the stepper's button ("Tkanka
 * tłuszczowa") needs it at the largest font size, where 10 sp was still too wide (seen on the emulator). What
 * doesn't fit even so ends in an ellipsis.
 */
private val FITTED_MIN = 8.sp

/** A line of text in a list: `bodySmall` in `onSurfaceVariant`, centred. */
@Composable
fun TransformingLazyColumnItemScope.StaticLine(text: String, spec: TransformationSpec) {
    Text(
        text,
        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

/** A success said for a moment ("Usunięto"): Wear M3's success pop-up – colors, icon, Confirm haptic – with the text in lines under the icon (as Settings'). */
@Composable
fun SuccessPopup(visible: Boolean, text: String, onDismiss: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(visible) { if (visible) haptics.performHapticFeedback(HapticFeedbackType.Confirm) }
    ConfirmationDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        text = { Text(text, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
        colors = ConfirmationDialogDefaults.successColors(),
    ) {
        ConfirmationDialogDefaults.SuccessIcon()
    }
}

/** It couldn't be deleted: the sign of something gone wrong, no words (there is nothing the user could do about it). */
@Composable
fun FailureSign(visible: Boolean, onDismiss: () -> Unit) {
    ConfirmationDialog(visible = visible, onDismissRequest = onDismiss, text = null, colors = ConfirmationDialogDefaults.failureColors()) {
        ConfirmationDialogDefaults.GenericFailureIcon()
    }
}
