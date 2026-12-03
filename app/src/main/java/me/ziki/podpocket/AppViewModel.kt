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

sealed interface Screen {
    data object Library : Screen
    data object Search : Screen
    data class Detail(val podcast: Podcast) : Screen
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = Repo(app)
    val downloads = Downloads(app)
    private val store = PlayStateStore(app)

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
                error = "Search failed: ${e.message}"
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
        viewModelScope.launch {
            loading = true
            error = null
            try {
                val feed = repo.fetchFeed(p.feedUrl)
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
                error = "Couldn't load feed: ${e.message}"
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
            statuses = withContext(Dispatchers.IO) { downloads.statuses(eps) }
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

    fun refreshPlayStates() {
        playStates = store.all()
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

    private fun mediaItemFor(ep: Episode): MediaItem {
        val uri = if (downloads.isDownloaded(ep)) Uri.fromFile(downloads.fileFor(ep)) else Uri.parse(ep.audioUrl)
        return MediaItem.Builder()
            .setMediaId(ep.id)
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(ep.title)
                    .setArtist(ep.podcastTitle)
                    .setArtworkUri(ep.imageUrl?.let { Uri.parse(it) })
                    .build()
            )
            .build()
    }

    /** Plays an episode with the whole show queued (oldest first), so previous/next work. */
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
        c.currentMediaItem?.mediaId?.let { store.savePosition(it, c.currentPosition, c.duration) }

        val source = if (episodes.any { it.id == ep.id }) episodes else repo.cachedEpisodes(ep.feedUrl)
        val queue = chronological(source.ifEmpty { listOf(ep) })
        val index = queue.indexOfFirst { it.id == ep.id }.coerceAtLeast(0)
        val st = store.get(ep.id)
        val start = if (st.played) {
            store.setPlayed(ep.id, false) // listening again from the start
            0L
        } else {
            st.positionMs
        }
        store.lastFeedUrl = ep.feedUrl
        store.lastEpisodeId = ep.id
        c.setMediaItems(queue.map { mediaItemFor(it) }, index, start)
        c.prepare()
        c.play()
        refreshPlayStates()
    }

    /** After the app was closed: load the last episode (paused) so you can carry on. */
    fun restoreLast(c: MediaController) {
        if (c.mediaItemCount > 0) return
        val feed = store.lastFeedUrl ?: return
        val id = store.lastEpisodeId ?: return
        val queue = chronological(repo.cachedEpisodes(feed))
        val index = queue.indexOfFirst { it.id == id }
        if (index < 0) return
        c.setMediaItems(queue.map { mediaItemFor(it) }, index, store.startPosition(id))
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
}
