package me.ziki.podpocket

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VerticalAlignBottom
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController

/**
 * Contents of the "Up next" sheet that slides up from the player:
 * now playing → your queue → what follows it (order setting + the auto-picked episode).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueSheet(vm: AppViewModel, controller: MediaController) {
    // Re-read the playlist whenever the player changes.
    var version by remember { mutableIntStateOf(0) }
    DisposableEffect(controller) {
        val l = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                version++
            }
        }
        controller.addListener(l)
        onDispose { controller.removeListener(l) }
    }
    val seen = version
    val cur = controller.currentMediaItemIndex
    val all = remember(seen) { (0 until controller.mediaItemCount).map { controller.getMediaItemAt(it) } }
    val end = PlayQueue.endOfUserQueue(controller)
    val mine = remember(seen) { ((cur + 1) until end).map { it to all[it] } }
    val auto = all.getOrNull(end)?.takeIf { end > cur && it.isAuto }

    LazyColumn(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Up next", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (mine.isNotEmpty()) TextButton(onClick = { vm.clearQueue(controller) }) { Text("Clear queue") }
            }
        }

        all.getOrNull(cur)?.let { now ->
            item { Section("Now playing") }
            item(key = "now") { QueueRow(now, trailing = { NowPlayingMark() }) }
        }

        item { Section(if (mine.isEmpty()) "Your queue" else "Your queue · ${mine.size}") }
        if (mine.isEmpty()) {
            item {
                Text(
                    "Empty. On any episode, tap ⋮ → Play next or Add to queue.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
        items(mine, key = { (i, item) -> "q$i-${item.mediaId}" }) { (i, item) ->
            QueueRow(
                item,
                onClick = { vm.playFromQueue(controller, i) },
                trailing = {
                    IconButton(onClick = { vm.removeFromQueue(controller, i) }, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Filled.Close, "Remove from queue", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    QueueItemMenu(
                        onPlay = { vm.playFromQueue(controller, i) },
                        onTop = { vm.moveInQueue(controller, i, cur + 1) },
                        onBottom = { vm.moveInQueue(controller, i, end - 1) },
                    )
                },
            )
        }

        item { Column {
            Section("Then")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                AutoNext.entries.forEachIndexed { n, mode ->
                    SegmentedButton(
                        selected = vm.autoNext == mode,
                        onClick = { vm.updateAutoNext(controller, mode) },
                        shape = SegmentedButtonDefaults.itemShape(n, AutoNext.entries.size),
                        icon = {},
                        label = { Text(mode.label, maxLines = 1, style = MaterialTheme.typography.labelMedium) },
                    )
                }
            }
            Text(
                vm.autoNext.hint + if (vm.autoNext != AutoNext.OFF) " from the same show." else ".",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 4.dp),
            )
        } }
        if (auto != null) {
            item(key = "auto") { QueueRow(auto, onClick = { vm.playFromQueue(controller, end) }) }
        }
    }
}

@Composable
private fun Section(text: String) {
    Text(
        text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun NowPlayingMark() {
    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.GraphicEq, "Now playing", tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun QueueRow(
    item: MediaItem,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) {
    val md = item.mediaMetadata
    Row(
        Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(md.artworkUri?.toString(), 44.dp, corner = 6.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                md.title?.toString() ?: "", style = MaterialTheme.typography.bodyLarge,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text(
                md.artist?.toString() ?: "", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        trailing()
    }
}

@Composable
private fun QueueItemMenu(onPlay: () -> Unit, onTop: () -> Unit, onBottom: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(40.dp)) {
            Icon(Icons.Filled.MoreVert, "More", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Play now") }, leadingIcon = { Icon(Icons.Filled.PlayArrow, null) },
                onClick = { onPlay(); open = false },
            )
            DropdownMenuItem(
                text = { Text("Move to top") }, leadingIcon = { Icon(Icons.Filled.VerticalAlignTop, null) },
                onClick = { onTop(); open = false },
            )
            DropdownMenuItem(
                text = { Text("Move to bottom") }, leadingIcon = { Icon(Icons.Filled.VerticalAlignBottom, null) },
                onClick = { onBottom(); open = false },
            )
        }
    }
}
