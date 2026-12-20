package com.lightbrowser.app

import android.os.Bundle
import android.webkit.WebView

/** One browser tab. [web] is null while the tab is on the home page or unloaded (sleeping) to save RAM. */
class Tab(val isPrivate: Boolean) {
    var web: WebView? = null
    var url: String = ""
    var title: String = "New tab"
    var savedState: Bundle? = null
    var lastActive: Long = System.currentTimeMillis()
    var paused: Boolean = false
    var desktop: Boolean = false
    var httpFallback: String? = null
    var crashes: Int = 0
}
