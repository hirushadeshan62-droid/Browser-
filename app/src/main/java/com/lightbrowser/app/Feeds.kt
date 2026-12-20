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
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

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
            val id = ytChannelId(store, s.value)
            if (id == null) {
                Diag.log("FEED ${s.name}: YouTube channel not found for \"${s.value}\"")
                return emptyList()
            }
            "https://www.youtube.com/feeds/videos.xml?channel_id=$id"
        } else {
            s.value
        }
        val err = StringBuilder()
        val bytes = httpBytes(url, null, err)
        if (bytes == null) {
            Diag.log("FEED ${s.name}: download failed ($err) $url")
            return emptyList()
        }
        val body = String(bytes, Charsets.UTF_8)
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
        val withImg = items.count { !it.image.isNullOrBlank() }
        if (items.isEmpty()) {
            Diag.log("FEED ${s.name}: ${bytes.size}B downloaded but 0 items. Starts with: " +
                body.take(100).replace(Regex("\\s+"), " "))
        } else {
            val sample = items.firstOrNull { !it.image.isNullOrBlank() }?.image ?: "none"
            Diag.log("FEED ${s.name}: ${items.size} items, $withImg with image. Example: $sample")
        }
        return items.sortedByDescending { it.time }.take(if (isYt) 6 else 8)
    }

    /** Runs every section once and tests a few pictures. Results go to the diagnostics log. */
    fun selfTest(store: Store) {
        Diag.log("--- news test start ---")
        for (sec in 0 until sectionNames.size) {
            val items = loadSection(store, sec)
            val withImg = items.filter { !it.image.isNullOrBlank() }
            Diag.log("SECTION ${sectionNames[sec]}: ${items.size} items, ${withImg.size} with image")
            for (item in withImg.take(2)) Images.probe(item.image ?: "", item.link)
        }
        Diag.log("--- news test end. Images so far: ${Images.okCount} ok, ${Images.failCount} failed ---")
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
            val page = http("https://www.youtube.com/results?search_query=" + Uri.encode(q) + "&sp=EgIQAg%3D%3D")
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
        var u = m?.groupValues?.get(1)?.replace("&amp;", "&")?.trim() ?: return null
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

    private fun parseFeed(raw: String, sourceName: String, video: Boolean): List<Item> {
        val out = mutableListOf<Item>()
        val xml = raw.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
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
            Diag.log("FEED $sourceName: parse stopped after ${out.size} items (${e.javaClass.simpleName}: ${e.message})")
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

    /** Downloads [url]. On failure returns null and, when [err] is given, writes the reason into it. */
    fun httpBytes(url: String, referer: String? = null, err: StringBuilder? = null, image: Boolean = false): ByteArray? {
        var cur = url
        for (i in 0 until 6) {
            var c: HttpURLConnection? = null
            try {
                c = URL(cur).openConnection() as HttpURLConnection
                c.connectTimeout = 10000
                c.readTimeout = 12000
                c.instanceFollowRedirects = false
                c.setRequestProperty("User-Agent", UA)
                c.setRequestProperty("Accept-Language", "en,si;q=0.8")
                if (image) c.setRequestProperty("Accept", "image/webp,image/png,image/jpeg,image/*;q=0.8,*/*;q=0.5")
                if (!referer.isNullOrBlank()) c.setRequestProperty("Referer", referer)
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location")
                    if (loc == null) {
                        err?.append("redirect $code without Location")
                        return null
                    }
                    cur = URL(URL(cur), loc).toString()
                    continue
                }
                if (code !in 200..299) {
                    err?.append("HTTP $code")
                    return null
                }
                if (image && c.contentLength > 8_000_000) {
                    err?.append("image too large (${c.contentLength} bytes)")
                    return null
                }
                return c.inputStream.use { it.readBytes() }
            } catch (e: Exception) {
                err?.append(e.javaClass.simpleName + ": " + (e.message ?: ""))
                return null
            } finally {
                c?.disconnect()
            }
        }
        err?.append("too many redirects")
        return null
    }

    fun http(url: String): String? {
        val b = httpBytes(url) ?: return null
        return String(b, Charsets.UTF_8)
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
    private val ok = AtomicInteger(0)
    private val failed = AtomicInteger(0)

    val okCount: Int get() = ok.get()
    val failCount: Int get() = failed.get()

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

    fun load(url: String?, view: ImageView, targetW: Int, referer: String? = null, done: (() -> Unit)? = null) {
        view.tag = url
        view.setImageDrawable(null)
        if (url.isNullOrBlank()) return
        val hit = cache.get(url)
        if (hit != null) {
            view.setImageBitmap(hit)
            done?.invoke()
            return
        }
        pool.execute {
            val err = StringBuilder()
            val bmp = fetch(url, targetW, referer, err)
            if (bmp != null) {
                ok.incrementAndGet()
                cache.put(url, bmp)
                ui.post {
                    if (view.tag == url) {
                        view.setImageBitmap(bmp)
                        done?.invoke()
                    }
                }
            } else {
                // log only the first failures so the log stays readable
                if (failed.incrementAndGet() <= 12) Diag.log("IMG failed ($err) $url")
            }
        }
    }

    /** Downloads one picture and logs the result. Call from a background thread. */
    fun probe(url: String, referer: String?) {
        val err = StringBuilder()
        val bmp = fetch(url, 300, referer, err)
        if (bmp != null) Diag.log("IMG test OK ${bmp.width}x${bmp.height} $url")
        else Diag.log("IMG test FAILED ($err) $url")
    }

    private fun fetch(url: String, w: Int, referer: String?, err: StringBuilder): Bitmap? {
        try {
            val f = File(dir, Integer.toHexString(url.hashCode()) + "_" + url.length)
            if (!f.exists() || f.length() == 0L) {
                val bytes = Feeds.httpBytes(url, referer, err, true) ?: return null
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
            val bmp = BitmapFactory.decodeFile(f.path, o2)
            if (bmp == null) {
                err.append("could not decode picture, ${f.length()} bytes")
                f.delete()
            }
            return bmp
        } catch (e: OutOfMemoryError) {
            cache.evictAll()
            err.append("out of memory")
            return null
        } catch (e: Exception) {
            err.append(e.javaClass.simpleName + ": " + (e.message ?: ""))
            return null
        }
    }
}
