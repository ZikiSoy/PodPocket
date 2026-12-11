package me.ziki.podpocket

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VerticalAlignBottom
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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

/** The play queue: what's playing, what's up next, and what happens when it runs out. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun QueueScreen(vm: AppViewModel, controller: MediaController?) {
    if (controller == null) return
    // Re-read the queue whenever the player's playlist or current item changes.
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
    val seen = version // read so the list below refreshes on player changes
    val cur = controller.currentMediaItemIndex
    val items = remember(seen) { (0 until controller.mediaItemCount).map { controller.getMediaItemAt(it) } }

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Text(
                "When the queue runs out", style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (mode in AutoNext.entries) {
                    androidx.compose.material3.FilterChip(
                        selected = vm.autoNext == mode,
                        onClick = { vm.updateAutoNext(controller, mode) },
                        label = { Text(mode.label) },
                    )
                }
            }
            Text(
                when (vm.autoNext) {
                    AutoNext.IN_ORDER -> "Adds the next newer unplayed episode of the same show."
                    AutoNext.NEWEST_FIRST -> "Adds the next older unplayed episode of the same show."
                    AutoNext.RANDOM -> "Adds a random unplayed episode from the same show."
                    AutoNext.OFF -> "Playback stops after the last episode."
                },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp),
            )
        }
        if (items.isEmpty()) {
            item {
                Text(
                    "Nothing queued. Use ⋮ → Play next or Add to end of queue on any episode.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp),
                )
            }
        }
        itemsIndexed(items, key = { i, it -> "$i-${it.mediaId}" }) { i, item ->
            if (i == cur) SectionLabel("Now playing")
            if (i == cur + 1) SectionLabel("Up next")
            QueueRow(
                item = item,
                current = i == cur,
                onPlay = { vm.playFromQueue(controller, i) },
                onRemove = { vm.removeFromQueue(controller, i) },
                onTop = { vm.moveInQueue(controller, i, cur + 1) },
                onBottom = { vm.moveInQueue(controller, i, items.size - 1) },
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun QueueRow(
    item: MediaItem,
    current: Boolean,
    onPlay: () -> Unit,
    onRemove: () -> Unit,
    onTop: () -> Unit,
    onBottom: () -> Unit,
) {
    val md = item.mediaMetadata
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable(enabled = !current, onClick = onPlay)
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(md.artworkUri?.toString(), 48.dp, corner = 6.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                md.title?.toString() ?: "", style = MaterialTheme.typography.bodyLarge,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(md.artist?.toString(), if (item.isAuto) "Added automatically" else null)
                    .joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (current) {
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.GraphicEq, contentDescription = "Now playing", tint = MaterialTheme.colorScheme.primary)
            }
        } else {
            IconButton(onClick = onRemove, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Filled.Close, contentDescription = "Remove from queue", tint = muted)
            }
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "More", tint = muted)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Play now") }, leadingIcon = { Icon(Icons.Filled.PlayArrow, null) },
                        onClick = { onPlay(); menuOpen = false },
                    )
                    DropdownMenuItem(
                        text = { Text("Move to top") }, leadingIcon = { Icon(Icons.Filled.VerticalAlignTop, null) },
                        onClick = { onTop(); menuOpen = false },
                    )
                    DropdownMenuItem(
                        text = { Text("Move to bottom") }, leadingIcon = { Icon(Icons.Filled.VerticalAlignBottom, null) },
                        onClick = { onBottom(); menuOpen = false },
                    )
                }
            }
        }
    }
}
