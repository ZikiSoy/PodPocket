package me.ziki.podpocket

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.session.MediaController
import kotlinx.coroutines.delay

private val SPEEDS = listOf(1f, 1.25f, 1.5f, 1.75f, 2f, 0.8f)

/** What the player UI shows, re-read twice a second. */
private class PlayerUi(
    val title: String,
    val show: String,
    val art: String?,
    val pos: Long,
    val dur: Long,
    val playing: Boolean,
    val speed: Float,
    val queued: Int,
)

@Composable
private fun rememberPlayerUi(c: MediaController, saved: Map<String, EpState>): PlayerUi? {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(c) {
        while (true) {
            delay(500)
            tick++
        }
    }
    @Suppress("UNUSED_VARIABLE") val t = tick
    val item = c.currentMediaItem ?: return null
    val md = c.mediaMetadata
    // Before the audio loads the player doesn't know the length (and may say 0):
    // show the saved progress meanwhile instead of jumping from 0.
    val st = saved[item.mediaId]
    val live = c.duration.takeIf { it > 0 && it != C.TIME_UNSET }
    val dur = live ?: st?.durationMs?.takeIf { it > 0 } ?: 0L
    val pos = if (live == null && c.currentPosition <= 0 && st != null && !st.played) st.positionMs else c.currentPosition
    return PlayerUi(
        title = md.title?.toString() ?: "",
        show = md.artist?.toString() ?: "",
        art = md.artworkUri?.toString(),
        pos = pos,
        dur = dur,
        playing = c.isPlaying,
        speed = c.playbackParameters.speed,
        queued = (PlayQueue.endOfUserQueue(c) - c.currentMediaItemIndex - 1).coerceAtLeast(0),
    )
}

private fun speedLabel(s: Float) = if (s % 1f == 0f) "${s.toInt()}×" else "$s×"

private fun cycleSpeed(c: MediaController) {
    val i = SPEEDS.indexOfFirst { kotlin.math.abs(it - c.playbackParameters.speed) < 0.01f }
    c.setPlaybackSpeed(SPEEDS[(i + 1) % SPEEDS.size])
}

/**
 * Compact floating player above the bottom edge: artwork, title, play/pause, +30 s and the
 * Up next count, with a thin progress line. Tap or swipe up for the full player.
 */
@Composable
fun MiniPlayer(
    controller: MediaController?,
    saved: Map<String, EpState>,
    onExpand: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    controller ?: return
    val ui = rememberPlayerUi(controller, saved) ?: return
    val density = LocalDensity.current
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp)) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            shadowElevation = 6.dp,
            modifier = Modifier.fillMaxWidth()
                .clickable(onClick = onExpand)
                .pointerInput(Unit) {
                    var dragged = 0f
                    detectVerticalDragGestures(
                        onDragStart = { dragged = 0f },
                        onDragEnd = { if (dragged < -with(density) { 32.dp.toPx() }) onExpand() },
                        onVerticalDrag = { change, dy -> dragged += dy; change.consume() },
                    )
                },
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().height(64.dp).padding(start = 8.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Artwork(ui.art, 48.dp, corner = 10.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(ui.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            ui.show, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { if (ui.playing) controller.pause() else controller.play() }) {
                        Icon(
                            if (ui.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (ui.playing) "Pause" else "Play",
                            modifier = Modifier.size(30.dp),
                        )
                    }
                    IconButton(onClick = { controller.seekForward() }) {
                        Icon(Icons.Filled.Forward30, contentDescription = "Forward 30 seconds")
                    }
                    IconButton(onClick = onOpenQueue) {
                        BadgedBox(badge = { if (ui.queued > 0) Badge { Text("${ui.queued}") } }) {
                            Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = "Up next")
                        }
                    }
                }
                LinearProgressIndicator(
                    progress = { if (ui.dur > 0) (ui.pos.toFloat() / ui.dur).coerceIn(0f, 1f) else 0f },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    drawStopIndicator = {},
                    gapSize = 0.dp,
                )
            }
        }
    }
}

/**
 * Full player (in a sheet): big artwork, title and show, scrubber with times, large
 * transport controls, and speed / Up next underneath. Swipe up on the artwork for Up next.
 */
@Composable
fun NowPlaying(controller: MediaController, saved: Map<String, EpState>, onOpenQueue: () -> Unit) {
    val ui = rememberPlayerUi(controller, saved) ?: return
    val density = LocalDensity.current
    var dragging by remember { mutableStateOf<Float?>(null) }
    Column(
        Modifier.fillMaxSize().padding(horizontal = 24.dp).padding(bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(0.5f))
        Artwork(
            ui.art,
            Modifier.fillMaxWidth(0.86f).widthIn(max = 360.dp).aspectRatio(1f)
                .shadow(16.dp, RoundedCornerShape(20.dp))
                .pointerInput(Unit) {
                    var dragged = 0f
                    detectVerticalDragGestures(
                        onDragStart = { dragged = 0f },
                        onDragEnd = { if (dragged < -with(density) { 48.dp.toPx() }) onOpenQueue() },
                        onVerticalDrag = { _, dy -> dragged += dy },
                    )
                },
            corner = 20.dp,
        )
        Spacer(Modifier.height(28.dp))
        Text(
            ui.title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            ui.show, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(20.dp))

        val shownPos = dragging?.let { (it * ui.dur).toLong() } ?: ui.pos
        Slider(
            value = dragging ?: if (ui.dur > 0) (ui.pos.toFloat() / ui.dur).coerceIn(0f, 1f) else 0f,
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { controller.seekTo((it * ui.dur).toLong()) }
                dragging = null
            },
            enabled = ui.dur > 0,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatMs(shownPos), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "-" + formatMs((ui.dur - shownPos).coerceAtLeast(0)),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(16.dp))

        // Transport: −10 s · play/pause · +30 s, with next episode at the side.
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { cycleSpeed(controller) }, modifier = Modifier.width(64.dp)) {
                Text(speedLabel(ui.speed), style = MaterialTheme.typography.titleMedium)
            }
            IconButton(onClick = { controller.seekBack() }, modifier = Modifier.size(56.dp)) {
                Icon(Icons.Filled.Replay10, contentDescription = "Back 10 seconds", modifier = Modifier.size(34.dp))
            }
            FilledIconButton(
                onClick = { if (ui.playing) controller.pause() else controller.play() },
                modifier = Modifier.size(76.dp),
            ) {
                Icon(
                    if (ui.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (ui.playing) "Pause" else "Play",
                    modifier = Modifier.size(42.dp),
                )
            }
            IconButton(onClick = { controller.seekForward() }, modifier = Modifier.size(56.dp)) {
                Icon(Icons.Filled.Forward30, contentDescription = "Forward 30 seconds", modifier = Modifier.size(34.dp))
            }
            IconButton(
                onClick = { controller.seekToNextMediaItem() },
                enabled = controller.hasNextMediaItem(),
                modifier = Modifier.width(64.dp),
            ) {
                Icon(Icons.Filled.SkipNext, contentDescription = "Next episode", modifier = Modifier.size(30.dp))
            }
        }
        Spacer(Modifier.weight(1f))

        OutlinedButton(onClick = onOpenQueue) {
            Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (ui.queued > 0) "Up next · ${ui.queued}" else "Up next")
        }
    }
}
