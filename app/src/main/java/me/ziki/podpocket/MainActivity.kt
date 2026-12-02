package me.ziki.podpocket

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import coil.compose.AsyncImage
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private val controller = mutableStateOf<MediaController?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        setContent {
            val dark = isSystemInDarkTheme()
            val ctx = LocalContext.current
            val colors = when {
                Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(ctx)
                Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(ctx)
                dark -> darkColorScheme()
                else -> lightColorScheme()
            }
            MaterialTheme(colorScheme = colors) {
                App(vm, controller.value)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val f = MediaController.Builder(this, token).buildAsync()
        controllerFuture = f
        f.addListener({ controller.value = runCatching { f.get() }.getOrNull() }, ContextCompat.getMainExecutor(this))
    }

    override fun onStop() {
        controller.value = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onStop()
    }
}

fun playEpisode(c: MediaController?, vm: AppViewModel, ep: Episode) {
    c ?: return
    if (c.currentMediaItem?.mediaId == ep.id) {
        if (c.isPlaying) c.pause() else c.play()
        return
    }
    c.currentMediaItem?.mediaId?.let { vm.savePosition(it, c.currentPosition, c.duration) }
    c.setMediaItem(vm.mediaItemFor(ep), vm.savedPosition(ep.id))
    c.prepare()
    c.play()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(vm: AppViewModel, controller: MediaController?) {
    val screen = vm.screen
    BackHandler(enabled = screen != Screen.Library) { vm.goBack() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (screen) {
                            Screen.Library -> "PodPocket"
                            Screen.Search -> "Find podcasts"
                            is Screen.Detail -> screen.podcast.title
                        },
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    if (screen != Screen.Library) {
                        IconButton(onClick = { vm.goBack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                actions = {
                    if (screen == Screen.Library) {
                        IconButton(onClick = { vm.navigate(Screen.Search) }) {
                            Icon(Icons.Filled.Search, contentDescription = "Search")
                        }
                    }
                    if (screen is Screen.Detail) {
                        IconButton(onClick = { vm.refresh(screen.podcast) }) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                        }
                    }
                },
            )
        },
        bottomBar = { MiniPlayer(controller, vm) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (vm.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            vm.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
            }
            when (screen) {
                Screen.Library -> LibraryScreen(vm)
                Screen.Search -> SearchScreen(vm)
                is Screen.Detail -> DetailScreen(vm, screen.podcast, controller)
            }
        }
    }
}

@Composable
fun PodcastRow(p: Podcast, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = p.imageUrl, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (p.author.isNotBlank()) {
                Text(
                    p.author, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun LibraryScreen(vm: AppViewModel) {
    if (vm.subs.isEmpty()) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("No podcasts yet", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            Text("Search for a show or paste its RSS link.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            Button(onClick = { vm.navigate(Screen.Search) }) { Text("Find podcasts") }
        }
    } else {
        LazyColumn(Modifier.fillMaxSize()) {
            items(vm.subs, key = { it.feedUrl }) { p ->
                PodcastRow(p) { vm.openPodcast(p) }
            }
        }
    }
}

@Composable
fun SearchScreen(vm: AppViewModel) {
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = vm.query,
            onValueChange = { vm.query = it },
            singleLine = true,
            placeholder = { Text("Search, or paste an RSS link") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { vm.search() }),
            trailingIcon = {
                IconButton(onClick = { vm.search() }) { Icon(Icons.Filled.Search, contentDescription = "Search") }
            },
            modifier = Modifier.fillMaxWidth().padding(16.dp),
        )
        LazyColumn(Modifier.fillMaxSize()) {
            items(vm.results, key = { it.feedUrl }) { p ->
                PodcastRow(p) { vm.openPodcast(p) }
            }
        }
    }
}

@Composable
fun DetailScreen(vm: AppViewModel, p: Podcast, controller: MediaController?) {
    var showDownloadAll by remember { mutableStateOf(false) }

    // Keep progress bars moving while downloads run.
    LaunchedEffect(p.feedUrl) {
        while (true) {
            delay(1500)
            if (vm.hasActiveDownloads()) vm.refreshStatuses()
        }
    }

    val remaining = vm.notDownloaded()
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(
                    model = p.imageUrl, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.size(96.dp).clip(RoundedCornerShape(12.dp)),
                )
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    if (p.author.isNotBlank()) {
                        Text(p.author, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                    }
                    Text(
                        "${vm.episodes.size} episodes · ${vm.downloadedCount()} downloaded",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val subscribed = vm.isSubscribed(p)
                if (subscribed) {
                    OutlinedButton(onClick = { vm.toggleSubscription(p) }) { Text("Unsubscribe") }
                } else {
                    Button(onClick = { vm.toggleSubscription(p) }) { Text("Subscribe") }
                }
                if (vm.hasActiveDownloads()) {
                    OutlinedButton(onClick = { vm.cancelAll() }) {
                        Icon(Icons.Filled.Close, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Cancel downloads")
                    }
                } else {
                    OutlinedButton(onClick = { showDownloadAll = true }, enabled = remaining.isNotEmpty()) {
                        Icon(Icons.Filled.Download, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Download all")
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            HorizontalDivider()
        }
        items(vm.episodes, key = { it.id }) { ep ->
            EpisodeRow(
                ep = ep,
                status = vm.statuses[ep.id] ?: DlStatus(DlState.NONE),
                onPlay = { playEpisode(controller, vm, ep) },
                onDownload = { vm.download(ep) },
                onCancel = { vm.cancel(ep) },
                onDelete = { vm.deleteDownload(ep) },
            )
            HorizontalDivider()
        }
    }

    if (showDownloadAll) {
        var wifiOnly by remember { mutableStateOf(true) }
        val totalBytes = remaining.sumOf { it.sizeBytes }
        AlertDialog(
            onDismissRequest = { showDownloadAll = false },
            title = { Text("Download all episodes?") },
            text = {
                Column {
                    val size = if (totalBytes > 0) " (about ${prettySize(totalBytes)})" else ""
                    Text("${remaining.size} episodes will be downloaded$size.")
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth().clickable { wifiOnly = !wifiOnly },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = wifiOnly, onCheckedChange = { wifiOnly = it })
                        Text("Only download on Wi-Fi")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.downloadAll(wifiOnly)
                    showDownloadAll = false
                }) { Text("Download") }
            },
            dismissButton = {
                TextButton(onClick = { showDownloadAll = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
fun EpisodeRow(
    ep: Episode,
    status: DlStatus,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onPlay).padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(ep.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val meta = listOf(
                prettyDate(ep.pubDate),
                prettyDuration(ep.duration),
                if (status.state == DlState.DONE) "Downloaded" else "",
            ).filter { it.isNotBlank() }.joinToString(" · ")
            Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when (status.state) {
                DlState.DOWNLOADING -> LinearProgressIndicator(
                    progress = { status.progress },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
                DlState.QUEUED -> Text(
                    "Waiting to download…", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                DlState.FAILED -> Text(
                    "Download failed — tap ↓ to retry", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                else -> {}
            }
        }
        when (status.state) {
            DlState.NONE, DlState.FAILED -> IconButton(onClick = onDownload) {
                Icon(Icons.Filled.Download, contentDescription = "Download")
            }
            DlState.QUEUED, DlState.DOWNLOADING -> IconButton(onClick = onCancel) {
                Icon(Icons.Filled.Close, contentDescription = "Cancel download")
            }
            DlState.DONE -> IconButton(onClick = onDelete) {
                Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete download")
            }
        }
        IconButton(onClick = onPlay) { Icon(Icons.Filled.PlayArrow, contentDescription = "Play") }
    }
}

private val SPEEDS = listOf(1f, 1.25f, 1.5f, 1.75f, 2f, 0.8f)

@Composable
fun MiniPlayer(controller: MediaController?, vm: AppViewModel) {
    if (controller == null) return
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(controller) {
        var n = 0
        while (true) {
            delay(500)
            tick++
            n++
            val id = controller.currentMediaItem?.mediaId
            if (id != null && controller.isPlaying && n % 10 == 0) {
                vm.savePosition(id, controller.currentPosition, controller.duration)
            }
        }
    }
    @Suppress("UNUSED_VARIABLE") val t = tick // re-read player state every tick
    if (controller.currentMediaItem == null) return

    val md = controller.mediaMetadata
    val dur = controller.duration.takeIf { it > 0 } ?: 0L
    val pos = controller.currentPosition
    var dragging by remember { mutableStateOf<Float?>(null) }
    val speed = controller.playbackParameters.speed

    Surface(tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp)) {
            Text(
                md.title?.toString() ?: "", style = MaterialTheme.typography.titleSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                md.artist?.toString() ?: "", style = MaterialTheme.typography.bodySmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Slider(
                value = dragging ?: if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f,
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { controller.seekTo((it * dur).toLong()) }
                    dragging = null
                },
                enabled = dur > 0,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                val shownPos = dragging?.let { (it * dur).toLong() } ?: pos
                Text(
                    "${formatMs(shownPos)} / ${formatMs(dur)}",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    val i = SPEEDS.indexOfFirst { kotlin.math.abs(it - speed) < 0.01f }
                    controller.setPlaybackSpeed(SPEEDS[(i + 1) % SPEEDS.size])
                }) {
                    val label = if (speed % 1f == 0f) "${speed.toInt()}x" else "${speed}x"
                    Text(label)
                }
                IconButton(onClick = { controller.seekBack() }) {
                    Icon(Icons.Filled.Replay10, contentDescription = "Back 10 seconds")
                }
                IconButton(onClick = { if (controller.isPlaying) controller.pause() else controller.play() }) {
                    Icon(
                        if (controller.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (controller.isPlaying) "Pause" else "Play",
                    )
                }
                IconButton(onClick = { controller.seekForward() }) {
                    Icon(Icons.Filled.Forward30, contentDescription = "Forward 30 seconds")
                }
            }
        }
    }
}
