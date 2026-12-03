package me.ziki.podpocket

import android.content.ContentResolver
import android.net.Uri
import android.text.Html
import org.json.JSONArray
import java.io.BufferedInputStream
import java.io.InputStream
import java.time.Instant
import java.util.Locale
import java.util.zip.ZipInputStream

/** One play from YouTube / YouTube Music history. */
data class HistEntry(val title: String, val channel: String?, val time: Long?, val music: Boolean = false)

data class MatchResult(
    val episodes: List<Episode>,
    val byTitle: Int,
    val byNumber: Int,
    val bySimilar: Int,
)

/**
 * Imports "played" status from a Google Takeout export of
 * YouTube and YouTube Music watch history.
 *
 * Accepts the Takeout .zip itself, or watch-history.json / watch-history.html
 * (file and folder names may be translated, so every .json/.html in the zip is scanned
 * and only entries that link to a YouTube watch page are used).
 *
 * Matching, in order:
 *  1. Exact title (ignoring punctuation, spacing and the "Watched" prefix)
 *  2. Same show (YouTube channel name ≈ podcast title/author) + same episode number
 *  3. Same show + similar title
 * Matches where the play happened before the episode was published are rejected.
 *
 * Takeout only says *that* something was played, not how far, so matches are marked as played.
 */
object HistoryImport {

    // ---------- Reading the export ----------

    fun readEntries(cr: ContentResolver, uri: Uri): List<HistEntry> {
        val input = cr.openInputStream(uri) ?: throw IllegalStateException("Can't open file")
        BufferedInputStream(input).use { stream ->
            stream.mark(4)
            val b1 = stream.read()
            val b2 = stream.read()
            stream.reset()
            return if (b1 == 'P'.code && b2 == 'K'.code) fromZip(stream)
            else fromText(String(stream.readBytes(), Charsets.UTF_8))
        }
    }

    private fun fromZip(stream: InputStream): List<HistEntry> {
        val out = mutableListOf<HistEntry>()
        val zip = ZipInputStream(stream)
        while (true) {
            val entry = zip.nextEntry ?: break
            val name = entry.name.lowercase(Locale.ROOT)
            if (!entry.isDirectory && (name.endsWith(".json") || name.endsWith(".html"))) {
                out += fromText(String(zip.readBytes(), Charsets.UTF_8))
            }
            zip.closeEntry()
        }
        return out
    }

    // In the HTML export each entry is: <a href="…watch?v=…">Title</a><br><a href="…/channel/…">Channel</a>
    private val htmlEntry = Regex(
        """<a href="https://(?:www\.|music\.)?youtube\.com/watch\?v=[^"]+">(.*?)</a>""" +
            """(?:\s*<br\s*/?>\s*<a href="https://(?:www\.)?youtube\.com/(?:channel|@)[^"]*">(.*?)</a>)?"""
    )

    @Suppress("DEPRECATION")
    private fun unescape(s: String) = Html.fromHtml(s).toString()

    private fun fromText(text: String): List<HistEntry> {
        val t = text.trimStart()
        if (t.startsWith("[")) {
            return try {
                val arr = JSONArray(t)
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    if (!o.optString("titleUrl").contains("watch?v=")) return@mapNotNull null
                    val title = o.optString("title").ifBlank { return@mapNotNull null }
                    val channel = o.optJSONArray("subtitles")?.optJSONObject(0)?.optString("name")?.ifBlank { null }
                    val time = try {
                        Instant.parse(o.optString("time")).toEpochMilli()
                    } catch (e: Exception) {
                        null
                    }
                    HistEntry(title, channel, time, o.optString("header") == "YouTube Music")
                }
            } catch (e: Exception) {
                emptyList()
            }
        }
        if (t.startsWith("<")) {
            // The HTML export's dates are in your account's language, so they're not used.
            return htmlEntry.findAll(t).map {
                HistEntry(unescape(it.groupValues[1]), it.groupValues[2].ifBlank { null }?.let(::unescape), null)
            }.toList()
        }
        return emptyList()
    }

    // ---------- Keys ----------

    /** Lower-case, letters and digits only, so punctuation/spacing differences don't matter. */
    fun normalize(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s.lowercase(Locale.ROOT)) if (Character.isLetterOrDigit(ch)) sb.append(ch)
        return sb.toString()
    }

    private val historyPrefixes = listOf("watched", "已观看", "已觀看", "观看了", "觀看了")
    private val historySuffixes = listOf("markedaswatched", "已标记为已观看", "已標記為已觀看")

    /**
     * Takeout wraps titles as "Watched <title>" for plays and "<title> marked as watched"
     * for episodes marked played in YouTube Music. Strip both (on a normalized title).
     */
    fun cleanHistoryTitle(n: String): String {
        var s = n
        historyPrefixes.firstOrNull { s.startsWith(it) }?.let { s = s.removePrefix(it) }
        historySuffixes.firstOrNull { s.endsWith(it) }?.let { s = s.removeSuffix(it) }
        return s
    }

    private val numberPatterns = listOf(
        Regex("""第\s*(\d{1,4})\s*[期集话話回章]"""),
        Regex("""(?i)\b(?:episode|ep|vol|no|e)\s*[.:#]?\s*(\d{1,4})\b"""),
        Regex("""#\s*(\d{1,4})\b"""),
        Regex("""(?i)\bs\d{1,2}\s*e(\d{1,4})\b"""),
        Regex("""^\s*(\d{1,4})\s*[.:|｜\-—–、]"""),
        Regex("""(\d{1,4})\s*[期集]"""),
    )

    /** Episode number from titles like "#123", "EP 45", "Vol.312", "第12期", "123. Title". */
    fun episodeNumber(title: String): Int? {
        for (re in numberPatterns) {
            val m = re.find(title) ?: continue
            return m.groupValues[1].toIntOrNull()
        }
        return null
    }

    private fun bigrams(s: String): Set<String> {
        if (s.length < 2) return setOf(s)
        val out = HashSet<String>(s.length)
        for (i in 0 until s.length - 1) out += s.substring(i, i + 2)
        return out
    }

    /** Dice similarity of character pairs: works for both English and Chinese titles. */
    private fun similarity(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var common = 0
        for (x in a) if (x in b) common++
        return 2.0 * common / (a.size + b.size)
    }

    // ---------- Matching ----------

    private class Show(val podcast: Podcast, val episodes: List<Episode>) {
        val keys = listOf(normalize(podcast.title), normalize(podcast.author)).filter { it.length >= 2 }
        val showName = normalize(podcast.title)
        val pubTimes: Map<String, Long?> = dateFormats().let { f -> episodes.associate { it.id to parseTime(it.pubDate, f) } }
        val byNumber: Map<Int, List<Episode>> = episodes.mapNotNull { e -> episodeNumber(e.title)?.let { it to e } }
            .groupBy({ it.first }, { it.second })
        val grams: Map<String, Set<String>> = episodes.associate { it.id to bigrams(stripShow(normalize(it.title))) }

        fun stripShow(n: String) = if (showName.length >= 2) n.replace(showName, "") else n

        fun owns(channel: String): Boolean {
            val c = normalize(channel).removeSuffix("topic")
            if (c.length < 2) return false
            return keys.any { k -> k == c || k.contains(c) || c.contains(k) }
        }

        /** Rejects plays that happened before the episode came out (1 day slack for time zones). */
        fun plausible(ep: Episode, playedAt: Long?): Boolean {
            val pub = pubTimes[ep.id] ?: return true
            return playedAt == null || playedAt + 86_400_000L >= pub
        }
    }

    fun match(history: List<HistEntry>, shows: List<Pair<Podcast, List<Episode>>>): MatchResult {
        val showList = shows.map { Show(it.first, it.second) }
        val allEpisodes = shows.flatMap { it.second }
        val showOf = HashMap<String, Show>()
        showList.forEach { s -> s.episodes.forEach { showOf[it.id] = s } }

        val byTitle = HashMap<String, MutableList<Episode>>()
        for (e in allEpisodes) {
            val n = normalize(e.title)
            if (n.length >= 4) byTitle.getOrPut(n) { mutableListOf() } += e
        }

        val matched = LinkedHashMap<String, Episode>()
        var nTitle = 0
        var nNumber = 0
        var nSimilar = 0
        fun add(e: Episode): Boolean = matched.put(e.id, e) == null

        for (h in history) {
            val n = cleanHistoryTitle(normalize(h.title))

            // 1. Exact title, after dropping up to 24 leading characters ("Watched ", "已观看" …)
            var found = false
            for (k in 0..minOf(24, n.length - 4)) {
                val hits = byTitle[n.substring(k)] ?: continue
                for (e in hits) {
                    val show = showOf[e.id]
                    if (show == null || show.plausible(e, h.time)) {
                        if (add(e)) nTitle++
                        found = true
                    }
                }
                if (found) break
            }
            if (found) continue

            // Which show is this? Needs the channel name.
            val channel = h.channel ?: continue
            val show = showList.firstOrNull { it.owns(channel) } ?: continue

            // 2. Same show + same episode number
            val num = episodeNumber(h.title)
            if (num != null) {
                val candidates = show.byNumber[num].orEmpty().filter { show.plausible(it, h.time) }
                if (candidates.size == 1) {
                    if (add(candidates[0])) nNumber++
                    continue
                }
            }

            // 3. Same show + similar title (clear winner only)
            val hg = bigrams(show.stripShow(n))
            var best: Episode? = null
            var bestScore = 0.0
            var second = 0.0
            for (e in show.episodes) {
                if (!show.plausible(e, h.time)) continue
                val s = similarity(hg, show.grams[e.id] ?: continue)
                if (s > bestScore) {
                    second = bestScore
                    bestScore = s
                    best = e
                } else if (s > second) {
                    second = s
                }
            }
            if (best != null && bestScore >= 0.6 && bestScore - second >= 0.1) {
                if (add(best)) nSimilar++
            }
        }
        return MatchResult(matched.values.toList(), nTitle, nNumber, nSimilar)
    }
}
