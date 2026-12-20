package com.lightbrowser.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Entry(val title: String, val url: String, val time: Long = 0L, val tag: String = "")
data class Source(val section: Int, val kind: String, val value: String, val name: String)

/** Everything Sandy remembers: settings, bookmarks, history, tabs, news sources and saved news. */
class Store(context: Context) {
    private val ctx = context.applicationContext
    private val p = ctx.getSharedPreferences("sandy", Context.MODE_PRIVATE)

    var shield: Boolean
        get() = p.getBoolean("shield", true)
        set(v) { p.edit().putBoolean("shield", v).apply() }

    var darkSites: Boolean
        get() = p.getBoolean("dark", false)
        set(v) { p.edit().putBoolean("dark", v).apply() }

    var engine: String
        get() = p.getString("engine", "google") ?: "google"
        set(v) { p.edit().putString("engine", v).apply() }

    var userName: String
        get() = p.getString("name", "") ?: ""
        set(v) { p.edit().putString("name", v).apply() }

    // ---------------------------------------------------------------- more settings

    private fun flag(key: String, def: Boolean) = p.getBoolean(key, def)
    private fun setFlag(key: String, v: Boolean) { p.edit().putBoolean(key, v).apply() }

    var glass: Boolean
        get() = flag("glass", true)
        set(v) = setFlag("glass", v)
    var autoHide: Boolean
        get() = flag("autohide", true)
        set(v) = setFlag("autohide", v)
    var httpsUpgrade: Boolean
        get() = flag("https_up", true)
        set(v) = setFlag("https_up", v)
    var blockPopups: Boolean
        get() = flag("popups", true)
        set(v) = setFlag("popups", v)
    var hideCookie: Boolean
        get() = flag("cookie_ban", true)
        set(v) = setFlag("cookie_ban", v)
    var lite: Boolean
        get() = flag("lite", false)
        set(v) = setFlag("lite", v)
    var clearOnExit: Boolean
        get() = flag("clear_exit", false)
        set(v) = setFlag("clear_exit", v)
    var addrBottom: Boolean
        get() = flag("addr_bottom", false)
        set(v) = setFlag("addr_bottom", v)
    var alertsNews: Boolean
        get() = flag("alert_news", false)
        set(v) = setFlag("alert_news", v)
    var alertsReleases: Boolean
        get() = flag("alert_rel", false)
        set(v) = setFlag("alert_rel", v)
    var bgPhoto: Boolean
        get() = flag("bg_photo", false)
        set(v) = setFlag("bg_photo", v)

    var accent: Int
        get() = p.getInt("accent", 0)
        set(v) { p.edit().putInt("accent", v).apply() }

    /** Used when the colours follow the background photo (accent = -1). */
    var accentRgb: Int
        get() = p.getInt("accent_rgb", 0xD4A83A)
        set(v) { p.edit().putInt("accent_rgb", v).apply() }

    var pin: String
        get() = p.getString("pin", "") ?: ""
        set(v) { p.edit().putString("pin", v).apply() }

    /** Favourite artists, comma separated, for new-release alerts. */
    var artists: String
        get() = p.getString("artists", "") ?: ""
        set(v) { p.edit().putString("artists", v).apply() }

    val bgFile: File
        get() = File(ctx.filesDir, "bg.jpg")

    val offlineDir: File
        get() = File(ctx.filesDir, "offline").also { it.mkdirs() }

    // per-site Shield switch and text size
    fun siteShieldOff(host: String?): Boolean =
        host != null && p.getStringSet("shield_off", emptySet())!!.contains(host)

    fun toggleSiteShield(host: String): Boolean {
        val set = HashSet(p.getStringSet("shield_off", emptySet())!!)
        val nowOff = if (set.contains(host)) { set.remove(host); false } else { set.add(host); true }
        p.edit().putStringSet("shield_off", set).apply()
        return nowOff
    }

    fun textZoom(host: String?): Int = if (host == null) 100 else p.getInt("zoom:$host", 100)

    fun setTextZoom(host: String, z: Int) { p.edit().putInt("zoom:$host", z).apply() }

    // privacy counters
    fun statBlocked(): Long = p.getLong("st_blocked", 0L)
    fun statBytes(): Long = p.getLong("st_bytes", 0L)
    fun statSaved(): Long = p.getLong("st_saved", 0L)

    fun addStats(blocked: Long, bytes: Long) {
        if (blocked == 0L && bytes == 0L) return
        p.edit().putLong("st_blocked", statBlocked() + blocked).putLong("st_bytes", statBytes() + bytes).apply()
    }

    fun resetStats() {
        p.edit().putLong("st_blocked", 0L).putLong("st_bytes", 0L).apply()
    }

    // reading list, quick notes, saved offline pages
    fun readingList(): MutableList<Entry> = readList("rl")

    fun addReading(title: String, url: String) {
        val l = readList("rl")
        l.removeAll { it.url == url }
        l.add(0, Entry(title.ifBlank { url }, url, System.currentTimeMillis()))
        writeList("rl", l)
    }

    fun removeReading(e: Entry) {
        val l = readList("rl")
        l.removeAll { it.url == e.url }
        writeList("rl", l)
    }

    fun notes(): MutableList<Entry> = readList("notes")

    fun addNote(text: String) {
        val l = readList("notes")
        l.add(0, Entry(text, "", System.currentTimeMillis()))
        writeList("notes", l)
    }

    fun removeNote(e: Entry) {
        val l = readList("notes")
        l.removeAll { it.time == e.time && it.title == e.title }
        writeList("notes", l)
    }

    fun offlinePages(): MutableList<Entry> = readList("off")

    fun addOffline(title: String, url: String, path: String) {
        val l = readList("off")
        l.add(0, Entry(title.ifBlank { url }, url, System.currentTimeMillis(), path))
        writeList("off", l)
    }

    fun removeOffline(e: Entry) {
        val l = readList("off")
        l.removeAll { it.tag == e.tag }
        writeList("off", l)
        try { File(e.tag).delete() } catch (x: Exception) { /* ignore */ }
    }

    // bookmarks with folders and backup
    fun setBookmarkFolder(url: String, folder: String) {
        val l = readList("bm")
        val i = l.indexOfFirst { it.url == url }
        if (i >= 0) {
            l[i] = l[i].copy(tag = folder)
            writeList("bm", l)
        }
    }

    fun exportBookmarks(): String {
        val a = JSONArray()
        for (e in readList("bm")) a.put(JSONObject().put("t", e.title).put("u", e.url).put("m", e.time).put("g", e.tag))
        return a.toString(1)
    }

    /** Merges bookmarks from a backup. Returns how many were new. */
    fun importBookmarks(json: String): Int {
        var added = 0
        try {
            val a = JSONArray(json)
            val l = readList("bm")
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val u = o.optString("u")
                if (u.isBlank() || l.any { it.url == u }) continue
                l.add(Entry(o.optString("t"), u, o.optLong("m"), o.optString("g")))
                added++
            }
            writeList("bm", l)
        } catch (e: Exception) {
            // bad file
        }
        return added
    }

    val searchTemplate: String
        get() = when (engine) {
            "ddg" -> "https://duckduckgo.com/?q="
            "brave" -> "https://search.brave.com/search?q="
            else -> "https://www.google.com/search?q="
        }

    val photoFile: File
        get() = File(ctx.filesDir, "profile.jpg")

    // ---------------------------------------------------------------- lists

    private fun readList(key: String): MutableList<Entry> {
        val out = mutableListOf<Entry>()
        try {
            val a = JSONArray(p.getString(key, "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                out.add(Entry(o.optString("t"), o.optString("u"), o.optLong("m"), o.optString("g")))
            }
        } catch (e: Exception) {
            // ignore broken data
        }
        return out
    }

    private fun writeList(key: String, list: List<Entry>) {
        val a = JSONArray()
        for (e in list) a.put(JSONObject().put("t", e.title).put("u", e.url).put("m", e.time).put("g", e.tag))
        p.edit().putString(key, a.toString()).apply()
    }

    fun bookmarks(): List<Entry> = readList("bm")

    fun isBookmarked(url: String): Boolean = readList("bm").any { it.url == url }

    /** Returns true when the page was added, false when it was removed. */
    fun toggleBookmark(title: String, url: String): Boolean {
        val list = readList("bm")
        val existing = list.firstOrNull { it.url == url }
        if (existing != null) {
            list.remove(existing)
            writeList("bm", list)
            return false
        }
        list.add(0, Entry(title.ifBlank { url }, url, System.currentTimeMillis()))
        writeList("bm", list)
        return true
    }

    fun removeBookmark(e: Entry) {
        val list = readList("bm")
        list.removeAll { it.url == e.url }
        writeList("bm", list)
    }

    fun history(): List<Entry> = readList("hist")

    fun addHistory(title: String, url: String) {
        val list = readList("hist")
        val entry = Entry(title.ifBlank { url }, url, System.currentTimeMillis())
        if (list.isNotEmpty() && list[0].url == url) list[0] = entry else list.add(0, entry)
        while (list.size > 300) list.removeAt(list.size - 1)
        writeList("hist", list)
    }

    fun removeHistory(e: Entry) {
        val list = readList("hist")
        list.removeAll { it.url == e.url && it.time == e.time }
        writeList("hist", list)
    }

    fun clearHistory() {
        p.edit().remove("hist").apply()
    }

    // ---------------------------------------------------------------- session

    fun saveSession(list: List<Entry>, index: Int) {
        writeList("sess", list)
        p.edit().putInt("sess_i", index).apply()
    }

    fun session(): Pair<List<Entry>, Int> = Pair(readList("sess"), p.getInt("sess_i", 0))

    // ---------------------------------------------------------------- news sources

    fun sources(): MutableList<Source> {
        val raw = p.getString("sources", null) ?: return Feeds.defaults().toMutableList()
        val out = mutableListOf<Source>()
        try {
            val a = JSONArray(raw)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                out.add(Source(o.getInt("s"), o.getString("k"), o.getString("v"), o.optString("n")))
            }
        } catch (e: Exception) {
            return Feeds.defaults().toMutableList()
        }
        return out
    }

    fun saveSources(list: List<Source>) {
        val a = JSONArray()
        for (s in list) a.put(JSONObject().put("s", s.section).put("k", s.kind).put("v", s.value).put("n", s.name))
        p.edit().putString("sources", a.toString()).apply()
    }

    fun resetSources() {
        p.edit().remove("sources").apply()
    }

    fun ytId(query: String): String? = p.getString("yt:$query", null)

    fun setYtId(query: String, id: String) {
        p.edit().putString("yt:$query", id).apply()
    }

    // ---------------------------------------------------------------- saved news (shown offline)

    fun cacheItems(section: Int): List<Item> {
        val out = mutableListOf<Item>()
        try {
            val a = JSONArray(p.getString("news$section", "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val img = o.optString("i")
                out.add(
                    Item(
                        o.optString("t"), o.optString("l"),
                        if (img.isEmpty()) null else img,
                        o.optString("s"), o.optLong("m"), o.optBoolean("v")
                    )
                )
            }
        } catch (e: Exception) {
            // ignore broken data
        }
        return out
    }

    fun saveCache(section: Int, items: List<Item>) {
        val a = JSONArray()
        for (item in items) {
            a.put(
                JSONObject().put("t", item.title).put("l", item.link).put("i", item.image ?: "")
                    .put("s", item.source).put("m", item.time).put("v", item.video)
            )
        }
        p.edit().putString("news$section", a.toString())
            .putLong("newst$section", System.currentTimeMillis()).apply()
    }

    fun cacheTime(section: Int): Long = p.getLong("newst$section", 0L)

    fun invalidate(section: Int) {
        p.edit().putLong("newst$section", 0L).apply()
    }
}
