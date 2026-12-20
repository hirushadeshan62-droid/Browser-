package com.lightbrowser.app

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.SeekBar
import android.widget.TextView
import android.widget.VideoView
import java.io.File

/** What the browser's media bar needs to know about the music player. */
object PlayerState {
    @Volatile var title: String = ""
    @Volatile var playing: Boolean = false
    @Volatile var active: Boolean = false
    var listener: (() -> Unit)? = null

    fun changed() {
        Handler(Looper.getMainLooper()).post { listener?.invoke() }
    }
}

/** Plays downloaded audio in the background with notification controls and a sleep timer. */
class PlayerService : Service() {

    companion object {
        const val ACT_PLAY = "sandy.play"
        const val ACT_TOGGLE = "sandy.toggle"
        const val ACT_NEXT = "sandy.next"
        const val ACT_PREV = "sandy.prev"
        const val ACT_STOP = "sandy.stop"
        private const val CHANNEL = "sandy_player"
        private const val NOTIF = 42

        var queue: List<String> = emptyList()
        var index = 0
        var instance: PlayerService? = null
        @Volatile var sleepAt = 0L

        fun start(ctx: Context, paths: List<String>, idx: Int) {
            queue = paths
            index = idx
            val i = Intent(ctx, PlayerService::class.java)
            i.action = ACT_PLAY
            ctx.startForegroundService(i)
        }

        fun control(ctx: Context, action: String) {
            val svc = instance
            if (svc == null) return
            val i = Intent(ctx, PlayerService::class.java)
            i.action = action
            ctx.startService(i)
        }
    }

    private var mp: MediaPlayer? = null
    private var prepared = false
    private var foreground = false
    private var pausedByFocusLoss = false
    private val handler = Handler(Looper.getMainLooper())
    private var sleepRunner: Runnable? = null
    private var wake: PowerManager.WakeLock? = null

    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            pausePlay()
        }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (mp?.isPlaying == true) {
                    pausedByFocusLoss = true
                    pausePlay()
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (pausedByFocusLoss) {
                    pausedByFocusLoss = false
                    resumePlay()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Music player", NotificationManager.IMPORTANCE_LOW))
        registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sandy:player")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!foreground) {
            startForeground(NOTIF, buildNotification())
            foreground = true
        }
        PlayerState.active = true
        when (intent?.action) {
            ACT_PLAY -> playIndex(index)
            ACT_TOGGLE -> if (mp?.isPlaying == true) pausePlay() else resumePlay()
            ACT_NEXT -> next()
            ACT_PREV -> prev()
            ACT_STOP -> {
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(noisy)
        } catch (e: Exception) {
            // ignore
        }
        release()
        sleepRunner?.let { handler.removeCallbacks(it) }
        sleepAt = 0L
        try {
            wake?.let { if (it.isHeld) it.release() }
        } catch (e: Exception) {
            // ignore
        }
        instance = null
        PlayerState.active = false
        PlayerState.playing = false
        PlayerState.title = ""
        PlayerState.changed()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- playback

    private fun release() {
        try {
            mp?.release()
        } catch (e: Exception) {
            // ignore
        }
        mp = null
        prepared = false
    }

    @Suppress("DEPRECATION")
    private fun playIndex(i: Int) {
        if (queue.isEmpty()) {
            stopSelf()
            return
        }
        index = ((i % queue.size) + queue.size) % queue.size
        release()
        val path = queue[index]
        PlayerState.title = File(path).nameWithoutExtension
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            val m = MediaPlayer()
            m.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            m.setDataSource(path)
            m.setOnPreparedListener {
                prepared = true
                it.start()
                try {
                    wake?.let { w -> if (!w.isHeld) w.acquire(4 * 3600_000L) }
                } catch (e: Exception) {
                    // ignore
                }
                refresh()
            }
            m.setOnCompletionListener { next() }
            m.setOnErrorListener { _, _, _ ->
                Diag.log("player error on $path")
                next()
                true
            }
            mp = m
            m.prepareAsync()
        } catch (e: Exception) {
            Diag.log("player could not open $path: ${e.message}")
        }
        refresh()
    }

    private fun pausePlay() {
        if (prepared && mp?.isPlaying == true) mp?.pause()
        refresh()
    }

    private fun resumePlay() {
        if (prepared && mp?.isPlaying == false) mp?.start()
        refresh()
    }

    fun togglePlay() {
        if (mp?.isPlaying == true) pausePlay() else resumePlay()
    }

    fun next() = playIndex(index + 1)

    fun prev() {
        val p = position()
        if (p > 4000) seekTo(0) else playIndex(index - 1)
    }

    fun seekTo(ms: Int) {
        if (prepared) mp?.seekTo(ms)
    }

    fun position(): Int = if (prepared) (mp?.currentPosition ?: 0) else 0

    fun duration(): Int = if (prepared) (mp?.duration ?: 0) else 0

    fun isPlayingNow(): Boolean = mp?.isPlaying == true

    /** Stops playing after [minutes] (0 cancels). */
    fun setSleep(minutes: Int) {
        sleepRunner?.let { handler.removeCallbacks(it) }
        sleepRunner = null
        sleepAt = 0L
        if (minutes <= 0) return
        sleepAt = System.currentTimeMillis() + minutes * 60_000L
        val r = Runnable { stopSelf() }
        sleepRunner = r
        handler.postDelayed(r, minutes * 60_000L)
    }

    // ---------------------------------------------------------------- notification

    private fun refresh() {
        PlayerState.playing = mp?.isPlaying == true
        PlayerState.changed()
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF, buildNotification())
        } catch (e: Exception) {
            // ignore
        }
    }

    private fun action(icon: Int, label: String, act: String): Notification.Action {
        val i = Intent(this, PlayerService::class.java)
        i.action = act
        val pi = PendingIntent.getService(this, act.hashCode(), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(Icon.createWithResource(this, icon), label, pi).build()
    }

    private fun buildNotification(): Notification {
        val playing = mp?.isPlaying == true
        val open = Intent(this, PlayerActivity::class.java)
        open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        open.putExtra("resume", true)
        val openPi = PendingIntent.getActivity(this, 1, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(this, CHANNEL)
        b.setSmallIcon(android.R.drawable.ic_media_play)
        b.setContentTitle(if (PlayerState.title.isBlank()) "Sandy Player" else PlayerState.title)
        b.setContentText(if (playing) "Playing" else "Paused")
        b.setContentIntent(openPi)
        b.setOngoing(playing)
        b.addAction(action(android.R.drawable.ic_media_previous, "Previous", ACT_PREV))
        b.addAction(
            action(
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (playing) "Pause" else "Play",
                ACT_TOGGLE
            )
        )
        b.addAction(action(android.R.drawable.ic_media_next, "Next", ACT_NEXT))
        b.addAction(action(android.R.drawable.ic_menu_close_clear_cancel, "Stop", ACT_STOP))
        b.setStyle(Notification.MediaStyle().setShowActionsInCompactView(0, 1, 2))
        return b.build()
    }
}

/** Sandy Player screen: video files play here; audio shows controls for the background service. */
class PlayerActivity : Activity() {

    companion object {
        private val videoExt = setOf("mp4", "mkv", "webm", "3gp", "mov", "avi", "m4v")

        fun launch(ctx: Context, paths: ArrayList<String>, index: Int) {
            val i = Intent(ctx, PlayerActivity::class.java)
            i.putStringArrayListExtra("paths", paths)
            i.putExtra("index", index)
            if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var poll: Runnable? = null
    private var video: VideoView? = null
    private var paths: ArrayList<String> = ArrayList()
    private var vIndex = 0

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val list = intent?.getStringArrayListExtra("paths")
        if (list != null) paths = list
        vIndex = intent?.getIntExtra("index", 0) ?: 0
        val resume = intent?.getBooleanExtra("resume", false) == true
        if (resume && paths.isEmpty()) {
            buildAudioUi()
            return
        }
        if (paths.isEmpty()) {
            finish()
            return
        }
        val first = paths[vIndex.coerceIn(0, paths.size - 1)]
        if (File(first).extension.lowercase() in videoExt) {
            PlayerService.instance?.stopSelf()
            buildVideoUi()
        } else {
            if (!resume) PlayerService.start(this, paths, vIndex)
            buildAudioUi()
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    // ---------------------------------------------------------------- video

    private fun buildVideoUi() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        val v = VideoView(this)
        video = v
        val mc = MediaController(this)
        mc.setAnchorView(v)
        v.setMediaController(mc)
        v.setOnCompletionListener {
            if (vIndex + 1 < paths.size) {
                vIndex++
                playVideo()
            } else {
                finish()
            }
        }
        v.setOnErrorListener { _, _, _ ->
            Dlg.toast(this, "Can't play this video")
            finish()
            true
        }
        root.addView(v, FrameLayout.LayoutParams(Dlg.MATCH, Dlg.MATCH, Gravity.CENTER))
        setContentView(root)
        playVideo()
    }

    private fun playVideo() {
        val v = video ?: return
        v.setVideoPath(paths[vIndex.coerceIn(0, paths.size - 1)])
        v.start()
    }

    // ---------------------------------------------------------------- audio

    private fun buildAudioUi() {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Ui.BG)
        root.gravity = Gravity.CENTER_HORIZONTAL
        root.setPadding(dp(24), dp(48), dp(24), dp(24))

        val head = TextView(this)
        head.text = "Sandy Player"
        head.setTextColor(Ui.GOLD)
        head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        head.typeface = Typeface.DEFAULT_BOLD
        root.addView(head)

        val disc = TextView(this)
        disc.text = "\u266B"
        disc.gravity = Gravity.CENTER
        disc.setTextColor(Ui.GOLD)
        disc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 80f)
        disc.background = Ui.glassPanel(this, 28)
        root.addView(disc, LinearLayout.LayoutParams(dp(220), dp(220)).also { it.topMargin = dp(32) })

        val title = TextView(this)
        title.setTextColor(Ui.TEXT)
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        title.typeface = Typeface.DEFAULT_BOLD
        title.gravity = Gravity.CENTER
        title.maxLines = 2
        title.setPadding(0, dp(24), 0, dp(8))
        root.addView(title, Dlg.lp(Dlg.MATCH, Dlg.WRAP))

        val seek = SeekBar(this)
        root.addView(seek, Dlg.lp(Dlg.MATCH, Dlg.WRAP))
        val time = TextView(this)
        time.setTextColor(Ui.MUTED)
        time.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        time.gravity = Gravity.CENTER
        root.addView(time, Dlg.lp(Dlg.MATCH, Dlg.WRAP))

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER
        val playBtn = Ui.button(this, "\u23F8", true, 22f, true, 32) { PlayerService.instance?.togglePlay() }
        row.addView(Ui.button(this, "\u23EE", false, 20f, true, 28) { PlayerService.instance?.prev() }, Dlg.lp(dp(56), dp(56)))
        row.addView(playBtn, Dlg.lp(dp(68), dp(68)).also {
            it.leftMargin = dp(16)
            it.rightMargin = dp(16)
        })
        row.addView(Ui.button(this, "\u23ED", false, 20f, true, 28) { PlayerService.instance?.next() }, Dlg.lp(dp(56), dp(56)))
        root.addView(row, Dlg.lp(Dlg.WRAP, Dlg.WRAP).also { it.topMargin = dp(20) })

        val sleep = Ui.button(this, "Sleep timer: off") {
            val svc = PlayerService.instance
            if (svc != null) {
                val next = when {
                    PlayerService.sleepAt == 0L -> 15
                    else -> {
                        val left = (PlayerService.sleepAt - System.currentTimeMillis()) / 60_000L
                        if (left > 40) 0 else if (left > 20) 60 else if (left > 5) 30 else 15
                    }
                }
                svc.setSleep(next)
                Dlg.toast(this, if (next == 0) "Sleep timer off" else "Stops in $next min")
            }
        }
        root.addView(sleep, Dlg.lp(Dlg.MATCH, dp(52)).also { it.topMargin = dp(24) })
        root.addView(Ui.button(this, "Stop and close") {
            PlayerService.instance?.stopSelf()
            finish()
        }, Dlg.lp(Dlg.MATCH, dp(52)).also { it.topMargin = dp(8) })
        setContentView(root)

        var dragging = false
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {}
            override fun onStartTrackingTouch(s: SeekBar?) {
                dragging = true
            }

            override fun onStopTrackingTouch(s: SeekBar?) {
                dragging = false
                PlayerService.instance?.seekTo(seek.progress)
            }
        })

        fun fmt(ms: Int): String {
            val s = ms / 1000
            return String.format("%d:%02d", s / 60, s % 60)
        }

        val r = object : Runnable {
            override fun run() {
                val svc = PlayerService.instance
                if (svc == null) {
                    if (!PlayerState.active) {
                        // service ended (sleep timer or stop)
                        title.text = "Stopped"
                        handler.postDelayed(this, 1000)
                        return
                    }
                } else {
                    title.text = PlayerState.title
                    playBtn.text = if (svc.isPlayingNow()) "\u23F8" else "\u25B6"
                    val d = svc.duration()
                    seek.max = if (d > 0) d else 1
                    if (!dragging) seek.progress = svc.position()
                    time.text = fmt(svc.position()) + " / " + fmt(d)
                    val left = PlayerService.sleepAt - System.currentTimeMillis()
                    sleep.text = if (PlayerService.sleepAt > 0 && left > 0) "Sleep timer: ${left / 60_000 + 1} min" else "Sleep timer: off"
                }
                handler.postDelayed(this, 500)
            }
        }
        poll = r
        handler.post(r)
    }

    override fun onDestroy() {
        poll?.let { handler.removeCallbacks(it) }
        video?.stopPlayback()
        super.onDestroy()
    }
}
