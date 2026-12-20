package com.lightbrowser.app

import android.content.Context
import android.net.Uri
import java.io.File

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
        "bluekai.com", "rlcdn.com", "taboolasyndication.com", "ib.adnxs.com",
        "adcolony.com", "applovin.com", "unity3d.com/ads", "unityads.unity3d.com", "chartboost.com",
        "inmobi.com", "mopub.com", "vungle.com", "ironsrc.com", "supersonicads.com", "startappservice.com",
        "adsymptotic.com", "adtechus.com", "bidswitch.net", "contextweb.com", "lijit.com", "sharethrough.com",
        "triplelift.com", "33across.com", "indexww.com", "gumgum.com", "sovrn.com", "undertone.com",
        "adroll.com", "perfectaudience.com", "bounceexchange.com", "tapad.com", "everesttech.net",
        "mathtag.com", "turn.com", "w55c.net", "agkn.com", "exelator.com", "eyeota.net", "liveramp.com",
        "pippio.com", "id5-sync.com", "crwdcntrl.net", "addthis.com", "sharethis.com", "disqusads.com",
        "fullstory.com", "mouseflow.com", "crazyegg.com", "luckyorange.com", "inspectlet.com",
        "segment.io", "segment.com", "heap.io", "heapanalytics.com", "branch.io", "kochava.com",
        "singular.net", "tenjin.io", "flurry.com", "newrelic.com", "nr-data.net", "optimizely.com",
        "vwo.com", "abtasty.com", "chartbeat.com", "chartbeat.net", "parsely.com", "comscore.com",
        "imrworldwide.com", "nielsen.com", "omtrdc.net", "2o7.net", "adobedtm.com", "demdex.com",
        "facebook.net", "connect.facebook.net", "pixel.facebook.com", "an.facebook.com",
        "ads.yahoo.com", "analytics.yahoo.com", "adserver.yahoo.com", "ads.pinterest.com", "ct.pinterest.com",
        "ads.reddit.com", "events.redditmedia.com", "snap.licdn.com", "px.ads.linkedin.com",
        "sc-static.net", "tr.snapchat.com", "ads.snapchat.com", "static.ads-twitter.com",
        "yandex.ru/metrika", "top-fwz1.mail.ru", "counter.yadro.ru", "hit.gemius.pl", "gemius.pl",
        "popcash.net", "adcash.com", "clickadu.com", "hilltopads.net", "juicyads.com", "trafficjunky.net",
        "trafficfactory.biz", "adsterra.com", "richpush.co", "pushwoosh.com", "onesignal.com/sdk",
        "cdn.mgid.com", "adskeeper.com", "lentainform.com", "bidvertiser.com", "revenuehits.com",
        "infolinks.com", "kontera.com", "adblade.com", "plugrush.com", "a-ads.com", "coinhive.com",
        "coin-hive.com", "jsecoin.com", "crypto-loot.com", "minero.cc", "webminepool.com"
    )

    /** Extra hosts downloaded by [refresh] (ads, trackers, malware). */
    @Volatile
    private var extra: HashSet<String> = HashSet()

    @Volatile
    var blockedThisSession = 0

    fun listSize(): Int = blockedHosts.size + extra.size

    private fun listFile(ctx: Context) = File(ctx.filesDir, "blocklist.txt")

    /** Loads the downloaded list from disk (fast, a few thousand lines). */
    fun load(ctx: Context) {
        val f = listFile(ctx)
        if (!f.exists()) return
        try {
            val set = HashSet<String>()
            f.forEachLine { if (it.isNotBlank()) set.add(it.trim()) }
            extra = set
        } catch (e: Exception) {
            // ignore a broken file
        }
    }

    /** Downloads fresh lists at most once a day, in the background. */
    fun refresh(ctx: Context, force: Boolean = false) {
        val app = ctx.applicationContext
        val f = listFile(app)
        if (!force && f.exists() && System.currentTimeMillis() - f.lastModified() < 24 * 3600_000L) return
        Thread {
            try {
                val set = HashSet<String>()
                val sources = listOf(
                    "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=nohtml&showintro=0&mimetype=plaintext",
                    "https://urlhaus.abuse.ch/downloads/hostfile/"
                )
                val rx = Regex("^[a-z0-9][a-z0-9.-]*\\.[a-z]{2,}$")
                for (u in sources) {
                    val body = Feeds.http(u) ?: continue
                    for (line in body.lineSequence()) {
                        val t = line.trim().lowercase()
                        if (t.isEmpty() || t.startsWith("#")) continue
                        val host = t.split(Regex("\\s+")).last()
                        if (host == "localhost" || !rx.matches(host)) continue
                        if (set.size < 25000) set.add(host)
                    }
                }
                if (set.size > 100) {
                    f.writeText(set.joinToString("\n"))
                    extra = set
                    Diag.log("Block list updated: ${set.size} extra hosts")
                } else {
                    Diag.log("Block list update got only ${set.size} hosts, kept the old one")
                }
            } catch (e: Exception) {
                Diag.log("Block list update failed: ${e.message}")
            }
        }.start()
    }

    private val trackingParams = hashSetOf(
        "fbclid", "gclid", "gbraid", "wbraid", "dclid", "msclkid", "mc_eid",
        "igshid", "yclid", "_hsenc", "_hsmi", "mkt_tok", "ref_src", "twclid", "ttclid"
    )

    /** True if [host] or any parent domain is on the block list. */
    fun isBlocked(host: String): Boolean {
        var h = host.lowercase()
        while (true) {
            if (h in blockedHosts || h in extra) return true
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

    /** Address bar shortcuts: "yt lofi", "w tesla", "g news", "d privacy", "gen artist song". */
    private val shortcuts = mapOf(
        "yt" to "https://m.youtube.com/results?search_query=",
        "w" to "https://en.wikipedia.org/w/index.php?search=",
        "g" to "https://www.google.com/search?q=",
        "d" to "https://duckduckgo.com/?q=",
        "gen" to "https://genius.com/search?q=",
        "sp" to "https://open.spotify.com/search/",
        "maps" to "https://www.google.com/maps/search/"
    )

    /** Turns what the user typed into a URL: https first, otherwise a search with [searchTemplate]. */
    fun toUrl(input: String, searchTemplate: String): String {
        val q = input.trim()
        if (q.startsWith("http://") || q.startsWith("https://") || q.startsWith("about:") || q.startsWith("file:")) return q
        val sp = q.indexOf(' ')
        if (sp > 0) {
            val base = shortcuts[q.substring(0, sp).lowercase()]
            val rest = q.substring(sp + 1).trim()
            if (base != null && rest.isNotEmpty()) return base + Uri.encode(rest)
        }
        val looksLikeHost = !q.contains(" ") && (q.contains(".") || q.startsWith("localhost"))
        if (looksLikeHost) return "https://$q"
        return searchTemplate + Uri.encode(q)
    }

    /** Hides the common cookie / consent banners. */
    const val COOKIE_JS = "(function(){if(document.getElementById('sandy-cookie'))return;" +
        "var s=document.createElement('style');s.id='sandy-cookie';" +
        "s.textContent='#onetrust-banner-sdk,#onetrust-consent-sdk,#CybotCookiebotDialog,#CybotCookiebotDialogBodyUnderlay," +
        ".cc-window,.cc-banner,#cookieconsent,#cookie-banner,#cookie-notice,#cookie-law-info-bar,.cookie-banner," +
        ".cookie-consent,.cookie-notice,.fc-consent-root,.qc-cmp2-container,#truste-consent-track,.evidon-banner," +
        "#sp_message_container_,[id^=sp_message_container],.didomi-popup-container,#didomi-host,.osano-cm-window," +
        "#gdpr-cookie-message,.gdpr-banner,#gdpr-banner,.truste_overlay{display:none!important}" +
        "html,body{overflow:auto!important}';" +
        "(document.head||document.documentElement).appendChild(s);})();"

    /** Upgrades plain http to https (leaves local and IP addresses alone). */
    fun upgrade(url: String): String {
        if (!url.startsWith("http://")) return url
        val host = try { Uri.parse(url).host ?: return url } catch (e: Exception) { return url }
        if (host == "localhost" || host.endsWith(".local") || Regex("^[0-9.]+$").matches(host)) return url
        return "https://" + url.substring(7)
    }

    private val riskyExt = setOf("apk", "exe", "bat", "cmd", "scr", "msi", "jar", "dmg", "pif", "vbs", "js", "com", "sh", "apks", "xapk")

    /** True for file types that can carry malware. */
    fun risky(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return ext in riskyExt
    }
}
