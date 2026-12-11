package me.ziki.podpocket

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.South
import androidx.compose.material.icons.filled.North
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Badge
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.filled.RemoveDone
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.media3.common.C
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
        coil.Coil.setImageLoader(PodImages.loader(this))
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
        f.addListener({
            val c = runCatching { f.get() }.getOrNull()
            controller.value = c
            if (c != null) vm.restoreLast(c)
        }, ContextCompat.getMainExecutor(this))
        vm.refreshSyncInfo()
        vm.autoSyncIfEnabled()
    }

    override fun onStop() {
        vm.autoSyncIfEnabled()
        controller.value = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onStop()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(vm: AppViewModel, controller: MediaController?) {
    val screen = vm.screen
    BackHandler(enabled = screen != Screen.Library) { vm.goBack() }
    var menuOpen by remember { mutableStateOf(false) }
    var showImportHelp by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importHistory(uri)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (screen) {
                            Screen.Library -> "PodPocket"
                            Screen.Search -> "Find podcasts"
                            Screen.Discover -> "Discover"
                            Screen.Settings -> "Settings"
                            Screen.Queue -> "Up next"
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
                        IconButton(onClick = { vm.openDiscover() }) {
                            Icon(Icons.Filled.Explore, contentDescription = "Discover")
                        }
                        IconButton(onClick = { vm.navigate(Screen.Search) }) {
                            Icon(Icons.Filled.Search, contentDescription = "Search")
                        }
                    }
                    if (screen != Screen.Queue) {
                        IconButton(onClick = { vm.navigate(Screen.Queue) }) {
                            Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = "Up next")
                        }
                    }
                    if (screen is Screen.Detail) {
                        IconButton(onClick = { vm.refresh(screen.podcast) }) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                        }
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "More")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            if (screen is Screen.Detail) {
                                DropdownMenuItem(
                                    text = { Text("Mark all as played") },
                                    onClick = { vm.setAllPlayed(true); menuOpen = false },
                                )
                                DropdownMenuItem(
                                    text = { Text("Mark all as unplayed") },
                                    onClick = { vm.setAllPlayed(false); menuOpen = false },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Settings & sync") },
                                onClick = { vm.navigate(Screen.Settings); menuOpen = false },
                            )
                            DropdownMenuItem(
                                text = { Text("Import played status from YouTube Music") },
                                onClick = { showImportHelp = true; menuOpen = false },
                            )
                        }
                    }
                },
            )
        },
        bottomBar = { MiniPlayer(controller, vm.playStates, onOpenQueue = { showQueue = true }) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (vm.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            vm.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
            }
            when (screen) {
                Screen.Library -> LibraryScreen(vm)
                Screen.Search -> SearchScreen(vm)
                Screen.Discover -> DiscoverScreen(vm)
                Screen.Settings -> SettingsScreen(vm, onImport = { showImportHelp = true })
                Screen.Queue -> QueueScreen(vm, controller)
                is Screen.Detail -> DetailScreen(vm, screen.podcast, controller)
            }
        }
    }

    // The queue slides up over everything from the player (swipe up or tap).
    if (showQueue) {
        ModalBottomSheet(
            onDismissRequest = { showQueue = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Text(
                "Up next", style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
            )
            QueueScreen(vm, controller)
        }
    }

    if (showImportHelp) {
        AlertDialog(
            onDismissRequest = { showImportHelp = false },
            title = { Text("Import from YouTube Music") },
            text = {
                Text(
                    "YouTube Music has no way for other apps to read your history, so this uses a " +
                        "Google Takeout export:\n\n" +
                        "1. Go to takeout.google.com\n" +
                        "2. Tap \"Deselect all\", then tick \"YouTube and YouTube Music\"\n" +
                        "3. \"All YouTube data included\" → keep only \"history\"\n" +
                        "4. \"Multiple formats\" → set History to JSON (HTML also works)\n" +
                        "5. Create the export and download the .zip from the email\n" +
                        "6. Tap \"Choose file\" and pick that .zip (or watch-history.json)\n\n" +
                        "Episodes of your subscribed podcasts are matched by title, by show + episode number, " +
                        "or by show + similar title, and " +
                        "then marked as played. Takeout doesn't include how far you got, only that you played it."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showImportHelp = false
                    picker.launch(arrayOf("*/*"))
                }) { Text("Choose file") }
            },
            dismissButton = { TextButton(onClick = { showImportHelp = false }) { Text("Cancel") } },
        )
    }

    vm.importMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { vm.importMessage = null },
            title = { Text("Import finished") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { vm.importMessage = null }) { Text("OK") } },
        )
    }
}

@Composable
fun PodcastRow(p: Podcast, note: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(p.imageUrl, 56.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (p.author.isNotBlank()) {
                Text(
                    p.author, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (note != null) {
                Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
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
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { vm.openDiscover() }) { Text("Discover") }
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

    // Keep download progress and listening progress up to date.
    LaunchedEffect(p.feedUrl) {
        while (true) {
            delay(1500)
            if (vm.hasActiveDownloads()) vm.refreshStatuses()
            vm.refreshPlayStates()
        }
    }

    // Work out counts and the filtered list only when their inputs change, not on every frame.
    val eps = vm.episodes
    val states = vm.playStates
    val statuses = vm.statuses
    val playedCount = remember(eps, states) { eps.count { states[it.id]?.played == true } }
    val shown = remember(eps, states, statuses, vm.dlFilter, vm.playFilter) { vm.filteredEpisodes() }
    val lastUnfinished = remember(eps, states) {
        eps.filter { states[it.id]?.let { st -> !st.played && st.positionMs > 0 } == true }
            .maxByOrNull { states[it.id]?.updatedAt ?: 0L }
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            // Header: artwork, author + counts, and the two actions as icons.
            Row(
                Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Artwork(p.imageUrl, 72.dp, corner = 10.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    if (p.author.isNotBlank()) {
                        Text(
                            p.author, style = MaterialTheme.typography.titleSmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        "${vm.episodes.size} episodes · $playedCount played",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val subscribed = vm.isSubscribed(p)
                // What plays after the queue: old → new, new → old, random or stop.
                // Doesn't touch what's playing now.
                Box {
                    var orderMenu by remember { mutableStateOf(false) }
                    IconButton(onClick = { orderMenu = true }) {
                        Icon(
                            autoNextIcon(vm.autoNext),
                            contentDescription = "After the queue: ${vm.autoNext.label}",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    DropdownMenu(expanded = orderMenu, onDismissRequest = { orderMenu = false }) {
                        Text(
                            "After the queue, play", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                        for (mode in AutoNext.entries) {
                            DropdownMenuItem(
                                text = { Text(mode.label) },
                                leadingIcon = { Icon(autoNextIcon(mode), null) },
                                trailingIcon = { if (mode == vm.autoNext) Icon(Icons.Filled.Check, "Selected") },
                                onClick = { vm.updateAutoNext(controller, mode); orderMenu = false },
                            )
                        }
                    }
                }
                IconButton(onClick = { vm.toggleSubscription(p) }) {
                    Icon(
                        if (subscribed) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                        contentDescription = if (subscribed) "Unsubscribe" else "Subscribe",
                        tint = if (subscribed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (vm.hasActiveDownloads()) {
                    IconButton(onClick = { vm.cancelAll() }) {
                        Icon(Icons.Filled.Close, contentDescription = "Cancel downloads")
                    }
                } else {
                    IconButton(onClick = { showDownloadAll = true }, enabled = vm.notDownloaded().isNotEmpty()) {
                        Icon(Icons.Filled.Download, contentDescription = "Download all")
                    }
                }
            }

            // "Continue" — only when something from another show (or nothing) is loaded in the player.
            val currentId = controller?.currentMediaItem?.mediaId
            val playingThisShow = currentId != null && remember(eps, currentId) { eps.any { it.id == currentId } }
            val resume = if (playingThisShow) null else lastUnfinished
            if (resume != null) {
                val st = vm.playStates[resume.id] ?: EpState()
                Surface(
                    onClick = { vm.play(controller, resume) },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Artwork(resume.imageUrl, 40.dp, corner = 6.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Continue" + if (st.durationMs > 0) " · ${formatMs(st.durationMs - st.positionMs)} left" else "",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Text(
                                resume.title, style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                        Icon(
                            Icons.Filled.PlayArrow, contentDescription = "Continue",
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
            }

            // Filters: one row, each a compact drop-down.
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DropdownChip(
                    options = PlayFilter.entries, selected = vm.playFilter, isDefault = vm.playFilter == PlayFilter.ALL,
                    icon = Icons.Outlined.Headphones, label = { it.label },
                    modifier = Modifier.weight(1f),
                ) { vm.updatePlayFilter(it) }
                DropdownChip(
                    options = DlFilter.entries, selected = vm.dlFilter, isDefault = vm.dlFilter == DlFilter.ALL,
                    icon = Icons.Outlined.FileDownload, label = { it.label },
                    modifier = Modifier.weight(1f),
                ) { vm.updateDlFilter(it) }
            }
            HorizontalDivider()
            if (shown.isEmpty() && vm.episodes.isNotEmpty()) {
                Text(
                    "No episodes match these filters.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
        items(shown, key = { it.id }, contentType = { "episode" }) { ep ->
            EpisodeRow(
                ep = ep,
                status = vm.statuses[ep.id] ?: DlStatus(DlState.NONE),
                play = vm.playStates[ep.id] ?: EpState(),
                onPlay = { vm.play(controller, ep) },
                onDownload = { vm.download(ep) },
                onCancel = { vm.cancel(ep) },
                onDelete = { vm.deleteDownload(ep) },
                onSetPlayed = { vm.setPlayed(ep, it) },
                onPlayNext = { vm.playNext(controller, ep) },
                onAddToQueue = { vm.addToQueue(controller, ep) },
            )
        }
    }

    if (showDownloadAll) {
        var wifiOnly by remember { mutableStateOf(true) }
        var skipPlayed by remember { mutableStateOf(true) }
        val remaining = vm.notDownloaded(skipPlayed)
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
                    Row(
                        Modifier.fillMaxWidth().clickable { skipPlayed = !skipPlayed },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = skipPlayed, onCheckedChange = { skipPlayed = it })
                        Text("Skip episodes already played")
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = remaining.isNotEmpty(),
                    onClick = {
                        vm.downloadAll(wifiOnly, skipPlayed)
                        showDownloadAll = false
                    },
                ) { Text("Download") }
            },
            dismissButton = {
                TextButton(onClick = { showDownloadAll = false }) { Text("Cancel") }
            },
        )
    }
}

fun autoNextIcon(mode: AutoNext): androidx.compose.ui.graphics.vector.ImageVector = when (mode) {
    AutoNext.IN_ORDER -> Icons.Filled.North
    AutoNext.NEWEST_FIRST -> Icons.Filled.South
    AutoNext.RANDOM -> Icons.Filled.Shuffle
    AutoNext.OFF -> Icons.Filled.StopCircle
}

/**
 * A filter button that shows the current choice and opens a menu of the others.
 * Icon left, label, arrow pinned right, so two of them side by side line up neatly.
 */
@Composable
fun <T> DropdownChip(
    options: List<T>,
    selected: T,
    isDefault: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val active = !isDefault
    val fg = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Box(modifier) {
        Surface(
            onClick = { open = true },
            shape = RoundedCornerShape(10.dp),
            color = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                Modifier.height(36.dp).padding(start = 12.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    label(selected), style = MaterialTheme.typography.labelLarge, color = fg,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (o in options) {
                DropdownMenuItem(
                    text = { Text(label(o)) },
                    trailingIcon = { if (o == selected) Icon(Icons.Filled.Check, contentDescription = "Selected") },
                    onClick = { onSelect(o); open = false },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> FilterRow(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (o in options) {
            FilterChip(
                selected = o == selected,
                onClick = { onSelect(o) },
                label = { Text(label(o)) },
            )
        }
    }
}

/**
 * One episode: artwork | date, title, and a bottom row with a play pill (time / time left /
 * played) and, at the far right, fixed-size icon slots for download state and more actions,
 * so the icons line up from row to row.
 */
@Composable
fun EpisodeRow(
    ep: Episode,
    status: DlStatus,
    play: EpState,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onSetPlayed: (Boolean) -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val inProgress = !play.played && play.positionMs > 0 && play.durationMs > 0
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onPlay)
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(ep.imageUrl, 48.dp, corner = 6.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                ep.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (play.played) muted else MaterialTheme.colorScheme.onSurface,
            )
            // Meta line: [✓ played] date · duration / time left, with a short progress bar when in progress.
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                if (play.played) {
                    Icon(
                        Icons.Filled.CheckCircle, contentDescription = "Played",
                        tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                }
                val time = when {
                    inProgress -> "${formatMs(play.durationMs - play.positionMs)} left"
                    else -> prettyDuration(ep.duration)
                }
                Text(
                    listOf(prettyDate(ep.pubDate), time).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1,
                )
                if (inProgress) {
                    Spacer(Modifier.width(8.dp))
                    LinearProgressIndicator(
                        progress = { (play.positionMs.toFloat() / play.durationMs).coerceIn(0f, 1f) },
                        modifier = Modifier.width(40.dp).height(3.dp),
                    )
                }
            }
        }
        // Fixed 40 dp slots on the right, so the icons line up from row to row.
        DownloadSlot(status, onDownload = onDownload, onCancel = onCancel)
        Box {
            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Filled.MoreVert, contentDescription = "More", tint = muted)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("Play next") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistPlay, null) },
                    onClick = { onPlayNext(); menuOpen = false },
                )
                DropdownMenuItem(
                    text = { Text("Add to end of queue") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null) },
                    onClick = { onAddToQueue(); menuOpen = false },
                )
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(if (play.played) "Mark as unplayed" else "Mark as played") },
                    leadingIcon = { Icon(if (play.played) Icons.Filled.RemoveDone else Icons.Filled.DoneAll, null) },
                    onClick = { onSetPlayed(!play.played); menuOpen = false },
                )
                when (status.state) {
                    DlState.DONE -> DropdownMenuItem(
                        text = { Text("Delete download") },
                        leadingIcon = { Icon(Icons.Filled.DeleteOutline, null) },
                        onClick = { onDelete(); menuOpen = false },
                    )
                    DlState.QUEUED, DlState.DOWNLOADING -> DropdownMenuItem(
                        text = { Text("Cancel download") },
                        leadingIcon = { Icon(Icons.Filled.Close, null) },
                        onClick = { onCancel(); menuOpen = false },
                    )
                    else -> DropdownMenuItem(
                        text = { Text("Download") },
                        leadingIcon = { Icon(Icons.Filled.Download, null) },
                        onClick = { onDownload(); menuOpen = false },
                    )
                }
            }
        }
    }
}

/** Download state as one icon in a fixed 40 dp slot; tapping it does the obvious next step. */
@Composable
fun DownloadSlot(status: DlStatus, onDownload: () -> Unit, onCancel: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val m = Modifier.size(40.dp)
    when (status.state) {
        DlState.NONE -> IconButton(onClick = onDownload, modifier = m) {
            Icon(Icons.Outlined.FileDownload, contentDescription = "Download", tint = muted)
        }
        DlState.QUEUED -> IconButton(onClick = onCancel, modifier = m) {
            Icon(Icons.Outlined.Schedule, contentDescription = "Waiting to download — tap to cancel", tint = muted)
        }
        DlState.DOWNLOADING -> IconButton(onClick = onCancel, modifier = m) {
            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    progress = { status.progress }, modifier = Modifier.size(22.dp), strokeWidth = 2.dp,
                )
                Icon(Icons.Filled.Stop, contentDescription = "Downloading — tap to cancel", Modifier.size(12.dp))
            }
        }
        DlState.DONE -> Box(m, contentAlignment = Alignment.Center) {
            Icon(
                Icons.Filled.DownloadDone, contentDescription = "Downloaded",
                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp),
            )
        }
        DlState.FAILED -> IconButton(onClick = onDownload, modifier = m) {
            Icon(Icons.Outlined.ErrorOutline, contentDescription = "Download failed — tap to retry",
                tint = MaterialTheme.colorScheme.error)
        }
    }
}

private val SPEEDS = listOf(1f, 1.25f, 1.5f, 1.75f, 2f, 0.8f)

@Composable
fun MiniPlayer(controller: MediaController?, saved: Map<String, EpState>, onOpenQueue: () -> Unit) {
    if (controller == null) return
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(controller) {
        while (true) {
            delay(500)
            tick++
        }
    }
    @Suppress("UNUSED_VARIABLE") val t = tick // re-read player state every tick
    if (controller.currentMediaItem == null) return

    val md = controller.mediaMetadata
    // Until the audio has loaded the player doesn't know the length yet (and may report 0),
    // so show the saved progress meanwhile instead of jumping from 0.
    val st = controller.currentMediaItem?.mediaId?.let { saved[it] }
    val live = controller.duration.takeIf { it > 0 && it != C.TIME_UNSET }
    val dur = live ?: st?.durationMs?.takeIf { it > 0 } ?: 0L
    val pos = if (live == null && controller.currentPosition <= 0 && st != null && !st.played) {
        st.positionMs
    } else {
        controller.currentPosition
    }
    var dragging by remember { mutableStateOf<Float?>(null) }
    val speed = controller.playbackParameters.speed

    val density = LocalDensity.current
    Surface(
        tonalElevation = 3.dp,
        // Swipe up on the player to bring up the queue.
        modifier = Modifier.pointerInput(Unit) {
            var dragged = 0f
            detectVerticalDragGestures(
                onDragStart = { dragged = 0f },
                onDragEnd = { if (dragged < -with(density) { 40.dp.toPx() }) onOpenQueue() },
                onVerticalDrag = { change, dy -> dragged += dy; change.consume() },
            )
        },
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp)) {
            // Tap the episode (or the queue button) to see what's up next.
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onOpenQueue),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Artwork(md.artworkUri?.toString(), 44.dp, corner = 6.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        md.title?.toString() ?: "", style = MaterialTheme.typography.titleSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        md.artist?.toString() ?: "", style = MaterialTheme.typography.bodySmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val upNext = (controller.mediaItemCount - controller.currentMediaItemIndex - 1).coerceAtLeast(0)
                BadgedBox(badge = { if (upNext > 0) Badge { Text("$upNext") } }) {
                    IconButton(onClick = onOpenQueue) {
                        Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = "Up next ($upNext)")
                    }
                }
            }
            Slider(
                value = dragging ?: if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f,
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { controller.seekTo((it * dur).toLong()) }
                    dragging = null
                },
                enabled = dur > 0,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val shownPos = dragging?.let { (it * dur).toLong() } ?: pos
                Text(formatMs(shownPos), style = MaterialTheme.typography.bodySmall)
                Text("-" + formatMs((dur - shownPos).coerceAtLeast(0)), style = MaterialTheme.typography.bodySmall)
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = {
                    val i = SPEEDS.indexOfFirst { kotlin.math.abs(it - speed) < 0.01f }
                    controller.setPlaybackSpeed(SPEEDS[(i + 1) % SPEEDS.size])
                }) {
                    Text(if (speed % 1f == 0f) "${speed.toInt()}x" else "${speed}x")
                }
                IconButton(
                    onClick = { controller.seekToPreviousMediaItem() },
                    enabled = controller.hasPreviousMediaItem(),
                ) { Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous episode") }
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
                IconButton(
                    onClick = { controller.seekToNextMediaItem() },
                    enabled = controller.hasNextMediaItem(),
                ) { Icon(Icons.Filled.SkipNext, contentDescription = "Next episode") }
            }
        }
    }
}
