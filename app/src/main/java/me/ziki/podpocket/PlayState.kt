package me.ziki.podpocket

import android.content.Context
import org.json.JSONObject

/** Saved listening state for one episode. */
data class EpState(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val played: Boolean = false,
    val updatedAt: Long = 0L,
)

/**
 * Persists per-episode progress and played flags. Used by both the playback
 * service (which saves while playing, even with the screen off) and the UI.
 * Both run in the same process, so they share the same SharedPreferences instance.
 */
class PlayStateStore(ctx: Context) {
    private val prefs = ctx.applicationContext.getSharedPreferences("episode_state", Context.MODE_PRIVATE)
    private val meta = ctx.applicationContext.getSharedPreferences("player_meta", Context.MODE_PRIVATE)

    private fun encode(st: EpState): String = JSONObject()
        .put("p", st.positionMs).put("d", st.durationMs).put("x", st.played).put("t", st.updatedAt)
        .toString()

    private fun decode(s: String?): EpState {
        if (s == null) return EpState()
        return try {
            val o = JSONObject(s)
            EpState(o.optLong("p"), o.optLong("d"), o.optBoolean("x"), o.optLong("t"))
        } catch (e: Exception) {
            EpState()
        }
    }

    fun get(id: String): EpState = decode(prefs.getString(id, null))

    fun all(): Map<String, EpState> =
        prefs.all.mapNotNull { (k, v) -> (v as? String)?.let { k to decode(it) } }.toMap()

    /** Saves progress. Within 30 s of the end counts as finished. durationMs <= 0 keeps the known duration. */
    fun savePosition(id: String, posMs: Long, durationMs: Long) {
        val old = get(id)
        val dur = if (durationMs > 0) durationMs else old.durationMs
        val finished = dur > 0 && posMs >= dur - 30_000
        val st = old.copy(
            positionMs = if (finished) 0L else posMs.coerceAtLeast(0L),
            durationMs = dur,
            played = old.played || finished,
            updatedAt = System.currentTimeMillis(),
        )
        prefs.edit().putString(id, encode(st)).apply()
    }

    fun setPlayed(id: String, played: Boolean) = setPlayed(listOf(id), played)

    fun setPlayed(ids: Collection<String>, played: Boolean) {
        val now = System.currentTimeMillis()
        val e = prefs.edit()
        for (id in ids) {
            e.putString(id, encode(get(id).copy(played = played, positionMs = 0L, updatedAt = now)))
        }
        e.apply()
    }

    /** Writes states as-is (keeping their timestamps); used when pulling from sync. */
    fun putAll(states: Map<String, EpState>) {
        val e = prefs.edit()
        for ((id, st) in states) e.putString(id, encode(st))
        e.apply()
    }

    /** Where playback should start: saved position, or 0 for finished / new episodes. */
    fun startPosition(id: String): Long {
        val s = get(id)
        return if (s.played) 0L else s.positionMs
    }

    var lastEpisodeId: String?
        get() = meta.getString("last_id", null)
        set(v) { meta.edit().putString("last_id", v).apply() }

    var lastFeedUrl: String?
        get() = meta.getString("last_feed", null)
        set(v) { meta.edit().putString("last_feed", v).apply() }

    /** Current episode and your queue as (feed URL, episode id) pairs; kept across restarts. */
    var savedQueue: List<Pair<String, String>>
        get() = meta.getString("queue", null)?.let { raw ->
            try {
                val a = org.json.JSONArray(raw)
                (0 until a.length()).map { a.getJSONArray(it).let { p -> p.getString(0) to p.getString(1) } }
            } catch (e: Exception) {
                emptyList()
            }
        } ?: emptyList()
        set(v) {
            val a = org.json.JSONArray()
            v.forEach { (f, id) -> a.put(org.json.JSONArray().put(f).put(id)) }
            meta.edit().putString("queue", a.toString()).apply()
        }

    var autoNext: AutoNext
        get() = runCatching { AutoNext.valueOf(meta.getString("auto_next", null) ?: "") }
            .getOrDefault(AutoNext.OLD_TO_NEW)
        set(v) { meta.edit().putString("auto_next", v.name).apply() }
}
