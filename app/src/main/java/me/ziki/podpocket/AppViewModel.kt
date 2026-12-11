package me.ziki.podpocket

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class DlFilter(val label: String) { ALL("All"), OFFLINE("Downloaded"), ONLINE("Not downloaded") }

enum class PlayFilter(val label: String) { ALL("All"), UNPLAYED("Unplayed"), IN_PROGRESS("In progress"), PLAYED("Played") }

enum class Region(val code: String, val label: String) {
    GB("gb", "UK"), US("us", "US"), CN("cn", "China"), TW("tw", "Taiwan"), HK("hk", "Hong Kong")
}

data class GenreOpt(val id: Int?, val label: String)

val GENRES = listOf(
    GenreOpt(null, "All"), GenreOpt(1324, "Society & Culture"), GenreOpt(1487, "History"),
    GenreOpt(1303, "Comedy"), GenreOpt(1489, "News"), GenreOpt(1488, "True Crime"),
    GenreOpt(1304, "Education"), GenreOpt(1305, "Kids & Family"), GenreOpt(1318, "Technology"),
    GenreOpt(1533, "Science"), GenreOpt(1321, "Business"), GenreOpt(1301, "Arts"),
    GenreOpt(1512, "Health & Fitness"), GenreOpt(1483, "Fiction"), GenreOpt(1310, "Music"),
    GenreOpt(1545, "Sports"), GenreOpt(1309, "TV & Film"), GenreOpt(1502, "Leisure"),
    GenreOpt(1314, "Religion & Spirituality"),
)

data class Suggestion(val podcast: Podcast, val note: String)

sealed interface Screen {
    data object Library : Screen
    data object Search : Screen
    data object Discover : Screen
    data object Settings : Screen
    data object Queue : Screen
    data class Detail(val podcast: Podcast) : Screen
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = Repo(app)
    val downloads = Downloads(app)
    private val store = PlayStateStore(app)
    private val sync = DriveSync(app, repo, store)

    var screen by mutableStateOf<Screen>(Screen.Library)
        private set
    private val backStack = ArrayDeque<Screen>()

    val subs = mutableStateListOf<Podcast>().apply { addAll(repo.loadSubs()) }
    var query by mutableStateOf("")
    var results by mutableStateOf<List<Podcast>>(emptyList())
        private set
    var episodes by mutableStateOf<List<Episode>>(emptyList())
        private set
    var statuses by mutableStateOf<Map<String, DlStatus>>(emptyMap())
        private set
    var playStates by mutableStateOf<Map<String, EpState>>(emptyMap())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    var importMessage by mutableStateOf<String?>(null)

    private val filterPrefs = app.getSharedPreferences("filters", android.content.Context.MODE_PRIVATE)
    var dlFilter by mutableStateOf(
        runCatching { DlFilter.valueOf(filterPrefs.getString("dl", "ALL")!!) }.getOrDefault(DlFilter.ALL)
    )
        private set
    var playFilter by mutableStateOf(
        runCatching { PlayFilter.valueOf(filterPrefs.getString("play", "ALL")!!) }.getOrDefault(PlayFilter.ALL)
    )
        private set

    fun updateDlFilter(f: DlFilter) {
        dlFilter = f
        filterPrefs.edit().putString("dl", f.name).apply()
    }

    fun updatePlayFilter(f: PlayFilter) {
        playFilter = f
        filterPrefs.edit().putString("play", f.name).apply()
    }

    /** Episodes shown in the list after applying the download and play-state filters. */
    fun filteredEpisodes(): List<Episode> = episodes.filter { ep ->
        val downloaded = statuses[ep.id]?.state == DlState.DONE
        val st = playStates[ep.id] ?: EpState()
        val inProgress = !st.played && st.positionMs > 0
        val dlOk = when (dlFilter) {
            DlFilter.ALL -> true
            DlFilter.OFFLINE -> downloaded
            DlFilter.ONLINE -> !downloaded
        }
        val playOk = when (playFilter) {
            PlayFilter.ALL -> true
            PlayFilter.UNPLAYED -> !st.played && !inProgress
            PlayFilter.IN_PROGRESS -> inProgress
            PlayFilter.PLAYED -> st.played
        }
        dlOk && playOk
    }

    init {
        refreshPlayStates()
    }

    fun navigate(s: Screen) {
        backStack.addLast(screen)
        screen = s
        error = null
    }

    fun goBack(): Boolean {
        val prev = backStack.removeLastOrNull() ?: return false
        screen = prev
        error = null
        return true
    }

    fun search() {
        val q = query.trim()
        if (q.isEmpty()) return
        if (q.startsWith("http://") || q.startsWith("https://")) {
            openPodcast(Podcast(q, "Loading…", "", null))
            return
        }
        viewModelScope.launch {
            loading = true
            error = null
            try {
                results = repo.search(q)
                if (results.isEmpty()) error = "No podcasts found"
            } catch (e: Exception) {
                // No internet: just show nothing rather than a connection error.
                if (!isNetworkError(e)) error = "Search failed: ${e.message}"
            } finally {
                loading = false
            }
        }
    }

    fun openPodcast(p: Podcast) {
        navigate(Screen.Detail(p))
        episodes = repo.cachedEpisodes(p.feedUrl)
        refreshStatuses()
        refreshPlayStates()
        refresh(p)
    }

    fun refresh(p: Podcast) {
        if (!Net.isOnline(getApplication())) return // offline: keep showing the cached episodes quietly
        viewModelScope.launch {
            loading = true
            error = null
            try {
                val feed = repo.fetchFeed(p.feedUrl, p.title)
                val updated = Podcast(
                    p.feedUrl,
                    feed.title.ifBlank { p.title },
                    feed.author.ifBlank { p.author },
                    feed.imageUrl ?: p.imageUrl,
                )
                val current = screen
                if (current is Screen.Detail && current.podcast.feedUrl == p.feedUrl) {
                    screen = Screen.Detail(updated)
                    episodes = feed.episodes
                    refreshStatuses()
                }
                val i = subs.indexOfFirst { it.feedUrl == p.feedUrl }
                if (i >= 0) {
                    subs[i] = updated
                    repo.saveSubs(subs.toList())
                }
            } catch (e: Exception) {
                error = when {
                    e is FeedUnavailableException -> e.message
                    isNetworkError(e) -> null
                    else -> "Couldn't load this show: ${e.message}"
                }
            } finally {
                loading = false
            }
        }
    }

    fun isSubscribed(p: Podcast) = subs.any { it.feedUrl == p.feedUrl }

    fun toggleSubscription(p: Podcast) {
        if (isSubscribed(p)) subs.removeAll { it.feedUrl == p.feedUrl } else subs.add(0, p)
        repo.saveSubs(subs.toList())
    }

    // ---- Downloads ----

    fun refreshStatuses() {
        val eps = episodes
        viewModelScope.launch {
            val fresh = withContext(Dispatchers.IO) { downloads.statuses(eps) }
            if (fresh != statuses) statuses = fresh
        }
    }

    fun hasActiveDownloads() =
        statuses.values.any { it.state == DlState.QUEUED || it.state == DlState.DOWNLOADING }

    fun notDownloaded(skipPlayed: Boolean = false): List<Episode> = episodes.filter {
        val s = statuses[it.id]?.state
        val missing = s == null || s == DlState.NONE || s == DlState.FAILED
        missing && !(skipPlayed && playStates[it.id]?.played == true)
    }

    fun downloadedCount() = statuses.values.count { it.state == DlState.DONE }

    fun download(ep: Episode) {
        downloads.enqueue(ep, wifiOnly = false, notifyEach = true)
        refreshStatuses()
    }

    fun downloadAll(wifiOnly: Boolean, skipPlayed: Boolean) {
        val toGet = notDownloaded(skipPlayed)
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                toGet.forEach { downloads.enqueue(it, wifiOnly, notifyEach = false) }
            }
            refreshStatuses()
        }
    }

    fun cancelAll() {
        val eps = episodes.filter {
            val s = statuses[it.id]?.state
            s == DlState.QUEUED || s == DlState.DOWNLOADING
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { eps.forEach { downloads.cancel(it) } }
            refreshStatuses()
        }
    }

    fun cancel(ep: Episode) {
        downloads.cancel(ep)
        refreshStatuses()
    }

    fun deleteDownload(ep: Episode) {
        downloads.delete(ep)
        refreshStatuses()
    }

    // ---- Play state ----

    /**
     * Re-reads listening progress off the main thread, and only touches the UI state when
     * something actually changed — the show page polls this, and swapping in a fresh map
     * every time made the whole list recompose (and stutter while scrolling).
     */
    fun refreshPlayStates() {
        viewModelScope.launch {
            val fresh = withContext(Dispatchers.IO) { store.all() }
            if (fresh != playStates) playStates = fresh
        }
    }

    fun setPlayed(ep: Episode, played: Boolean) {
        store.setPlayed(ep.id, played)
        refreshPlayStates()
    }

    fun setAllPlayed(played: Boolean) {
        store.setPlayed(episodes.map { it.id }, played)
        refreshPlayStates()
    }

    // ---- Playback ----

    private fun mediaItemFor(ep: Episode): MediaItem = episodeMediaItem(ep, downloads)

    // The player's playlist is the queue: current episode first, then up next.

    /** Removes [id] from the queue, except the current item. */
    private fun dropFromQueue(c: MediaController, id: String) {
        for (i in c.mediaItemCount - 1 downTo 0) {
            if (i != c.currentMediaItemIndex && c.getMediaItemAt(i).mediaId == id) c.removeMediaItem(i)
        }
    }

    /** Starts a fresh queue with just [ep], at its saved position. */
    private fun startWith(c: MediaController, ep: Episode, playNow: Boolean) {
        val st = store.get(ep.id)
        val start = if (st.played) {
            if (playNow) store.setPlayed(ep.id, false) // listening again from the start
            0L
        } else {
            st.positionMs
        }
        c.setMediaItems(listOf(mediaItemFor(ep)), 0, start)
        c.prepare()
        if (playNow) c.play()
        store.lastFeedUrl = ep.feedUrl
        store.lastEpisodeId = ep.id
        refreshPlayStates()
    }

    /**
     * Plays an episode now (or toggles pause if it's the current one). It replaces the
     * current episode; whatever is queued after it stays queued.
     */
    fun play(c: MediaController?, ep: Episode) {
        c ?: return
        if (c.currentMediaItem?.mediaId == ep.id) {
            if (c.isPlaying) {
                c.pause()
            } else {
                if (c.playbackState == Player.STATE_IDLE) c.prepare()
                if (c.playbackState == Player.STATE_ENDED) c.seekTo(0)
                c.play()
            }
            return
        }
        if (c.mediaItemCount == 0) {
            startWith(c, ep, playNow = true)
            return
        }
        c.currentMediaItem?.mediaId?.let { store.savePosition(it, c.currentPosition, c.duration) }
        dropFromQueue(c, ep.id)
        val next = c.currentMediaItemIndex + 1
        c.addMediaItem(next, mediaItemFor(ep))
        // Moving to it makes the service drop the old current item and resume at the saved spot.
        c.seekToDefaultPosition(next)
        if (c.playbackState == Player.STATE_IDLE) c.prepare()
        c.play()
        refreshPlayStates()
    }

    /** Queues [ep] right after the current episode. */
    fun playNext(c: MediaController?, ep: Episode) {
        c ?: return
        if (c.mediaItemCount == 0) return startWith(c, ep, playNow = false)
        if (c.currentMediaItem?.mediaId == ep.id) return
        dropFromQueue(c, ep.id)
        c.addMediaItem(c.currentMediaItemIndex + 1, mediaItemFor(ep))
    }

    /** Queues [ep] at the end (before nothing: automatically added items make way for it). */
    fun addToQueue(c: MediaController?, ep: Episode) {
        c ?: return
        if (c.mediaItemCount == 0) return startWith(c, ep, playNow = false)
        if (c.currentMediaItem?.mediaId == ep.id) return
        dropFromQueue(c, ep.id)
        // Auto-added episodes at the end go away; the service adds a fresh one after yours.
        while (c.mediaItemCount - 1 > c.currentMediaItemIndex && c.getMediaItemAt(c.mediaItemCount - 1).isAuto) {
            c.removeMediaItem(c.mediaItemCount - 1)
        }
        c.addMediaItem(mediaItemFor(ep))
    }

    /** Plays the queue item at [index] now; the current one is dropped. */
    fun playFromQueue(c: MediaController?, index: Int) {
        c ?: return
        val cur = c.currentMediaItemIndex
        if (index == cur || index !in 0 until c.mediaItemCount) return
        c.currentMediaItem?.mediaId?.let { store.savePosition(it, c.currentPosition, c.duration) }
        c.moveMediaItem(index, cur + 1)
        c.seekToDefaultPosition(cur + 1)
        if (c.playbackState == Player.STATE_IDLE) c.prepare()
        c.play()
    }

    fun removeFromQueue(c: MediaController?, index: Int) {
        c ?: return
        if (index != c.currentMediaItemIndex && index in 0 until c.mediaItemCount) c.removeMediaItem(index)
    }

    fun moveInQueue(c: MediaController?, from: Int, to: Int) {
        c ?: return
        val cur = c.currentMediaItemIndex
        // The current episode stays first; others move within "up next".
        if (from == cur || from !in 0 until c.mediaItemCount) return
        c.moveMediaItem(from, to.coerceIn(cur + 1, c.mediaItemCount - 1))
    }

    var autoNext by mutableStateOf(store.autoNext)
        private set

    fun updateAutoNext(c: MediaController?, mode: AutoNext) {
        autoNext = mode
        store.autoNext = mode
        // Replace an already auto-queued episode so the new choice applies straight away.
        c ?: return
        val last = c.mediaItemCount - 1
        if (last > c.currentMediaItemIndex && c.getMediaItemAt(last).isAuto) c.removeMediaItem(last)
    }

    /** Plays a random unplayed episode of the open show. */
    fun playRandom(c: MediaController?) {
        val current = c?.currentMediaItem?.mediaId
        val pick = episodes.filter { it.id != current && playStates[it.id]?.played != true }.randomOrNull()
            ?: episodes.filter { it.id != current }.randomOrNull()
            ?: return
        play(c, pick)
    }

    /** After the app was closed: load the saved queue (paused) so you can carry on. */
    fun restoreLast(c: MediaController) {
        if (c.mediaItemCount > 0) return
        val eps = Queue.restore(getApplication(), store)
        if (eps.isEmpty()) return
        c.setMediaItems(eps.map { mediaItemFor(it) }, 0, store.startPosition(eps[0].id))
        c.prepare()
    }

    // ---- Import from YouTube Music (Google Takeout) ----

    fun importHistory(uri: Uri) {
        val podcasts = subs.toList()
        viewModelScope.launch {
            loading = true
            error = null
            try {
                val app = getApplication<Application>()
                val (history, result) = withContext(Dispatchers.IO) {
                    val history = HistoryImport.readEntries(app.contentResolver, uri)
                    val shows = podcasts.map { p ->
                        p to repo.cachedEpisodes(p.feedUrl).ifEmpty {
                            runCatching { repo.fetchFeed(p.feedUrl).episodes }.getOrDefault(emptyList())
                        }
                    }
                    saveYouTubeChannels(history)
                    history to HistoryImport.match(history, shows)
                }
                val newlyPlayed = result.episodes.filter { playStates[it.id]?.played != true }
                store.setPlayed(newlyPlayed.map { it.id }, true)
                refreshPlayStates()
                importMessage = if (history.isEmpty()) {
                    "No watch history found in that file. Choose the Takeout .zip or watch-history.json."
                } else {
                    "Read ${history.size} history entries for ${podcasts.size} subscribed podcasts.\n\n" +
                        "Matched ${result.episodes.size} episodes:\n" +
                        "• ${result.byTitle} by exact title\n" +
                        "• ${result.byNumber} by show + episode number\n" +
                        "• ${result.bySimilar} by show + similar title\n\n" +
                        "${newlyPlayed.size} were newly marked as played."
                }
            } catch (e: Exception) {
                importMessage = "Import failed: ${e.message}"
            } finally {
                loading = false
            }
        }
    }
    // ---- Google Drive sync ----

    var syncFileName by mutableStateOf<String?>(null)
        private set
    var syncStatus by mutableStateOf(sync.lastResult)
        private set
    var syncing by mutableStateOf(false)
        private set
    var autoSync by mutableStateOf(sync.auto)
        private set
    val syncConnected get() = syncFileName != null || sync.uri != null

    fun refreshSyncInfo() {
        viewModelScope.launch {
            syncFileName = withContext(Dispatchers.IO) { sync.fileName() }
            syncStatus = sync.lastResult
        }
    }

    fun connectSync(uri: Uri) {
        try {
            sync.connect(uri)
        } catch (e: Exception) {
            syncStatus = "Couldn't use that file: ${e.message}"
            return
        }
        refreshSyncInfo()
        syncNow()
    }

    fun disconnectSync() {
        sync.disconnect()
        syncFileName = null
        syncStatus = null
    }

    fun updateAutoSync(on: Boolean) {
        sync.auto = on
        autoSync = on
    }

    fun syncNow() {
        if (sync.uri == null || syncing) return
        viewModelScope.launch {
            syncing = true
            try {
                sync.sync()
                subs.clear()
                subs.addAll(repo.loadSubs())
                refreshPlayStates()
            } catch (e: Exception) {
                if (!isNetworkError(e)) sync.recordFailure("Sync failed: ${e.message}")
            } finally {
                syncStatus = sync.lastResult
                syncing = false
            }
        }
    }

    /** Called when the app opens or goes to the background. */
    fun autoSyncIfEnabled() {
        if (sync.auto && sync.uri != null) syncNow()
    }

    // ---- Discover ----

    private val ytPrefs = app.getSharedPreferences("youtube_channels", android.content.Context.MODE_PRIVATE)

    var region by mutableStateOf(
        runCatching { Region.valueOf(filterPrefs.getString("region", "GB")!!) }.getOrDefault(Region.GB)
    )
        private set
    var genre by mutableStateOf(GENRES[0])
        private set
    var chart by mutableStateOf<List<Podcast>>(emptyList())
        private set
    var chartLoading by mutableStateOf(false)
        private set
    var chartMessage by mutableStateOf<String?>(null)
        private set
    var fromYouTube by mutableStateOf<List<Suggestion>>(emptyList())
        private set
    var similar by mutableStateOf<List<Pair<String, List<Podcast>>>>(emptyList())
        private set
    var suggestionsLoading by mutableStateOf(false)
        private set
    private var chartJob: kotlinx.coroutines.Job? = null

    /** Remembers which YouTube Music channels you play most (music "- Topic" channels skipped). */
    private fun saveYouTubeChannels(history: List<HistEntry>) {
        val counts = history.asSequence()
            .filter { it.music }
            .mapNotNull { it.channel?.trim() }
            .filter { it.isNotEmpty() && !it.endsWith(" - Topic") }
            .groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.take(30)
        val e = ytPrefs.edit().clear()
        counts.forEach { e.putInt(it.key, it.value) }
        e.apply()
    }

    fun openDiscover() {
        navigate(Screen.Discover)
        loadChart()
        loadSuggestions()
    }

    fun updateRegion(r: Region) {
        region = r
        filterPrefs.edit().putString("region", r.name).apply()
        loadChart()
        loadSuggestions()
    }

    fun updateGenre(g: GenreOpt) {
        genre = g
        loadChart()
    }

    fun loadChart() {
        chartJob?.cancel()
        val r = region
        val g = genre
        chartJob = viewModelScope.launch {
            chartLoading = true
            chartMessage = null
            try {
                chart = repo.topChart(r.code, g.id).map { it.podcast }
                if (chart.isEmpty()) chartMessage = "Apple has no ${g.label} chart for ${r.label}."
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                chart = emptyList()
                chartMessage = if (isNetworkError(e)) null else "Couldn't load the chart: ${e.message}"
            } finally {
                chartLoading = false
            }
        }
    }

    private fun sameShow(a: String, b: String): Boolean {
        val x = HistoryImport.normalize(a).removeSuffix("topic")
        val y = HistoryImport.normalize(b).removeSuffix("topic")
        if (x.length < 2 || y.length < 2) return false
        return x == y || x.contains(y) || y.contains(x)
    }

    fun loadSuggestions() {
        val r = region
        val mySubs = subs.toList()
        viewModelScope.launch {
            suggestionsLoading = true
            try {
                // Shows you play on YouTube Music but haven't subscribed to here.
                val channels = ytPrefs.all.mapNotNull { (k, v) -> (v as? Int)?.let { k to it } }
                    .sortedByDescending { it.second }.take(15)
                val yt = mutableListOf<Suggestion>()
                for ((name, count) in channels) {
                    if (mySubs.any { sameShow(it.title, name) || sameShow(it.author, name) }) continue
                    val hits = runCatching { repo.search(name, r.code, 5) }.getOrDefault(emptyList())
                    val hit = hits.firstOrNull { sameShow(it.title, name) || sameShow(it.author, name) } ?: continue
                    if (mySubs.any { it.feedUrl == hit.feedUrl } || yt.any { it.podcast.feedUrl == hit.feedUrl }) continue
                    yt += Suggestion(hit, "Played $count times on YouTube Music")
                }
                fromYouTube = yt

                // Popular shows in the same genre as your subscriptions.
                val sections = mutableListOf<Pair<String, List<Podcast>>>()
                val seenGenres = mutableSetOf<Int>()
                for (p in mySubs.take(5)) {
                    if (sections.size >= 3) break
                    val infos = runCatching { repo.searchDetailed(p.title, r.code, 10) }.getOrDefault(emptyList())
                    val info = infos.firstOrNull { it.podcast.feedUrl == p.feedUrl }
                        ?: infos.firstOrNull { sameShow(it.podcast.title, p.title) }
                        ?: continue
                    val gid = info.genreId ?: continue
                    if (!seenGenres.add(gid)) continue
                    val list = runCatching { repo.topChart(r.code, gid, 25) }.getOrDefault(emptyList())
                        .map { it.podcast }
                        .filter { s -> mySubs.none { it.feedUrl == s.feedUrl } }
                        .take(10)
                    if (list.isNotEmpty()) {
                        sections += "Popular in ${info.genreName ?: "this genre"} · like ${p.title}" to list
                    }
                }
                similar = sections
            } finally {
                suggestionsLoading = false
            }
        }
    }
}

