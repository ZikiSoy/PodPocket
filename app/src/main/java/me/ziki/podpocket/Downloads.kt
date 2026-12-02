package me.ziki.podpocket

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import java.io.File
import java.util.Locale

enum class DlState { NONE, QUEUED, DOWNLOADING, DONE, FAILED }

data class DlStatus(val state: DlState, val progress: Float = 0f)

/**
 * Downloads go through Android's system DownloadManager, so they keep going
 * when the app is closed, resume after network drops, and can wait for Wi-Fi.
 * Files live in the app's own storage (Android/data/me.ziki.podpocket/files/podcasts).
 */
class Downloads(private val ctx: Context) {
    private val dm = ctx.getSystemService(DownloadManager::class.java)
    // episodeId -> DownloadManager id, for downloads that haven't finished yet
    private val active = ctx.getSharedPreferences("active_downloads", Context.MODE_PRIVATE)

    private fun fileName(ep: Episode): String {
        val path = Uri.parse(ep.audioUrl).lastPathSegment?.lowercase(Locale.ROOT) ?: ""
        val ext = listOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "mp4").firstOrNull { path.endsWith(".$it") } ?: "mp3"
        return "${ep.id}.$ext"
    }

    fun fileFor(ep: Episode): File = File(ctx.getExternalFilesDir(null), "podcasts/${fileName(ep)}")

    fun isDownloaded(ep: Episode): Boolean = !active.contains(ep.id) && fileFor(ep).exists()

    fun enqueue(ep: Episode, wifiOnly: Boolean, notifyEach: Boolean) {
        if (active.contains(ep.id) || fileFor(ep).exists()) return
        fileFor(ep).parentFile?.mkdirs()
        val req = DownloadManager.Request(Uri.parse(ep.audioUrl))
            .setTitle(ep.title)
            .setDescription(ep.podcastTitle)
            .addRequestHeader("User-Agent", USER_AGENT)
            .setAllowedOverMetered(!wifiOnly)
            .setAllowedOverRoaming(!wifiOnly)
            .setNotificationVisibility(
                if (notifyEach) DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                else DownloadManager.Request.VISIBILITY_VISIBLE
            )
            .setDestinationInExternalFilesDir(ctx, null, "podcasts/${fileName(ep)}")
        val id = dm.enqueue(req)
        active.edit().putLong(ep.id, id).apply()
    }

    fun cancel(ep: Episode) {
        val id = active.getLong(ep.id, -1L)
        if (id >= 0) dm.remove(id)
        active.edit().remove(ep.id).apply()
        fileFor(ep).delete()
    }

    fun delete(ep: Episode) {
        fileFor(ep).delete()
    }

    fun statuses(eps: List<Episode>): Map<String, DlStatus> {
        val result = HashMap<String, DlStatus>()
        val byDlId = HashMap<Long, Episode>()
        for (e in eps) {
            val id = active.getLong(e.id, -1L)
            if (id >= 0) byDlId[id] = e
        }
        if (byDlId.isNotEmpty()) {
            val seen = HashSet<Long>()
            val q = DownloadManager.Query().setFilterById(*byDlId.keys.toLongArray())
            dm.query(q)?.use { c ->
                val colId = c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
                val colStatus = c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
                val colDone = c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                val colTotal = c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                while (c.moveToNext()) {
                    val dlId = c.getLong(colId)
                    val ep = byDlId[dlId] ?: continue
                    seen += dlId
                    when (c.getInt(colStatus)) {
                        DownloadManager.STATUS_SUCCESSFUL -> active.edit().remove(ep.id).apply()
                        DownloadManager.STATUS_FAILED -> {
                            active.edit().remove(ep.id).apply()
                            dm.remove(dlId)
                            fileFor(ep).delete()
                            result[ep.id] = DlStatus(DlState.FAILED)
                        }
                        DownloadManager.STATUS_RUNNING -> {
                            val total = c.getLong(colTotal)
                            val done = c.getLong(colDone)
                            result[ep.id] = DlStatus(
                                DlState.DOWNLOADING,
                                if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f,
                            )
                        }
                        else -> result[ep.id] = DlStatus(DlState.QUEUED) // pending or paused (e.g. waiting for Wi-Fi)
                    }
                }
            }
            // Downloads cancelled from the system notification disappear from the query.
            for ((dlId, ep) in byDlId) {
                if (dlId !in seen) {
                    active.edit().remove(ep.id).apply()
                    fileFor(ep).delete()
                }
            }
        }
        for (e in eps) {
            if (e.id !in result) {
                result[e.id] = if (isDownloaded(e)) DlStatus(DlState.DONE) else DlStatus(DlState.NONE)
            }
        }
        return result
    }
}
