package me.ziki.podpocket

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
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
    private val positions = app.getSharedPreferences("positions", Context.MODE_PRIVATE)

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
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)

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

    fun notDownloaded(): List<Episode> = episodes.filter {
        val s = statuses[it.id]?.state
        s == null || s == DlState.NONE || s == DlState.FAILED
    }

    fun downloadedCount() = statuses.values.count { it.state == DlState.DONE }

    fun download(ep: Episode) {
        downloads.enqueue(ep, wifiOnly = false, notifyEach = true)
        refreshStatuses()
    }

    fun downloadAll(wifiOnly: Boolean) {
        val toGet = notDownloaded()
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

    // ---- Playback helpers ----

    fun mediaItemFor(ep: Episode): MediaItem {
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

    fun savedPosition(id: String): Long = positions.getLong(id, 0L)

    fun savePosition(id: String, posMs: Long, durationMs: Long) {
        // Forget the position once an episode is basically finished.
        val v = if (durationMs > 0 && posMs > durationMs - 30_000) 0L else posMs
        positions.edit().putLong(id, v).apply()
    }
}
