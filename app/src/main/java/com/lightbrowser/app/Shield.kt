package com.lightbrowser.app

import android.content.Context
import android.net.Uri
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.Arrays
import java.util.concurrent.atomic.AtomicInteger

/** Tracker blocking, link cleaning and address handling. No UI code here. */
object Shield {
    val blockedCount = AtomicInteger(0)
    val popupCount = AtomicInteger(0)

    /** Big blocklist (hashed domains, sorted) that is downloaded and refreshed daily. */
    @Volatile
    private var extra = LongArray(0)

    private const val LIST_URL = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"

    private fun h64(s: String): Long {
        var h = -3750763034362895579L
        for (c in s) {
            h = h xor c.code.toLong()
            h *= 1099511628211L
        }
        return h
    }

    fun extraSize(): Int = extra.size

    fun loadExtra(ctx: Context) {
        try {
            val f = File(ctx.filesDir, "blocklist.bin")
            if (!f.exists()) return
            val n = (f.length() / 8).toInt()
            val arr = LongArray(n)
            DataInputStream(f.inputStream().buffered()).use { inp ->
                for (i in 0 until n) arr[i] = inp.readLong()
            }
            extra = arr
        } catch (e: Exception) {
            Diag.log("blocklist load failed: " + e.message)
        }
    }

    /** Downloads the list in the background (at most once a day unless [force]). */
    fun updateExtra(ctx: Context, force: Boolean, done: (Int) -> Unit) {
        val f = File(ctx.filesDir, "blocklist.bin")
        if (!force && f.exists() && System.currentTimeMillis() - f.lastModified() < 24L * 3600_000L) return
        Thread {
            var count = -1
            try {
                val text = Feeds.http(LIST_URL)
                if (text != null) {
                    val out = ArrayList<Long>()
                    for (line in text.lineSequence()) {
                        val t = line.trim()
                        if (t.isEmpty() || t.startsWith("#")) continue
                        val parts = t.split(Regex("\\s+"))
                        if (parts.size < 2) continue
                        if (parts[0] != "0.0.0.0" && parts[0] != "127.0.0.1") continue
                        val d = parts[1].lowercase()
                        if (!d.contains('.') || d == "0.0.0.0" || d == "localhost") continue
                        out.add(h64(d))
                    }
                    if (out.size > 1000) {
                        val arr = out.toLongArray()
                        arr.sort()
                        DataOutputStream(f.outputStream().buffered()).use { o ->
                            for (v in arr) o.writeLong(v)
                        }
                        extra = arr
                        count = arr.size
                    }
                }
            } catch (e: Exception) {
                Diag.log("blocklist update failed: " + e.message)
            }
            Diag.log("blocklist update: " + count)
            done(count)
        }.start()
    }

    private fun inExtra(h: String): Boolean {
        val e = extra
        return e.isNotEmpty() && Arrays.binarySearch(e, h64(h)) >= 0
    }

    private val blockedHosts = hashSetOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "google-analytics.com", "googletagmanager.com", "googletagservices.com",
        "adservice.google.com", "2mdn.net", "adnxs.com", "adsrvr.org",
        "criteo.com", "criteo.net", "taboola.com", "outbrain.com",
        "scorecardresearch.com", "quantserve.com", "hotjar.com", "mixpanel.com",
        "amplitude.com", "moatads.com", "pubmatic.com", "rubiconproject.com",
        "openx.net", "casalemedia.com", "adform.net", "smartadserver.com",
        "serving-sys.com", "advertising.com", "amazon-adsystem.com", "media.net",
        "yieldmo.com", "teads.tv", "zedo.com", "popads.net", "propellerads.com",
        "exoclick.com", "mgid.com", "revcontent.com", "bat.bing.com", "clarity.ms",
        "ads.twitter.com", "analytics.twitter.com", "ads.linkedin.com",
        "analytics.tiktok.com", "ads.tiktok.com", "appsflyer.com", "adjust.com",
        "mc.yandex.ru", "adsafeprotected.com", "demdex.net", "krxd.net",
        "bluekai.com", "rlcdn.com", "taboolasyndication.com", "ib.adnxs.com"
    )

    private val trackingParams = hashSetOf(
        "fbclid", "gclid", "gbraid", "wbraid", "dclid", "msclkid", "mc_eid",
        "igshid", "yclid", "_hsenc", "_hsmi", "mkt_tok", "ref_src", "twclid", "ttclid"
    )

    /** True if [host] or any parent domain is on the block list. */
    fun isBlocked(host: String): Boolean {
        var h = host.lowercase()
        while (true) {
            if (h in blockedHosts || inExtra(h)) return true
            val i = h.indexOf('.')
            if (i < 0) return false
            h = h.substring(i + 1)
        }
    }

    /** Rough same-site check (last two labels). */
    fun sameSite(a: String?, b: String?): Boolean {
        if (a == null || b == null) return false
        return baseDomain(a) == baseDomain(b)
    }

    private fun baseDomain(host: String): String {
        val parts = host.lowercase().split('.')
        return if (parts.size <= 2) host.lowercase() else parts.takeLast(2).joinToString(".")
    }

    /** Removes utm_* and other tracking parameters from a link. */
    fun cleanUrl(url: String): String {
        return try {
            val u = Uri.parse(url)
            val names = u.queryParameterNames
            if (names.isEmpty()) return url
            val drop = names.filter { it.startsWith("utm_") || it in trackingParams }
            if (drop.isEmpty()) return url
            val b = u.buildUpon().clearQuery()
            for (n in names) {
                if (n in drop) continue
                for (v in u.getQueryParameters(n)) b.appendQueryParameter(n, v)
            }
            b.build().toString()
        } catch (e: Exception) {
            url
        }
    }

    /** Turns what the user typed into a URL: https first, otherwise a search with [searchTemplate]. */
    fun toUrl(input: String, searchTemplate: String): String {
        val q = input.trim()
        if (q.startsWith("http://") || q.startsWith("https://") || q.startsWith("about:")) return q
        val looksLikeHost = !q.contains(" ") && (q.contains(".") || q.startsWith("localhost"))
        if (looksLikeHost) return "https://$q"
        return searchTemplate + Uri.encode(q)
    }
}
