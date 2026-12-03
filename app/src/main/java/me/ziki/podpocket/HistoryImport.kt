package me.ziki.podpocket

import android.content.ContentResolver
import android.net.Uri
import android.text.Html
import org.json.JSONArray
import java.io.BufferedInputStream
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * Imports "played" status from a Google Takeout export of
 * YouTube and YouTube Music watch history.
 *
 * Accepts the Takeout .zip itself, or watch-history.json / watch-history.html
 * (file and folder names may be translated, so every .json/.html in the zip is scanned
 * and only entries that link to a YouTube watch page are used).
 *
 * Takeout only says *that* something was played, not how far, so matches are marked as played.
 */
object HistoryImport {

    fun readTitles(cr: ContentResolver, uri: Uri): List<String> {
        val input = cr.openInputStream(uri) ?: throw IllegalStateException("Can't open file")
        BufferedInputStream(input).use { stream ->
            stream.mark(4)
            val b1 = stream.read()
            val b2 = stream.read()
            stream.reset()
            return if (b1 == 'P'.code && b2 == 'K'.code) fromZip(stream) else fromText(String(stream.readBytes(), Charsets.UTF_8))
        }
    }

    private fun fromZip(stream: InputStream): List<String> {
        val titles = mutableListOf<String>()
        val zip = ZipInputStream(stream)
        while (true) {
            val entry = zip.nextEntry ?: break
            val name = entry.name.lowercase(Locale.ROOT)
            if (!entry.isDirectory && (name.endsWith(".json") || name.endsWith(".html"))) {
                val text = String(zip.readBytes(), Charsets.UTF_8)
                titles += fromText(text)
            }
            zip.closeEntry()
        }
        return titles
    }

    private val htmlLink = Regex("""<a href="https://(?:www\.|music\.)?youtube\.com/watch\?v=[^"]+">(.*?)</a>""")

    private fun fromText(text: String): List<String> {
        val t = text.trimStart()
        if (t.startsWith("[")) {
            return try {
                val arr = JSONArray(t)
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    if (o.optString("titleUrl").contains("watch?v=")) o.optString("title").ifBlank { null } else null
                }
            } catch (e: Exception) {
                emptyList()
            }
        }
        if (t.startsWith("<")) {
            return htmlLink.findAll(t).map {
                @Suppress("DEPRECATION")
                Html.fromHtml(it.groupValues[1]).toString()
            }.toList()
        }
        return emptyList()
    }

    /** Lower-case, letters and digits only, so punctuation/spacing differences don't matter. */
    fun normalize(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s.lowercase(Locale.ROOT)) if (Character.isLetterOrDigit(ch)) sb.append(ch)
        return sb.toString()
    }

    /**
     * Matches history titles to episodes. JSON titles carry a translated prefix such as
     * "Watched " or "已观看", so a history title matches when the episode title equals it
     * after dropping up to 24 leading characters.
     */
    fun match(historyTitles: List<String>, episodes: List<Episode>): List<Episode> {
        val byTitle = HashMap<String, MutableList<Episode>>()
        for (e in episodes) {
            val n = normalize(e.title)
            if (n.length >= 4) byTitle.getOrPut(n) { mutableListOf() } += e
        }
        val matched = LinkedHashMap<String, Episode>()
        for (h in historyTitles) {
            val n = normalize(h)
            val maxSkip = minOf(24, n.length - 4)
            for (k in 0..maxSkip) {
                val hits = byTitle[n.substring(k)] ?: continue
                hits.forEach { matched[it.id] = it }
                break
            }
        }
        return matched.values.toList()
    }
}
