package com.lightbrowser.app

import android.app.Activity
import android.app.Dialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.util.TypedValue
import android.view.Gravity
import android.webkit.WebView
import android.widget.LinearLayout
import android.widget.RemoteViews
import android.widget.TextView
import org.json.JSONObject
import org.json.JSONTokener

/** Background checks for breaking Sinhala news and new releases from favourite artists. */
object Alerts {
    private const val JOB_ID = 77
    private const val CHANNEL = "sandy_alerts"

    fun schedule(ctx: Context) {
        val app = ctx.applicationContext
        val js = app.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        val store = Store(app)
        if (!store.alertsNews && !store.alertsReleases) {
            js.cancel(JOB_ID)
            return
        }
        val info = JobInfo.Builder(JOB_ID, ComponentName(app, AlertJob::class.java))
            .setPeriodic(30 * 60_000L)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .build()
        js.schedule(info)
    }

    private fun notify(ctx: Context, id: Int, title: String, link: String) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Alerts", NotificationManager.IMPORTANCE_DEFAULT))
        val open = Intent(ctx, MainActivity::class.java)
        open.data = Uri.parse(link)
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(ctx, id, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(ctx, CHANNEL)
        b.setSmallIcon(android.R.drawable.ic_dialog_info)
        b.setContentTitle(if (id < 2000) "Sinhala news" else "New release")
        b.setContentText(title)
        b.setStyle(Notification.BigTextStyle().bigText(title))
        b.setContentIntent(pi)
        b.setAutoCancel(true)
        nm.notify(id, b.build())
    }

    /** Runs on a background thread. */
    fun check(ctx: Context) {
        val store = Store(ctx)
        val p = ctx.getSharedPreferences("sandy", Context.MODE_PRIVATE)
        val seen = HashSet(p.getStringSet("alert_seen", emptySet())!!)
        val first = seen.isEmpty()
        var sent = 0
        if (store.alertsNews) {
            val items = Feeds.loadSection(store, 0)
            for (item in items.take(8)) {
                if (item.link in seen) continue
                seen.add(item.link)
                val fresh = System.currentTimeMillis() - item.time < 90 * 60_000L
                if (!first && fresh && sent < 2) {
                    notify(ctx, 1000 + sent, item.title, item.link)
                    sent++
                }
            }
        }
        if (store.alertsReleases) {
            val names = store.artists.split(',').map { it.trim().lowercase() }.filter { it.length > 1 }
            if (names.isNotEmpty()) {
                val items = Feeds.loadSection(store, 2)
                for (item in items.take(30)) {
                    if (item.link in seen) continue
                    seen.add(item.link)
                    val t = item.title.lowercase()
                    if (!first && names.any { t.contains(it) } && sent < 4) {
                        notify(ctx, 2000 + sent, item.title, item.link)
                        sent++
                    }
                }
            }
        }
        val keep = if (seen.size > 300) HashSet(seen.toList().takeLast(200)) else seen
        p.edit().putStringSet("alert_seen", keep).apply()
    }
}

class AlertJob : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        Thread {
            try {
                Alerts.check(applicationContext)
            } catch (e: Exception) {
                Diag.log("alert check failed: ${e.message}")
            }
            jobFinished(params, false)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = true
}

/** Home-screen search box widget. */
class SearchWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) {
            val views = RemoteViews(context.packageName, R.layout.widget_search)
            val i = Intent(context, MainActivity::class.java)
            i.putExtra("focus_url", true)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val pi = PendingIntent.getActivity(context, 5, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            views.setOnClickPendingIntent(R.id.widget_root, pi)
            manager.updateAppWidget(id, views)
        }
    }
}

/** Reader mode: pulls the article out of a page and shows it clean. */
object Reader {
    private const val JS = "(function(){" +
        "function esc(s){return s.replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;');}" +
        "var best=null,bs=0;var cs=document.querySelectorAll('article,main,[role=main],section,div');" +
        "for(var i=0;i<cs.length;i++){var c=cs[i],sc=0,ch=c.children;" +
        "for(var j=0;j<ch.length;j++){if(ch[j].tagName==='P'){sc+=ch[j].textContent.length;}}" +
        "if(sc>bs){bs=sc;best=c;}}" +
        "if(!best||bs<200){return JSON.stringify({ok:false});}" +
        "var out='';var els=best.querySelectorAll('h1,h2,h3,p,li,blockquote,img');" +
        "for(var k=0;k<els.length;k++){var e=els[k],t=e.tagName;" +
        "if(t==='IMG'){var s=e.currentSrc||e.src;if(s&&s.indexOf('http')===0&&e.naturalWidth>200){out+='<img src=\"'+s+'\">';}}" +
        "else{var x=e.textContent.replace(/\\s+/g,' ').trim();if(x.length<2)continue;var tg=t.toLowerCase();out+='<'+tg+'>'+esc(x)+'</'+tg+'>';}}" +
        "return JSON.stringify({ok:true,t:document.title,h:out});})()"

    fun show(act: Activity, web: WebView, pageUrl: String) {
        web.evaluateJavascript(JS) { value ->
            var html: String? = null
            var title = ""
            try {
                val inner = JSONTokener(value ?: "null").nextValue() as? String
                if (inner != null) {
                    val o = JSONObject(inner)
                    if (o.optBoolean("ok")) {
                        html = o.optString("h")
                        title = o.optString("t")
                    }
                }
            } catch (e: Exception) {
                // fall through
            }
            if (html == null) {
                Dlg.toast(act, "No article found on this page")
            } else {
                display(act, pageUrl, title, html)
            }
        }
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun display(act: Activity, url: String, title: String, body: String) {
        val d = Dialog(act, android.R.style.Theme_DeviceDefault_NoActionBar)
        val root = LinearLayout(act)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Ui.BG)
        val bar = LinearLayout(act)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(Ui.dp(act, 8), Ui.dp(act, 8), Ui.dp(act, 8), Ui.dp(act, 8))
        val label = TextView(act)
        label.text = "Reader mode"
        label.setTextColor(Ui.GOLD)
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        bar.addView(label, LinearLayout.LayoutParams(0, Dlg.WRAP).also { it.weight = 1f; it.leftMargin = Ui.dp(act, 8) })
        val wv = WebView(act)
        wv.settings.javaScriptEnabled = false
        wv.setBackgroundColor(Ui.BG)
        var zoom = 100
        bar.addView(Ui.button(act, "A-", sizeSp = 14f, compact = true, radius = 10) {
            zoom = maxOf(70, zoom - 15)
            wv.settings.textZoom = zoom
        }, LinearLayout.LayoutParams(Ui.dp(act, 44), Ui.dp(act, 44)))
        bar.addView(Ui.button(act, "A+", sizeSp = 14f, compact = true, radius = 10) {
            zoom = minOf(220, zoom + 15)
            wv.settings.textZoom = zoom
        }, LinearLayout.LayoutParams(Ui.dp(act, 44), Ui.dp(act, 44)).also { it.leftMargin = Ui.dp(act, 6) })
        bar.addView(Ui.button(act, "\u2715", sizeSp = 14f, compact = true, radius = 10) { d.dismiss() },
            LinearLayout.LayoutParams(Ui.dp(act, 44), Ui.dp(act, 44)).also { it.leftMargin = Ui.dp(act, 6) })
        root.addView(bar, LinearLayout.LayoutParams(Dlg.MATCH, Dlg.WRAP))
        root.addView(wv, LinearLayout.LayoutParams(Dlg.MATCH, 0).also { it.weight = 1f })
        val gold = String.format("#%06X", 0xFFFFFF and Ui.GOLD)
        val page = "<html><head><meta name='viewport' content='width=device-width,initial-scale=1'><style>" +
            "body{background:#0B0A08;color:#F2E9D0;font-family:serif;font-size:19px;line-height:1.65;padding:16px;max-width:42em;margin:auto}" +
            "h1,h2,h3{color:$gold;font-family:sans-serif;line-height:1.25}img{max-width:100%;border-radius:10px}li{margin:6px 0}" +
            "blockquote{border-left:3px solid $gold;margin-left:0;padding-left:12px;color:#C9BD9B}</style></head><body><h1>" +
            esc(title) + "</h1>" + body + "</body></html>"
        wv.loadDataWithBaseURL(url, page, "text/html", "utf-8", null)
        d.setContentView(root)
        d.setOnDismissListener {
            try {
                wv.destroy()
            } catch (e: Exception) {
                // ignore
            }
        }
        d.show()
    }
}
