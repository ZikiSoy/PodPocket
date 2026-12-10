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

/** Some hosts only serve the feed to well-known podcast apps. */
const val APPLE_PODCASTS_UA = "Podcasts/1650.20 CFNetwork/1408.0.4 Darwin/22.5.0"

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

/** A show from Apple's directory, with its chart/genre details. */
data class ShowInfo(val podcast: Podcast, val appleId: String, val genreId: Int?, val genreName: String?)

data class Feed(val title: String, val author: String, val imageUrl: String?, val episodes: List<Episode>)

fun sha1(s: String): String =
    MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

/** Simple HTTP GET that also follows http<->https redirects (common with podcast trackers). */
object Net {
    /** True when the phone has a working internet connection. */
    fun isOnline(ctx: android.content.Context): Boolean {
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun get(url: String, userAgent: String = USER_AGENT): ByteArray {
        var current = url
        repeat(8) {
            val c = URL(current).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", userAgent)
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

    private val meta = ctx.getSharedPreferences("repo_meta", Context.MODE_PRIVATE)

    fun saveSubs(list: List<Podcast>) = replaceSubs(list, System.currentTimeMillis())

    /** Saves subscriptions with the time they were last changed (used by sync to pick the newest list). */
    fun replaceSubs(list: List<Podcast>, changedAt: Long) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        subsFile.writeText(arr.toString())
        meta.edit().putLong("subs_changed_at", changedAt).apply()
    }

    fun subsChangedAt(): Long = meta.getLong("subs_changed_at", 0L)

    fun cachedEpisodes(feedUrl: String): List<Episode> = try {
        val arr = JSONArray(cacheFile(feedUrl).readText())
        (0 until arr.length()).map { Episode.fromJson(arr.getJSONObject(it)) }
    } catch (e: Exception) {
        emptyList()
    }

    /** Uses Apple's free podcast directory search (no API key needed). */
    suspend fun search(term: String, country: String? = null, limit: Int = 40): List<Podcast> =
        searchDetailed(term, country, limit).map { it.podcast }

    /** Search results including Apple's genre, used for recommendations. */
    suspend fun searchDetailed(term: String, country: String? = null, limit: Int = 40): List<ShowInfo> =
        withContext(Dispatchers.IO) {
            val url = "https://itunes.apple.com/search?media=podcast&entity=podcast&limit=$limit" +
                (country?.let { "&country=$it" } ?: "") +
                "&term=" + URLEncoder.encode(term, "UTF-8")
            parseItunesResults(JSONObject(String(Net.get(url), Charsets.UTF_8)))
        }

    /**
     * Apple Podcasts top chart for a country (and optionally a genre).
     * The chart lists Apple IDs only, so a batch lookup fills in each show's RSS feed.
     */
    suspend fun topChart(country: String, genreId: Int?, limit: Int = 50): List<ShowInfo> =
        withContext(Dispatchers.IO) {
            val ids = try {
                legacyChartIds(country, genreId, limit)
            } catch (e: Exception) {
                emptyList()
            }.ifEmpty {
                if (genreId == null) marketingChartIds(country, limit) else emptyList()
            }
            if (ids.isEmpty()) return@withContext emptyList()
            val url = "https://itunes.apple.com/lookup?entity=podcast&country=$country&id=" + ids.joinToString(",")
            val byId = parseItunesResults(JSONObject(String(Net.get(url), Charsets.UTF_8))).associateBy { it.appleId }
            ids.mapNotNull { byId[it] }
        }

    private fun legacyChartIds(country: String, genreId: Int?, limit: Int): List<String> {
        val genre = genreId?.let { "/genre=$it" } ?: ""
        val url = "https://itunes.apple.com/$country/rss/toppodcasts/limit=$limit$genre/explicit=true/json"
        val feed = JSONObject(String(Net.get(url), Charsets.UTF_8)).getJSONObject("feed")
        val entries = when (val e = feed.opt("entry")) {
            is JSONArray -> (0 until e.length()).map { e.getJSONObject(it) }
            is JSONObject -> listOf(e)
            else -> emptyList()
        }
        return entries.mapNotNull { it.optJSONObject("id")?.optJSONObject("attributes")?.optString("im:id")?.ifBlank { null } }
    }

    private fun marketingChartIds(country: String, limit: Int): List<String> {
        val url = "https://rss.marketingtools.apple.com/api/v2/$country/podcasts/top/$limit/podcasts.json"
        val results = JSONObject(String(Net.get(url), Charsets.UTF_8)).getJSONObject("feed").optJSONArray("results")
            ?: return emptyList()
        return (0 until results.length()).mapNotNull { results.getJSONObject(it).optString("id").ifBlank { null } }
    }

    private fun parseItunesResults(json: JSONObject): List<ShowInfo> {
        val arr = json.optJSONArray("results") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            val feed = o.optString("feedUrl")
            if (feed.isBlank()) return@mapNotNull null
            val genreIds = o.optJSONArray("genreIds")
            val genreNames = o.optJSONArray("genres")
            var genreId: Int? = null
            var genreName: String? = null
            // genreIds[0] is usually "26" (Podcasts itself); take the first real one.
            if (genreIds != null) {
                for (g in 0 until genreIds.length()) {
                    val id = genreIds.optString(g).toIntOrNull() ?: continue
                    if (id != 26) {
                        genreId = id
                        genreName = genreNames?.optString(g)
                        break
                    }
                }
            }
            ShowInfo(
                Podcast(feed, o.optString("collectionName"), o.optString("artistName"),
                    o.optString("artworkUrl600").ifBlank { null }),
                appleId = o.optLong("collectionId").toString(),
                genreId = genreId,
                genreName = genreName ?: o.optString("primaryGenreName").ifBlank { null },
            )
        }.distinctBy { it.podcast.feedUrl }
    }

    /** Apple Podcasts id per feed, so the fallback doesn't have to search every time. */
    private val appleIds = ctx.getSharedPreferences("feed_apple_ids", Context.MODE_PRIVATE)

    private fun sameFeed(a: String, b: String): Boolean {
        val n = { u: String -> u.trim().removePrefix("https://").removePrefix("http://").trimEnd('/').lowercase() }
        return n(a) == n(b)
    }

    /**
     * The show's episodes as Apple Podcasts lists them (newest 200), via Apple's public
     * lookup API. Episode ids use the RSS guid Apple keeps, so they match the ones the
     * real feed gave and listening history stays attached. Null if Apple doesn't have it.
     */
    private fun appleFeed(feedUrl: String, title: String): Feed? = runCatching {
        val appleId = appleIds.getString(feedUrl, null) ?: run {
            if (title.isBlank()) return null
            val term = URLEncoder.encode(title, "UTF-8")
            val found = parseItunesResults(JSONObject(String(Net.get(
                "https://itunes.apple.com/search?media=podcast&entity=podcast&limit=25&term=$term"), Charsets.UTF_8)))
            val norm = { t: String -> t.filterNot { it.isWhitespace() }.lowercase() }
            val match = found.firstOrNull { sameFeed(it.podcast.feedUrl, feedUrl) }
                ?: found.firstOrNull { norm(it.podcast.title) == norm(title) }
                ?: return null
            match.appleId.also { appleIds.edit().putString(feedUrl, it).apply() }
        }
        val json = JSONObject(String(Net.get(
            "https://itunes.apple.com/lookup?id=$appleId&entity=podcastEpisode&limit=200"), Charsets.UTF_8))
        val arr = json.optJSONArray("results") ?: return null
        var showTitle = title
        var author = ""
        var image: String? = null
        val rfc822 = SimpleDateFormat("EEE, d MMM yyyy HH:mm:ss Z", Locale.US)
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }
        val eps = mutableListOf<Episode>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.optString("wrapperType") != "podcastEpisode") {
                showTitle = o.optString("collectionName").ifBlank { showTitle }
                author = o.optString("artistName")
                image = o.optString("artworkUrl600").ifBlank { null }
                continue
            }
            val audio = o.optString("episodeUrl")
            if (audio.isBlank()) continue
            val guid = o.optString("episodeGuid").ifBlank { audio }
            val date = runCatching { rfc822.format(iso.parse(o.optString("releaseDate"))!!) }.getOrDefault("")
            val secs = o.optLong("trackTimeMillis") / 1000
            eps += Episode(
                id = sha1("$feedUrl|$guid"), feedUrl = feedUrl, podcastTitle = showTitle,
                title = o.optString("trackName").ifBlank { "Untitled episode" }, audioUrl = audio, pubDate = date,
                duration = if (secs > 0) secs.toString() else "",
                imageUrl = o.optString("artworkUrl600").ifBlank { null } ?: image, sizeBytes = 0L,
            )
        }
        if (eps.isEmpty()) null else Feed(showTitle, author, image, eps.map { it.copy(podcastTitle = showTitle) })
    }.getOrNull()

    /** Where a show's feed actually lives when its listed address stopped working. */
    private val feedMoves = ctx.getSharedPreferences("feed_moves", Context.MODE_PRIVATE)

    private fun looksLikeHtml(b: ByteArray): Boolean {
        val head = String(b, 0, minOf(b.size, 512), Charsets.UTF_8).trimStart('\uFEFF', ' ', '\n', '\r', '\t').lowercase()
        return head.startsWith("<!doctype html") || head.startsWith("<html") ||
            (head.startsWith("<!") && "html" in head.take(40))
    }

    /** Fetches [url] and returns it only if it is a feed, not a web page. */
    private fun tryFeed(url: String, ua: String = USER_AGENT): ByteArray? =
        runCatching { Net.get(url, ua) }.getOrNull()?.takeIf { it.isNotEmpty() && !looksLikeHtml(it) }

    /** A web page may point at its feed with <link rel="alternate" type="application/rss+xml" href="…">. */
    private fun feedLinkIn(html: ByteArray, base: String): String? {
        val text = String(html, Charsets.UTF_8)
        val tag = Regex("""<link[^>]+type=["']application/(rss|atom)\+xml["'][^>]*>""", RegexOption.IGNORE_CASE)
            .find(text)?.value ?: return null
        val href = Regex("""href=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1) ?: return null
        return runCatching { URL(URL(base), href.replace("&amp;", "&")).toString() }.getOrNull()
    }

    /**
     * The feed's bytes. If the listed address returns a web page instead (a moved or
     * shut-down feed, or a bot check), try in turn: the address that worked last time,
     * a feed link on that page, the same address asked for as Apple Podcasts, and the
     * same show listed in Apple's directory under a newer feed address.
     */
    private fun feedBytes(feedUrl: String, title: String): ByteArray {
        feedMoves.getString(feedUrl, null)?.let { moved -> tryFeed(moved)?.let { return it } }
        val first = Net.get(feedUrl)
        if (!looksLikeHtml(first)) {
            feedMoves.edit().remove(feedUrl).apply()
            return first
        }
        fun remember(url: String, bytes: ByteArray): ByteArray {
            feedMoves.edit().putString(feedUrl, url).apply()
            return bytes
        }
        feedLinkIn(first, feedUrl)?.let { link -> tryFeed(link)?.let { return remember(link, it) } }
        tryFeed(feedUrl, APPLE_PODCASTS_UA)?.let { return it }
        if (title.isNotBlank()) {
            val norm = { t: String -> t.filterNot { it.isWhitespace() }.lowercase() }
            val term = URLEncoder.encode(title, "UTF-8")
            val listed = runCatching {
                parseItunesResults(JSONObject(String(Net.get(
                    "https://itunes.apple.com/search?media=podcast&entity=podcast&limit=10&term=$term"), Charsets.UTF_8)))
            }.getOrDefault(emptyList())
            listed.map { it.podcast }
                .filter { norm(it.title) == norm(title) && it.feedUrl != feedUrl }
                .take(3)
                .forEach { other -> tryFeed(other.feedUrl)?.let { return remember(other.feedUrl, it) } }
        }
        throw FeedUnavailableException(
            "This show's feed isn't working: its address now opens a web page instead of the episode list. " +
                "The show may have moved or stopped publishing a public feed."
        )
    }

    /**
     * Downloads and parses a show's feed. Episodes keep ids based on [feedUrl] even when the
     * content has to come from somewhere else (see [feedBytes]), so history stays attached.
     */
    suspend fun fetchFeed(feedUrl: String, title: String = ""): Feed = withContext(Dispatchers.IO) {
        val feed = try {
            RssParser.parse(feedBytes(feedUrl, title), feedUrl)
        } catch (e: Exception) {
            if (isNetworkError(e)) throw e
            // The feed itself is blocked or broken (e.g. Xiaoyuzhou's feed.xyzfm.space now
            // answers podcast apps with a 403 page). Fall back to Apple's copy of the show.
            appleFeed(feedUrl, title) ?: throw when (e) {
                is FeedUnavailableException -> e
                is org.xmlpull.v1.XmlPullParserException ->
                    FeedUnavailableException("This show's feed is damaged and couldn't be read.")
                else -> FeedUnavailableException("This show's feed isn't available (${e.message}).")
            }
        }
        val arr = JSONArray()
        feed.episodes.forEach { arr.put(it.toJson()) }
        cacheFile(feedUrl).writeText(arr.toString())
        feed
    }
}

/** The feed can't be used (moved, shut down, or not a podcast feed). Message is user-facing. */
class FeedUnavailableException(message: String) : IOException(message)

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
    val thisYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
    val year = java.util.Calendar.getInstance().apply { timeInMillis = t }.get(java.util.Calendar.YEAR)
    // Short dates: "10 Sept" this year, "10 Sept 2025" for older ones.
    val pattern = if (year == thisYear) "d MMM" else "d MMM yyyy"
    return SimpleDateFormat(pattern, Locale.getDefault()).format(java.util.Date(t))
}

fun prettySize(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> "%.1f GB".format(bytes / 1e9)
    bytes >= 1_000_000L -> "%.0f MB".format(bytes / 1e6)
    else -> "%.0f KB".format(bytes / 1e3)
}

/** Failures caused by having no (or a bad) connection — these are shown quietly, not as errors. */
fun isNetworkError(e: Throwable): Boolean {
    var t: Throwable? = e
    while (t != null) {
        if (t is java.net.UnknownHostException || t is java.net.ConnectException ||
            t is java.net.SocketTimeoutException || t is java.net.NoRouteToHostException ||
            t is java.net.SocketException || t is javax.net.ssl.SSLException
        ) return true
        t = t.cause
    }
    return false
}
