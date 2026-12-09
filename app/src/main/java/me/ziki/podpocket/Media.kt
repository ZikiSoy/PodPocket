package me.ziki.podpocket

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata

/** The player item for an episode: the downloaded file if there is one, otherwise the stream. */
fun episodeMediaItem(ep: Episode, downloads: Downloads): MediaItem {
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
                .build()
        )
        .build()
}
