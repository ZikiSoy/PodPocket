package me.ziki.podpocket

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

/**
 * On-disk cache for streamed (not downloaded) episodes. Whatever has already been
 * streamed is kept, so reopening the last episode starts straight from disk instead
 * of waiting on the network. Oldest data is dropped once the cache passes [MAX_BYTES].
 *
 * SimpleCache allows only one instance per folder, so it lives here as a process-wide singleton.
 */
@OptIn(UnstableApi::class)
object PlayerCache {
    private const val MAX_BYTES = 1L * 1024 * 1024 * 1024 // 1 GB

    @Volatile
    private var cache: SimpleCache? = null

    fun get(context: Context): SimpleCache = cache ?: synchronized(this) {
        cache ?: SimpleCache(
            // filesDir, not cacheDir: Android may wipe cacheDir behind SimpleCache's back.
            File(context.applicationContext.filesDir, "stream_cache"),
            LeastRecentlyUsedCacheEvictor(MAX_BYTES),
            StandaloneDatabaseProvider(context.applicationContext),
        ).also { cache = it }
    }
}
