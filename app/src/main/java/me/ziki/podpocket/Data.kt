package me.ziki.podpocket

import android.content.Context
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale

const val USER_AGENT = "PodPocket/1.0 (Android)"

data class Podcast(
    val feedUrl: String,
    val title: String,
    val author: String,
    val imageUrl: String?,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("feedUrl", feedUrl).put("title", title).put("author", author).put("imageUrl", imageUrl ?: "")

    companion object {
        fun fromJson(o: JSONObject) = Podcast(
            o.getString("feedUrl"), o.optString("title"), o.optString("author"),
            o.optString("imageUrl").ifBlank { null },
        )
    }
}

data class Episode(
    val id: String,
    val feedUrl: String,
    val podcastTitle: String,
    val title: String,
    val audioUrl: String,
    val pubDate: String,
    val duration: String,
    val imageUrl: String?,
    val sizeBytes: Long,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("feedUrl", feedUrl).put("podcastTitle", podcastTitle).put("title", title)
        .put("audioUrl", audioUrl).put("pubDate", pubDate).put("duration", duration)
        .put("imageUrl", imageUrl ?: "").put("sizeBytes", sizeBytes)

    companion object {
        fun fromJson(o: JSONObject) = Episode(
            o.getString("id"), o.getString("feedUrl"), o.optString("podcastTitle"), o.optString("title"),
            o.getString("audioUrl"), o.optString("pubDate"), o.optString("duration"),
            o.optString("imageUrl").ifBlank { null }, o.optLong("sizeBytes"),
        )
    }
}

data class Feed(val title: String, val author: String, val imageUrl: String?, val episodes: List<Episode>)

fun sha1(s: String): String =
    MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

/** Simple HTTP GET that also follows http<->https redirects (common with podcast trackers). */
object Net {
    fun get(url: String): ByteArray {
        var current = url
        repeat(8) {
            val c = URL(current).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", USER_AGENT)
            try {
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: throw IOException("Redirect without location")
                    current = URL(URL(current), loc).toString()
                    return@repeat
                }
                if (code !in 200..299) throw IOException("HTTP $code")
                return c.inputStream.use { it.readBytes() }
            } finally {
                c.disconnect()
            }
        }
        throw IOException("Too many redirects")
    }
}

object RssParser {
    fun parse(bytes: ByteArray, feedUrl: String): Feed {
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(ByteArrayInputStream(bytes), null)

        var title = ""
        var author = ""
        var image: String? = null
        var inImage = false
        var inItem = false
        val eps = mutableListOf<Episode>()

        var eTitle = ""; var eGuid = ""; var eUrl = ""; var eDate = ""; var eDur = ""
        var eImage: String? = null; var eSize = 0L

        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                val n = p.name.lowercase(Locale.ROOT)
                if (n == "item") {
                    inItem = true
                    eTitle = ""; eGuid = ""; eUrl = ""; eDate = ""; eDur = ""; eImage = null; eSize = 0L
                } else if (inItem) {
                    when (n) {
                        "title" -> eTitle = p.nextText().trim()
                        "guid" -> eGuid = p.nextText().trim()
                        "enclosure" -> {
                            val u = p.getAttributeValue(null, "url")
                            val type = p.getAttributeValue(null, "type") ?: ""
                            if (u != null && (eUrl.isEmpty() || type.startsWith("audio"))) {
                                eUrl = u.trim()
                                eSize = p.getAttributeValue(null, "length")?.trim()?.toLongOrNull() ?: 0L
                            }
                        }
                        "pubdate" -> eDate = p.nextText().trim()
                        "itunes:duration" -> eDur = p.nextText().trim()
                        "itunes:image" -> eImage = p.getAttributeValue(null, "href")
                    }
                } else {
                    when (n) {
                        "title" -> if (title.isEmpty() && !inImage) title = p.nextText().trim()
                        "itunes:author" -> if (author.isEmpty()) author = p.nextText().trim()
                        "itunes:image" -> if (image == null) image = p.getAttributeValue(null, "href")
                        "image" -> inImage = true
                        "url" -> if (inImage && image == null) image = p.nextText().trim()
                    }
                }
            } else if (ev == XmlPullParser.END_TAG) {
                val n = p.name.lowercase(Locale.ROOT)
                if (n == "item" && inItem) {
                    inItem = false
                    if (eUrl.isNotEmpty()) {
                        val guid = eGuid.ifEmpty { eUrl }
                        eps += Episode(
                            id = sha1("$feedUrl|$guid"), feedUrl = feedUrl, podcastTitle = title,
                            title = eTitle.ifEmpty { "Untitled episode" }, audioUrl = eUrl, pubDate = eDate,
                            duration = eDur, imageUrl = eImage, sizeBytes = eSize,
                        )
                    }
                } else if (n == "image") {
                    inImage = false
                }
            }
            ev = p.next()
        }
        val fixed = eps.map {
            it.copy(podcastTitle = it.podcastTitle.ifEmpty { title }, imageUrl = it.imageUrl ?: image)
        }
        return Feed(title, author, image, fixed)
    }
}

class Repo(private val ctx: Context) {
    private val subsFile = File(ctx.filesDir, "subscriptions.json")
    private fun cacheFile(feedUrl: String) = File(ctx.filesDir, "feed_${sha1(feedUrl)}.json")

    fun loadSubs(): List<Podcast> = try {
        val arr = JSONArray(subsFile.readText())
        (0 until arr.length()).map { Podcast.fromJson(arr.getJSONObject(it)) }
    } catch (e: Exception) {
        emptyList()
    }

    fun saveSubs(list: List<Podcast>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        subsFile.writeText(arr.toString())
    }

    fun cachedEpisodes(feedUrl: String): List<Episode> = try {
        val arr = JSONArray(cacheFile(feedUrl).readText())
        (0 until arr.length()).map { Episode.fromJson(arr.getJSONObject(it)) }
    } catch (e: Exception) {
        emptyList()
    }

    /** Uses Apple's free podcast directory search (no API key needed). */
    suspend fun search(term: String): List<Podcast> = withContext(Dispatchers.IO) {
        val url = "https://itunes.apple.com/search?media=podcast&entity=podcast&limit=40&term=" +
            URLEncoder.encode(term, "UTF-8")
        val json = JSONObject(String(Net.get(url), Charsets.UTF_8))
        val arr = json.optJSONArray("results") ?: JSONArray()
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            val feed = o.optString("feedUrl")
            if (feed.isBlank()) null
            else Podcast(feed, o.optString("collectionName"), o.optString("artistName"),
                o.optString("artworkUrl600").ifBlank { null })
        }
    }

    suspend fun fetchFeed(feedUrl: String): Feed = withContext(Dispatchers.IO) {
        val feed = RssParser.parse(Net.get(feedUrl), feedUrl)
        val arr = JSONArray()
        feed.episodes.forEach { arr.put(it.toJson()) }
        cacheFile(feedUrl).writeText(arr.toString())
        feed
    }
}

fun formatMs(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun prettyDuration(raw: String): String {
    val t = raw.trim()
    if (t.isEmpty()) return ""
    val secs: Long = if (t.all { it.isDigit() }) {
        t.toLongOrNull() ?: return t
    } else {
        val parts = t.split(":").map { it.trim().toLongOrNull() ?: return t }
        parts.fold(0L) { acc, v -> acc * 60 + v }
    }
    return formatMs(secs * 1000)
}

fun dateFormats(): List<SimpleDateFormat> = listOf(
    "EEE, d MMM yyyy HH:mm:ss Z",
    "EEE, d MMM yyyy HH:mm:ss zzz",
    "EEE, d MMM yyyy HH:mm Z",
    "d MMM yyyy HH:mm:ss Z",
).map { SimpleDateFormat(it, Locale.US) }

/** Parses an RSS pubDate into epoch millis, or null if the format is unknown. */
fun parseTime(raw: String, formats: List<SimpleDateFormat> = dateFormats()): Long? {
    if (raw.isBlank()) return null
    for (f in formats) {
        try {
            val d = f.parse(raw.trim()) ?: continue
            return d.time
        } catch (e: Exception) {
            // try next pattern
        }
    }
    return null
}

/** Oldest first, so "next episode" means the next one in the series. */
fun chronological(list: List<Episode>): List<Episode> {
    val formats = dateFormats()
    val times = list.map { parseTime(it.pubDate, formats) }
    return if (times.all { it != null }) {
        list.zip(times).sortedBy { it.second }.map { it.first }
    } else {
        list.reversed() // most feeds list newest first
    }
}

fun prettyDate(raw: String): String {
    val t = parseTime(raw) ?: return raw.take(16)
    return SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(java.util.Date(t))
}

fun prettySize(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> "%.1f GB".format(bytes / 1e9)
    bytes >= 1_000_000L -> "%.0f MB".format(bytes / 1e6)
    else -> "%.0f KB".format(bytes / 1e3)
}
