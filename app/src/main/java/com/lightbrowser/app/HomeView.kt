package com.lightbrowser.app

import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.view.MotionEvent
import android.net.Uri
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** The new-tab page: search box, speed dials and news / hip-hop / release cards with pictures. */
class HomeView(
    private val act: MainActivity,
    private val store: Store,
    private val onOpen: (String) -> Unit,
    private val onSearch: () -> Unit
) : ScrollView(act) {

    private val col = LinearLayout(act)
    private val list = LinearLayout(act)
    private val chips = ArrayList<TextView>()
    private val hello = TextView(act)
    private val status = TextView(act)
    private var moreBtn: View? = null
    private var section = 0
    private var shown = 0
    private var items: List<Item> = emptyList()

    private val dials = listOf(
        Triple("G", "Google", "https://www.google.com"),
        Triple("\u25B6", "YouTube", "https://m.youtube.com"),
        Triple("W", "Wikipedia", "https://www.wikipedia.org"),
        Triple("f", "Facebook", "https://m.facebook.com"),
        Triple("\u266A", "Spotify", "https://open.spotify.com"),
        Triple("Ge", "Genius", "https://genius.com"),
        Triple("D", "Derana", "https://sinhala.adaderana.lk"),
        Triple("H", "Hiru", "https://www.hirunews.lk")
    )

    private fun dp(v: Int): Int = Ui.dp(act, v)

    private var downX = 0f
    private var downY = 0f
    private var pulled = false
    private var swiped = false

    private fun applyBackground() {
        try {
            if (store.bgPhoto && store.bgFile.exists()) {
                val bmp = BitmapFactory.decodeFile(store.bgFile.path)
                if (bmp != null) {
                    background = LayerDrawable(arrayOf(BitmapDrawable(act.resources, bmp), ColorDrawable(Color.argb(150, 8, 7, 5))))
                    return
                }
            }
        } catch (e: Throwable) {
            // fall back to plain colour
        }
        setBackgroundColor(Ui.BG)
    }

    /** Pull down at the top to refresh, swipe sideways to change section. */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                pulled = false
                swiped = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (!pulled && scrollY == 0 && dy > dp(110) && Math.abs(dy) > Math.abs(dx) * 1.5f) {
                    pulled = true
                    select(section, true)
                }
                if (!swiped && Math.abs(dx) > dp(90) && Math.abs(dx) > Math.abs(dy) * 2f) {
                    swiped = true
                    val next = if (dx < 0) section + 1 else section - 1
                    if (next in 0 until Feeds.sectionNames.size) select(next, false)
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    init {
        applyBackground()
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(16), dp(18), dp(16), dp(28))
        addView(col)
        list.orientation = LinearLayout.VERTICAL
        build()
        select(0, false)
    }

    private fun lp(w: Int, h: Int): LinearLayout.LayoutParams = LinearLayout.LayoutParams(w, h)

    private fun build() {
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

        // header
        val head = LinearLayout(act)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        val titles = LinearLayout(act)
        titles.orientation = LinearLayout.VERTICAL
        val title = TextView(act)
        title.text = "Sandy"
        title.setTextColor(Ui.GOLD)
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
        title.typeface = Typeface.DEFAULT_BOLD
        titles.addView(title)
        hello.setTextColor(Ui.MUTED)
        hello.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        titles.addView(hello)
        head.addView(titles, lp(0, wrap).also { it.weight = 1f })
        head.addView(Ui.button(act, "\u21BB", sizeSp = 20f, compact = true) { select(section, true) }, lp(dp(46), dp(46)))
        col.addView(head, lp(match, wrap))
        bindHello()

        // fake search box
        val search = Ui.button(act, "\uD83D\uDD0D  Search or type address", sizeSp = 15f, radius = 24) { onSearch() }
        search.gravity = Gravity.CENTER_VERTICAL
        search.setPadding(dp(20), 0, dp(20), dp(4))
        search.setTextColor(Ui.MUTED)
        col.addView(search, lp(match, dp(54)).also { it.topMargin = dp(16) })

        // speed dials
        for (r in 0 until 2) {
            val row = LinearLayout(act)
            row.orientation = LinearLayout.HORIZONTAL
            for (c in 0 until 4) {
                val d = dials[r * 4 + c]
                val cell = LinearLayout(act)
                cell.orientation = LinearLayout.VERTICAL
                cell.gravity = Gravity.CENTER_HORIZONTAL
                val b = Ui.button(act, d.first, sizeSp = 18f, compact = true, radius = 28) { onOpen(d.third) }
                b.setTextColor(Ui.GOLD)
                val holder = FrameLayout(act)
                holder.addView(b, FrameLayout.LayoutParams(dp(56), dp(56)))
                val icon = ImageView(act)
                icon.scaleType = ImageView.ScaleType.FIT_CENTER
                icon.setPadding(dp(14), dp(14), dp(14), dp(18))
                holder.addView(icon, FrameLayout.LayoutParams(dp(56), dp(56)))
                val host = Uri.parse(d.third).host ?: ""
                Images.load("https://www.google.com/s2/favicons?domain=$host&sz=128", icon, 128) { b.text = "" }
                cell.addView(holder, lp(dp(56), dp(56)))
                val l = TextView(act)
                l.text = d.second
                l.setTextColor(Ui.MUTED)
                l.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                l.gravity = Gravity.CENTER
                l.setPadding(0, dp(4), 0, 0)
                cell.addView(l, lp(wrap, wrap))
                row.addView(cell, lp(0, wrap).also { it.weight = 1f })
            }
            col.addView(row, lp(match, wrap).also { it.topMargin = dp(16) })
        }

        // section chips
        val chipRow = LinearLayout(act)
        chipRow.orientation = LinearLayout.HORIZONTAL
        for (i in Feeds.sectionNames.indices) {
            val b = Ui.button(act, Feeds.sectionNames[i], i == 0, 13f) { select(i, false) }
            chips.add(b)
            chipRow.addView(b, lp(0, dp(46)).also {
                it.weight = 1f
                it.leftMargin = dp(3)
                it.rightMargin = dp(3)
            })
        }
        col.addView(chipRow, lp(match, wrap).also { it.topMargin = dp(24) })

        status.setTextColor(Ui.MUTED)
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        status.setPadding(dp(4), dp(12), dp(4), 0)
        status.visibility = View.GONE
        col.addView(status, lp(match, wrap))
        col.addView(list, lp(match, wrap).also { it.topMargin = dp(14) })
    }

    fun bindHello() {
        val n = store.userName
        hello.text = if (n.isBlank()) "Welcome back" else "Hi, $n"
    }

    fun onShown() {
        bindHello()
        val stale = System.currentTimeMillis() - store.cacheTime(section) > 15 * 60_000L
        if (stale) load(section)
    }

    private fun select(sec: Int, force: Boolean) {
        section = sec
        for (i in chips.indices) Ui.style(chips[i], i == sec)
        items = store.cacheItems(sec)
        shown = 0
        moreBtn = null
        list.removeAllViews()
        status.visibility = View.GONE
        if (items.isNotEmpty()) more()
        val stale = System.currentTimeMillis() - store.cacheTime(sec) > 15 * 60_000L
        if (force || items.isEmpty() || stale) load(sec)
    }

    private fun load(sec: Int) {
        status.text = if (items.isEmpty()) "Loading..." else "Updating..."
        status.visibility = View.VISIBLE
        Thread {
            val fresh = Feeds.loadSection(store, sec)
            act.runOnUiThread {
                if (fresh.isNotEmpty()) store.saveCache(sec, fresh)
                if (section == sec) {
                    if (fresh.isNotEmpty()) {
                        items = fresh
                        shown = 0
                        moreBtn = null
                        list.removeAllViews()
                        more()
                        status.visibility = View.GONE
                    } else {
                        status.text =
                            if (items.isEmpty()) "Nothing loaded. Check your internet and tap the refresh button."
                            else "Offline: showing saved items."
                    }
                }
            }
        }.start()
    }

    private fun more() {
        moreBtn?.let { list.removeView(it) }
        moreBtn = null
        val end = minOf(shown + 10, items.size)
        for (i in shown until end) {
            list.addView(card(items[i]), lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also {
                it.bottomMargin = dp(14)
            })
        }
        shown = end
        if (shown < items.size) {
            val b = Ui.button(act, "Show more") { more() }
            moreBtn = b
            list.addView(b, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)))
        }
    }

    private fun card(item: Item): View {
        val card = LinearLayout(act)
        card.orientation = LinearLayout.VERTICAL
        card.background = Ui.cardBg(act, 16)
        card.clipToOutline = true
        card.isClickable = true
        card.setOnClickListener { onOpen(item.link) }

        val frame = FrameLayout(act)
        val ph = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.parseColor("#3A2D12"), Color.parseColor("#1C1810")))
        frame.background = ph
        val label = TextView(act)
        label.text = item.source
        label.gravity = Gravity.CENTER
        label.setTextColor(Ui.GOLD_DARK)
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        label.typeface = Typeface.DEFAULT_BOLD
        frame.addView(label, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val img = ImageView(act)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        frame.addView(img, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        Images.load(item.image, img, 600, item.link)
        if (item.video) {
            val play = TextView(act)
            play.text = "\u25B6"
            play.gravity = Gravity.CENTER
            play.setTextColor(Ui.GOLD)
            play.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            val bg = GradientDrawable()
            bg.shape = GradientDrawable.OVAL
            bg.setColor(Color.parseColor("#B30B0A08"))
            bg.setStroke(dp(2), Ui.GOLD)
            play.background = bg
            frame.addView(play, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))
        }
        card.addView(frame, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(180)))

        val body = LinearLayout(act)
        body.orientation = LinearLayout.VERTICAL
        body.setPadding(dp(14), dp(12), dp(14), dp(14))
        val t = TextView(act)
        t.text = item.title
        t.setTextColor(Ui.TEXT)
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        t.typeface = Typeface.DEFAULT_BOLD
        t.maxLines = 3
        t.ellipsize = TextUtils.TruncateAt.END
        body.addView(t)
        val meta = LinearLayout(act)
        meta.orientation = LinearLayout.HORIZONTAL
        meta.setPadding(0, dp(8), 0, 0)
        val s = TextView(act)
        s.text = item.source
        s.setTextColor(Ui.GOLD)
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        s.typeface = Typeface.DEFAULT_BOLD
        meta.addView(s)
        val a = TextView(act)
        val ago = Feeds.ago(item.time)
        a.text = if (ago.isEmpty()) "" else "  \u00B7  $ago"
        a.setTextColor(Ui.MUTED)
        a.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        meta.addView(a)
        body.addView(meta)
        card.addView(body, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return card
    }
}
