package com.lightbrowser.app

import android.net.Uri

/** Tracker blocking, link cleaning and address handling. No UI code here. */
object Shield {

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
            if (h in blockedHosts) return true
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
