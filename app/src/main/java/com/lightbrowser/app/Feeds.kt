package com.lightbrowser.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.Html
import android.util.LruCache
import android.util.Xml
import android.widget.ImageView
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.Locale
import java.util.concurrent.Executors

data class Item(
    val title: String,
    val link: String,
    val image: String?,
    val source: String,
    val time: Long,
    val video: Boolean
)

/** Downloads and parses RSS / Atom / YouTube feeds for the home page. */
object Feeds {
    private const val UA =
        "Mozilla/5.0 (Linux; Android 8.0; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/100.0 Mobile Safari/537.36"

    val sectionNames = listOf("Sinhala News", "Hip-Hop", "New Releases")

    fun defaults(): List<Source> = listOf(
        Source(0, "rss", "https://feeds.bbci.co.uk/sinhala/rss.xml", "BBC Sinhala"),
        Source(0, "rss", "https://sinhala.adaderana.lk/rss.php", "Ada Derana"),
        Source(0, "rss", "https://lankatruth.com/si/?feed=rss2", "Lanka Truth"),
        Source(1, "rss", "https://www.xxlmag.com/feed", "XXL"),
        Source(1, "rss", "https://hiphopdx.com/rss/news.xml", "HipHopDX"),
        Source(1, "rss", "https://rapradar.com/feed", "Rap Radar"),
        Source(1, "rss", "https://www.rap-up.com/feed", "Rap-Up"),
        Source(2, "yt", "Lyrical Lemonade", "Lyrical Lemonade"),
        Source(2, "yt", "COLORS", "COLORS"),
        Source(2, "yt", "WorldStarHipHop", "WorldStar"),
        Source(2, "yt", "Genius", "Genius"),
        Source(2, "yt", "IRAJ official", "IRAJ"),
        Source(2, "yt", "Smokio", "Smokio"),
        Source(2, "yt", "CMB Reaction Lashan", "CMB Reaction")
    )

    // ---------------------------------------------------------------- loading

    /** Fetches every source of a section in parallel and returns the newest items first. */
    fun loadSection(store: Store, section: Int): List<Item> {
        val sources = store.sources().filter { it.section == section }
        val results = Collections.synchronizedList(mutableListOf<Item>())
        val threads = sources.map { s ->
            val t = Thread {
                try {
                    results.addAll(fetchSource(store, s))
                } catch (e: Exception) {
                    // a broken source is skipped
                }
            }
            t.start()
            t
        }
        for (t in threads) {
            try {
                t.join(25000)
            } catch (e: Exception) {
                // ignore
            }
        }
        return ArrayList(results).sortedByDescending { it.time }.take(40)
    }

    private fun fetchSource(store: Store, s: Source): List<Item> {
        val isYt = s.kind == "yt"
        val url: String = if (isYt) {
            val id = ytChannelId(store, s.value) ?: return emptyList()
            "https://www.youtube.com/feeds/videos.xml?channel_id=$id"
        } else {
            s.value
        }
        val body = http(url)
        if (body == null) {
            Diag.log(s.name + ": download failed")
            return emptyList()
        }
        var items = parseFeed(body, s.name, isYt)
        if (items.isEmpty() && body.contains("<html", true)) {
            // The link was a normal web page: look for the feed it advertises.
            val m = Regex(
                "<link[^>]+type=\"application/(?:rss|atom)\\+xml\"[^>]*href=\"([^\"]+)\"",
                RegexOption.IGNORE_CASE
            ).find(body)
            val href = m?.groupValues?.get(1)
            if (href != null) {
                try {
                    val abs = URL(URL(url), href).toString()
                    val b2 = http(abs)
                    if (b2 != null) items = parseFeed(b2, s.name, false)
                } catch (e: Exception) {
                    // ignore
                }
            }
        }
        Diag.log(s.name + ": " + items.size + " items, " + items.count { it.image != null } + " with picture")
        return items.sortedByDescending { it.time }.take(if (isYt) 6 else 8)
    }

    /** Finds the YouTube channel id from a channel link, a UC... id, or a channel name. */
    private fun ytChannelId(store: Store, q: String): String? {
        val cached = store.ytId(q)
        if (cached != null) return cached
        var id: String? = null
        if (Regex("^UC[A-Za-z0-9_-]{22}$").matches(q)) {
            id = q
        } else if (q.startsWith("http")) {
            val m = Regex("youtube\\.com/channel/(UC[A-Za-z0-9_-]{22})").find(q)
            if (m != null) {
                id = m.groupValues[1]
            } else {
                val page = http(q)
                if (page != null) {
                    id = Regex("<link rel=\"canonical\" href=\"https://www\\.youtube\\.com/channel/(UC[A-Za-z0-9_-]{22})")
                        .find(page)?.groupValues?.get(1)
                        ?: Regex("\"channelId\":\"(UC[A-Za-z0-9_-]{22})\"").find(page)?.groupValues?.get(1)
                }
            }
        } else {
            val page = http("https://www.youtube.com/results?search_query=" + Uri.encode(q) + "&sp=EgIQAg%253D%253D")
            if (page != null) {
                id = Regex("\"channelId\":\"(UC[A-Za-z0-9_-]{22})\"").find(page)?.groupValues?.get(1)
            }
        }
        if (id != null) store.setYtId(q, id)
        return id
    }

    // ---------------------------------------------------------------- parsing

    private fun safeText(p: XmlPullParser): String =
        try {
            p.nextText() ?: ""
        } catch (e: Exception) {
            ""
        }

    private fun clean(s: String): String =
        Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY).toString().replace(Regex("\\s+"), " ").trim()

    private fun firstImg(html: String): String? {
        val m = Regex("<img[^>]+(?:data-src|src)=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(html)
        var u = m?.groupValues?.get(1) ?: return null
        if (u.startsWith("//")) u = "https:$u"
        return if (u.startsWith("http")) u else null
    }

    private val dateFormats = listOf(
        "EEE, dd MMM yyyy HH:mm:ss Z",
        "EEE, dd MMM yyyy HH:mm:ss zzz",
        "EEE, d MMM yyyy HH:mm:ss Z",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
        "yyyy-MM-dd HH:mm:ss"
    )

    private fun parseDate(s: String): Long {
        val t = s.trim()
        if (t.isEmpty()) return 0L
        for (f in dateFormats) {
            try {
                val d = SimpleDateFormat(f, Locale.ENGLISH).parse(t)
                if (d != null) return d.time
            } catch (e: Exception) {
                // try the next format
            }
        }
        return 0L
    }

    private fun parseFeed(xml: String, sourceName: String, video: Boolean): List<Item> {
        val out = mutableListOf<Item>()
        try {
            val p = Xml.newPullParser()
            p.setInput(StringReader(xml))
            var inItem = false
            var title = ""
            var link = ""
            var date = ""
            var image: String? = null
            var html = ""
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    val n = p.name
                    if (n == "item" || n == "entry") {
                        inItem = true
                        title = ""
                        link = ""
                        date = ""
                        image = null
                        html = ""
                    } else if (inItem) {
                        when (n) {
                            "title" -> if (title.isEmpty()) title = safeText(p)
                            "link" -> {
                                val href = p.getAttributeValue(null, "href")
                                if (href != null) {
                                    val rel = p.getAttributeValue(null, "rel")
                                    if (link.isEmpty() && (rel == null || rel == "alternate")) link = href
                                } else if (link.isEmpty()) {
                                    link = safeText(p)
                                }
                            }
                            "pubDate", "published", "updated", "dc:date" ->
                                if (date.isEmpty()) date = safeText(p)
                            "media:thumbnail" ->
                                if (image == null) image = p.getAttributeValue(null, "url")
                            "media:content", "enclosure" -> {
                                val u = p.getAttributeValue(null, "url")
                                val type = p.getAttributeValue(null, "type") ?: ""
                                val medium = p.getAttributeValue(null, "medium") ?: ""
                                if (image == null && u != null && (type.startsWith("image") || medium == "image")) image = u
                            }
                            "description", "content:encoded", "content", "summary" ->
                                if (html.length < 20000) html += safeText(p)
                        }
                    }
                } else if (ev == XmlPullParser.END_TAG) {
                    val n = p.name
                    if ((n == "item" || n == "entry") && inItem) {
                        inItem = false
                        if (image == null) image = firstImg(html)
                        val t = clean(title)
                        if (t.isNotEmpty() && link.isNotEmpty()) {
                            out.add(Item(t, link.trim(), image?.trim(), sourceName, parseDate(date), video))
                        }
                    }
                }
                ev = p.next()
            }
        } catch (e: Exception) {
            // keep what was parsed so far
        }
        return out
    }

    fun ago(t: Long): String {
        if (t <= 0L) return ""
        val m = (System.currentTimeMillis() - t) / 60000
        return when {
            m < 1 -> "now"
            m < 60 -> "${m}m ago"
            m < 1440 -> "${m / 60}h ago"
            else -> "${m / 1440}d ago"
        }
    }

    // ---------------------------------------------------------------- network

    fun httpBytes(url: String, max: Int = Int.MAX_VALUE): ByteArray? {
        var cur = url
        for (i in 0 until 5) {
            var c: HttpURLConnection? = null
            try {
                c = URL(cur).openConnection() as HttpURLConnection
                c.connectTimeout = 10000
                c.readTimeout = 12000
                c.instanceFollowRedirects = false
                c.setRequestProperty("User-Agent", UA)
                c.setRequestProperty("Accept-Language", "en,si;q=0.8")
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: return null
                    cur = URL(URL(cur), loc).toString()
                    continue
                }
                if (code !in 200..299) return null
                c.inputStream.use { inp ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() >= max) break
                    }
                    return out.toByteArray()
                }
            } catch (e: Exception) {
                return null
            } finally {
                c?.disconnect()
            }
        }
        return null
    }

    fun http(url: String): String? {
        val b = httpBytes(url) ?: return null
        return String(b, Charsets.UTF_8)
    }

    // ---------------------------------------------------------------- picture of an article (og:image)

    val pool = Executors.newFixedThreadPool(2)
    private val ogCache = ConcurrentHashMap<String, String>()

    /** Reads the first part of an article page and returns its main picture, or null. */
    fun ogImage(pageUrl: String): String? {
        val hit = ogCache[pageUrl]
        if (hit != null) return if (hit.isEmpty()) null else hit
        var result = ""
        try {
            val b = httpBytes(pageUrl, 120_000)
            if (b != null) {
                val html = String(b, Charsets.UTF_8)
                val m = Regex("<meta[^>]+(?:property|name)=[\"'](?:og:image|twitter:image)[\"'][^>]*content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(html)
                    ?: Regex("<meta[^>]+content=[\"']([^\"']+)[\"'][^>]*(?:property|name)=[\"'](?:og:image|twitter:image)[\"']", RegexOption.IGNORE_CASE).find(html)
                val u = m?.groupValues?.get(1)
                if (u != null) result = URL(URL(pageUrl), u.replace("&amp;", "&")).toString()
            }
        } catch (e: Exception) {
            // no picture
        }
        ogCache[pageUrl] = result
        return if (result.isEmpty()) null else result
    }
}

/** Small image loader: memory cache + disk cache, no libraries. */
object Images {
    private val cache = object : LruCache<String, Bitmap>(
        ((Runtime.getRuntime().maxMemory() / 1024) / 12).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private val pool = Executors.newFixedThreadPool(3)
    private val ui = Handler(Looper.getMainLooper())
    private var dir: File? = null

    fun init(ctx: Context) {
        val d = File(ctx.cacheDir, "img")
        d.mkdirs()
        dir = d
        try {
            var total = 0L
            d.listFiles()?.forEach { total += it.length() }
            if (total > 60L * 1024 * 1024) d.listFiles()?.forEach { it.delete() }
        } catch (e: Exception) {
            // ignore
        }
    }

    fun load(url: String?, view: ImageView, targetW: Int, onLoaded: (() -> Unit)? = null) {
        view.tag = url
        view.setImageDrawable(null)
        if (url.isNullOrBlank()) return
        val hit = cache.get(url)
        if (hit != null) {
            view.setImageBitmap(hit)
            onLoaded?.invoke()
            return
        }
        pool.execute {
            val bmp = fetch(url, targetW)
            if (bmp != null) {
                cache.put(url, bmp)
                ui.post {
                    if (view.tag == url) {
                        view.setImageBitmap(bmp)
                        onLoaded?.invoke()
                    }
                }
            } else {
                Diag.log("picture failed: " + url.take(70))
            }
        }
    }

    private fun fetch(url: String, w: Int): Bitmap? {
        try {
            val f = File(dir, Integer.toHexString(url.hashCode()) + "_" + url.length)
            if (!f.exists()) {
                val bytes = Feeds.httpBytes(url) ?: return null
                f.writeBytes(bytes)
            }
            val o = BitmapFactory.Options()
            o.inJustDecodeBounds = true
            BitmapFactory.decodeFile(f.path, o)
            var s = 1
            while (o.outWidth / (s * 2) >= w) s *= 2
            val o2 = BitmapFactory.Options()
            o2.inSampleSize = s
            o2.inPreferredConfig = Bitmap.Config.RGB_565
            return BitmapFactory.decodeFile(f.path, o2)
        } catch (e: Exception) {
            return null
        }
    }
}
