package com.lightbrowser.app

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Small on-device log plus a crash reporter (the crash is shown on the next start). */
object Diag {
    private var dir: File? = null
    private val lines = ArrayList<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun init(ctx: Context) {
        dir = ctx.filesDir
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                File(ctx.filesDir, "crash.txt").writeText("Thread: " + t.name + "\n" + sw + "\n\nLast log:\n" + text())
            } catch (x: Exception) {
                // nothing more we can do
            }
            old?.uncaughtException(t, e)
        }
    }

    @Synchronized
    fun log(msg: String) {
        lines.add(fmt.format(Date()) + "  " + msg)
        while (lines.size > 200) lines.removeAt(0)
    }

    @Synchronized
    fun text(): String = lines.joinToString("\n")

    fun lastCrash(): String? {
        val f = File(dir, "crash.txt")
        return if (f.exists()) f.readText() else null
    }

    fun clearCrash() {
        File(dir, "crash.txt").delete()
    }
}
