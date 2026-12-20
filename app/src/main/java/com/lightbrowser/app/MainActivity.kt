package com.lightbrowser.app

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.MutableContextWrapper
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.net.TrafficStats
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Process
import android.os.StrictMode
import android.print.PrintAttributes
import android.print.PrintManager
import android.speech.RecognizerIntent
import android.text.Editable
import android.text.InputType
import android.text.SpannableString
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream

class MainActivity : Activity() {

    companion object {
        private const val REQ_PHOTO = 7
        private const val REQ_QR = 8
        private const val REQ_VOICE = 9
        private const val REQ_BG = 10
        private const val REQ_FILE = 11
        private const val PERM_STORAGE = 31
        private const val PERM_WEB = 32
        private const val PERM_GEO = 33
        private const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        private const val DARK_JS =
            "(function(){if(document.getElementById('sandy-dark'))return;" +
                "var s=document.createElement('style');s.id='sandy-dark';" +
                "s.textContent='html{filter:invert(1) hue-rotate(180deg)!important;background:#fff!important}" +
                "img,video,picture,canvas{filter:invert(1) hue-rotate(180deg)!important}';" +
                "(document.head||document.documentElement).appendChild(s);})();"
        private const val VIDEO_JS =
            "(function(){var v=document.querySelector('video');if(!v)return '';" +
                "var s=v.currentSrc||v.src;if(!s){var so=v.querySelector('source');if(so)s=so.src;}return s||'';})()"
    }

    lateinit var store: Store
    private lateinit var home: HomeView
    private val tabs = mutableListOf<Tab>()
    private var current: Tab? = null
    private val closedTabs = ArrayList<Entry>()

    private lateinit var rootView: LinearLayout
    private lateinit var body: FrameLayout
    private lateinit var container: FrameLayout
    private lateinit var progress: ProgressBar
    private lateinit var topBar: LinearLayout
    private lateinit var urlBox: EditText
    private lateinit var tabBtn: TextView
    private lateinit var avatarView: ImageView
    private lateinit var findBar: LinearLayout
    private lateinit var findInput: EditText
    private lateinit var findCount: TextView
    private lateinit var mediaBar: LinearLayout
    private lateinit var mediaTitle: TextView
    private lateinit var mediaPlay: TextView
    private lateinit var suggestScroll: ScrollView
    private lateinit var suggestCol: LinearLayout

    private val handler = Handler(Looper.getMainLooper())
    private var defaultUa = ""
    private var customView: View? = null
    private var customCb: WebChromeClient.CustomViewCallback? = null
    private var lastBackAt = 0L
    private var barsHidden = false
    private var lastBarToggle = 0L
    private var pausedAt = 0L
    private var suggestRunnable: Runnable? = null

    private var prewarmWeb: WebView? = null
    private var prewarmCtx: MutableContextWrapper? = null

    private var pendingStorage: (() -> Unit)? = null
    private var pendingWebReq: PermissionRequest? = null
    private var pendingWebRes: Array<String> = emptyArray()
    private var pendingGeo: Pair<String, GeolocationPermissions.Callback>? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    private var syncedBlocked = 0
    private var trafficBase = 0L

    private val sleepAfterMs = 5 * 60_000L
    private val unloadAfterMs = 30 * 60_000L

    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Diag.init(this)
        Diag.log("onCreate, Android ${Build.VERSION.RELEASE}, ${Diag.mem()}")
        StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().build())
        store = Store(this)
        Ui.glass = store.glass
        if (store.accent >= 0) Ui.applyAccent(store.accent) else Ui.applyAccentRgb(store.accentRgb)
        Shield.load(this)
        Shield.refresh(this)
        Downloader.init(this)
        Images.init(this)
        defaultUa = WebSettings.getDefaultUserAgent(this)
        buildUi()
        home = HomeView(this, store, { url -> go(url) }, { focusUrl() })
        restoreSession()
        handleIntent(intent)
        handler.postDelayed(sleepRunner, 60_000L)
        Updater.autoCheck(this)
        PlayerState.listener = { updateMediaBar() }
        updateMediaBar()
        Alerts.schedule(this)
        trafficBase = traffic()
        handler.post {
            val crash = Diag.takeCrash()
            if (crash != null) showCrash(crash)
        }
        handler.postDelayed({ prewarm() }, 900)
    }

    private fun prewarm() {
        try {
            if (prewarmWeb == null && !isFinishing) {
                val c = MutableContextWrapper(applicationContext)
                prewarmCtx = c
                prewarmWeb = WebView(c)
            }
        } catch (e: Throwable) {
            Diag.log("prewarm failed: ${e.message}")
        }
    }

    private fun traffic(): Long {
        val uid = Process.myUid()
        val rx = TrafficStats.getUidRxBytes(uid)
        val tx = TrafficStats.getUidTxBytes(uid)
        return if (rx < 0 || tx < 0) 0L else rx + tx
    }

    private fun syncStats() {
        val nowBytes = traffic()
        val bytes = if (trafficBase > 0 && nowBytes >= trafficBase) nowBytes - trafficBase else 0L
        trafficBase = nowBytes
        val blocked = Shield.blockedThisSession - syncedBlocked
        syncedBlocked = Shield.blockedThisSession
        store.addStats(blocked.toLong(), bytes)
    }

    private fun handleIntent(i: Intent?) {
        if (i == null) return
        val data = i.data?.toString()
        if (data != null) newTab(false, data)
        if (i.getBooleanExtra("open_downloads", false)) DownloadsScreen.show(this)
        if (i.getBooleanExtra("focus_url", false)) {
            if (current?.url?.isNotEmpty() == true) newTab(false, null)
            handler.postDelayed({ focusUrl() }, 300)
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onPause() {
        Diag.log("onPause")
        pausedAt = System.currentTimeMillis()
        current?.web?.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        Diag.log("onResume")
        current?.web?.onResume()
        val t = current
        if (t != null && t.isPrivate && store.pin.isNotEmpty() && pausedAt > 0 &&
            System.currentTimeMillis() - pausedAt > 20_000L
        ) {
            val safe = tabs.firstOrNull { !it.isPrivate }
            if (safe != null) switchTo(safe) else newTab(false, null)
            toast("Private tab locked. Open it from Tabs with your PIN.")
        }
    }

    override fun onStop() {
        Diag.log("onStop")
        saveSession()
        syncStats()
        super.onStop()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        Diag.log("onTrimMemory level=$level ${Diag.mem()}")
        if (level >= 10) {
            for (t in tabs) if (t !== current) unload(t)
        }
    }

    override fun onDestroy() {
        Diag.log("onDestroy finishing=$isFinishing")
        if (isFinishing && store.clearOnExit) clearBrowsingData()
        PlayerState.listener = null
        handler.removeCallbacksAndMessages(null)
        container.removeAllViews()
        for (t in tabs) t.web?.destroy()
        try {
            prewarmWeb?.destroy()
        } catch (e: Exception) {
            // ignore
        }
        super.onDestroy()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (customView != null) {
            hideCustom()
            return
        }
        if (suggestScroll.visibility == View.VISIBLE) {
            hideSuggest()
            return
        }
        if (findBar.visibility == View.VISIBLE) {
            closeFindUi()
            return
        }
        val t = current
        val w = t?.web
        if (w != null && w.canGoBack()) {
            w.goBack()
            return
        }
        if (t != null && t.url.isNotEmpty()) {
            resetToHome(t)
            return
        }
        if (t != null && tabs.size > 1) {
            closeTab(t)
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastBackAt < 2000L) {
            super.onBackPressed()
        } else {
            lastBackAt = now
            toast("Press back again to exit")
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (customView != null && Build.VERSION.SDK_INT >= 26) {
            try {
                enterPictureInPictureMode(android.app.PictureInPictureParams.Builder().build())
            } catch (e: Exception) {
                Diag.log("pip: ${e.message}")
            }
        }
    }

    // ---------------------------------------------------------------- UI building

    private fun dp(v: Int): Int = Ui.dp(this, v)

    private fun lp(w: Int, h: Int): LinearLayout.LayoutParams = LinearLayout.LayoutParams(w, h)

    private fun buildUi() {
        rootView = LinearLayout(this)
        rootView.orientation = LinearLayout.VERTICAL
        rootView.setBackgroundColor(Ui.BG)
        rootView.isFocusableInTouchMode = true

        topBar = LinearLayout(this)
        topBar.orientation = LinearLayout.HORIZONTAL
        topBar.gravity = Gravity.CENTER_VERTICAL
        topBar.setBackgroundColor(Ui.panelColor())
        topBar.setPadding(dp(8), dp(8), dp(8), dp(8))

        avatarView = ImageView(this)
        avatarView.setOnClickListener { showAccount() }
        refreshAvatar()
        topBar.addView(avatarView, lp(dp(42), dp(42)))

        urlBox = EditText(this)
        urlBox.hint = "Search or type address"
        urlBox.setHintTextColor(Ui.MUTED)
        urlBox.setTextColor(Ui.TEXT)
        urlBox.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        urlBox.isSingleLine = true
        urlBox.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        urlBox.imeOptions = EditorInfo.IME_ACTION_GO
        urlBox.setSelectAllOnFocus(true)
        urlBox.setPadding(dp(16), 0, dp(16), 0)
        urlBox.background = Ui.roundedBg(this, Ui.FIELD, 21, Ui.GOLD_DARK)
        urlBox.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                go(urlBox.text.toString())
                hideKeyboard()
                true
            } else {
                false
            }
        }
        urlBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                onUrlTextChanged(s?.toString() ?: "")
            }
        })
        urlBox.setOnFocusChangeListener { _, has ->
            if (has) showBars() else handler.postDelayed({ hideSuggest() }, 150)
        }
        val urlLp = lp(0, dp(42))
        urlLp.weight = 1f
        urlLp.leftMargin = dp(8)
        urlLp.rightMargin = dp(8)
        topBar.addView(urlBox, urlLp)

        tabBtn = Ui.button(this, "1", sizeSp = 15f, compact = true) { showTabs() }
        topBar.addView(tabBtn, lp(dp(44), dp(44)))

        val menuBtn = Ui.button(this, "\u22EE", sizeSp = 20f, compact = true) { showMenu() }
        val menuLp = lp(dp(44), dp(44))
        menuLp.leftMargin = dp(6)
        topBar.addView(menuBtn, menuLp)

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progress.max = 100
        progress.visibility = View.GONE
        progress.progressTintList = ColorStateList.valueOf(Ui.GOLD)

        findBar = LinearLayout(this)
        findBar.orientation = LinearLayout.HORIZONTAL
        findBar.gravity = Gravity.CENTER_VERTICAL
        findBar.setBackgroundColor(Ui.panelColor())
        findBar.setPadding(dp(8), dp(6), dp(8), dp(6))
        findBar.visibility = View.GONE
        findInput = EditText(this)
        findInput.hint = "Find in page"
        findInput.setHintTextColor(Ui.MUTED)
        findInput.setTextColor(Ui.TEXT)
        findInput.isSingleLine = true
        findInput.setPadding(dp(14), 0, dp(14), 0)
        findInput.background = Ui.roundedBg(this, Ui.FIELD, 18, Ui.GOLD_DARK)
        findInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString() ?: ""
                val w = current?.web
                if (q.isEmpty()) {
                    w?.clearMatches()
                    findCount.text = ""
                } else {
                    w?.findAllAsync(q)
                }
            }
        })
        val fl = lp(0, dp(38))
        fl.weight = 1f
        findBar.addView(findInput, fl)
        findCount = TextView(this)
        findCount.setTextColor(Ui.MUTED)
        findCount.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        findCount.setPadding(dp(8), 0, dp(8), 0)
        findBar.addView(findCount, lp(WRAP, WRAP))
        findBar.addView(Ui.button(this, "\u25B2", sizeSp = 12f, compact = true, radius = 10) { current?.web?.findNext(false) }, lp(dp(38), dp(38)))
        val nextLp = lp(dp(38), dp(38))
        nextLp.leftMargin = dp(4)
        findBar.addView(Ui.button(this, "\u25BC", sizeSp = 12f, compact = true, radius = 10) { current?.web?.findNext(true) }, nextLp)
        val closeLp = lp(dp(38), dp(38))
        closeLp.leftMargin = dp(4)
        findBar.addView(Ui.button(this, "\u2715", sizeSp = 12f, compact = true, radius = 10) { closeFindUi() }, closeLp)

        body = FrameLayout(this)
        container = FrameLayout(this)
        container.setBackgroundColor(Ui.BG)
        body.addView(container, FrameLayout.LayoutParams(MATCH, MATCH))
        suggestCol = LinearLayout(this)
        suggestCol.orientation = LinearLayout.VERTICAL
        suggestScroll = ScrollView(this)
        suggestScroll.background = Ui.roundedBg(this, Ui.PANEL, 14, Ui.GOLD_DARK)
        suggestScroll.addView(suggestCol)
        suggestScroll.visibility = View.GONE
        val sl = FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP)
        sl.setMargins(dp(8), dp(4), dp(8), 0)
        body.addView(suggestScroll, sl)

        // media bar (only while Sandy Player is playing)
        mediaBar = LinearLayout(this)
        mediaBar.orientation = LinearLayout.HORIZONTAL
        mediaBar.gravity = Gravity.CENTER_VERTICAL
        mediaBar.setBackgroundColor(Ui.panelColor())
        mediaBar.setPadding(dp(12), dp(4), dp(6), dp(4))
        mediaTitle = TextView(this)
        mediaTitle.setTextColor(Ui.TEXT)
        mediaTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        mediaTitle.maxLines = 1
        mediaTitle.ellipsize = TextUtils.TruncateAt.END
        mediaTitle.setOnClickListener {
            startActivity(Intent(this, PlayerActivity::class.java).putExtra("resume", true))
        }
        mediaBar.addView(mediaTitle, lp(0, WRAP).also { it.weight = 1f })
        mediaBar.addView(Ui.button(this, "\u23EE", sizeSp = 14f, compact = true, radius = 10) { PlayerService.control(this, PlayerService.ACT_PREV) }, lp(dp(38), dp(38)))
        mediaPlay = Ui.button(this, "\u23F8", sizeSp = 14f, compact = true, radius = 10) { PlayerService.control(this, PlayerService.ACT_TOGGLE) }
        mediaBar.addView(mediaPlay, lp(dp(38), dp(38)).also { it.leftMargin = dp(4) })
        mediaBar.addView(Ui.button(this, "\u23ED", sizeSp = 14f, compact = true, radius = 10) { PlayerService.control(this, PlayerService.ACT_NEXT) }, lp(dp(38), dp(38)).also { it.leftMargin = dp(4) })
        mediaBar.addView(Ui.button(this, "\u2715", sizeSp = 12f, compact = true, radius = 10) { PlayerService.control(this, PlayerService.ACT_STOP) }, lp(dp(38), dp(38)).also { it.leftMargin = dp(4) })
        mediaBar.visibility = View.GONE

        layoutBars()
        setContentView(rootView)
    }

    /** Puts the address bar at the top or the bottom. */
    private fun layoutBars() {
        rootView.removeAllViews()
        if (store.addrBottom) {
            rootView.addView(progress, lp(MATCH, dp(3)))
            rootView.addView(findBar, lp(MATCH, WRAP))
            rootView.addView(body, lp(MATCH, 0).also { it.weight = 1f })
            rootView.addView(mediaBar, lp(MATCH, WRAP))
            rootView.addView(topBar, lp(MATCH, WRAP))
        } else {
            rootView.addView(topBar, lp(MATCH, WRAP))
            rootView.addView(progress, lp(MATCH, dp(3)))
            rootView.addView(findBar, lp(MATCH, WRAP))
            rootView.addView(body, lp(MATCH, 0).also { it.weight = 1f })
            rootView.addView(mediaBar, lp(MATCH, WRAP))
        }
    }

    private fun updateMediaBar() {
        if (!PlayerState.active) {
            mediaBar.visibility = View.GONE
            return
        }
        mediaTitle.text = "\u266A  " + PlayerState.title
        mediaPlay.text = if (PlayerState.playing) "\u23F8" else "\u25B6"
        mediaBar.visibility = if (barsHidden) View.GONE else View.VISIBLE
    }

    private fun hideBars() {
        if (barsHidden) return
        barsHidden = true
        lastBarToggle = System.currentTimeMillis()
        topBar.visibility = View.GONE
        mediaBar.visibility = View.GONE
    }

    private fun showBars() {
        if (!barsHidden) return
        barsHidden = false
        lastBarToggle = System.currentTimeMillis()
        topBar.visibility = View.VISIBLE
        updateMediaBar()
    }

    private fun onWebScroll(t: Tab, y: Int, oldY: Int) {
        if (t !== current || !store.autoHide) return
        if (System.currentTimeMillis() - lastBarToggle < 450L) return
        val dy = y - oldY
        if (y <= 4 || dy < -14) {
            showBars()
        } else if (dy > 14 && !urlBox.hasFocus() && findBar.visibility != View.VISIBLE) {
            hideBars()
        }
    }

    private fun refreshAvatar() {
        val photo = if (store.photoFile.exists()) BitmapFactory.decodeFile(store.photoFile.path) else null
        avatarView.setImageBitmap(Ui.avatarBitmap(store.userName.ifBlank { "S" }, photo, dp(42)))
    }

    private fun showKeyboardOn(v: EditText) {
        v.post {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(v, 0)
        }
    }

    private fun hideKeyboard() {
        rootView.requestFocus()
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(urlBox.windowToken, 0)
    }

    private fun focusUrl() {
        showBars()
        urlBox.requestFocus()
        showKeyboardOn(urlBox)
    }

    private fun updateTabCount() {
        tabBtn.text = tabs.size.toString()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ---------------------------------------------------------------- suggestions

    private fun onUrlTextChanged(q: String) {
        suggestRunnable?.let { handler.removeCallbacks(it) }
        if (!urlBox.hasFocus() || q.length < 2 || q == current?.url) {
            hideSuggest()
            return
        }
        val r = Runnable { loadSuggestions(q) }
        suggestRunnable = r
        handler.postDelayed(r, 250)
    }

    private fun hideSuggest() {
        suggestScroll.visibility = View.GONE
    }

    private fun loadSuggestions(q: String) {
        val local = (store.bookmarks() + store.history())
            .filter { it.title.contains(q, true) || it.url.contains(q, true) }
            .distinctBy { it.url }
            .take(3)
            .map { Pair("\u2605  " + it.title.ifBlank { it.url }.take(60), it.url) }
        showSuggest(local)
        Thread {
            val txt = Feeds.http("https://suggestqueries.google.com/complete/search?client=firefox&q=" + Uri.encode(q))
            if (txt != null) {
                try {
                    val arr = JSONArray(txt).getJSONArray(1)
                    val remote = ArrayList<Pair<String, String>>()
                    for (i in 0 until minOf(arr.length(), 6)) {
                        val s = arr.getString(i)
                        remote.add(Pair("\uD83D\uDD0D  $s", s))
                    }
                    runOnUiThread {
                        if (urlBox.hasFocus() && urlBox.text.toString() == q) showSuggest(local + remote)
                    }
                } catch (e: Exception) {
                    // ignore bad reply
                }
            }
        }.start()
    }

    private fun showSuggest(rows: List<Pair<String, String>>) {
        suggestCol.removeAllViews()
        if (rows.isEmpty()) {
            suggestScroll.visibility = View.GONE
            return
        }
        for (r in rows) {
            val tv = TextView(this)
            tv.text = r.first
            tv.setTextColor(Ui.TEXT)
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            tv.maxLines = 1
            tv.ellipsize = TextUtils.TruncateAt.END
            tv.setPadding(dp(16), dp(12), dp(16), dp(12))
            tv.isClickable = true
            tv.setOnClickListener {
                hideSuggest()
                go(r.second)
                hideKeyboard()
            }
            suggestCol.addView(tv, lp(MATCH, WRAP))
        }
        suggestScroll.visibility = View.VISIBLE
    }

    // ---------------------------------------------------------------- tabs

    private fun restoreSession() {
        val (list, idx) = store.session()
        if (list.isEmpty()) {
            newTab(false, null)
            return
        }
        for (e in list) {
            val t = Tab(false)
            t.url = e.url
            t.title = if (e.title.isBlank()) "New tab" else e.title
            t.pinned = e.tag == "pin"
            tabs.add(t)
        }
        switchTo(tabs[idx.coerceIn(0, tabs.size - 1)])
    }

    private fun saveSession() {
        val list = ArrayList<Entry>()
        var idx = 0
        for (t in tabs) {
            if (t.isPrivate) continue
            if (t === current) idx = list.size
            list.add(Entry(t.title, t.url, 0L, if (t.pinned) "pin" else ""))
        }
        store.saveSession(list, idx)
    }

    private fun newTab(priv: Boolean, url: String?) {
        val t = Tab(priv)
        tabs.add(t)
        switchTo(t)
        if (!url.isNullOrBlank()) go(url)
    }

    private fun newPrivateTab() {
        requirePin { newTab(true, null) }
    }

    private fun requirePin(action: () -> Unit) {
        val pin = store.pin
        if (pin.isEmpty()) {
            action()
            return
        }
        Dlg.askPin(this, "Enter PIN") { v ->
            if (v == pin) action() else toast("Wrong PIN")
        }
    }

    private fun switchTo(t: Tab) {
        current?.lastActive = System.currentTimeMillis()
        current = t
        t.lastActive = System.currentTimeMillis()
        findBar.visibility = View.GONE
        hideSuggest()
        showBars()
        showTab(t)
        topBar.setBackgroundColor(if (t.isPrivate) Color.parseColor("#1D1430") else Ui.panelColor())
        if (t.isPrivate) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        urlBox.setText(t.url)
        progress.visibility = View.GONE
        updateTabCount()
    }

    private fun showTab(t: Tab) {
        container.removeAllViews()
        if (t.url.isEmpty() && t.web == null) {
            (home.parent as? ViewGroup)?.removeView(home)
            container.addView(home, FrameLayout.LayoutParams(MATCH, MATCH))
            home.onShown()
        } else {
            val w = ensureWeb(t)
            if (t.paused) {
                w.onResume()
                t.paused = false
            }
            (w.parent as? ViewGroup)?.removeView(w)
            container.addView(w, FrameLayout.LayoutParams(MATCH, MATCH))
            addEdgeStrips(t)
        }
    }

    /** Thin strips at the screen edges: swipe in from the left to go back, from the right to go forward. */
    private fun addEdgeStrips(t: Tab) {
        for (left in listOf(true, false)) {
            val v = View(this)
            var downX = 0f
            var done = false
            v.setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = ev.rawX
                        done = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = ev.rawX - downX
                        if (!done && ((left && dx > dp(70)) || (!left && dx < -dp(70)))) {
                            done = true
                            val w = t.web
                            if (left && w?.canGoBack() == true) w.goBack()
                            if (!left && w?.canGoForward() == true) w.goForward()
                        }
                    }
                }
                true
            }
            container.addView(v, FrameLayout.LayoutParams(dp(18), MATCH, if (left) Gravity.START else Gravity.END))
        }
    }

    private fun resetToHome(t: Tab) {
        val w = t.web
        if (w != null) {
            (w.parent as? ViewGroup)?.removeView(w)
            w.destroy()
        }
        t.web = null
        t.url = ""
        t.title = "New tab"
        t.savedState = null
        t.paused = false
        if (t === current) {
            showBars()
            showTab(t)
            urlBox.setText("")
            progress.visibility = View.GONE
        }
    }

    private fun rememberClosed(t: Tab) {
        if (t.isPrivate || t.url.isEmpty()) return
        closedTabs.add(0, Entry(t.title, t.url))
        while (closedTabs.size > 10) closedTabs.removeAt(closedTabs.size - 1)
    }

    private fun closeTab(t: Tab) {
        val idx = tabs.indexOf(t)
        if (idx < 0) return
        rememberClosed(t)
        tabs.removeAt(idx)
        val w = t.web
        if (w != null) {
            (w.parent as? ViewGroup)?.removeView(w)
            if (t.isPrivate) {
                w.clearHistory()
                w.clearFormData()
            }
            w.destroy()
        }
        t.web = null
        if (tabs.isEmpty()) {
            current = null
            newTab(false, null)
            return
        }
        if (t === current) {
            switchTo(tabs[minOf(idx, tabs.size - 1)])
        } else {
            updateTabCount()
        }
    }

    private fun closeAllTabs() {
        for (t in tabs.toList()) {
            if (t.pinned) continue
            rememberClosed(t)
            tabs.remove(t)
            val w = t.web
            if (w != null) {
                (w.parent as? ViewGroup)?.removeView(w)
                w.destroy()
            }
            t.web = null
        }
        if (tabs.isEmpty()) {
            current = null
            newTab(false, null)
        } else {
            switchTo(tabs[0])
        }
    }

    /** Frees the WebView of a hidden tab but keeps its page state, so it reopens where it was. */
    private fun unload(t: Tab) {
        val w = t.web ?: return
        if (t === current) return
        val state = Bundle()
        w.saveState(state)
        t.savedState = state
        t.url = w.url ?: t.url
        (w.parent as? ViewGroup)?.removeView(w)
        w.destroy()
        t.web = null
        t.paused = false
    }

    private val sleepRunner = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            for (t in tabs) {
                if (t === current) continue
                val idle = now - t.lastActive
                if (idle > unloadAfterMs) {
                    unload(t)
                } else if (idle > sleepAfterMs && !t.paused && t.web != null) {
                    t.web?.onPause()
                    t.paused = true
                }
            }
            handler.postDelayed(this, 60_000L)
        }
    }

    // ---------------------------------------------------------------- navigation

    private fun go(input: String) {
        val t = current ?: return
        if (input.isBlank()) return
        hideSuggest()
        var target = Shield.cleanUrl(Shield.toUrl(input, store.searchTemplate))
        t.upgradedFrom = null
        if (store.httpsUpgrade && target.startsWith("http://")) {
            val host = hostOf(target) ?: ""
            if (host !in t.httpHosts) {
                val up = Shield.upgrade(target)
                if (up != target) {
                    t.upgradedFrom = target
                    target = up
                }
            }
        }
        val w = ensureWeb(t)
        t.url = target
        showTab(t)
        urlBox.setText(target)
        w.loadUrl(target, mapOf("Sec-GPC" to "1"))
    }

    private fun applyUa(w: WebView, t: Tab) {
        w.settings.userAgentString = if (t.desktop) DESKTOP_UA else defaultUa
    }

    private fun hostOf(url: String?): String? = try {
        if (url == null) null else Uri.parse(url).host
    } catch (e: Exception) {
        null
    }

    private fun shieldOn(host: String?): Boolean = store.shield && !store.siteShieldOff(host)

    private fun errorPage(view: WebView, url: String, reason: String) {
        val html = "<html><head><meta name='viewport' content='width=device-width,initial-scale=1'></head>" +
            "<body style='background:#0B0A08;color:#F2E9D0;font-family:sans-serif;padding:28px'>" +
            "<h2 style='color:#D4A83A'>Can't open this page</h2><p>$reason</p>" +
            "<p style='color:#A89B7A;word-break:break-all'>${TextUtils.htmlEncode(url)}</p>" +
            "<p><a style='color:#D4A83A' href='${TextUtils.htmlEncode(url)}'>Try again</a></p></body></html>"
        view.loadDataWithBaseURL(url, html, "text/html", "utf-8", url)
    }

    private fun ensureWeb(t: Tab): WebView {
        t.web?.let { return it }
        val pre = prewarmWeb
        val w: WebView
        if (pre != null && prewarmCtx != null) {
            prewarmCtx?.setBaseContext(this)
            prewarmWeb = null
            prewarmCtx = null
            w = pre
        } else {
            w = WebView(this)
        }
        w.setBackgroundColor(Color.WHITE)
        val s = w.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.mediaPlaybackRequiresUserGesture = true
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        s.setGeolocationEnabled(true)
        s.javaScriptCanOpenWindowsAutomatically = false
        s.setSupportMultipleWindows(true)
        s.setSafeBrowsingEnabled(true)
        s.blockNetworkImages = store.lite
        if (t.isPrivate) s.cacheMode = WebSettings.LOAD_NO_CACHE
        applyUa(w, t)
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, false)

        w.setOnScrollChangeListener { _, _, y, _, oy -> onWebScroll(t, y, oy) }

        w.setOnLongClickListener { v -> onLongPress(t, v as WebView) }

        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url ?: return false
                val scheme = u.scheme ?: return false
                if (scheme == "http" || scheme == "https") {
                    if (request.isForMainFrame) {
                        val str = u.toString()
                        val pageHost = hostOf(t.url)
                        if (shieldOn(pageHost) && store.blockPopups && !request.hasGesture() && request.isRedirect &&
                            t.finishedAt > 0 && System.currentTimeMillis() - t.finishedAt > 1500L &&
                            !Shield.sameSite(u.host, pageHost)
                        ) {
                            Shield.blockedThisSession++
                            Diag.log("blocked redirect to ${u.host}")
                            return true
                        }
                        var next = Shield.cleanUrl(str)
                        if (store.httpsUpgrade && next.startsWith("http://") && (u.host ?: "") !in t.httpHosts) {
                            val up = Shield.upgrade(next)
                            if (up != next) {
                                t.upgradedFrom = next
                                next = up
                            }
                        }
                        if (next != str) {
                            view?.loadUrl(next)
                            return true
                        }
                    }
                    return false
                }
                if (scheme == "file") {
                    return !(u.path ?: "").startsWith(store.offlineDir.path)
                }
                if (scheme == "about" || scheme == "data" || scheme == "blob" || scheme == "javascript") return false
                if (!request.hasGesture() && store.blockPopups) return true
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, u))
                } catch (e: Exception) {
                    // no app can open it
                }
                return true
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (url == null) return
                t.url = url
                t.finishedAt = 0L
                if (t === current) {
                    showBars()
                    if (!urlBox.hasFocus()) urlBox.setText(url)
                }
                val z = store.textZoom(hostOf(url))
                if (view != null && view.settings.textZoom != z) view.settings.textZoom = z
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                if (store.darkSites) view?.evaluateJavascript(DARK_JS, null)
                if (store.hideCookie && shieldOn(hostOf(url))) view?.evaluateJavascript(Shield.COOKIE_JS, null)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (url != null) t.url = url
                t.finishedAt = System.currentTimeMillis()
                val title = view?.title
                if (!title.isNullOrBlank()) t.title = title
                if (store.darkSites) view?.evaluateJavascript(DARK_JS, null)
                if (store.hideCookie && shieldOn(hostOf(url))) view?.evaluateJavascript(Shield.COOKIE_JS, null)
                if (!t.isPrivate && url != null && url.startsWith("http")) store.addHistory(t.title, url)
                if (t === current) progress.visibility = View.GONE
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (view == null || request == null || !request.isForMainFrame) return
                val failing = request.url.toString()
                val orig = t.upgradedFrom
                if (orig != null && failing.startsWith("https://")) {
                    // https did not work: go back to the http address the person asked for
                    t.upgradedFrom = null
                    hostOf(orig)?.let { t.httpHosts.add(it) }
                    view.loadUrl(orig)
                    return
                }
                val why = error?.description?.toString() ?: "The page could not be loaded."
                errorPage(view, failing, TextUtils.htmlEncode(why))
            }

            override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                if (handler == null) return
                val orig = t.upgradedFrom
                if (orig != null) {
                    handler.cancel()
                    t.upgradedFrom = null
                    hostOf(orig)?.let { t.httpHosts.add(it) }
                    view?.loadUrl(orig)
                    return
                }
                val host = hostOf(error?.url) ?: "this site"
                val reason = when (error?.primaryError) {
                    SslError.SSL_EXPIRED -> "its security certificate has expired"
                    SslError.SSL_UNTRUSTED -> "its certificate is not from a trusted company"
                    SslError.SSL_IDMISMATCH -> "its certificate is for a different site"
                    SslError.SSL_NOTYETVALID -> "its certificate is not valid yet"
                    else -> "its certificate has a problem"
                }
                var answered = false
                val col = column()
                val d = sheet(col)
                col.addView(heading("Connection not private"))
                col.addView(note("Sandy can't prove $host is the real site: $reason. Attackers could read what you send."))
                col.addView(Ui.button(this@MainActivity, "Go back (safe)", true) {
                    answered = true
                    handler.cancel()
                    d.dismiss()
                }, lp(MATCH, dp(52)).also { it.topMargin = dp(8) })
                col.addView(Ui.button(this@MainActivity, "Proceed anyway") {
                    answered = true
                    handler.proceed()
                    d.dismiss()
                }, lp(MATCH, dp(52)).also { it.topMargin = dp(8) })
                d.setOnDismissListener { if (!answered) handler.cancel() }
                d.show()
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                rendererGone(t, view, detail?.didCrash() ?: false)
                return true
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                if (!store.shield || request == null || request.isForMainFrame) return null
                val host = request.url.host ?: return null
                val pageHost = hostOf(t.url)
                if (store.siteShieldOff(pageHost)) return null
                if (Shield.isBlocked(host) && !Shield.sameSite(host, pageHost)) {
                    Shield.blockedThisSession++
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }
        }

        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (t !== current) return
                progress.progress = newProgress
                progress.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank()) t.title = title
            }

            override fun onShowCustomView(view: View?, callback: WebChromeClient.CustomViewCallback?) {
                if (view == null || callback == null) return
                showCustom(view, callback)
            }

            override fun onHideCustomView() {
                hideCustom()
            }

            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
                if (resultMsg == null) return false
                if (!isUserGesture && store.blockPopups && shieldOn(hostOf(t.url))) {
                    Shield.blockedThisSession++
                    Diag.log("blocked popup from ${hostOf(t.url)}")
                    return false
                }
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                val nt = Tab(t.isPrivate)
                tabs.add(nt)
                val nw = ensureWeb(nt)
                transport.webView = nw
                resultMsg.sendToTarget()
                switchTo(nt)
                return true
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                runOnUiThread { askWebPermission(request) }
            }

            override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback?) {
                if (origin == null || callback == null) return
                runOnUiThread { askGeo(origin, callback) }
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = filePathCallback
                return try {
                    startActivityForResult(fileChooserParams?.createIntent(), REQ_FILE)
                    true
                } catch (e: Exception) {
                    fileCallback = null
                    toast("Can't open the file picker")
                    false
                }
            }
        }

        w.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            onDownloadRequest(url, userAgent, contentDisposition, mimeType, t.url)
        }

        val saved = t.savedState
        if (saved != null) {
            w.restoreState(saved)
            t.savedState = null
        } else if (t.url.isNotEmpty()) {
            w.loadUrl(t.url)
        }
        t.web = w
        return w
    }

    /**
     * The page process was killed (usually low memory). Without this handler Android closes the
     * whole app. Here the dead WebView is dropped and the tab is reloaded.
     */
    private fun rendererGone(t: Tab, view: WebView?, crashed: Boolean) {
        Diag.log("Renderer gone (crashed=$crashed) ${Diag.mem()} page=${t.url}")
        if (view != null) {
            (view.parent as? ViewGroup)?.removeView(view)
            try {
                view.destroy()
            } catch (e: Exception) {
                // already gone
            }
        }
        if (view != null && t.web !== view) return
        t.web = null
        t.savedState = null
        t.paused = false
        val now = System.currentTimeMillis()
        t.crashes = if (now - t.lastCrash < 20_000L) t.crashes + 1 else 1
        t.lastCrash = now
        val giveUp = t.crashes >= 3
        if (giveUp) {
            t.crashes = 0
            t.url = ""
            t.title = "New tab"
        }
        if (t === current) {
            handler.post {
                if (t === current) {
                    showTab(t)
                    urlBox.setText(t.url)
                    progress.visibility = View.GONE
                    toast(if (giveUp) "That page keeps crashing, closed it" else "Page ran out of memory, reloading")
                }
            }
        }
    }

    // ---------------------------------------------------------------- permissions, downloads, long press

    private fun askWebPermission(request: PermissionRequest) {
        val wantCam = request.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
        val wantMic = request.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
        if (!wantCam && !wantMic) {
            request.deny()
            return
        }
        val what = if (wantCam && wantMic) "camera and microphone" else if (wantCam) "camera" else "microphone"
        val res = ArrayList<String>()
        if (wantCam) res.add(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
        if (wantMic) res.add(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
        Dlg.confirm(this, "Allow $what?", (request.origin.host ?: "This site") + " wants to use your $what.", "Allow", true,
            onNo = { request.deny() }
        ) {
            val need = ArrayList<String>()
            if (wantCam && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.CAMERA)
            if (wantMic && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.RECORD_AUDIO)
            if (need.isEmpty()) {
                request.grant(res.toTypedArray())
            } else {
                pendingWebReq = request
                pendingWebRes = res.toTypedArray()
                requestPermissions(need.toTypedArray(), PERM_WEB)
            }
        }
    }

    private fun askGeo(origin: String, cb: GeolocationPermissions.Callback) {
        Dlg.confirm(this, "Share your location?", (hostOf(origin) ?: origin) + " wants to know where you are.", "Allow", true,
            onNo = { cb.invoke(origin, false, false) }
        ) {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                cb.invoke(origin, true, false)
            } else {
                pendingGeo = Pair(origin, cb)
                requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), PERM_GEO)
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val ok = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
        when (requestCode) {
            PERM_STORAGE -> {
                val a = pendingStorage
                pendingStorage = null
                a?.invoke()
            }
            PERM_WEB -> {
                val r = pendingWebReq
                pendingWebReq = null
                if (r != null) {
                    if (ok) r.grant(pendingWebRes) else r.deny()
                }
            }
            PERM_GEO -> {
                val g = pendingGeo
                pendingGeo = null
                if (g != null) g.second.invoke(g.first, ok, false)
            }
        }
    }

    private fun ensureStorage(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= 29 || checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
            action()
            return
        }
        pendingStorage = action
        requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), PERM_STORAGE)
    }

    private fun onDownloadRequest(url: String, ua: String?, cd: String?, mime: String?, referer: String?) {
        if (url.startsWith("blob:") || url.startsWith("data:")) {
            toast("This kind of download isn't supported yet")
            return
        }
        val name = URLUtil.guessFileName(url, cd, mime)
        startDownloadNamed(url, name, ua, referer)
    }

    private fun startDownloadNamed(url: String, name: String, ua: String?, referer: String?) {
        if (Shield.risky(name)) {
            Dlg.confirm(this, "Risky file", "\"$name\" can harm your phone if you don't trust where it came from. Download it anyway?", "Download anyway", false) {
                beginDownload(url, name, ua, referer)
            }
        } else {
            beginDownload(url, name, ua, referer)
        }
    }

    private fun beginDownload(url: String, name: String, ua: String?, referer: String?) {
        ensureStorage {
            val cookie = CookieManager.getInstance().getCookie(url)
            Downloader.enqueue(url, name, ua ?: defaultUa, cookie, referer)
            toast("Downloading: $name")
        }
    }

    private fun onLongPress(t: Tab, w: WebView): Boolean {
        val r = w.hitTestResult
        val extra = r.extra
        when (r.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE -> {
                if (extra != null) showLinkMenu(t, extra, null)
                return extra != null
            }
            WebView.HitTestResult.IMAGE_TYPE -> {
                if (extra != null) showLinkMenu(t, null, extra)
                return extra != null
            }
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                val h = object : Handler(Looper.getMainLooper()) {
                    override fun handleMessage(msg: Message) {
                        val u = msg.data?.getString("url")
                        val src = msg.data?.getString("src")
                        if (u != null || src != null) showLinkMenu(t, u, src)
                    }
                }
                w.requestFocusNodeHref(h.obtainMessage())
                return true
            }
        }
        return false
    }

    private fun showLinkMenu(t: Tab, link: String?, image: String?) {
        val col = column()
        val d = sheet(col)
        col.addView(heading(if (link != null) "Link" else "Image"))
        col.addView(note((link ?: image ?: "").take(120)))
        if (link != null) {
            addBtn(col, d, "Open in new tab") { newTab(t.isPrivate, link) }
            addBtn(col, d, "Open in private tab") { requirePin { newTab(true, link) } }
            addBtn(col, d, "Copy link") {
                copyText("link", link)
                toast("Link copied")
            }
            addBtn(col, d, "Share link") { shareText(link) }
            addBtn(col, d, "Add to reading list") {
                store.addReading(link, link)
                toast("Added to reading list")
            }
            addBtn(col, d, "Download link") { onDownloadRequest(link, null, null, null, t.url) }
        }
        if (image != null) {
            addBtn(col, d, "Download image") { onDownloadRequest(image, null, null, "image/jpeg", t.url) }
            addBtn(col, d, "Open image in new tab") { newTab(t.isPrivate, image) }
            addBtn(col, d, "Copy image address") {
                copyText("image", image)
                toast("Copied")
            }
        }
        d.show()
    }

    // ---------------------------------------------------------------- fullscreen video

    @Suppress("DEPRECATION")
    private fun showCustom(v: View, cb: WebChromeClient.CustomViewCallback) {
        if (customView != null) {
            cb.onCustomViewHidden()
            return
        }
        customView = v
        customCb = cb
        v.setBackgroundColor(Color.BLACK)
        (window.decorView as ViewGroup).addView(v, FrameLayout.LayoutParams(MATCH, MATCH))
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }

    @Suppress("DEPRECATION")
    private fun hideCustom() {
        val v = customView ?: return
        (window.decorView as ViewGroup).removeView(v)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        customCb?.onCustomViewHidden()
        customView = null
        customCb = null
    }

    // ---------------------------------------------------------------- page tools

    private fun showFind() {
        val w = current?.web ?: return
        showBars()
        findBar.visibility = View.VISIBLE
        findInput.setText("")
        findCount.text = ""
        w.setFindListener { active, total, _ ->
            findCount.text = if (total == 0) "0" else "${active + 1}/$total"
        }
        findInput.requestFocus()
        showKeyboardOn(findInput)
    }

    private fun closeFindUi() {
        findBar.visibility = View.GONE
        current?.web?.clearMatches()
        hideKeyboard()
    }

    private fun toggleBookmark(t: Tab) {
        val added = store.toggleBookmark(t.title, t.url)
        toast(if (added) "Bookmark added" else "Bookmark removed")
    }

    private fun toggleDesktop(t: Tab) {
        t.desktop = !t.desktop
        val w = t.web ?: return
        applyUa(w, t)
        w.reload()
        toast(if (t.desktop) "Desktop site" else "Mobile site")
    }

    private fun toggleDark() {
        store.darkSites = !store.darkSites
        val w = current?.web
        if (store.darkSites) w?.evaluateJavascript(DARK_JS, null) else w?.reload()
        toast(if (store.darkSites) "Dark mode on" else "Dark mode off")
    }

    private fun toggleLite() {
        store.lite = !store.lite
        for (t in tabs) t.web?.settings?.blockNetworkImages = store.lite
        current?.web?.reload()
        toast(if (store.lite) "Lite mode: images off" else "Lite mode off")
    }

    private fun toggleSiteShield(t: Tab) {
        val host = hostOf(t.url) ?: return
        val off = store.toggleSiteShield(host)
        t.web?.reload()
        toast(if (off) "Shield OFF for $host" else "Shield ON for $host")
    }

    private fun cycleTextSize(t: Tab) {
        val host = hostOf(t.url) ?: return
        val steps = listOf(80, 100, 120, 150, 180)
        val cur = store.textZoom(host)
        val next = steps.firstOrNull { it > cur } ?: steps[0]
        store.setTextZoom(host, next)
        t.web?.settings?.textZoom = next
        toast("Text size $next% for $host")
    }

    private fun copyText(label: String, text: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun copyLink(t: Tab) {
        copyText("url", t.url)
        toast("Link copied")
    }

    private fun shareText(text: String, subject: String = "") {
        val i = Intent(Intent.ACTION_SEND)
        i.type = "text/plain"
        i.putExtra(Intent.EXTRA_TEXT, text)
        if (subject.isNotEmpty()) i.putExtra(Intent.EXTRA_SUBJECT, subject)
        try {
            startActivity(Intent.createChooser(i, "Share"))
        } catch (e: Exception) {
            toast("Nothing to share with")
        }
    }

    private fun addToHomeScreen(t: Tab) {
        try {
            val sm = getSystemService(ShortcutManager::class.java)
            if (sm == null || !sm.isRequestPinShortcutSupported) {
                toast("Your launcher can't add shortcuts")
                return
            }
            val open = Intent(this, MainActivity::class.java)
            open.action = Intent.ACTION_VIEW
            open.data = Uri.parse(t.url)
            val info = ShortcutInfo.Builder(this, "s" + t.url.hashCode())
                .setShortLabel(t.title.take(24).ifBlank { "Sandy" })
                .setIcon(Icon.createWithBitmap(Ui.avatarBitmap(t.title.ifBlank { "S" }, null, dp(96))))
                .setIntent(open)
                .build()
            sm.requestPinShortcut(info, null)
        } catch (e: Exception) {
            toast("Couldn't add the shortcut")
        }
    }

    private fun saveAsPdf(t: Tab) {
        val w = t.web ?: return
        try {
            val pm = getSystemService(PRINT_SERVICE) as PrintManager
            val name = t.title.ifBlank { "page" }
            pm.print(name, w.createPrintDocumentAdapter(name), PrintAttributes.Builder().build())
            toast("Choose \"Save as PDF\" as the printer")
        } catch (e: Exception) {
            toast("Couldn't start printing")
        }
    }

    private fun saveOffline(t: Tab) {
        val w = t.web ?: return
        val path = File(store.offlineDir, "p" + System.currentTimeMillis() + ".mht").path
        w.saveWebArchive(path, false) { saved ->
            if (saved != null) {
                store.addOffline(t.title, t.url, saved)
                toast("Saved for offline")
            } else {
                toast("Couldn't save this page")
            }
        }
    }

    private fun openOffline(e: Entry) {
        val t = current ?: return
        val w = ensureWeb(t)
        w.settings.allowFileAccess = true
        t.url = "file://" + e.tag
        showTab(t)
        urlBox.setText(e.title)
        w.loadUrl("file://" + e.tag)
    }

    private fun translatePage(t: Tab) {
        go("https://translate.google.com/translate?sl=auto&tl=en&u=" + Uri.encode(t.url))
    }

    private fun lyricsFor(t: Tab) {
        val q = t.title.replace(Regex("(?i)\\(official.*?\\)|\\[official.*?\\]|official (music )?video|- youtube"), "").trim()
        newTab(false, "https://genius.com/search?q=" + Uri.encode(q))
    }

    private fun downloadVideo(t: Tab) {
        val w = t.web ?: return
        w.evaluateJavascript(VIDEO_JS) { raw ->
            val src = try {
                org.json.JSONTokener(raw ?: "\"\"").nextValue() as? String ?: ""
            } catch (e: Exception) {
                ""
            }
            if (src.startsWith("http")) {
                var name = URLUtil.guessFileName(src, null, "video/mp4")
                if (!name.contains('.') || name.endsWith(".bin")) name = t.title.ifBlank { "video" }.take(40) + ".mp4"
                startDownloadNamed(src, name, null, t.url)
            } else {
                toast("No downloadable video found (streaming videos can't be saved)")
            }
        }
    }

    private fun startVoice() {
        try {
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            startActivityForResult(i, REQ_VOICE)
        } catch (e: Exception) {
            toast("Voice search isn't available on this phone")
        }
    }

    private fun startScanner() {
        startActivityForResult(Intent(this, ScannerActivity::class.java), REQ_QR)
    }

    private fun clearBrowsingData() {
        try {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
            for (t in tabs) {
                t.web?.clearCache(true)
                t.web?.clearFormData()
            }
            store.clearHistory()
        } catch (e: Exception) {
            Diag.log("clear data: ${e.message}")
        }
    }

    private fun ramText(): String {
        val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val pss = am.getProcessMemoryInfo(intArrayOf(Process.myPid()))[0].totalPss / 1024
        val awake = tabs.count { it.web != null && !it.paused }
        val asleep = tabs.count { it.web != null && it.paused }
        val unloaded = tabs.count { it.web == null && it.url.isNotEmpty() }
        return "Tabs: ${tabs.size}  (active $awake, sleeping $asleep, unloaded $unloaded)\n" +
            "App memory: $pss MB   Device free: ${mi.availMem / 1048576} MB"
    }

    private fun freeMemory() {
        for (t in tabs) if (t !== current) unload(t)
        System.gc()
        toast("Memory freed")
    }

    // ---------------------------------------------------------------- dialog helpers

    private fun column(): LinearLayout = Dlg.column(this)
    private fun sheet(content: View): Dialog = Dlg.sheet(this, content)
    private fun heading(text: String): TextView = Dlg.heading(this, text)
    private fun note(text: String): TextView = Dlg.note(this, text)
    private fun addBtn(col: LinearLayout, d: Dialog, label: String, gold: Boolean = false, action: () -> Unit) =
        Dlg.addBtn(this, col, d, label, gold, action)

    private fun askText(title: String, initial: String, onOk: (String) -> Unit) = Dlg.askText(this, title, initial, onOk)

    private class T(val icon: String, val label: String, val on: Boolean = false, val act: () -> Unit)

    private fun tileGrid(col: LinearLayout, d: Dialog, tiles: List<T>) {
        var i = 0
        while (i < tiles.size) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            for (k in 0 until 3) {
                val tile = tiles.getOrNull(i + k)
                if (tile == null) {
                    row.addView(View(this), lp(0, dp(10)).also { it.weight = 1f })
                    continue
                }
                val tv = TextView(this)
                val ss = SpannableString(tile.icon + "\n" + tile.label)
                ss.setSpan(RelativeSizeSpan(1.9f), 0, tile.icon.length, 0)
                tv.text = ss
                tv.gravity = Gravity.CENTER
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                tv.maxLines = 3
                Ui.style(tv, tile.on, 14)
                tv.setPadding(dp(4), dp(8), dp(4), dp(12))
                tv.isClickable = true
                tv.setOnClickListener {
                    d.dismiss()
                    tile.act()
                }
                row.addView(tv, lp(0, dp(84)).also {
                    it.weight = 1f
                    it.setMargins(dp(3), dp(3), dp(3), dp(3))
                })
            }
            col.addView(row, lp(MATCH, WRAP))
            i += 3
        }
    }

    // ---------------------------------------------------------------- dialogs

    private fun showCrash(report: String) {
        val col = column()
        val d = sheet(col)
        col.addView(heading("Sandy crashed last time"))
        col.addView(note("Please copy this and send it to your developer."))
        val tv = TextView(this)
        tv.text = report.take(3500)
        tv.setTextColor(Ui.TEXT)
        tv.typeface = Typeface.MONOSPACE
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
        tv.setTextIsSelectable(true)
        tv.setPadding(dp(10), dp(10), dp(10), dp(10))
        tv.background = Ui.roundedBg(this, Ui.FIELD, 12, Ui.LINE)
        col.addView(tv, lp(MATCH, WRAP).also { it.topMargin = dp(8) })
        col.addView(Ui.button(this, "Copy report", true) {
            copyText("Sandy crash", report)
            toast("Copied")
        }, lp(MATCH, dp(52)).also { it.topMargin = dp(10) })
        col.addView(Ui.button(this, "Close") { d.dismiss() }, lp(MATCH, dp(52)).also { it.topMargin = dp(8) })
        d.show()
    }

    private fun showDiagnostics() {
        val col = column()
        val d = sheet(col)
        fun render() {
            col.removeAllViews()
            col.addView(heading("Diagnostics"))
            col.addView(note(ramText()))
            col.addView(Ui.button(this, "Run news test", true) {
                toast("Testing... wait about 30 seconds")
                Thread {
                    try {
                        Feeds.selfTest(store)
                    } catch (e: Exception) {
                        Diag.log("news test error: ${e.message}")
                    }
                    runOnUiThread { if (d.isShowing) render() }
                }.start()
            }, lp(MATCH, dp(52)).also { it.topMargin = dp(8) })
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.addView(Ui.button(this, "Copy log") {
                copyText("Sandy log", Diag.read())
                toast("Log copied")
            }, lp(0, dp(50)).also {
                it.weight = 1f
                it.rightMargin = dp(4)
            })
            row.addView(Ui.button(this, "Clear") {
                Diag.clear()
                render()
            }, lp(0, dp(50)).also {
                it.weight = 1f
                it.leftMargin = dp(4)
            })
            col.addView(row, lp(MATCH, WRAP).also { it.topMargin = dp(8) })
            col.addView(note("Newest first"))
            val lines = Diag.read().lines().filter { it.isNotBlank() }.asReversed().take(150)
            val tv = TextView(this)
            tv.text = if (lines.isEmpty()) "(log is empty)" else lines.joinToString("\n")
            tv.setTextColor(Ui.TEXT)
            tv.typeface = Typeface.MONOSPACE
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            tv.setTextIsSelectable(true)
            tv.setPadding(dp(10), dp(10), dp(10), dp(10))
            tv.background = Ui.roundedBg(this, Ui.FIELD, 12, Ui.LINE)
            col.addView(tv, lp(MATCH, WRAP))
        }
        render()
        d.show()
    }

    private fun showMenu() {
        val t = current ?: return
        val col = column()
        val d = sheet(col)

        // account card
        val card = LinearLayout(this)
        card.orientation = LinearLayout.HORIZONTAL
        card.gravity = Gravity.CENTER_VERTICAL
        card.background = Ui.cardBg(this, 16)
        card.setPadding(dp(12), dp(10), dp(12), dp(10))
        card.isClickable = true
        card.setOnClickListener {
            d.dismiss()
            showAccount()
        }
        val av = ImageView(this)
        val photo = if (store.photoFile.exists()) BitmapFactory.decodeFile(store.photoFile.path) else null
        av.setImageBitmap(Ui.avatarBitmap(store.userName.ifBlank { "S" }, photo, dp(56)))
        card.addView(av, lp(dp(56), dp(56)))
        val txt = LinearLayout(this)
        txt.orientation = LinearLayout.VERTICAL
        val nm = TextView(this)
        nm.text = store.userName.ifBlank { "Your name" }
        nm.setTextColor(Ui.TEXT)
        nm.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        nm.typeface = Typeface.DEFAULT_BOLD
        txt.addView(nm)
        val sub = TextView(this)
        sub.text = "Account, memory and settings"
        sub.setTextColor(Ui.MUTED)
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        txt.addView(sub)
        card.addView(txt, lp(0, WRAP).also {
            it.weight = 1f
            it.leftMargin = dp(12)
        })
        col.addView(card, lp(MATCH, WRAP).also { it.bottomMargin = dp(8) })

        col.addView(note("Tabs"))
        tileGrid(col, d, listOf(
            T("\u2795", "New tab") { newTab(false, null) },
            T("\uD83D\uDD76", "Private tab") { newPrivateTab() },
            T("\u21A9", "Recently closed") { showClosed() },
            T("\u2716", "Close all tabs") { closeAllTabs() },
            T("\uD83C\uDFA4", "Voice search") { startVoice() },
            T("\u25A6", "Scan QR") { startScanner() }
        ))
        col.addView(note("Library"))
        tileGrid(col, d, listOf(
            T("\u2B07", "Downloads") { DownloadsScreen.show(this) },
            T("\u2605", "Bookmarks") { showBookmarks() },
            T("\uD83D\uDD58", "History") { showHistory() },
            T("\uD83D\uDCD6", "Reading list") { showReading() },
            T("\uD83D\uDCDD", "Quick notes") { showNotes() },
            T("\uD83D\uDEE1", "Privacy report") { showPrivacyReport() }
        ))
        if (t.url.isNotEmpty()) {
            val marked = store.isBookmarked(t.url)
            val host = hostOf(t.url)
            col.addView(note("This page"))
            val tiles = ArrayList<T>()
            tiles.add(T(if (marked) "\u2605" else "\u2606", if (marked) "Remove bookmark" else "Add bookmark", marked) { toggleBookmark(t) })
            tiles.add(T("\uD83D\uDD0D", "Find in page") { showFind() })
            tiles.add(T("\u27F3", "Reload") { t.web?.reload() })
            tiles.add(T("\uD83D\uDDA5", "Desktop site", t.desktop) { toggleDesktop(t) })
            tiles.add(T("\uD83D\uDCC4", "Reader mode") { t.web?.let { Reader.show(this, it, t.url) } })
            tiles.add(T("\u2197", "Share") { shareText(t.url, t.title) })
            tiles.add(T("\uD83D\uDD17", "Copy link") { copyLink(t) })
            tiles.add(T("\uD83C\uDFE0", "Add to home screen") { addToHomeScreen(t) })
            tiles.add(T("\uD83D\uDCD6", "Add to reading list") {
                store.addReading(t.title, t.url)
                toast("Added to reading list")
            })
            tiles.add(T("\uD83D\uDCBE", "Save offline") { saveOffline(t) })
            tiles.add(T("\uD83D\uDDA8", "Save as PDF") { saveAsPdf(t) })
            tiles.add(T("\uD83C\uDF10", "Translate") { translatePage(t) })
            tiles.add(T("\uD83C\uDFB5", "Lyrics") { lyricsFor(t) })
            tiles.add(T("\uD83C\uDF9E", "Download video") { downloadVideo(t) })
            tiles.add(T("Aa", "Text size ${store.textZoom(host)}%") { cycleTextSize(t) })
            val shieldHere = !store.siteShieldOff(host)
            tiles.add(T("\uD83D\uDEE1", if (shieldHere) "Shield on here" else "Shield off here", shieldHere) { toggleSiteShield(t) })
            tileGrid(col, d, tiles)
        }
        col.addView(note("Modes"))
        tileGrid(col, d, listOf(
            T("\uD83C\uDF19", "Dark sites", store.darkSites) { toggleDark() },
            T("\uD83C\uDF43", "Lite mode", store.lite) { toggleLite() },
            T("\u2699", "Settings") { showSettings() }
        ))
        d.show()
    }

    private fun showTabs() {
        val col = column()
        val d = sheet(col)
        var filter = ""
        fun render() {
            col.removeAllViews()
            col.addView(heading("Tabs (${tabs.size})"))
            if (tabs.size > 4) {
                val q = Dlg.input(this, filter, "Search tabs")
                q.setSelectAllOnFocus(false)
                q.addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        filter = s?.toString() ?: ""
                    }
                })
                q.imeOptions = EditorInfo.IME_ACTION_SEARCH
                q.setOnEditorActionListener { _, _, _ ->
                    render()
                    true
                }
                col.addView(q, lp(MATCH, dp(44)).also { it.topMargin = dp(6) })
            }
            val shown = tabs.toList()
                .filter { filter.isBlank() || it.title.contains(filter, true) || it.url.contains(filter, true) }
                .sortedByDescending { it.pinned }
            for (t in shown) {
                val row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.background = Ui.roundedBg(this, Ui.CARD, 14, if (t === current) Ui.GOLD else Ui.LINE)
                row.setPadding(dp(12), dp(8), dp(6), dp(8))
                row.isClickable = true
                row.setOnClickListener {
                    d.dismiss()
                    if (t.isPrivate && t !== current) requirePin { switchTo(t) } else switchTo(t)
                }
                row.setOnLongClickListener {
                    t.pinned = !t.pinned
                    toast(if (t.pinned) "Tab pinned" else "Tab unpinned")
                    render()
                    true
                }
                val texts = LinearLayout(this)
                texts.orientation = LinearLayout.VERTICAL
                val title = TextView(this)
                title.text = (if (t.pinned) "\uD83D\uDCCC " else "") + (if (t.isPrivate) "[private] " else "") +
                    (if (t.url.isEmpty()) "Home" else t.title)
                title.setTextColor(if (t === current) Ui.GOLD else Ui.TEXT)
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                title.maxLines = 1
                title.ellipsize = TextUtils.TruncateAt.END
                texts.addView(title)
                val sub = TextView(this)
                sub.text = if (t.url.isEmpty()) "New tab" else (hostOf(t.url) ?: t.url)
                sub.setTextColor(Ui.MUTED)
                sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                sub.maxLines = 1
                texts.addView(sub)
                row.addView(texts, lp(0, WRAP).also { it.weight = 1f })
                row.addView(Ui.button(this, "\u2715", sizeSp = 14f, compact = true, radius = 10) {
                    val last = tabs.size == 1
                    d.dismiss()
                    closeTab(t)
                    if (!last) showTabs()
                }, lp(dp(42), dp(42)))
                col.addView(row, lp(MATCH, WRAP).also { it.topMargin = dp(8) })
            }
            col.addView(note("Long-press a tab to pin it."))
            addBtn(col, d, "+  New tab", true) { newTab(false, null) }
            addBtn(col, d, "New private tab") { newPrivateTab() }
            addBtn(col, d, "Recently closed") { showClosed() }
            addBtn(col, d, "Close all tabs") { closeAllTabs() }
        }
        render()
        d.show()
    }

    private fun showClosed() {
        val col = column()
        val d = sheet(col)
        col.addView(heading("Recently closed"))
        if (closedTabs.isEmpty()) col.addView(note("Nothing closed yet."))
        for (e in closedTabs.toList()) {
            addBtn(col, d, (if (e.title.isBlank()) e.url else e.title).take(50)) {
                closedTabs.remove(e)
                newTab(false, e.url)
            }
        }
        d.show()
    }

    private fun showAccount() {
        val col = column()
        val d = sheet(col)
        val photo = if (store.photoFile.exists()) BitmapFactory.decodeFile(store.photoFile.path) else null
        val av = ImageView(this)
        av.setImageBitmap(Ui.avatarBitmap(store.userName.ifBlank { "S" }, photo, dp(96)))
        val al = lp(dp(96), dp(96))
        al.gravity = Gravity.CENTER_HORIZONTAL
        col.addView(av, al)
        val name = TextView(this)
        name.text = store.userName.ifBlank { "Your name" }
        name.setTextColor(Ui.TEXT)
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        name.typeface = Typeface.DEFAULT_BOLD
        name.gravity = Gravity.CENTER
        name.setPadding(0, dp(8), 0, dp(4))
        col.addView(name, lp(MATCH, WRAP))
        val ram = note(ramText())
        ram.gravity = Gravity.CENTER
        col.addView(ram, lp(MATCH, WRAP))
        addBtn(col, d, "Change photo", true) { pickImage(REQ_PHOTO) }
        addBtn(col, d, "Edit name") {
            askText("Your name", store.userName) { v ->
                store.userName = v
                refreshAvatar()
                home.bindHello()
            }
        }
        addBtn(col, d, "Settings") { showSettings() }
        addBtn(col, d, "Free memory") {
            freeMemory()
            showAccount()
        }
        d.show()
    }

    private fun pickImage(req: Int) {
        val i = Intent(Intent.ACTION_GET_CONTENT)
        i.type = "image/*"
        i.addCategory(Intent.CATEGORY_OPENABLE)
        try {
            startActivityForResult(i, req)
        } catch (e: Exception) {
            toast("No gallery app found")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_FILE -> {
                fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data))
                fileCallback = null
            }
            REQ_QR -> {
                val text = data?.getStringExtra("text")
                if (resultCode == RESULT_OK && !text.isNullOrBlank()) {
                    newTab(false, text)
                    toast("Opened from QR code")
                }
            }
            REQ_VOICE -> {
                val list = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                val said = list?.firstOrNull()
                if (resultCode == RESULT_OK && !said.isNullOrBlank()) go(said)
            }
            REQ_PHOTO -> {
                if (resultCode != RESULT_OK) return
                val uri = data?.data ?: return
                Thread {
                    try {
                        val bmp = decodeScaled(uri, 512) ?: return@Thread
                        val side = minOf(bmp.width, bmp.height)
                        val sq = Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side)
                        val out = Bitmap.createScaledBitmap(sq, 256, 256, true)
                        FileOutputStream(store.photoFile).use { out.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                        runOnUiThread {
                            refreshAvatar()
                            home.bindHello()
                            toast("Photo updated")
                        }
                    } catch (e: Exception) {
                        runOnUiThread { toast("Couldn't use that photo") }
                    }
                }.start()
            }
            REQ_BG -> {
                if (resultCode != RESULT_OK) return
                val uri = data?.data ?: return
                Thread {
                    try {
                        val dm = resources.displayMetrics
                        val bmp = decodeScaled(uri, 720) ?: return@Thread
                        // crop to the screen shape, then blur once and keep that file
                        val ratio = dm.widthPixels.toFloat() / dm.heightPixels
                        var w = bmp.width
                        var h = (w / ratio).toInt()
                        if (h > bmp.height) {
                            h = bmp.height
                            w = (h * ratio).toInt()
                        }
                        val crop = Bitmap.createBitmap(bmp, (bmp.width - w) / 2, (bmp.height - h) / 2, w, h)
                        val avg = Ui.averageColor(crop)
                        val soft = Ui.blurred(crop, 10)
                        FileOutputStream(store.bgFile).use { soft.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                        store.bgPhoto = true
                        store.accentRgb = avg
                        store.accent = -1
                        runOnUiThread {
                            toast("Background set. Colours now match it.")
                            recreate()
                        }
                    } catch (e: Exception) {
                        runOnUiThread { toast("Couldn't use that photo") }
                    }
                }.start()
            }
        }
    }

    private fun decodeScaled(uri: Uri, minSide: Int): Bitmap? {
        val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        val o = BitmapFactory.Options()
        o.inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var s = 1
        while (o.outWidth / (s * 2) >= minSide && o.outHeight / (s * 2) >= minSide) s *= 2
        val o2 = BitmapFactory.Options()
        o2.inSampleSize = s
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o2)
    }

    private fun showEntries(title: String, load: () -> List<Entry>, remove: (Entry) -> Unit, clear: (() -> Unit)?) {
        val col = column()
        val d = sheet(col)
        fun render() {
            col.removeAllViews()
            col.addView(heading(title))
            val list = load()
            if (list.isEmpty()) col.addView(note("Nothing here yet."))
            for (e in list.take(100)) {
                col.addView(entryRow(e, d, remove, { render() }), lp(MATCH, WRAP).also { it.topMargin = dp(8) })
            }
            if (clear != null && list.isNotEmpty()) {
                col.addView(Ui.button(this, "Clear all") {
                    clear()
                    render()
                }, lp(MATCH, dp(50)).also { it.topMargin = dp(12) })
            }
        }
        render()
        d.show()
    }

    private fun entryRow(e: Entry, d: Dialog, remove: (Entry) -> Unit, rerender: () -> Unit, extraBtn: View? = null): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.background = Ui.cardBg(this, 12)
        row.setPadding(dp(12), dp(6), dp(6), dp(6))
        row.isClickable = true
        row.setOnClickListener {
            d.dismiss()
            go(e.url)
        }
        val texts = LinearLayout(this)
        texts.orientation = LinearLayout.VERTICAL
        val t1 = TextView(this)
        t1.text = if (e.title.isBlank()) e.url else e.title
        t1.setTextColor(Ui.TEXT)
        t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        t1.maxLines = 1
        t1.ellipsize = TextUtils.TruncateAt.END
        texts.addView(t1)
        val t2 = TextView(this)
        t2.text = e.url
        t2.setTextColor(Ui.MUTED)
        t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        t2.maxLines = 1
        t2.ellipsize = TextUtils.TruncateAt.END
        texts.addView(t2)
        row.addView(texts, lp(0, WRAP).also { it.weight = 1f })
        if (extraBtn != null) row.addView(extraBtn, lp(dp(38), dp(38)).also { it.rightMargin = dp(4) })
        row.addView(Ui.button(this, "\u2715", sizeSp = 13f, compact = true, radius = 8) {
            remove(e)
            rerender()
        }, lp(dp(38), dp(38)))
        return row
    }

    private fun showBookmarks() {
        val col = column()
        val d = sheet(col)
        fun render() {
            col.removeAllViews()
            col.addView(heading("Bookmarks"))
            val list = store.bookmarks()
            if (list.isEmpty()) col.addView(note("Nothing here yet."))
            val folders = list.map { it.tag }.distinct().sortedBy { it.lowercase() }
            for (f in folders) {
                if (folders.size > 1 || f.isNotEmpty()) col.addView(note(if (f.isEmpty()) "No folder" else "\uD83D\uDCC1  $f"))
                for (e in list.filter { it.tag == f }.take(100)) {
                    val folderBtn = Ui.button(this, "\uD83D\uDCC1", sizeSp = 13f, compact = true, radius = 8) {
                        d.dismiss()
                        askText("Folder name (empty = none)", e.tag) { v ->
                            store.setBookmarkFolder(e.url, v)
                            showBookmarks()
                        }
                    }
                    col.addView(entryRow(e, d, { store.removeBookmark(it) }, { render() }, folderBtn), lp(MATCH, WRAP).also { it.topMargin = dp(8) })
                }
            }
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.addView(Ui.button(this, "Export backup") {
                ensureStorage {
                    try {
                        val f = backupFile()
                        f.writeText(store.exportBookmarks())
                        toast("Saved: " + f.path)
                    } catch (e: Exception) {
                        toast("Couldn't write the backup")
                    }
                }
            }, lp(0, dp(50)).also {
                it.weight = 1f
                it.rightMargin = dp(4)
            })
            row.addView(Ui.button(this, "Import backup") {
                ensureStorage {
                    try {
                        val f = backupFile()
                        if (!f.exists()) {
                            toast("No backup file at " + f.path)
                        } else {
                            val n = store.importBookmarks(f.readText())
                            toast("$n bookmarks added")
                            render()
                        }
                    } catch (e: Exception) {
                        toast("Couldn't read the backup")
                    }
                }
            }, lp(0, dp(50)).also {
                it.weight = 1f
                it.leftMargin = dp(4)
            })
            col.addView(row, lp(MATCH, WRAP).also { it.topMargin = dp(12) })
        }
        render()
        d.show()
    }

    private fun backupFile(): File {
        val granted = checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        val dir = if (granted) Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        else (getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir)
        dir.mkdirs()
        return File(dir, "Sandy-bookmarks.json")
    }

    private fun showHistory() {
        showEntries("History", { store.history() }, { store.removeHistory(it) }, { store.clearHistory() })
    }

    private fun showReading() {
        val col = column()
        val d = sheet(col)
        fun render() {
            col.removeAllViews()
            col.addView(heading("Reading list"))
            val list = store.readingList()
            if (list.isEmpty()) col.addView(note("Nothing saved. Use \"Add to reading list\" in the menu."))
            for (e in list) col.addView(entryRow(e, d, { store.removeReading(it) }, { render() }), lp(MATCH, WRAP).also { it.topMargin = dp(8) })
            col.addView(note("Saved pages (work without internet)"))
            val off = store.offlinePages()
            if (off.isEmpty()) col.addView(note("None yet."))
            for (e in off) {
                val row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.background = Ui.cardBg(this, 12)
                row.setPadding(dp(12), dp(10), dp(6), dp(10))
                row.isClickable = true
                row.setOnClickListener {
                    d.dismiss()
                    openOffline(e)
                }
                val tv = TextView(this)
                tv.text = "\uD83D\uDCBE  " + e.title
                tv.setTextColor(Ui.TEXT)
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                tv.maxLines = 2
                row.addView(tv, lp(0, WRAP).also { it.weight = 1f })
                row.addView(Ui.button(this, "\u2715", sizeSp = 13f, compact = true, radius = 8) {
                    store.removeOffline(e)
                    render()
                }, lp(dp(38), dp(38)))
                col.addView(row, lp(MATCH, WRAP).also { it.topMargin = dp(8) })
            }
        }
        render()
        d.show()
    }

    private fun showNotes() {
        val col = column()
        val d = sheet(col)
        fun render() {
            col.removeAllViews()
            col.addView(heading("Quick notes"))
            val input = Dlg.input(this, "", "Write a note")
            col.addView(input, lp(MATCH, dp(48)).also { it.topMargin = dp(8) })
            col.addView(Ui.button(this, "Add note", true) {
                val v = input.text.toString().trim()
                if (v.isNotEmpty()) {
                    store.addNote(v)
                    render()
                }
            }, lp(MATCH, dp(50)).also { it.topMargin = dp(8) })
            for (e in store.notes()) {
                val row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.background = Ui.cardBg(this, 12)
                row.setPadding(dp(12), dp(8), dp(6), dp(8))
                row.isClickable = true
                row.setOnClickListener {
                    copyText("note", e.title)
                    toast("Note copied")
                }
                val tv = TextView(this)
                tv.text = e.title
                tv.setTextColor(Ui.TEXT)
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                row.addView(tv, lp(0, WRAP).also { it.weight = 1f })
                row.addView(Ui.button(this, "\u2715", sizeSp = 13f, compact = true, radius = 8) {
                    store.removeNote(e)
                    render()
                }, lp(dp(38), dp(38)))
                col.addView(row, lp(MATCH, WRAP).also { it.topMargin = dp(8) })
            }
            col.addView(note("Tap a note to copy it."))
        }
        render()
        d.show()
    }

    private fun showPrivacyReport() {
        syncStats()
        val col = column()
        val d = sheet(col)
        col.addView(heading("Privacy report"))
        fun line(big: String, small: String) {
            val b = TextView(this)
            b.text = big
            b.setTextColor(Ui.GOLD)
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            b.typeface = Typeface.DEFAULT_BOLD
            b.setPadding(dp(4), dp(10), 0, 0)
            col.addView(b)
            col.addView(note(small))
        }
        line(store.statBlocked().toString(), "ads, trackers and risky requests blocked (all time). This session: ${Shield.blockedThisSession}")
        line(Downloader.fmtSize(store.statBytes()), "internet data used by Sandy (all time)")
        line(Shield.listSize().toString(), "sites on the block list (built in + daily update)")
        col.addView(note("Sandy also upgrades http to https, hides cookie banners, blocks pop-ups and warns about bad certificates. The per-site Shield switch is in the menu."))
        addBtn(col, d, "Update block list now") {
            Shield.refresh(this, true)
            toast("Updating in the background")
        }
        addBtn(col, d, "Reset counters") { store.resetStats() }
        d.show()
    }

    private fun showSettings() {
        val col = column()
        val d = sheet(col)
        fun toggle(label: String, on: Boolean, change: () -> Unit, rerender: () -> Unit) {
            col.addView(Ui.button(this, label + ": " + (if (on) "ON" else "OFF"), on) {
                change()
                rerender()
            }, lp(MATCH, dp(50)).also { it.topMargin = dp(8) })
        }
        fun render() {
            col.removeAllViews()
            col.addView(heading("Settings"))
            col.addView(note("Search engine"))
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            for ((key, label) in listOf("google" to "Google", "ddg" to "DuckDuckGo", "brave" to "Brave")) {
                val bl = lp(0, dp(48))
                bl.weight = 1f
                bl.leftMargin = dp(3)
                bl.rightMargin = dp(3)
                row.addView(Ui.button(this, label, store.engine == key, 13f) {
                    store.engine = key
                    render()
                }, bl)
            }
            col.addView(row, lp(MATCH, WRAP))

            col.addView(note("Look"))
            toggle("Glass effects", store.glass, {
                store.glass = !store.glass
                d.dismiss()
                recreate()
            }, { render() })
            col.addView(note("Colour theme"))
            val colours = LinearLayout(this)
            colours.orientation = LinearLayout.HORIZONTAL
            for (i in Ui.accents.indices) {
                val a = Ui.accents[i]
                val chip = TextView(this)
                chip.text = if (store.accent == i) "\u2713" else ""
                chip.gravity = Gravity.CENTER
                chip.setTextColor(Color.BLACK)
                chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                val g = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.parseColor(a.first.second), Color.parseColor(a.first.third)))
                g.shape = GradientDrawable.OVAL
                chip.background = g
                chip.setOnClickListener {
                    store.accent = i
                    d.dismiss()
                    recreate()
                }
                colours.addView(chip, lp(0, dp(44)).also {
                    it.weight = 1f
                    it.setMargins(dp(3), 0, dp(3), 0)
                })
            }
            col.addView(colours, lp(MATCH, WRAP))
            col.addView(Ui.button(this, "Choose background photo", store.bgPhoto) {
                d.dismiss()
                pickImage(REQ_BG)
            }, lp(MATCH, dp(50)).also { it.topMargin = dp(8) })
            if (store.bgPhoto) {
                col.addView(Ui.button(this, "Remove background photo") {
                    store.bgPhoto = false
                    if (store.accent < 0) store.accent = 0
                    store.bgFile.delete()
                    d.dismiss()
                    recreate()
                }, lp(MATCH, dp(50)).also { it.topMargin = dp(8) })
            }
            toggle("Hide bars while scrolling", store.autoHide, {
                store.autoHide = !store.autoHide
                showBars()
            }, { render() })
            toggle("Address bar at bottom", store.addrBottom, {
                store.addrBottom = !store.addrBottom
                layoutBars()
            }, { render() })

            col.addView(note("Security and privacy"))
            toggle("Shield (ads and trackers)", store.shield, { store.shield = !store.shield }, { render() })
            toggle("Upgrade http to https", store.httpsUpgrade, { store.httpsUpgrade = !store.httpsUpgrade }, { render() })
            toggle("Block pop-ups and sneaky redirects", store.blockPopups, { store.blockPopups = !store.blockPopups }, { render() })
            toggle("Hide cookie banners", store.hideCookie, { store.hideCookie = !store.hideCookie }, { render() })
            toggle("Clear data when Sandy closes", store.clearOnExit, { store.clearOnExit = !store.clearOnExit }, { render() })
            col.addView(Ui.button(this, if (store.pin.isEmpty()) "Set PIN for private tabs" else "Change or remove PIN") {
                d.dismiss()
                Dlg.askPin(this, "New PIN (empty removes it)") { v ->
                    store.pin = v
                    toast(if (v.isEmpty()) "PIN removed" else "PIN set")
                }
            }, lp(MATCH, dp(50)).also { it.topMargin = dp(8) })
            col.addView(Ui.button(this, "Clear browsing data now") {
                d.dismiss()
                Dlg.confirm(this, "Clear browsing data?", "This removes history, cookies, saved site data and the cache.", "Clear") {
                    clearBrowsingData()
                    toast("Cleared")
                }
            }, lp(MATCH, dp(50)).also { it.topMargin = dp(8) })
            col.addView(Ui.button(this, "Privacy report") {
                d.dismiss()
                showPrivacyReport()
            }, lp(MATCH, dp(50)).also { it.topMargin = dp(8) })

            col.addView(note("Browsing"))
            toggle("Dark mode for sites", store.darkSites, { store.darkSites = !store.darkSites }, { render() })
            toggle("Lite mode (images off)", store.lite, { toggleLite() }, { render() })

            col.addView(note("Alerts"))
            toggle("Sinhala breaking news", store.alertsNews, {
                store.alertsNews = !store.alertsNews
                Alerts.schedule(this)
            }, { render() })
            toggle("New releases from my artists", store.alertsReleases, {
                store.alertsReleases = !store.alertsReleases
                Alerts.schedule(this)
            }, { render() })
            col.addView(Ui.button(this, "Favourite artists" + (if (store.artists.isBlank()) "" else ": " + store.artists.take(24))) {
                d.dismiss()
                askText("Artists, separated by commas", store.artists) { v -> store.artists = v }
            }, lp(MATCH, dp(50)).also { it.topMargin = dp(8) })

            col.addView(note("Home page sources"))
            col.addView(Ui.button(this, "Add news / channel source") {
                d.dismiss()
                addSourceFlow()
            }, lp(MATCH, dp(50)).also { it.topMargin = dp(4) })
            col.addView(Ui.button(this, "Manage sources") {
                d.dismiss()
                showSources()
            }, lp(MATCH, dp(50)).also { it.topMargin = dp(8) })

            col.addView(note("About"))
            col.addView(Ui.button(this, "Check for updates (v" + Updater.versionName(this) + ")") {
                d.dismiss()
                Updater.check(this, true)
            }, lp(MATCH, dp(50)).also { it.topMargin = dp(4) })
            col.addView(Ui.button(this, "Diagnostics") {
                d.dismiss()
                showDiagnostics()
            }, lp(MATCH, dp(50)).also { it.topMargin = dp(8) })
        }
        render()
        d.show()
    }

    private fun addSourceFlow() {
        askText("RSS link, YouTube link or channel name", "") { v ->
            if (v.isBlank()) return@askText
            val col = column()
            val d = sheet(col)
            col.addView(heading("Add to which section?"))
            for (i in Feeds.sectionNames.indices) {
                addBtn(col, d, Feeds.sectionNames[i]) {
                    val isRss = v.startsWith("http") && !v.contains("youtube.com") && !v.contains("youtu.be")
                    val label = if (isRss) (Uri.parse(v).host ?: v).removePrefix("www.")
                    else v.substringAfterLast("/").removePrefix("@").ifBlank { v }
                    val list = store.sources()
                    list.add(Source(i, if (isRss) "rss" else "yt", v, label))
                    store.saveSources(list)
                    store.invalidate(i)
                    toast("Added")
                }
            }
            d.show()
        }
    }

    private fun showSources() {
        val col = column()
        val d = sheet(col)
        fun render() {
            col.removeAllViews()
            col.addView(heading("Sources"))
            val list = store.sources()
            for (s in list) {
                val row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.background = Ui.cardBg(this, 12)
                row.setPadding(dp(12), dp(6), dp(6), dp(6))
                val tv = TextView(this)
                tv.text = s.name.ifBlank { s.value } + "  \u00B7  " + Feeds.sectionNames[s.section.coerceIn(0, 2)]
                tv.setTextColor(Ui.TEXT)
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                tv.maxLines = 1
                tv.ellipsize = TextUtils.TruncateAt.END
                row.addView(tv, lp(0, WRAP).also { it.weight = 1f })
                row.addView(Ui.button(this, "\u2715", sizeSp = 13f, compact = true, radius = 8) {
                    val l2 = store.sources()
                    l2.remove(s)
                    store.saveSources(l2)
                    store.invalidate(s.section)
                    render()
                }, lp(dp(38), dp(38)))
                col.addView(row, lp(MATCH, WRAP).also { it.topMargin = dp(8) })
            }
            col.addView(Ui.button(this, "Reset to defaults") {
                store.resetSources()
                for (i in 0 until 3) store.invalidate(i)
                render()
            }, lp(MATCH, dp(50)).also { it.topMargin = dp(12) })
        }
        render()
        d.show()
    }
}
