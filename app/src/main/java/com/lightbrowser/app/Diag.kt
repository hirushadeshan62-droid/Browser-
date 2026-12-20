package com.lightbrowser.app

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Tiny on-device logbook: a text log (news feeds, images, lifecycle, renderer crashes)
 * and a crash report that is shown the next time Sandy starts.
 */
object Diag {
    private const val MAX_BYTES = 80_000L

    private var logFile: File? = null
    private var crashFile: File? = null

    fun init(ctx: Context) {
        if (logFile != null) return
        val dir = ctx.applicationContext.filesDir
        val lf = File(dir, "diag.log")
        logFile = lf
        crashFile = File(dir, "crash.txt")
        try {
            if (lf.exists() && lf.length() > MAX_BYTES) {
                val text = lf.readText()
                lf.writeText(text.takeLast((MAX_BYTES / 2).toInt()))
            }
        } catch (e: Exception) {
            // ignore
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                writeCrash(thread, error)
            } catch (x: Throwable) {
                // never fail while reporting a failure
            }
            if (previous != null) previous.uncaughtException(thread, error)
        }
    }

    private fun stamp(): String = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())

    @Synchronized
    fun log(msg: String) {
        val f = logFile ?: return
        try {
            f.appendText(stamp() + "  " + msg + "\n")
        } catch (e: Exception) {
            // ignore
        }
    }

    @Synchronized
    fun read(): String {
        val f = logFile ?: return ""
        return try {
            if (f.exists()) f.readText() else ""
        } catch (e: Exception) {
            ""
        }
    }

    @Synchronized
    fun clear() {
        try {
            logFile?.delete()
        } catch (e: Exception) {
            // ignore
        }
    }

    /** Memory summary of this app's Java heap, for the log. */
    fun mem(): String {
        val rt = Runtime.getRuntime()
        val used = (rt.totalMemory() - rt.freeMemory()) / 1048576
        return "heap ${used}MB/${rt.maxMemory() / 1048576}MB"
    }

    private fun writeCrash(thread: Thread, error: Throwable) {
        val sw = StringWriter()
        error.printStackTrace(PrintWriter(sw))
        val trace = sw.toString()
        val text = "Time: " + stamp() + "\n" +
            "Thread: " + thread.name + "\n" +
            "Device: " + Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE +
            " (API " + Build.VERSION.SDK_INT + ")\n" +
            "Memory: " + mem() + "\n\n" + trace
        crashFile?.writeText(text)
        val short = trace.lines().filter { it.isNotBlank() }.take(6).joinToString(" | ").take(600)
        logFile?.appendText(stamp() + "  CRASH on " + thread.name + ": " + short + "\n")
    }

    /** The crash report from the previous run, or null. It is removed once read. */
    fun takeCrash(): String? {
        val f = crashFile ?: return null
        return try {
            if (!f.exists()) {
                null
            } else {
                val t = f.readText()
                f.delete()
                if (t.isBlank()) null else t
            }
        } catch (e: Exception) {
            null
        }
    }
}
