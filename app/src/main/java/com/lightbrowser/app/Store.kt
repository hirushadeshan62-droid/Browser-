package com.lightbrowser.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Entry(val title: String, val url: String, val time: Long = 0L)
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

    val searchTemplate: String
        get() = when (engine) {
            "ddg" -> "https://duckduckgo.com/?q="
            "brave" -> "https://search.brave.com/search?q="
            else -> "https://www.google.com/search?q="
        }

    val photoFile: File
        get() = File(ctx.filesDir, "profile.jpg")

    val bgFile: File
        get() = File(ctx.filesDir, "bg.jpg")

    var accent: Int
        get() = p.getInt("accent", 0xFFD4A83A.toInt())
        set(v) { p.edit().putInt("accent", v).apply() }

    var gradIndex: Int
        get() = p.getInt("grad", 0)
        set(v) { p.edit().putInt("grad", v).apply() }

    var glass: Boolean
        get() = p.getBoolean("glass", true)
        set(v) { p.edit().putBoolean("glass", v).apply() }

    var bgPhotoOn: Boolean
        get() = p.getBoolean("bgphoto", false)
        set(v) { p.edit().putBoolean("bgphoto", v).apply() }

    var autoColors: Boolean
        get() = p.getBoolean("autocolors", true)
        set(v) { p.edit().putBoolean("autocolors", v).apply() }

    var autoHide: Boolean
        get() = p.getBoolean("autohide", true)
        set(v) { p.edit().putBoolean("autohide", v).apply() }

    var clearOnExit: Boolean
        get() = p.getBoolean("clearexit", false)
        set(v) { p.edit().putBoolean("clearexit", v).apply() }

    var pendingPanel: String
        get() = p.getString("pending", "") ?: ""
        set(v) { p.edit().putString("pending", v).apply() }

    val blockedTotal: Long
        get() = p.getLong("blocked_total", 0L)

    val popupsTotal: Long
        get() = p.getLong("popups_total", 0L)

    fun addStats(blocked: Long, popups: Long) {
        if (blocked == 0L && popups == 0L) return
        p.edit().putLong("blocked_total", blockedTotal + blocked)
            .putLong("popups_total", popupsTotal + popups).apply()
    }

    // ---------------------------------------------------------------- lists

    private fun readList(key: String): MutableList<Entry> {
        val out = mutableListOf<Entry>()
        try {
            val a = JSONArray(p.getString(key, "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                out.add(Entry(o.optString("t"), o.optString("u"), o.optLong("m")))
            }
        } catch (e: Exception) {
            // ignore broken data
        }
        return out
    }

    private fun writeList(key: String, list: List<Entry>) {
        val a = JSONArray()
        for (e in list) a.put(JSONObject().put("t", e.title).put("u", e.url).put("m", e.time))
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
