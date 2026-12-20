package com.lightbrowser.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.Camera
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import android.widget.TextView
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Scans a QR code with the camera and returns the text to MainActivity. */
@Suppress("DEPRECATION")
class ScannerActivity : Activity(), SurfaceHolder.Callback, Camera.PreviewCallback {

    private var camera: Camera? = null
    private lateinit var surface: SurfaceView
    private lateinit var holderRef: SurfaceHolder
    private var surfaceReady = false
    private val busy = AtomicBoolean(false)
    private val pool = Executors.newSingleThreadExecutor()
    private var previewW = 0
    private var previewH = 0
    private var found = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        surface = SurfaceView(this)
        root.addView(surface, FrameLayout.LayoutParams(Dlg.MATCH, Dlg.MATCH, Gravity.CENTER))
        val hint = TextView(this)
        hint.text = "Point the camera at a QR code"
        hint.setTextColor(Color.WHITE)
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        hint.gravity = Gravity.CENTER
        hint.setBackgroundColor(Color.argb(150, 0, 0, 0))
        val pad = Ui.dp(this, 14)
        hint.setPadding(pad, pad, pad, pad)
        root.addView(hint, FrameLayout.LayoutParams(Dlg.MATCH, Dlg.WRAP, Gravity.TOP))
        val cancel = Ui.button(this, "Cancel") {
            setResult(RESULT_CANCELED)
            finish()
        }
        root.addView(cancel, FrameLayout.LayoutParams(Dlg.MATCH, Ui.dp(this, 54), Gravity.BOTTOM).also {
            it.setMargins(pad, pad, pad, pad * 2)
        })
        setContentView(root)
        surface.holder.addCallback(this)
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 21)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            if (surfaceReady) openCamera()
        } else {
            Dlg.toast(this, "Camera permission is needed to scan")
            finish()
        }
    }

    override fun surfaceCreated(h: SurfaceHolder) {
        holderRef = h
        surfaceReady = true
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openCamera()
    }

    override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) {}

    override fun surfaceDestroyed(h: SurfaceHolder) {
        surfaceReady = false
        closeCamera()
    }

    override fun onPause() {
        closeCamera()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (surfaceReady && camera == null && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openCamera()
    }

    private fun openCamera() {
        if (camera != null) return
        try {
            val c = Camera.open()
            val p = c.parameters
            var best: Camera.Size? = null
            for (s in p.supportedPreviewSizes) {
                if (s.width <= 1280 && s.height <= 960) {
                    if (best == null || s.width * s.height > best.width * best.height) best = s
                }
            }
            if (best != null) p.setPreviewSize(best.width, best.height)
            if (p.supportedFocusModes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
                p.focusMode = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
            }
            c.parameters = p
            c.setDisplayOrientation(90)
            previewW = c.parameters.previewSize.width
            previewH = c.parameters.previewSize.height
            // keep the picture's shape: portrait shows height x width
            val sw = resources.displayMetrics.widthPixels
            val lp = FrameLayout.LayoutParams(sw, (sw * previewW / previewH.toFloat()).toInt(), Gravity.CENTER)
            surface.layoutParams = lp
            c.setPreviewDisplay(holderRef)
            c.setPreviewCallback(this)
            c.startPreview()
            camera = c
        } catch (e: Exception) {
            Diag.log("camera: ${e.message}")
            Dlg.toast(this, "Could not open the camera")
            finish()
        }
    }

    private fun closeCamera() {
        try {
            camera?.setPreviewCallback(null)
            camera?.stopPreview()
            camera?.release()
        } catch (e: Exception) {
            // ignore
        }
        camera = null
    }

    override fun onPreviewFrame(data: ByteArray?, cam: Camera?) {
        if (data == null || found || !busy.compareAndSet(false, true)) return
        val w = previewW
        val h = previewH
        pool.execute {
            try {
                val src = PlanarYUVLuminanceSource(data, w, h, 0, 0, w, h, false)
                val bmp = BinaryBitmap(HybridBinarizer(src))
                val hints = HashMap<DecodeHintType, Any>()
                hints[DecodeHintType.TRY_HARDER] = true
                val result = QRCodeReader().decode(bmp, hints)
                val text = result.text
                if (!text.isNullOrBlank() && !found) {
                    found = true
                    runOnUiThread {
                        val i = Intent()
                        i.putExtra("text", text)
                        setResult(RESULT_OK, i)
                        finish()
                    }
                }
            } catch (e: Exception) {
                // nothing found in this frame
            } finally {
                busy.set(false)
            }
        }
    }

    override fun onDestroy() {
        pool.shutdownNow()
        super.onDestroy()
    }
}
