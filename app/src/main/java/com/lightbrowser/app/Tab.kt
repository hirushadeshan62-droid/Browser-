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
    var crashes: Int = 0
    var lastCrash: Long = 0L
    var pinned: Boolean = false

    /** Set when Sandy changed an http link to https, so it can fall back if https fails. */
    var upgradedFrom: String? = null

    /** Hosts where https failed and plain http is allowed. */
    val httpHosts = HashSet<String>()

    /** When the current page finished loading (0 while loading). */
    var finishedAt: Long = 0L
}
