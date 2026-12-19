package com.lightbrowser.app

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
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
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayInputStream

class MainActivity : Activity() {

    private val tabs = mutableListOf<Tab>()
    private var current: Tab? = null

    private lateinit var rootView: LinearLayout
    private lateinit var container: FrameLayout
    private lateinit var progress: ProgressBar
    private lateinit var bar: LinearLayout
    private lateinit var urlBox: EditText
    private lateinit var tabBtn: TextView

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("lite", MODE_PRIVATE) }
    @Volatile private var shield = true

    private var customView: View? = null
    private var customCb: WebChromeClient.CustomViewCallback? = null

    private val colorBg = Color.parseColor("#0A0B0F")
    private val colorPanel = Color.parseColor("#14161D")
    private val colorPrivate = Color.parseColor("#1D1430")
    private val colorAccent = Color.parseColor("#7C8CFF")

    private val sleepAfterMs = 5 * 60_000L
    private val unloadAfterMs = 30 * 60_000L

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        shield = prefs.getBoolean("shield", true)
        buildUi()
        newTab(false, intent?.data?.toString())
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

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Android says memory is low: unload every tab we are not looking at.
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
        val t = current
        val w = t?.web
        if (w != null && w.canGoBack()) {
            w.goBack()
            return
        }
        if (t != null && tabs.size > 1) {
            closeTab(t)
            return
        }
        super.onBackPressed()
    }

    // ---------------------------------------------------------------- UI

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        rootView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colorBg)
            isFocusableInTouchMode = true
        }

        container = FrameLayout(this).apply { setBackgroundColor(colorBg) }
        rootView.addView(
            container,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            progressTintList = ColorStateList.valueOf(colorAccent)
        }
        rootView.addView(
            progress,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3))
        )

        bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(colorPanel)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }

        urlBox = EditText(this).apply {
            hint = "Search or type address"
            setHintTextColor(Color.parseColor("#6B7080"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setSelectAllOnFocus(true)
            setPadding(dp(16), 0, dp(16), 0)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E212B"))
                cornerRadius = dp(21).toFloat()
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) {
                    go(text.toString())
                    hideKeyboard()
                    true
                } else {
                    false
                }
            }
        }
        bar.addView(urlBox, LinearLayout.LayoutParams(0, dp(42), 1f))

        tabBtn = TextView(this).apply {
            text = "1"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                setStroke(dp(2), Color.parseColor("#9AA0B4"))
                cornerRadius = dp(10).toFloat()
            }
            setOnClickListener { showTabs() }
        }
        bar.addView(
            tabBtn,
            LinearLayout.LayoutParams(dp(36), dp(36)).apply { leftMargin = dp(10) }
        )

        val menuBtn = TextView(this).apply {
            text = "\u22EE"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            setOnClickListener { showMenu() }
        }
        bar.addView(
            menuBtn,
            LinearLayout.LayoutParams(dp(40), dp(40)).apply { leftMargin = dp(2) }
        )

        rootView.addView(
            bar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        setContentView(rootView)
    }

    private fun showKeyboard() {
        urlBox.post {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(urlBox, 0)
        }
    }

    private fun hideKeyboard() {
        rootView.requestFocus()
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(urlBox.windowToken, 0)
    }

    private fun updateTabCount() {
        tabBtn.text = tabs.size.toString()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ---------------------------------------------------------------- tabs

    private fun newTab(priv: Boolean, url: String?) {
        val t = Tab(priv)
        tabs.add(t)
        switchTo(t)
        if (url.isNullOrBlank()) {
            urlBox.setText("")
            urlBox.requestFocus()
            showKeyboard()
        } else {
            go(url)
        }
    }

    private fun switchTo(t: Tab) {
        current?.lastActive = System.currentTimeMillis()
        current = t
        t.lastActive = System.currentTimeMillis()
        container.removeAllViews()
        val w = ensureWeb(t)
        if (t.paused) {
            w.onResume()
            t.paused = false
        }
        container.addView(
            w,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        bar.setBackgroundColor(if (t.isPrivate) colorPrivate else colorPanel)
        urlBox.setText(t.url)
        progress.visibility = View.GONE
        updateTabCount()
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
                } else if (idle > sleepAfterMs && !t.paused) {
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
        val target = Shield.cleanUrl(Shield.toUrl(input))
        val w = ensureWeb(t)
        t.url = target
        w.setBackgroundColor(Color.WHITE)
        w.loadUrl(target, mapOf("Sec-GPC" to "1"))
        urlBox.setText(target)
    }

    private fun ensureWeb(t: Tab): WebView {
        t.web?.let { return it }
        val w = WebView(this)
        w.setBackgroundColor(if (t.url.isEmpty()) colorBg else Color.WHITE)

        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = true
            allowFileAccess = false
            allowContentAccess = false
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            setGeolocationEnabled(false)
            if (t.isPrivate) cacheMode = WebSettings.LOAD_NO_CACHE
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, false)

        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?, request: WebResourceRequest?
            ): Boolean {
                val u = request?.url ?: return false
                val scheme = u.scheme ?: return false
                if (scheme == "http" || scheme == "https") {
                    if (request.isForMainFrame) {
                        val s = u.toString()
                        val cleaned = Shield.cleanUrl(s)
                        if (cleaned != s) {
                            view?.loadUrl(cleaned)
                            return true
                        }
                    }
                    return false
                }
                if (scheme == "about" || scheme == "data" ||
                    scheme == "blob" || scheme == "javascript"
                ) return false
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

            override fun onPageFinished(view: WebView?, url: String?) {
                if (url != null) t.url = url
                val title = view?.title
                if (!title.isNullOrBlank()) t.title = title
                if (t === current) progress.visibility = View.GONE
            }

            override fun shouldInterceptRequest(
                view: WebView?, request: WebResourceRequest?
            ): WebResourceResponse? {
                if (!shield || request == null || request.isForMainFrame) return null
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
                req.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                )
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

        // Bring the page back if this tab was unloaded earlier.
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
        (window.decorView as ViewGroup).addView(
            v, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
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

    // ---------------------------------------------------------------- dialogs

    private fun showMenu() {
        val t = current ?: return
        val labels = arrayOf(
            "New tab",
            "New private tab",
            "Reload",
            if (shield) "Shield: ON (tap to turn off)" else "Shield: OFF (tap to turn on)",
            "Copy link"
        )
        AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setItems(labels) { _, which ->
                when (which) {
                    0 -> newTab(false, null)
                    1 -> newTab(true, null)
                    2 -> t.web?.reload()
                    3 -> {
                        shield = !shield
                        prefs.edit().putBoolean("shield", shield).apply()
                        toast(if (shield) "Shield on" else "Shield off")
                    }
                    4 -> {
                        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("url", t.url))
                        toast("Link copied")
                    }
                }
            }
            .show()
    }

    private fun showTabs() {
        val dlg = AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK).create()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setBackgroundColor(colorPanel)
        }

        for (t in tabs.toList()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(4), dp(4), dp(4))
            }
            val label = TextView(this).apply {
                val name = if (t.title.isBlank()) t.url else t.title
                text = (if (t.isPrivate) "\uD83D\uDD76 " else "") + name
                setTextColor(if (t === current) colorAccent else Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(10), dp(8), dp(10))
                setOnClickListener {
                    dlg.dismiss()
                    switchTo(t)
                }
            }
            val close = TextView(this).apply {
                text = "\u2715"
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#9AA0B4"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                setOnClickListener {
                    val wasLast = tabs.size == 1
                    dlg.dismiss()
                    closeTab(t)
                    if (!wasLast) showTabs()
                }
            }
            row.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(close, LinearLayout.LayoutParams(dp(44), dp(44)))
            col.addView(row)
        }

        val newBtn = TextView(this).apply {
            text = "+ New tab"
            setTextColor(colorAccent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(8), dp(14), dp(8), dp(8))
            setOnClickListener {
                dlg.dismiss()
                newTab(false, null)
            }
        }
        val privBtn = TextView(this).apply {
            text = "+ New private tab"
            setTextColor(colorAccent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setOnClickListener {
                dlg.dismiss()
                newTab(true, null)
            }
        }
        col.addView(newBtn)
        col.addView(privBtn)

        val scroll = ScrollView(this)
        scroll.addView(col)
        dlg.setView(scroll)
        dlg.show()
    }
}
