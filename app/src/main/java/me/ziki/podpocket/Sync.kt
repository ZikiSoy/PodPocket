package me.ziki.podpocket

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Syncs subscriptions and per-episode play state through one JSON file that the
 * user picks with the system file picker, normally on Google Drive. Every device
 * that points at the same file stays in step; no Google Cloud project or sign-in needed.
 *
 * Merge rules:
 *  - Each episode: the side with the newer change wins.
 *  - Subscriptions: the list that was changed most recently wins (so removals sync too).
 */
class DriveSync(
    private val ctx: Context,
    private val repo: Repo,
    private val store: PlayStateStore,
) {
    private val prefs = ctx.getSharedPreferences("sync", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    val uri: Uri?
        get() = prefs.getString("uri", null)?.let { Uri.parse(it) }

    var auto: Boolean
        get() = prefs.getBoolean("auto", true)
        set(v) { prefs.edit().putBoolean("auto", v).apply() }

    var lastResult: String?
        get() = prefs.getString("last_result", null)
        private set(v) { prefs.edit().putString("last_result", v).apply() }

    fun connect(u: Uri) {
        ctx.contentResolver.takePersistableUriPermission(u, flags)
        prefs.edit().putString("uri", u.toString()).remove("last_result").apply()
    }

    fun disconnect() {
        uri?.let { runCatching { ctx.contentResolver.releasePersistableUriPermission(it, flags) } }
        prefs.edit().remove("uri").remove("last_result").apply()
    }

    fun fileName(): String? {
        val u = uri ?: return null
        return runCatching {
            ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull() ?: u.lastPathSegment
    }

    private fun stamp() = SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date())

    fun recordFailure(message: String) {
        lastResult = "${stamp()} · $message"
    }

    /** Runs one sync. Returns a short summary for the UI. */
    suspend fun sync(): String = mutex.withLock {
        withContext(Dispatchers.IO) {
            val u = uri ?: return@withContext "Sync isn't set up"
            val cr = ctx.contentResolver

            val remoteText = cr.openInputStream(u)?.use { String(it.readBytes(), Charsets.UTF_8) } ?: ""
            val remote: JSONObject? = if (remoteText.isBlank()) {
                null
            } else {
                val o = try {
                    JSONObject(remoteText)
                } catch (e: Exception) {
                    null
                }
                // Never overwrite a file that isn't ours.
                if (o == null || o.optString("app") != "PodPocket") {
                    throw IOException("That file isn't a PodPocket sync file. Pick another one.")
                }
                o
            }

            // Episodes: newer change wins.
            val local = store.all()
            val merged = HashMap(local)
            val pulled = HashMap<String, EpState>()
            remote?.optJSONObject("episodes")?.let { eps ->
                val keys = eps.keys()
                while (keys.hasNext()) {
                    val id = keys.next()
                    val o = eps.optJSONObject(id) ?: continue
                    val r = EpState(o.optLong("p"), o.optLong("d"), o.optBoolean("x"), o.optLong("t"))
                    val l = local[id]
                    if (l == null || r.updatedAt > l.updatedAt) {
                        merged[id] = r
                        pulled[id] = r
                    }
                }
            }
            if (pulled.isNotEmpty()) store.putAll(pulled)
            val remoteEps = remote?.optJSONObject("episodes")
            val pushed = local.count { (id, l) ->
                val rt = remoteEps?.optJSONObject(id)?.optLong("t")
                rt == null || rt < l.updatedAt
            }

            // Subscriptions: most recently changed list wins.
            val localAt = repo.subsChangedAt()
            val rs = remote?.optJSONObject("subs")
            val remoteAt = rs?.optLong("t") ?: 0L
            var subsPulled = false
            val subs: List<Podcast>
            val subsAt: Long
            if (rs != null && remoteAt > localAt) {
                val arr = rs.optJSONArray("list") ?: JSONArray()
                subs = (0 until arr.length()).map { Podcast.fromJson(arr.getJSONObject(it)) }
                subsAt = remoteAt
                repo.replaceSubs(subs, remoteAt)
                subsPulled = true
            } else {
                subs = repo.loadSubs()
                subsAt = localAt
            }

            val out = JSONObject()
                .put("app", "PodPocket")
                .put("version", 1)
                .put("writtenAt", System.currentTimeMillis())
                .put("subs", JSONObject().put("t", subsAt).put("list", JSONArray().apply { subs.forEach { put(it.toJson()) } }))
                .put("episodes", JSONObject().apply {
                    for ((id, s) in merged) {
                        put(id, JSONObject().put("p", s.positionMs).put("d", s.durationMs).put("x", s.played).put("t", s.updatedAt))
                    }
                })
            val os = try {
                cr.openOutputStream(u, "wt")
            } catch (e: Exception) {
                null
            } ?: cr.openOutputStream(u, "w") ?: throw IOException("Can't write the sync file")
            os.use { it.write(out.toString().toByteArray(Charsets.UTF_8)) }

            val parts = mutableListOf<String>()
            if (pulled.isNotEmpty()) parts += "${pulled.size} episodes updated from Drive"
            if (pushed > 0) parts += "$pushed sent to Drive"
            if (subsPulled) parts += "subscriptions updated from Drive"
            val summary = if (parts.isEmpty()) "Up to date" else parts.joinToString(", ")
            lastResult = "${stamp()} · $summary"
            summary
        }
    }
}
