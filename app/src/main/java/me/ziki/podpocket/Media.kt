package me.ziki.podpocket

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player

const val EXTRA_FEED = "me.ziki.podpocket.feed"
const val EXTRA_AUTO = "me.ziki.podpocket.auto"

/**
 * The player item for an episode: the downloaded file if there is one, otherwise the stream.
 * [auto] marks items the app queued by itself ("up next" when the queue ran out).
 */
fun episodeMediaItem(ep: Episode, downloads: Downloads, auto: Boolean = false): MediaItem {
    val uri = if (downloads.isDownloaded(ep)) Uri.fromFile(downloads.fileFor(ep)) else Uri.parse(ep.audioUrl)
    return MediaItem.Builder()
        .setMediaId(ep.id)
        .setUri(uri)
        // Stable cache key: feed URLs often carry changing tracking/redirect params.
        .setCustomCacheKey(ep.id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(ep.title)
                .setArtist(ep.podcastTitle)
                .setArtworkUri(ep.imageUrl?.let { Uri.parse(it) })
                .setExtras(Bundle().apply {
                    putString(EXTRA_FEED, ep.feedUrl)
                    putBoolean(EXTRA_AUTO, auto)
                })
                .build()
        )
        .build()
}

val MediaItem.feedUrl: String? get() = mediaMetadata.extras?.getString(EXTRA_FEED)
val MediaItem.isAuto: Boolean get() = mediaMetadata.extras?.getBoolean(EXTRA_AUTO) == true

/** What to queue automatically when nothing is left in the queue. */
enum class AutoNext(val label: String) {
    IN_ORDER("Old → new"), // next newer episode after the current one
    NEWEST_FIRST("New → old"), // next older episode before the current one
    RANDOM("Random"),
    OFF("Stop"),
}

/**
 * Queue rules shared by the app and the playback service.
 * The player's playlist is the queue: the current episode first, then what's up next.
 */
object Queue {
    /**
     * The episode to add when the queue runs out: the next unplayed episode after [current]
     * in the same show (oldest first), or a random unplayed one, skipping anything already
     * queued.
     */
    fun autoNext(ctx: Context, store: PlayStateStore, current: MediaItem, queued: Set<String>): Episode? {
        val mode = store.autoNext
        if (mode == AutoNext.OFF) return null
        val feed = current.feedUrl ?: return null
        val eps = chronological(Repo(ctx).cachedEpisodes(feed))
        val states = store.all()
        fun ok(e: Episode) = e.id != current.mediaId && e.id !in queued && states[e.id]?.played != true
        val i = eps.indexOfFirst { it.id == current.mediaId }
        return when (mode) {
            AutoNext.RANDOM -> eps.filter(::ok).randomOrNull()
            AutoNext.NEWEST_FIRST -> (if (i < 0) eps else eps.take(i)).lastOrNull(::ok)
            else -> eps.drop(i + 1).firstOrNull(::ok)
        }
    }

    fun ids(p: Player): List<String> = (0 until p.mediaItemCount).map { p.getMediaItemAt(it).mediaId }

    /** Rebuilds the saved queue (episode + feed pairs) into episodes, dropping any that vanished. */
    fun restore(ctx: Context, store: PlayStateStore): List<Episode> {
        val repo = Repo(ctx)
        val byFeed = mutableMapOf<String, Map<String, Episode>>()
        val saved = store.savedQueue.ifEmpty {
            val f = store.lastFeedUrl
            val id = store.lastEpisodeId
            if (f != null && id != null) listOf(f to id) else emptyList()
        }
        return saved.mapNotNull { (feed, id) ->
            byFeed.getOrPut(feed) { repo.cachedEpisodes(feed).associateBy { it.id } }[id]
        }
    }
}
