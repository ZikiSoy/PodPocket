package me.ziki.podpocket

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
fun DiscoverScreen(vm: AppViewModel) {
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Spacer(Modifier.height(4.dp))
            FilterRow(Region.entries, vm.region, { it.label }) { vm.updateRegion(it) }
        }

        if (vm.suggestionsLoading) {
            item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) }
        }

        if (vm.fromYouTube.isNotEmpty()) {
            item { SectionHeader("From your YouTube Music") }
            items(vm.fromYouTube) { s ->
                PodcastRow(s.podcast, note = s.note) { vm.openPodcast(s.podcast) }
            }
        }

        for ((i, section) in vm.similar.withIndex()) {
            item { SectionHeader(section.first) }
            items(section.second) { p ->
                PodcastRow(p) { vm.openPodcast(p) }
            }
        }

        item {
            SectionHeader("Top charts · ${vm.region.label}")
            FilterRow(GENRES, vm.genre, { it.label }) { vm.updateGenre(it) }
            if (vm.chartLoading) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
            }
            vm.chartMessage?.let {
                Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
            }
        }
        items(vm.chart.withIndex().toList()) { (rank, p) ->
            PodcastRow(p, note = if (vm.isSubscribed(p)) "#${rank + 1} · Subscribed" else "#${rank + 1}") {
                vm.openPodcast(p)
            }
        }
    }
}

@Composable
fun SettingsScreen(vm: AppViewModel, onImport: () -> Unit) {
    val createFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.connectSync(uri)
    }
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.connectSync(uri)
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        SectionHeader("Google Drive sync")
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Keeps your subscriptions and each episode's progress and played status in one file " +
                    "on Google Drive. Point every phone or tablet at the same file to keep them in step.",
                style = MaterialTheme.typography.bodyMedium,
            )

            if (!vm.syncConnected) {
                Text(
                    "In the file picker, open the menu (☰) and choose Drive.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = { createFile.launch("podpocket-sync.json") }, modifier = Modifier.fillMaxWidth()) {
                    Text("Create sync file (first device)")
                }
                OutlinedButton(onClick = { openFile.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Use existing sync file (other devices)")
                }
            } else {
                Text("File: ${vm.syncFileName ?: "…"}", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Last sync: ${vm.syncStatus ?: "never"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (vm.syncing) LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Sync automatically", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "When the app opens and when you leave it",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = vm.autoSync, onCheckedChange = { vm.updateAutoSync(it) })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.syncNow() }, enabled = !vm.syncing) { Text("Sync now") }
                    TextButton(onClick = { vm.disconnectSync() }) { Text("Stop syncing") }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        HorizontalDivider()
        SectionHeader("YouTube Music")
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Mark episodes you've already played on YouTube Music as played here, and find the " +
                    "shows you listen to there (they appear in Discover).",
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) {
                Text("Import from Google Takeout")
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
