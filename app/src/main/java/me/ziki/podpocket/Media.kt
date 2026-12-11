package me.ziki.podpocket

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player

private const val EXTRA_FEED = "me.ziki.podpocket.feed"
private const val EXTRA_AUTO = "me.ziki.podpocket.auto"

/**
 * The player item for an episode: the downloaded file if there is one, otherwise the stream.
 * [auto] marks the episode the app picked itself to follow your queue.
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

/** What plays once your own queue is used up. Always from the same show, skipping played episodes. */
enum class AutoNext(val label: String, val hint: String) {
    OLD_TO_NEW("Old → new", "The next newer unplayed episode"),
    NEW_TO_OLD("New → old", "The next older unplayed episode"),
    RANDOM("Random", "A random unplayed episode"),
    OFF("Stop", "Nothing — playback stops"),
}

/**
 * The play queue lives in the player's playlist, so the notification, headset buttons and
 * the app all see the same thing:
 *
 *   [ …recently played… ] [ current ] [ your queue… ] [ one auto-picked episode ]
 *
 * Items before the current one are history (the Previous button). Your queue is what you
 * added with Play next / Add to queue. The last item, if marked auto, is what the app picked
 * to follow; it is re-picked whenever it's used up or the order setting changes.
 */
object PlayQueue {
    const val MAX_HISTORY = 20

    /** Index where "Add to queue" inserts: before the auto-picked item, if there is one. */
    fun endOfUserQueue(p: Player): Int {
        val n = p.mediaItemCount
        return if (n - 1 > p.currentMediaItemIndex && p.getMediaItemAt(n - 1).isAuto) n - 1 else n
    }

    /** The episode to follow [current] once the queue runs out, or null. */
    fun pickAuto(ctx: Context, store: PlayStateStore, current: MediaItem, queued: Set<String>): Episode? {
        val mode = store.autoNext
        if (mode == AutoNext.OFF) return null
        val feed = current.feedUrl ?: return null
        val eps = chronological(Repo(ctx).cachedEpisodes(feed)) // oldest first
        val states = store.all()
        fun ok(e: Episode) = e.id != current.mediaId && e.id !in queued && states[e.id]?.played != true
        val i = eps.indexOfFirst { it.id == current.mediaId }
        return when (mode) {
            AutoNext.RANDOM -> eps.filter(::ok).randomOrNull()
            AutoNext.NEW_TO_OLD -> (if (i < 0) eps else eps.take(i)).lastOrNull(::ok)
            else -> eps.drop(i + 1).firstOrNull(::ok)
        }
    }

    /** The saved queue (current episode first) turned back into episodes. */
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
