package sh.hnet.watch.health.ui

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.compose.foundation.requestFocusOnHierarchyActive
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.IconToggleButton
import androidx.wear.compose.material3.IconToggleButtonDefaults
import androidx.wear.compose.material3.LevelIndicator
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.touchTargetAwareSize
import kotlin.math.abs
import kotlinx.coroutines.delay
import sh.hnet.watch.health.R
import sh.hnet.watch.health.media.Playback
import sh.hnet.watch.health.media.PlaybackInfo

/**
 * The music beside a workout (owner, 23 Dec 2026: always there, a swipe to the left away from the workout's pages; in
 * place of the design's last page under them, there only while something plays – SPEC §4.4): the launcher's playback
 * screen as a page, the very same (owner; its `ui/PlaybackScreen`) – what the phone, or a player on the watch, plays,
 * over its cover, previous, play or pause and next, the time and the progress along the edge. The crown, which has
 * nothing to turn here, changes the volume. [music]: null while nothing is played. [shown]: it is the page looked at;
 * kept ready out of sight beside the workout, it counts nothing and nothing moves on it.
 */
@Composable
fun MusicPage(playback: Playback, music: PlaybackInfo?, shown: Boolean) {
    val latest by rememberUpdatedState(music)
    val position = if (music != null) rememberPosition(music, shown) else 0
    // The crown: the volume, one step a notch's worth; its indicator shows while turning and for a moment after
    var turned by remember { mutableFloatStateOf(0f) }
    var volumeTouched by remember { mutableLongStateOf(0L) }
    var volumeShown by remember { mutableStateOf(false) }
    LaunchedEffect(volumeTouched) {
        if (volumeTouched == 0L) return@LaunchedEffect
        volumeShown = true
        delay(VOLUME_SHOWN_MS)
        volumeShown = false
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .onRotaryScrollEvent { event ->
                if ((latest?.volumeMax ?: 0) > 0) {
                    turned += event.verticalScrollPixels
                    if (abs(turned) >= ROTARY_STEP_PX) {
                        playback.adjustVolume(up = turned > 0)
                        turned = 0f
                        volumeTouched = SystemClock.elapsedRealtime()
                    }
                }
                true
            }
            .requestFocusOnHierarchyActive()
            .focusable(),
    ) {
        music?.cover?.let { Cover(it) }
        ScreenScaffold(timeText = { HealthTimeText() }) {
            if (music == null) Silence() else Player(music, position, playback, shown)
        }
        if (volumeShown && music != null && music.volumeMax > 0) {
            val description = stringResource(R.string.playback_volume)
            LevelIndicator(
                value = { latest?.let { it.volume / it.volumeMax.coerceAtLeast(1).toFloat() } ?: 0f },
                modifier = Modifier.align(Alignment.CenterStart).semantics { contentDescription = description },
            )
        } else if (music != null && music.duration > 0) {
            Progress(position.toFloat() / music.duration)
        }
    }
}

/** Nothing is played. */
@Composable
private fun Silence() {
    Column(Modifier.fillMaxSize().padding(horizontal = TEXT_MARGIN), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(painterResource(R.drawable.ic_music_note), contentDescription = null, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.label_nothing_playing), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Player(music: PlaybackInfo, position: Long, playback: Playback, shown: Boolean) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        // The lines of text keep clear of the round edge; the controls take the screen's width, which they need
        Row(Modifier.padding(horizontal = TEXT_MARGIN), verticalAlignment = Alignment.CenterVertically) {
            // With a cover the phone's mark; without one the app's own icon, when there is one
            val icon = music.appIcon.takeIf { music.cover == null }
            if (icon != null) {
                Image(remember(icon) { icon.asImageBitmap() }, contentDescription = null, modifier = Modifier.size(14.dp))
            } else if (music.fromPhone) {
                Icon(painterResource(R.drawable.ic_mobile), contentDescription = stringResource(R.string.label_from_phone), modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            music.appName?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp))
            }
        }
        Text(music.title.orEmpty(), Modifier.padding(horizontal = TEXT_MARGIN).titleMarquee(moves = shown), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground, maxLines = 1)
        Text(
            if (music.phoneAway) stringResource(R.string.phone_not_connected) else music.artist.orEmpty(),
            Modifier.padding(horizontal = TEXT_MARGIN),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            // A missing action disables its button – without the phone the bridge offers none –; it keeps its place, so play/pause stays centred
            IconButton(onClick = playback::previous, enabled = music.canPrevious) {
                Icon(painterResource(R.drawable.ic_skip_previous), contentDescription = stringResource(R.string.playback_previous))
            }
            PlayPauseButton(music, playback, moves = shown)
            IconButton(onClick = playback::next, enabled = music.canNext) {
                Icon(painterResource(R.drawable.ic_skip_next), contentDescription = stringResource(R.string.playback_next))
            }
        }
        Spacer(Modifier.height(4.dp))
        // A stream without a length shows no time; the line keeps its place, so the controls stand where they always do
        Text(
            if (music.duration > 0) stringResource(R.string.playback_time, Format.clock(position), Format.clock(music.duration)) else "",
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/** Where the playback is, on whole seconds of its own while the screen is on. */
@Composable
private fun rememberPosition(music: PlaybackInfo, shown: Boolean): Long {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(music, shown, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            now = SystemClock.elapsedRealtime()
            // Nothing to count without a length, nor at the end, where the position stands still
            while (music.playing && shown && music.duration > 0) {
                val position = music.positionAt(now)
                if (position >= music.duration) break
                delay(((1000 - position % 1000) / music.speed).toLong().coerceIn(50, 1000))
                now = SystemClock.elapsedRealtime()
            }
        }
    }
    // Never before the state itself: the first frame after a change still has the clock of the one before
    return music.positionAt(now.coerceAtLeast(music.positionAt))
}

/** How much of it has been played, [part], along the edge: from 28° to 332° of the circle, clockwise from the top: the time's place stays free. */
@Composable
private fun BoxScope.Progress(part: Float) {
    // The component reads its progress in a function it keeps from its first composition: what that reads must be state
    val progress by rememberUpdatedState(part)
    CircularProgressIndicator(progress = { progress }, modifier = Modifier.matchParentSize(), startAngle = PROGRESS_START, endAngle = PROGRESS_END, strokeWidth = 5.dp)
}

/** The cover under Wear M3's own scrim over a picture, the one its image cards draw. */
@Composable
private fun Cover(cover: Bitmap) {
    val image = remember(cover) { BitmapPainter(cover.asImageBitmap()) }
    Image(CardDefaults.containerPainter(image = image, contentScale = ContentScale.Crop), contentDescription = null, modifier = Modifier.fillMaxSize().blackRim(), contentScale = ContentScale.FillBounds)
}

/** The cover's edge, left black: the progress arc is as smooth as its edge is thin, and a bright cover shone through it there (owner, 24 Dec 2026). */
private fun Modifier.blackRim(): Modifier = drawWithContent {
    drawContent()
    // Half of the line lies outside the circle
    drawCircle(Color.Black, style = Stroke(COVER_RIM.toPx() * 2))
}

/** Play or pause, as the launcher's playback screen has it: Wear M3's toggle, a circle while playing and the theme's medium shape while paused; while the playback starts up, the indeterminate indicator in place of the icon. */
@Composable
private fun PlayPauseButton(music: PlaybackInfo, playback: Playback, moves: Boolean) {
    val playing = music.playing || music.buffering
    val label = stringResource(if (playing) R.string.playback_pause else R.string.playback_play)
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    IconToggleButton(
        checked = playing,
        onCheckedChange = { if (playing) playback.pause() else playback.play() },
        modifier = Modifier.touchTargetAwareSize(IconToggleButtonDefaults.LargeSize).semantics { contentDescription = label },
        enabled = if (playing) music.canPause else music.canPlay,
        colors = IconToggleButtonDefaults.colors(checkedContainerColor = primary, checkedContentColor = onPrimary, uncheckedContainerColor = primary, uncheckedContentColor = onPrimary),
        shapes = IconToggleButtonDefaults.variantAnimatedShapes(uncheckedShape = MaterialTheme.shapes.medium, checkedShape = CircleShape),
    ) {
        if (music.buffering && moves) {
            CircularProgressIndicator(Modifier.size(IconToggleButtonDefaults.LargeIconSize))
        } else {
            Icon(painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play_arrow), contentDescription = null, modifier = Modifier.size(IconToggleButtonDefaults.LargeIconSize))
        }
    }
}

/**
 * A title's scrolling when it is too long for its line, with both ends fading out over [TITLE_FADE] instead of being
 * cut – the family's, from Music's player and the launcher's playback screen (`titleMarquee`): the fade at the start
 * lies in the margin before the text, so a title at rest stays whole. A title that fits its line doesn't scroll and
 * isn't faded, and nothing is drawn again while it rests. [moves]: false while nobody sees it – a title that scrolls
 * asks for every frame, its pauses and a page out of sight included.
 */
@Composable
private fun Modifier.titleMarquee(moves: Boolean): Modifier {
    // A title that fits doesn't scroll, so its ends stay sharp. Written while measuring and read while drawing only.
    var scrolls by remember { mutableStateOf(false) }
    return this
        .layout { measurable, constraints ->
            val width = TITLE_FADE.roundToPx()
            val placeable = measurable.measure(constraints.copy(maxWidth = constraints.maxWidth + width))
            // The marquee is as wide as its text up to the width offered, so one that fills it has more text than room
            scrolls = placeable.width >= constraints.maxWidth + width
            layout(placeable.width - width, placeable.height) { placeable.place(-width, 0) }
        }
        .graphicsLayer { compositingStrategy = if (scrolls) CompositingStrategy.Offscreen else CompositingStrategy.Auto }
        .drawWithContent {
            drawContent()
            if (!scrolls) return@drawWithContent
            val width = TITLE_FADE.toPx()
            drawRect(
                Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), startX = 0f, endX = width),
                size = Size(width, size.height),
                blendMode = BlendMode.DstIn,
            )
            drawRect(
                Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = size.width - width, endX = size.width),
                topLeft = Offset(size.width - width, 0f),
                size = Size(width, size.height),
                blendMode = BlendMode.DstIn,
            )
        }
        .basicMarquee(iterations = if (moves) Int.MAX_VALUE else 0, repeatDelayMillis = TITLE_PAUSE_MS, initialDelayMillis = TITLE_PAUSE_MS)
        .padding(start = TITLE_FADE)
}

/** How long a scrolling title rests at its start, before the first pass and between passes: time to read it. */
private const val TITLE_PAUSE_MS = 5000
private val TITLE_FADE = 12.dp
private val TEXT_MARGIN = 28.dp

/** A notch's worth of the crown's turn, as the launcher's playback screen has it. */
private const val ROTARY_STEP_PX = 48f
private const val VOLUME_SHOWN_MS = 2_000L

private val COVER_RIM = 1.dp

// Wear measures angles from three o'clock: 28° and 332° from the top
private const val PROGRESS_START = 270f + 28f
private const val PROGRESS_END = 270f + 332f - 360f
