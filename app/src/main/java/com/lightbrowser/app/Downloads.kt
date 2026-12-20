package com.lightbrowser.app

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.webkit.MimeTypeMap
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.content.res.ColorStateList
import android.util.TypedValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray

/** One file being downloaded (or finished). */
class DlItem(
    val id: Int,
    val url: String,
    var name: String,
    val ua: String,
    val cookie: String?,
    val referer: String?
) {
    @Volatile var finalUrl: String = url
    @Volatile var total: Long = -1L
    val done = AtomicLong(0L)
    @Volatile var state: Int = Downloader.QUEUED
    @Volatile var error: String = ""
    @Volatile var speed: Long = 0L
    @Volatile var rangeOk: Boolean = false
    @Volatile var active: Boolean = false
    @Volatile var cancelled: Boolean = false
    var path: String = ""
    var segStart: LongArray = LongArray(0)
    var segEnd: LongArray = LongArray(0)
    var segPos: AtomicLongArray = AtomicLongArray(0)
}

/**
 * Sandy's own download manager: several connections per file (when the server supports Range),
 * pause / resume, progress with speed and time left, and a notification while it works.
 */
object Downloader {
    const val QUEUED = 0
    const val RUNNING = 1
    const val PAUSED = 2
    const val DONE = 3
    const val FAILED = 4

    private const val CHANNEL = "sandy_dl"
    const val NOTIF_ID = 41
    private const val MAX_CONNECTIONS = 4

    val items = CopyOnWriteArrayList<DlItem>()
    private lateinit var app: Context
    private var inited = false
    private var nextId = 1

    fun init(ctx: Context) {
        if (inited) return
        inited = true
        app = ctx.applicationContext
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        load()
    }

    // ---------------------------------------------------------------- public actions

    /** Starts a download. Returns the new item. */
    fun enqueue(url: String, fileName: String, ua: String, cookie: String?, referer: String?): DlItem {
        val dir = baseDir()
        val name = uniqueName(dir, sanitize(fileName))
        val item = DlItem(nextId++, url, name, ua, cookie, referer)
        item.path = File(dir, name).path
        items.add(0, item)
        save()
        start(item)
        return item
    }

    fun pause(item: DlItem) {
        if (item.state == RUNNING || item.state == QUEUED) item.state = PAUSED
        save()
    }

    fun resume(item: DlItem) {
        if (item.state != PAUSED && item.state != FAILED) return
        item.error = ""
        if (item.active) {
            item.state = RUNNING
        } else {
            start(item)
        }
    }

    fun cancel(item: DlItem) {
        item.cancelled = true
        if (item.state == RUNNING || item.state == QUEUED) item.state = PAUSED
        items.remove(item)
        if (!item.active) deleteFiles(item)
        save()
        refreshService()
    }

    fun remove(item: DlItem, deleteFile: Boolean) {
        items.remove(item)
        if (deleteFile) deleteFiles(item)
        save()
    }

    fun activeCount(): Int = items.count { it.state == RUNNING || it.state == QUEUED }

    // ---------------------------------------------------------------- helpers

    private fun deleteFiles(item: DlItem) {
        try {
            File(item.path + ".part").delete()
            File(item.path).delete()
        } catch (e: Exception) {
            // ignore
        }
    }

    private fun baseDir(): File {
        val granted = app.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        val d = if (granted && Environment.getExternalStorageState() == Environment.MEDIA_MOUNTED) {
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Sandy")
        } else {
            app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(app.filesDir, "downloads")
        }
        d.mkdirs()
        return d
    }

    private fun sanitize(n: String): String {
        val s = n.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").trim().ifBlank { "download" }
        return if (s.length > 120) s.takeLast(120) else s
    }

    private fun uniqueName(dir: File, name: String): String {
        if (!File(dir, name).exists() && !File(dir, "$name.part").exists() && items.none { File(it.path).name == name }) return name
        val base = name.substringBeforeLast('.', name)
        val ext = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
        var i = 1
        while (true) {
            val n = "$base ($i)$ext"
            if (!File(dir, n).exists() && !File(dir, "$n.part").exists() && items.none { File(it.path).name == n }) return n
            i++
        }
    }

    private fun refreshService() {
        try {
            if (activeCount() > 0) {
                app.startForegroundService(Intent(app, DownloadService::class.java))
            } else {
                app.stopService(Intent(app, DownloadService::class.java))
            }
        } catch (e: Exception) {
            Diag.log("download service: ${e.message}")
        }
    }

    // ---------------------------------------------------------------- engine

    private fun start(item: DlItem) {
        item.state = RUNNING
        item.active = true
        refreshService()
        Thread { runItem(item) }.start()
    }

    private fun headers(c: HttpURLConnection, item: DlItem) {
        c.connectTimeout = 12000
        c.readTimeout = 20000
        c.instanceFollowRedirects = false
        if (item.ua.isNotBlank()) c.setRequestProperty("User-Agent", item.ua)
        if (!item.cookie.isNullOrBlank()) c.setRequestProperty("Cookie", item.cookie)
        if (!item.referer.isNullOrBlank()) c.setRequestProperty("Referer", item.referer)
        c.setRequestProperty("Accept-Encoding", "identity")
    }

    /** Asks for the first byte to learn the size and whether the server allows ranges. */
    private fun probe(item: DlItem) {
        var cur = item.url
        for (i in 0 until 6) {
            val c = URL(cur).openConnection() as HttpURLConnection
            try {
                headers(c, item)
                c.setRequestProperty("Range", "bytes=0-0")
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: throw IOException("redirect without target")
                    cur = URL(URL(cur), loc).toString()
                    continue
                }
                item.finalUrl = cur
                if (code == 206) {
                    val cr = c.getHeaderField("Content-Range")
                    val t = cr?.substringAfter('/')?.trim()?.toLongOrNull() ?: -1L
                    item.total = t
                    item.rangeOk = t > 0
                } else if (code in 200..299) {
                    item.total = c.contentLengthLong
                    item.rangeOk = false
                } else {
                    throw IOException("HTTP $code")
                }
                return
            } finally {
                c.disconnect()
            }
        }
        throw IOException("too many redirects")
    }

    private fun plan(item: DlItem) {
        val total = item.total
        val n = if (item.rangeOk && total > 2_000_000L) MAX_CONNECTIONS else 1
        val starts = LongArray(n)
        val ends = LongArray(n)
        if (n == 1) {
            ends[0] = if (total > 0) total - 1 else Long.MAX_VALUE
        } else {
            val part = total / n
            for (i in 0 until n) {
                starts[i] = i * part
                ends[i] = if (i == n - 1) total - 1 else (i + 1) * part - 1
            }
        }
        item.segStart = starts
        item.segEnd = ends
        item.segPos = AtomicLongArray(n)
        for (i in 0 until n) item.segPos.set(i, starts[i])
        item.done.set(0L)
    }

    private fun runItem(item: DlItem) {
        var raf: RandomAccessFile? = null
        try {
            if (item.segEnd.isEmpty()) {
                probe(item)
                plan(item)
            } else if (!item.rangeOk) {
                // cannot continue half a file from this server: start again
                plan(item)
            }
            val part = File(item.path + ".part")
            raf = RandomAccessFile(part, "rw")
            if (item.total > 0 && raf.length() != item.total) raf.setLength(item.total)
            val ch = raf.channel
            val n = item.segEnd.size
            val threads = ArrayList<Thread>()
            for (i in 0 until n) {
                val t = Thread { segment(item, i, ch) }
                threads.add(t)
                t.start()
            }
            var last = item.done.get()
            var lastSave = System.currentTimeMillis()
            while (threads.any { it.isAlive }) {
                try {
                    Thread.sleep(500)
                } catch (e: InterruptedException) {
                    // keep going
                }
                val now = item.done.get()
                item.speed = (now - last) * 2
                last = now
                tick()
                if (System.currentTimeMillis() - lastSave > 3000) {
                    save()
                    lastSave = System.currentTimeMillis()
                }
            }
            try {
                raf.close()
            } catch (e: Exception) {
                // ignore
            }
            raf = null
            item.speed = 0
            if (item.cancelled) {
                deleteFiles(item)
            } else if (item.state == RUNNING) {
                var all = true
                for (i in 0 until n) if (item.segPos.get(i) <= item.segEnd[i]) all = false
                if (all) {
                    val dest = File(item.path)
                    if (!part.renameTo(dest)) {
                        part.copyTo(dest, true)
                        part.delete()
                    }
                    item.state = DONE
                    MediaScannerConnection.scanFile(app, arrayOf(dest.path), null, null)
                    notifyDone(item)
                } else {
                    item.state = FAILED
                    if (item.error.isBlank()) item.error = "Download was interrupted"
                }
            }
        } catch (e: Exception) {
            item.state = FAILED
            item.error = (e.message ?: e.javaClass.simpleName)
            Diag.log("download failed ${item.name}: ${item.error}")
        } finally {
            try {
                raf?.close()
            } catch (e: Exception) {
                // ignore
            }
            item.active = false
            item.speed = 0
            save()
            refreshService()
        }
    }

    private fun segment(item: DlItem, idx: Int, ch: FileChannel) {
        var failures = 0
        while (item.state == RUNNING) {
            if (!item.rangeOk && item.segPos.get(idx) > item.segStart[idx]) {
                // this server cannot continue a file, so this connection starts over
                item.done.addAndGet(-(item.segPos.get(idx) - item.segStart[idx]))
                item.segPos.set(idx, item.segStart[idx])
            }
            val pos = item.segPos.get(idx)
            val end = item.segEnd[idx]
            if (pos > end) return
            var c: HttpURLConnection? = null
            try {
                c = URL(item.finalUrl).openConnection() as HttpURLConnection
                headers(c, item)
                if (item.rangeOk) {
                    c.setRequestProperty("Range", "bytes=" + pos + "-" + (if (end == Long.MAX_VALUE) "" else end.toString()))
                }
                val code = c.responseCode
                if (item.rangeOk && code != 206) throw IOException("server stopped allowing ranges (HTTP $code)")
                if (code !in 200..299) throw IOException("HTTP $code")
                val input = c.inputStream
                val buf = ByteArray(32768)
                while (item.state == RUNNING) {
                    val r = input.read(buf)
                    if (r < 0) break
                    val at = item.segPos.get(idx)
                    ch.write(ByteBuffer.wrap(buf, 0, r), at)
                    item.segPos.addAndGet(idx, r.toLong())
                    item.done.addAndGet(r.toLong())
                }
                input.close()
                if (item.state != RUNNING) return
                if (end == Long.MAX_VALUE) {
                    // size was unknown: the stream ended, so the file is complete
                    item.segEnd[idx] = item.segPos.get(idx) - 1
                    item.total = item.done.get()
                    return
                }
                if (item.segPos.get(idx) <= end) throw IOException("connection closed early")
            } catch (e: Exception) {
                if (item.state != RUNNING) return
                failures++
                if (failures > 5) {
                    item.error = e.message ?: e.javaClass.simpleName
                    item.state = FAILED
                    return
                }
                try {
                    Thread.sleep(1000L * failures)
                } catch (x: InterruptedException) {
                    // ignore
                }
            } finally {
                c?.disconnect()
            }
        }
    }

    // ---------------------------------------------------------------- notifications

    private fun contentIntent(): PendingIntent {
        val i = Intent(app, MainActivity::class.java)
        i.putExtra("open_downloads", true)
        i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(app, 7, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun notification(): Notification {
        val running = items.filter { it.state == RUNNING }
        val b = Notification.Builder(app, CHANNEL)
        b.setSmallIcon(android.R.drawable.stat_sys_download)
        b.setContentIntent(contentIntent())
        b.setOnlyAlertOnce(true)
        b.setOngoing(true)
        if (running.isEmpty()) {
            b.setContentTitle("Sandy downloads")
            b.setContentText("Finishing...")
        } else {
            val first = running[0]
            val title = if (running.size == 1) first.name else "${running.size} downloads"
            val doneB = running.sumOf { it.done.get() }
            val sp = running.sumOf { it.speed }
            val tot = running.sumOf { if (it.total > 0) it.total else 0L }
            b.setContentTitle(title)
            if (tot > 0) {
                val pct = (doneB * 100 / tot).toInt().coerceIn(0, 100)
                b.setProgress(100, pct, false)
                b.setContentText("$pct%  ·  ${fmtSpeed(sp)}")
            } else {
                b.setProgress(0, 0, true)
                b.setContentText("${fmtSize(doneB)}  ·  ${fmtSpeed(sp)}")
            }
        }
        return b.build()
    }

    private fun tick() {
        try {
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (activeCount() > 0) nm.notify(NOTIF_ID, notification())
        } catch (e: Exception) {
            // ignore
        }
    }

    private fun notifyDone(item: DlItem) {
        try {
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val b = Notification.Builder(app, CHANNEL)
            b.setSmallIcon(android.R.drawable.stat_sys_download_done)
            b.setContentTitle("Download finished")
            b.setContentText(item.name)
            b.setAutoCancel(true)
            b.setContentIntent(contentIntent())
            nm.notify(1000 + item.id, b.build())
        } catch (e: Exception) {
            // ignore
        }
    }

    // ---------------------------------------------------------------- saving

    @Synchronized
    fun save() {
        try {
            val a = JSONArray()
            for (it in items) {
                val o = JSONObject()
                o.put("id", it.id).put("url", it.url).put("name", it.name).put("ua", it.ua)
                    .put("cookie", it.cookie ?: "").put("ref", it.referer ?: "")
                    .put("final", it.finalUrl).put("total", it.total).put("done", it.done.get())
                    .put("state", it.state).put("path", it.path).put("range", it.rangeOk)
                val ss = JSONArray()
                val se = JSONArray()
                val sp = JSONArray()
                for (i in it.segStart.indices) {
                    ss.put(it.segStart[i])
                    se.put(it.segEnd[i])
                    sp.put(it.segPos.get(i))
                }
                o.put("ss", ss).put("se", se).put("sp", sp)
                a.put(o)
            }
            app.getSharedPreferences("sandy_dl", Context.MODE_PRIVATE).edit().putString("list", a.toString()).apply()
        } catch (e: Exception) {
            // ignore
        }
    }

    private fun load() {
        try {
            val raw = app.getSharedPreferences("sandy_dl", Context.MODE_PRIVATE).getString("list", "[]") ?: "[]"
            val a = JSONArray(raw)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val it = DlItem(
                    o.getInt("id"), o.getString("url"), o.getString("name"), o.optString("ua"),
                    o.optString("cookie").ifBlank { null }, o.optString("ref").ifBlank { null }
                )
                it.finalUrl = o.optString("final", it.url)
                it.total = o.optLong("total", -1L)
                it.done.set(o.optLong("done", 0L))
                it.path = o.getString("path")
                it.rangeOk = o.optBoolean("range")
                var st = o.optInt("state", PAUSED)
                if (st == RUNNING || st == QUEUED) st = PAUSED
                if (st == DONE && !File(it.path).exists()) continue
                it.state = st
                val ss = o.optJSONArray("ss")
                val se = o.optJSONArray("se")
                val sp = o.optJSONArray("sp")
                if (ss != null && se != null && sp != null) {
                    val n = ss.length()
                    it.segStart = LongArray(n) { k -> ss.getLong(k) }
                    it.segEnd = LongArray(n) { k -> se.getLong(k) }
                    it.segPos = AtomicLongArray(n)
                    for (k in 0 until n) it.segPos.set(k, sp.getLong(k))
                }
                items.add(it)
                if (it.id >= nextId) nextId = it.id + 1
            }
        } catch (e: Exception) {
            Diag.log("could not read download list: ${e.message}")
        }
    }

    // ---------------------------------------------------------------- formatting

    fun fmtSize(b: Long): String = when {
        b < 1024 -> "$b B"
        b < 1024 * 1024 -> String.format("%.0f KB", b / 1024.0)
        b < 1024L * 1024 * 1024 -> String.format("%.1f MB", b / 1048576.0)
        else -> String.format("%.2f GB", b / 1073741824.0)
    }

    fun fmtSpeed(b: Long): String = fmtSize(b) + "/s"

    fun fmtEta(item: DlItem): String {
        if (item.speed <= 0 || item.total <= 0) return ""
        val s = (item.total - item.done.get()) / item.speed
        return if (s >= 3600) "${s / 3600}h ${(s % 3600) / 60}m left" else if (s >= 60) "${s / 60}m ${s % 60}s left" else "${s}s left"
    }
}

/** Keeps Sandy alive while files download. */
class DownloadService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(Downloader.NOTIF_ID, Downloader.notification())
        return START_NOT_STICKY
    }
}

/** The "Downloads" screen. */
object DownloadsScreen {
    private val audioExt = setOf("mp3", "m4a", "aac", "wav", "ogg", "opus", "flac", "amr")
    private val videoExt = setOf("mp4", "mkv", "webm", "3gp", "mov", "avi", "m4v")

    fun ext(name: String): String = name.substringAfterLast('.', "").lowercase()

    private class Row(
        val item: DlItem,
        val info: TextView,
        val bar: ProgressBar,
        val toggle: TextView
    )

    fun open(act: Activity, item: DlItem) {
        val f = File(item.path)
        if (!f.exists()) {
            Dlg.toast(act, "File not found")
            return
        }
        val e = ext(item.name)
        if (e in audioExt || e in videoExt) {
            val same = Downloader.items.filter {
                it.state == Downloader.DONE && (ext(it.name) in audioExt) == (e in audioExt) &&
                    (ext(it.name) in audioExt || ext(it.name) in videoExt)
            }.reversed()
            val paths = ArrayList(same.map { it.path })
            PlayerActivity.launch(act, paths, paths.indexOf(item.path).coerceAtLeast(0))
            return
        }
        try {
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(e) ?: "*/*"
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(Uri.fromFile(f), mime)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            act.startActivity(i)
        } catch (x: Exception) {
            Dlg.toast(act, "No app can open this file")
        }
    }

    fun show(act: Activity) {
        val col = Dlg.column(act)
        val d = Dlg.sheet(act, col)
        val h = Handler(Looper.getMainLooper())
        var rows = ArrayList<Row>()
        var builtIds = ""

        fun dp(v: Int) = Ui.dp(act, v)

        fun update() {
            for (r in rows) {
                val it = r.item
                val total = it.total
                val done = it.done.get()
                when (it.state) {
                    Downloader.DONE -> {
                        r.bar.visibility = View.GONE
                        r.info.text = "Finished  ·  " + Downloader.fmtSize(if (total > 0) total else done)
                        r.toggle.text = "\u25B6"
                    }
                    Downloader.FAILED -> {
                        r.bar.visibility = View.VISIBLE
                        r.info.text = "Failed: " + it.error.take(60)
                        r.toggle.text = "\u21BB"
                    }
                    Downloader.PAUSED -> {
                        r.bar.visibility = View.VISIBLE
                        r.info.text = "Paused  ·  " + Downloader.fmtSize(done) + (if (total > 0) " / " + Downloader.fmtSize(total) else "")
                        r.toggle.text = "\u25B6"
                    }
                    else -> {
                        r.bar.visibility = View.VISIBLE
                        val pct = if (total > 0) (done * 100 / total).toInt() else 0
                        r.info.text = (if (total > 0) "$pct%  ·  " else "") + Downloader.fmtSize(done) +
                            (if (total > 0) " / " + Downloader.fmtSize(total) else "") +
                            "  ·  " + Downloader.fmtSpeed(it.speed) + "  " + Downloader.fmtEta(it)
                        r.toggle.text = "\u23F8"
                    }
                }
                r.bar.isIndeterminate = it.state == Downloader.RUNNING && total <= 0
                r.bar.progress = if (total > 0) (done * 100 / total).toInt() else 0
            }
        }

        fun render() {
            col.removeAllViews()
            rows = ArrayList()
            col.addView(Dlg.heading(act, "Downloads"))
            val list = Downloader.items.toList()
            builtIds = list.joinToString(",") { it.id.toString() }
            if (list.isEmpty()) col.addView(Dlg.note(act, "Nothing downloaded yet."))
            for (item in list) {
                val card = LinearLayout(act)
                card.orientation = LinearLayout.VERTICAL
                card.background = Ui.cardBg(act, 14)
                card.setPadding(dp(12), dp(10), dp(8), dp(10))
                val top = LinearLayout(act)
                top.orientation = LinearLayout.HORIZONTAL
                top.gravity = Gravity.CENTER_VERTICAL
                val texts = LinearLayout(act)
                texts.orientation = LinearLayout.VERTICAL
                val name = TextView(act)
                name.text = item.name
                name.setTextColor(Ui.TEXT)
                name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                name.maxLines = 2
                texts.addView(name)
                val info = TextView(act)
                info.setTextColor(Ui.MUTED)
                info.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                texts.addView(info)
                top.addView(texts, Dlg.lp(0, Dlg.WRAP).also { it.weight = 1f })
                val toggle = Ui.button(act, "", sizeSp = 15f, compact = true, radius = 10) {
                    when (item.state) {
                        Downloader.DONE -> open(act, item)
                        Downloader.RUNNING, Downloader.QUEUED -> Downloader.pause(item)
                        else -> Downloader.resume(item)
                    }
                }
                top.addView(toggle, Dlg.lp(dp(42), dp(42)))
                val del = Ui.button(act, "\u2715", sizeSp = 13f, compact = true, radius = 10) {
                    if (item.state == Downloader.DONE) {
                        Downloader.remove(item, false)
                    } else {
                        Downloader.cancel(item)
                    }
                    render()
                }
                top.addView(del, Dlg.lp(dp(42), dp(42)).also { it.leftMargin = dp(4) })
                card.addView(top)
                val bar = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal)
                bar.max = 100
                bar.progressTintList = ColorStateList.valueOf(Ui.GOLD)
                card.addView(bar, Dlg.lp(Dlg.MATCH, dp(6)).also { it.topMargin = dp(6) })
                rows.add(Row(item, info, bar, toggle))
                col.addView(card, Dlg.lp(Dlg.MATCH, Dlg.WRAP).also { it.topMargin = dp(8) })
            }
            update()
        }

        render()
        d.show()
        val ticker = object : Runnable {
            override fun run() {
                if (!d.isShowing) return
                val ids = Downloader.items.joinToString(",") { it.id.toString() }
                if (ids != builtIds) render() else update()
                h.postDelayed(this, 700)
            }
        }
        h.postDelayed(ticker, 700)
    }
}
