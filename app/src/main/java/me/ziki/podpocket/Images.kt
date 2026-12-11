package me.ziki.podpocket

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.ImageRequest
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture

/**
 * One image loader for the whole app. Show and episode artwork is kept on disk
 * (ignoring servers' "don't cache" headers), so it still shows with no internet.
 */
object PodImages {
    @Volatile
    private var loader: ImageLoader? = null

    fun loader(context: Context): ImageLoader = loader ?: synchronized(this) {
        loader ?: run {
            val ctx = context.applicationContext
            ImageLoader.Builder(ctx)
                .memoryCache { MemoryCache.Builder(ctx).maxSizePercent(0.15).build() }
                .diskCache {
                    DiskCache.Builder()
                        .directory(ctx.filesDir.resolve("image_cache"))
                        .maxSizeBytes(300L * 1024 * 1024)
                        .build()
                }
                .respectCacheHeaders(false)
                .crossfade(true)
                .build()
                .also { loader = it }
        }
    }
}

/** Square artwork with a podcast icon behind it, shown until (or if) the image loads. */
@Composable
fun Artwork(url: String?, size: Dp, corner: Dp = 8.dp) = Artwork(url, Modifier.size(size), corner)

/** Artwork sized by [modifier] (e.g. full width, square). */
@Composable
fun Artwork(url: String?, modifier: Modifier, corner: Dp = 8.dp) {
    Box(
        modifier.clip(RoundedCornerShape(corner)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Filled.Podcasts, contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxSize(0.4f),
        )
        if (url != null) {
            AsyncImage(
                model = url, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** Notification / lock-screen artwork through the same cache, so it works offline too. */
@OptIn(UnstableApi::class)
class CachedBitmapLoader(context: Context) : BitmapLoader {
    private val ctx = context.applicationContext
    private val fallback = DataSourceBitmapLoader(ctx)

    override fun supportsMimeType(mimeType: String): Boolean = fallback.supportsMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = fallback.decodeBitmap(data)

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        val result = SettableFuture.create<Bitmap>()
        val request = ImageRequest.Builder(ctx)
            .data(uri.toString())
            .allowHardware(false)
            .size(512)
            .target(
                onSuccess = { d ->
                    val bmp = (d as? BitmapDrawable)?.bitmap
                    if (bmp != null) result.set(bmp) else result.setException(IllegalStateException("Not a bitmap"))
                },
                onError = { result.setException(IllegalStateException("Couldn't load artwork")) },
            )
            .build()
        PodImages.loader(ctx).enqueue(request)
        return result
    }
}
