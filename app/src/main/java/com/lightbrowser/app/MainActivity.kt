package com.lightbrowser.app

import android.app.Activity
import android.app.ActivityManager
import android.app.Dialog
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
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
import java.io.ByteArrayInputStream
import java.io.FileOutputStream

class MainActivity : Activity() {

    companion object {
        private const val REQ_PHOTO = 7
        private const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        private const val DARK_JS =
            "(function(){if(document.getElementById('sandy-dark'))return;" +
                "var s=document.createElement('style');s.id='sandy-dark';" +
                "s.textContent='html{filter:invert(1) hue-rotate(180deg)!important;background:#fff!important}" +
                "img,video,picture,canvas{filter:invert(1) hue-rotate(180deg)!important}';" +
                "(document.head||document.documentElement).appendChild(s);})();"
    }

    private lateinit var store: Store
    private lateinit var home: HomeView
    private val tabs = mutableListOf<Tab>()
    private var current: Tab? = null

    private lateinit var rootView: LinearLayout
    private lateinit var container: FrameLayout
    private lateinit var progress: ProgressBar
    private lateinit var topBar: LinearLayout
    private lateinit var urlBox: EditText
    private lateinit var tabBtn: TextView
    private lateinit var avatarView: ImageView
    private lateinit var findBar: LinearLayout
    private lateinit var findInput: EditText
    private lateinit var findCount: TextView

    private val handler = Handler(Looper.getMainLooper())
    private var defaultUa = ""
    private var customView: View? = null
    private var customCb: WebChromeClient.CustomViewCallback? = null

    private val sleepAfterMs = 5 * 60_000L
    private val unloadAfterMs = 30 * 60_000L

    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        Images.init(this)
        defaultUa = WebSettings.getDefaultUserAgent(this)
        buildUi()
        home = HomeView(this, store, { url -> go(url) }, { focusUrl() })
        restoreSession()
        val data = intent?.data?.toString()
        if (data != null) newTab(false, data)
        handler.postDelayed(sleepRunner, 60_000L)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        val data = intent?.data?.toString()
        if (data != null) newTab(false, data)
    }

    override fun onPause() {
        current?.web?.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        current?.web?.onResume()
    }

    override fun onStop() {
        saveSession()
        super.onStop()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= 10) {
            for (t in tabs) if (t !== current) unload(t)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        container.removeAllViews()
        for (t in tabs) t.web?.destroy()
        super.onDestroy()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (customView != null) {
            hideCustom()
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
        super.onBackPressed()
    }

    // ---------------------------------------------------------------- UI building

    private fun dp(v: Int): Int = Ui.dp(this, v)

    private fun lp(w: Int, h: Int): LinearLayout.LayoutParams = LinearLayout.LayoutParams(w, h)

    private fun buildUi() {
        rootView = LinearLayout(this)
        rootView.orientation = LinearLayout.VERTICAL
        rootView.setBackgroundColor(Ui.BG)
        rootView.isFocusableInTouchMode = true

        // top bar: profile, address, tabs, menu
        topBar = LinearLayout(this)
        topBar.orientation = LinearLayout.HORIZONTAL
        topBar.gravity = Gravity.CENTER_VERTICAL
        topBar.setBackgroundColor(Ui.PANEL)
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
        rootView.addView(topBar, lp(MATCH, WRAP))

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progress.max = 100
        progress.visibility = View.GONE
        progress.progressTintList = ColorStateList.valueOf(Ui.GOLD)
        rootView.addView(progress, lp(MATCH, dp(3)))

        // find-in-page bar
        findBar = LinearLayout(this)
        findBar.orientation = LinearLayout.HORIZONTAL
        findBar.gravity = Gravity.CENTER_VERTICAL
        findBar.setBackgroundColor(Ui.PANEL)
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
        rootView.addView(findBar, lp(MATCH, WRAP))

        container = FrameLayout(this)
        container.setBackgroundColor(Ui.BG)
        rootView.addView(container, lp(MATCH, 0).also { it.weight = 1f })
        setContentView(rootView)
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
        urlBox.requestFocus()
        showKeyboardOn(urlBox)
    }

    private fun updateTabCount() {
        tabBtn.text = tabs.size.toString()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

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
            list.add(Entry(t.title, t.url))
        }
        store.saveSession(list, idx)
    }

    private fun newTab(priv: Boolean, url: String?) {
        val t = Tab(priv)
        tabs.add(t)
        switchTo(t)
        if (!url.isNullOrBlank()) go(url)
    }

    private fun switchTo(t: Tab) {
        current?.lastActive = System.currentTimeMillis()
        current = t
        t.lastActive = System.currentTimeMillis()
        findBar.visibility = View.GONE
        showTab(t)
        topBar.setBackgroundColor(if (t.isPrivate) Color.parseColor("#1D1430") else Ui.PANEL)
        urlBox.setText(t.url)
        progress.visibility = View.GONE
        updateTabCount()
    }

    private fun showTab(t: Tab) {
        container.removeAllViews()
        if (t.url.isEmpty() && t.web == null) {
            container.addView(home, FrameLayout.LayoutParams(MATCH, MATCH))
            home.onShown()
        } else {
            val w = ensureWeb(t)
            if (t.paused) {
                w.onResume()
                t.paused = false
            }
            container.addView(w, FrameLayout.LayoutParams(MATCH, MATCH))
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
            showTab(t)
            urlBox.setText("")
            progress.visibility = View.GONE
        }
    }

    private fun closeTab(t: Tab) {
        val idx = tabs.indexOf(t)
        if (idx < 0) return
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
        val target = Shield.cleanUrl(Shield.toUrl(input, store.searchTemplate))
        val w = ensureWeb(t)
        t.url = target
        showTab(t)
        urlBox.setText(target)
        w.loadUrl(target, mapOf("Sec-GPC" to "1"))
    }

    private fun applyUa(w: WebView, t: Tab) {
        w.settings.userAgentString = if (t.desktop) DESKTOP_UA else defaultUa
    }

    private fun ensureWeb(t: Tab): WebView {
        t.web?.let { return it }
        val w = WebView(this)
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
        s.setGeolocationEnabled(false)
        if (t.isPrivate) s.cacheMode = WebSettings.LOAD_NO_CACHE
        applyUa(w, t)
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, false)

        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url ?: return false
                val scheme = u.scheme ?: return false
                if (scheme == "http" || scheme == "https") {
                    if (request.isForMainFrame) {
                        val str = u.toString()
                        val cleaned = Shield.cleanUrl(str)
                        if (cleaned != str) {
                            view?.loadUrl(cleaned)
                            return true
                        }
                    }
                    return false
                }
                if (scheme == "about" || scheme == "data" || scheme == "blob" || scheme == "javascript") return false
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
                if (t === current && !urlBox.hasFocus()) urlBox.setText(url)
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                if (store.darkSites) view?.evaluateJavascript(DARK_JS, null)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (url != null) t.url = url
                val title = view?.title
                if (!title.isNullOrBlank()) t.title = title
                if (store.darkSites) view?.evaluateJavascript(DARK_JS, null)
                if (!t.isPrivate && url != null && url.startsWith("http")) store.addHistory(t.title, url)
                if (t === current) progress.visibility = View.GONE
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                if (!store.shield || request == null || request.isForMainFrame) return null
                val host = request.url.host ?: return null
                val pageHost = try {
                    Uri.parse(t.url).host
                } catch (e: Exception) {
                    null
                }
                if (Shield.isBlocked(host) && !Shield.sameSite(host, pageHost)) {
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
        }

        w.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            try {
                val req = DownloadManager.Request(Uri.parse(url))
                if (!mimeType.isNullOrBlank()) req.setMimeType(mimeType)
                if (!userAgent.isNullOrBlank()) req.addRequestHeader("User-Agent", userAgent)
                CookieManager.getInstance().getCookie(url)?.let { req.addRequestHeader("Cookie", it) }
                req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                req.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS,
                    URLUtil.guessFileName(url, contentDisposition, mimeType)
                )
                val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
                dm.enqueue(req)
                toast("Downloading...")
            } catch (e: Exception) {
                toast("Download failed")
            }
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

    // ---------------------------------------------------------------- find in page / toggles

    private fun showFind() {
        val w = current?.web ?: return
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

    private fun copyLink(t: Tab) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("url", t.url))
        toast("Link copied")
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

    private fun column(): LinearLayout {
        val c = LinearLayout(this)
        c.orientation = LinearLayout.VERTICAL
        c.setPadding(dp(16), dp(16), dp(16), dp(16))
        return c
    }

    private fun sheet(content: View): Dialog {
        val d = Dialog(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
        val sv = ScrollView(this)
        sv.background = Ui.roundedBg(this, Ui.PANEL, 20, Color.parseColor("#3A2F18"))
        sv.addView(content)
        d.setContentView(sv)
        val win = d.window
        if (win != null) {
            win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            win.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        return d
    }

    private fun heading(text: String): TextView {
        val t = TextView(this)
        t.text = text
        t.setTextColor(Ui.GOLD)
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        t.typeface = Typeface.DEFAULT_BOLD
        t.setPadding(dp(4), 0, 0, dp(4))
        return t
    }

    private fun note(text: String): TextView {
        val t = TextView(this)
        t.text = text
        t.setTextColor(Ui.MUTED)
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        t.setPadding(dp(4), dp(10), dp(4), dp(4))
        return t
    }

    private fun addBtn(col: LinearLayout, d: Dialog, label: String, gold: Boolean = false, action: () -> Unit) {
        val b = Ui.button(this, label, gold) {
            d.dismiss()
            action()
        }
        val l = lp(MATCH, dp(52))
        l.topMargin = dp(8)
        col.addView(b, l)
    }

    private fun askText(title: String, initial: String, onOk: (String) -> Unit) {
        val col = column()
        val d = sheet(col)
        col.addView(heading(title))
        val input = EditText(this)
        input.setText(initial)
        input.setTextColor(Ui.TEXT)
        input.setHintTextColor(Ui.MUTED)
        input.isSingleLine = true
        input.setSelectAllOnFocus(true)
        input.setPadding(dp(14), 0, dp(14), 0)
        input.background = Ui.roundedBg(this, Ui.FIELD, 14, Ui.GOLD_DARK)
        val il = lp(MATCH, dp(48))
        il.topMargin = dp(10)
        col.addView(input, il)
        addBtn(col, d, "Save", true) { onOk(input.text.toString().trim()) }
        d.show()
    }

    // ---------------------------------------------------------------- dialogs

    private fun showMenu() {
        val t = current ?: return
        val col = column()
        val d = sheet(col)
        col.addView(heading("Menu"))
        addBtn(col, d, "+  New tab") { newTab(false, null) }
        addBtn(col, d, "New private tab") { newTab(true, null) }
        if (t.url.isNotEmpty()) {
            val marked = store.isBookmarked(t.url)
            addBtn(col, d, if (marked) "\u2605  Remove bookmark" else "\u2606  Add bookmark") { toggleBookmark(t) }
            addBtn(col, d, "Find in page") { showFind() }
            addBtn(col, d, if (t.desktop) "Desktop site: ON" else "Desktop site: OFF") { toggleDesktop(t) }
            addBtn(col, d, "Reload") { t.web?.reload() }
            addBtn(col, d, "Copy link") { copyLink(t) }
        }
        addBtn(col, d, if (store.darkSites) "Dark mode for sites: ON" else "Dark mode for sites: OFF") { toggleDark() }
        addBtn(col, d, "Bookmarks") { showBookmarks() }
        addBtn(col, d, "History") { showHistory() }
        d.show()
    }

    private fun showTabs() {
        val col = column()
        val d = sheet(col)
        col.addView(heading("Tabs (${tabs.size})"))
        for (t in tabs.toList()) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.background = Ui.roundedBg(this, Ui.CARD, 14, if (t === current) Ui.GOLD else Ui.LINE)
            row.setPadding(dp(12), dp(8), dp(6), dp(8))
            row.isClickable = true
            row.setOnClickListener {
                d.dismiss()
                switchTo(t)
            }
            val texts = LinearLayout(this)
            texts.orientation = LinearLayout.VERTICAL
            val title = TextView(this)
            title.text = (if (t.isPrivate) "[private] " else "") + (if (t.url.isEmpty()) "Home" else t.title)
            title.setTextColor(if (t === current) Ui.GOLD else Ui.TEXT)
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            title.maxLines = 1
            title.ellipsize = TextUtils.TruncateAt.END
            texts.addView(title)
            val sub = TextView(this)
            sub.text = if (t.url.isEmpty()) "New tab" else (Uri.parse(t.url).host ?: t.url)
            sub.setTextColor(Ui.MUTED)
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            sub.maxLines = 1
            texts.addView(sub)
            val tl = lp(0, WRAP)
            tl.weight = 1f
            row.addView(texts, tl)
            row.addView(Ui.button(this, "\u2715", sizeSp = 14f, compact = true, radius = 10) {
                val last = tabs.size == 1
                d.dismiss()
                closeTab(t)
                if (!last) showTabs()
            }, lp(dp(42), dp(42)))
            val rl = lp(MATCH, WRAP)
            rl.topMargin = dp(8)
            col.addView(row, rl)
        }
        addBtn(col, d, "+  New tab", true) { newTab(false, null) }
        addBtn(col, d, "New private tab") { newTab(true, null) }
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
        addBtn(col, d, "Change photo", true) { pickPhoto() }
        addBtn(col, d, "Edit name") {
            askText("Your name", store.userName) { v ->
                store.userName = v
                refreshAvatar()
                home.bindHello()
            }
        }
        addBtn(col, d, "Bookmarks") { showBookmarks() }
        addBtn(col, d, "History") { showHistory() }
        addBtn(col, d, "Settings") { showSettings() }
        addBtn(col, d, "Free memory") {
            freeMemory()
            showAccount()
        }
        d.show()
    }

    private fun pickPhoto() {
        val i = Intent(Intent.ACTION_GET_CONTENT)
        i.type = "image/*"
        i.addCategory(Intent.CATEGORY_OPENABLE)
        try {
            startActivityForResult(i, REQ_PHOTO)
        } catch (e: Exception) {
            toast("No gallery app found")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PHOTO || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        Thread {
            try {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@Thread
                val o = BitmapFactory.Options()
                o.inJustDecodeBounds = true
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                var s = 1
                while (o.outWidth / (s * 2) >= 512 && o.outHeight / (s * 2) >= 512) s *= 2
                val o2 = BitmapFactory.Options()
                o2.inSampleSize = s
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o2) ?: return@Thread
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

    private fun showEntries(title: String, load: () -> List<Entry>, remove: (Entry) -> Unit, clear: (() -> Unit)?) {
        val col = column()
        val d = sheet(col)
        fun render() {
            col.removeAllViews()
            col.addView(heading(title))
            val list = load()
            if (list.isEmpty()) col.addView(note("Nothing here yet."))
            for (e in list.take(100)) {
                val row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.background = Ui.roundedBg(this, Ui.CARD, 12, Ui.LINE)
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
                val tl = lp(0, WRAP)
                tl.weight = 1f
                row.addView(texts, tl)
                row.addView(Ui.button(this, "\u2715", sizeSp = 13f, compact = true, radius = 8) {
                    remove(e)
                    render()
                }, lp(dp(38), dp(38)))
                val rl = lp(MATCH, WRAP)
                rl.topMargin = dp(8)
                col.addView(row, rl)
            }
            if (clear != null && list.isNotEmpty()) {
                val cl = lp(MATCH, dp(50))
                cl.topMargin = dp(12)
                col.addView(Ui.button(this, "Clear all") {
                    clear()
                    render()
                }, cl)
            }
        }
        render()
        d.show()
    }

    private fun showBookmarks() {
        showEntries("Bookmarks", { store.bookmarks() }, { store.removeBookmark(it) }, null)
    }

    private fun showHistory() {
        showEntries("History", { store.history() }, { store.removeHistory(it) }, { store.clearHistory() })
    }

    private fun showSettings() {
        val col = column()
        val d = sheet(col)
        fun render() {
            col.removeAllViews()
            col.addView(heading("Settings"))
            col.addView(note("Search engine"))
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            for ((key, label) in listOf("google" to "Google", "ddg" to "DuckDuckGo", "brave" to "Brave")) {
                val b = Ui.button(this, label, store.engine == key, 13f) {
                    store.engine = key
                    render()
                }
                val bl = lp(0, dp(48))
                bl.weight = 1f
                bl.leftMargin = dp(3)
                bl.rightMargin = dp(3)
                row.addView(b, bl)
            }
            col.addView(row, lp(MATCH, WRAP))
            val sl = lp(MATCH, dp(52))
            sl.topMargin = dp(12)
            col.addView(Ui.button(this, "Shield: " + (if (store.shield) "ON" else "OFF"), store.shield) {
                store.shield = !store.shield
                render()
            }, sl)
            val dl = lp(MATCH, dp(52))
            dl.topMargin = dp(8)
            col.addView(Ui.button(this, "Dark mode for sites: " + (if (store.darkSites) "ON" else "OFF"), store.darkSites) {
                store.darkSites = !store.darkSites
                render()
            }, dl)
            col.addView(note("Home page sources"))
            val al = lp(MATCH, dp(52))
            al.topMargin = dp(4)
            col.addView(Ui.button(this, "Add news / channel source") {
                d.dismiss()
                addSourceFlow()
            }, al)
            val ml = lp(MATCH, dp(52))
            ml.topMargin = dp(8)
            col.addView(Ui.button(this, "Manage sources") {
                d.dismiss()
                showSources()
            }, ml)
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
                row.background = Ui.roundedBg(this, Ui.CARD, 12, Ui.LINE)
                row.setPadding(dp(12), dp(6), dp(6), dp(6))
                val tv = TextView(this)
                tv.text = s.name.ifBlank { s.value } + "  \u00B7  " + Feeds.sectionNames[s.section.coerceIn(0, 2)]
                tv.setTextColor(Ui.TEXT)
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                tv.maxLines = 1
                tv.ellipsize = TextUtils.TruncateAt.END
                val tl = lp(0, WRAP)
                tl.weight = 1f
                row.addView(tv, tl)
                row.addView(Ui.button(this, "\u2715", sizeSp = 13f, compact = true, radius = 8) {
                    val l2 = store.sources()
                    l2.remove(s)
                    store.saveSources(l2)
                    store.invalidate(s.section)
                    render()
                }, lp(dp(38), dp(38)))
                val rl = lp(MATCH, WRAP)
                rl.topMargin = dp(8)
                col.addView(row, rl)
            }
            val rb = lp(MATCH, dp(50))
            rb.topMargin = dp(12)
            col.addView(Ui.button(this, "Reset to defaults") {
                store.resetSources()
                for (i in 0 until 3) store.invalidate(i)
                render()
            }, rb)
        }
        render()
        d.show()
    }
}
