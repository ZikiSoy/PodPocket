package me.ziki.podpocket

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

private const val CMD_SEEK_BACK = "me.ziki.podpocket.SEEK_BACK"
private const val CMD_SEEK_FORWARD = "me.ziki.podpocket.SEEK_FORWARD"

/**
 * Background playback with notification + lock-screen + Bluetooth controls:
 * previous / next episode, back 10 s, forward 30 s.
 * Also saves each episode's progress every few seconds while playing.
 */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private lateinit var store: PlayStateStore
    private val handler = Handler(Looper.getMainLooper())
    private val autoFill = Runnable { session?.player?.let { fillAutoNext(it) } }
    private val saver = object : Runnable {
        override fun run() {
            saveCurrent()
            handler.postDelayed(this, 5_000)
        }
    }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        store = PlayStateStore(this)

        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
        // Streamed audio goes through an on-disk cache, so resuming an episode reads
        // the already-streamed part from disk instead of re-downloading it.
        // Only network reads are cached; downloaded files (file://) are read directly.
        val cachedHttp = CacheDataSource.Factory()
            .setCache(PlayerCache.get(this))
            .setUpstreamDataSourceFactory(http)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val cached = DefaultDataSource.Factory(this, cachedHttp)
        // Many podcast MP3s have no seek table. Without this, resuming at minute 40 means
        // ExoPlayer can't jump there and has to read the file from the start.
        val extractors = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setConstantBitrateSeekingAlwaysEnabled(true)
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(cached, extractors))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true) // pause when headphones are unplugged
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(30_000)
            // "Previous" always goes to the previous episode instead of restarting the current one.
            .setMaxSeekToPreviousPositionMs(Long.MAX_VALUE / 4)
            .build()
        player.addListener(stateListener(player))

        val seekBack = SessionCommand(CMD_SEEK_BACK, Bundle.EMPTY)
        val seekForward = SessionCommand(CMD_SEEK_FORWARD, Bundle.EMPTY)

        val s = MediaSession.Builder(this, player)
            .setBitmapLoader(CachedBitmapLoader(this))
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                ): MediaSession.ConnectionResult {
                    val base = super.onConnect(session, controller)
                    val cmds = base.availableSessionCommands.buildUpon().add(seekBack).add(seekForward).build()
                    return MediaSession.ConnectionResult.accept(cmds, base.availablePlayerCommands)
                }

                override fun onCustomCommand(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    customCommand: SessionCommand,
                    args: Bundle,
                ): ListenableFuture<SessionResult> {
                    when (customCommand.customAction) {
                        CMD_SEEK_BACK -> session.player.seekBack()
                        CMD_SEEK_FORWARD -> session.player.seekForward()
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }

                // Play pressed while the app was closed (home-screen / system media controls,
                // Bluetooth or headset button): reload the last episode and carry on from there.
                override fun onPlaybackResumption(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
                    val resumed = lastQueue()
                        ?: return Futures.immediateFailedFuture(UnsupportedOperationException("Nothing to resume"))
                    return Futures.immediateFuture(resumed)
                }
            })
            .build()

        // Extra buttons in the notification / lock screen (alongside previous, play/pause, next).
        @Suppress("DEPRECATION")
        s.setCustomLayout(
            ImmutableList.of(
                CommandButton.Builder()
                    .setDisplayName("Back 10 seconds")
                    .setIconResId(R.drawable.ic_rewind)
                    .setSessionCommand(seekBack)
                    .build(),
                CommandButton.Builder()
                    .setDisplayName("Forward 30 seconds")
                    .setIconResId(R.drawable.ic_forward)
                    .setSessionCommand(seekForward)
                    .build(),
            )
        )
        session = s
    }

    private fun stateListener(player: ExoPlayer) = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            handler.removeCallbacks(saver)
            if (isPlaying) handler.postDelayed(saver, 5_000) else saveCurrent()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            val oldId = oldPosition.mediaItem?.mediaId ?: return
            if (oldId == newPosition.mediaItem?.mediaId) return // seek within the same episode
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                store.setPlayed(oldId, true) // finished and moved on to the next episode
            } else {
                store.savePosition(oldId, oldPosition.positionMs, -1)
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val id = mediaItem?.mediaId ?: return
            store.lastEpisodeId = id
            mediaItem.feedUrl?.let { store.lastFeedUrl = it }
            // The queue holds only what's current and up next: drop what came before
            // (finished or skipped).
            handler.post { trimPlayed(player) }
            // The app sets the start position itself when it starts a new queue.
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) return
            val st = store.get(id)
            if (st.played) {
                store.setPlayed(id, false) // listening again from the start
            } else if (st.positionMs > 0) {
                player.seekTo(st.positionMs) // resume where you left off
            }
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            handler.post { saveQueue(player) }
            // Wait a moment before auto-queuing: the app often removes the auto item and
            // adds the user's own in two steps, and the new one should land first.
            handler.removeCallbacks(autoFill)
            handler.postDelayed(autoFill, 1_500)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                player.currentMediaItem?.mediaId?.let { store.setPlayed(it, true) }
            }
        }
    }

    /** Removes queue items before the current one. */
    private fun trimPlayed(player: Player) {
        val cur = player.currentMediaItemIndex
        if (cur > 0) player.removeMediaItems(0, cur)
    }

    /**
     * When nothing is queued after the current episode, add one automatically: the show's
     * next unplayed episode, or a random unplayed one (see [AutoNext]).
     */
    private fun fillAutoNext(player: Player) {
        val current = player.currentMediaItem ?: return
        if (player.currentMediaItemIndex < player.mediaItemCount - 1) return
        val next = Queue.autoNext(this, store, current, Queue.ids(player).toSet()) ?: return
        player.addMediaItem(episodeMediaItem(next, Downloads(this), auto = true))
    }

    private fun saveQueue(player: Player) {
        if (player.mediaItemCount == 0) return
        store.savedQueue = (0 until player.mediaItemCount).mapNotNull { i ->
            val item = player.getMediaItemAt(i)
            item.feedUrl?.let { it to item.mediaId }
        }
    }

    /** The saved queue, positioned at its first episode where it was left off. */
    private fun lastQueue(): MediaSession.MediaItemsWithStartPosition? {
        val eps = Queue.restore(this, store)
        if (eps.isEmpty()) return null
        val downloads = Downloads(this)
        return MediaSession.MediaItemsWithStartPosition(
            eps.map { episodeMediaItem(it, downloads) },
            0,
            store.startPosition(eps[0].id),
        )
    }

    private fun saveCurrent() {
        val p = session?.player ?: return
        val id = p.currentMediaItem?.mediaId ?: return
        if (p.playbackState == Player.STATE_ENDED) return
        store.savePosition(id, p.currentPosition, p.duration)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        saveCurrent()
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(saver)
        handler.removeCallbacks(autoFill)
        saveCurrent()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
