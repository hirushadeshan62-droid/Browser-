package com.lightbrowser.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.TextView

/** Colours, themes, the glass look (and the 3D look when glass is off). */
object Ui {
    val accents = intArrayOf(
        Color.parseColor("#D4A83A"), Color.parseColor("#3AA0D4"), Color.parseColor("#D44A7A"),
        Color.parseColor("#3AD49A"), Color.parseColor("#8A5CF0"), Color.parseColor("#F07A3A"),
        Color.parseColor("#9CC9F0"), Color.parseColor("#A6D43A")
    )
    val gradients = listOf(
        Pair(Color.parseColor("#0B0A08"), Color.parseColor("#2A2010")),
        Pair(Color.parseColor("#0A0B14"), Color.parseColor("#1D1740")),
        Pair(Color.parseColor("#06131F"), Color.parseColor("#0E3A4F")),
        Pair(Color.parseColor("#1A0A12"), Color.parseColor("#3D1230")),
        Pair(Color.parseColor("#07140D"), Color.parseColor("#0F3A26")),
        Pair(Color.parseColor("#0B0B0C"), Color.parseColor("#26262C"))
    )

    var BG = Color.parseColor("#0B0A08")
    var PANEL = Color.parseColor("#22FFFFFF")
    var CARD = Color.parseColor("#1FFFFFFF")
    var FIELD = Color.parseColor("#40000000")
    var GOLD = Color.parseColor("#D4A83A")
    var GOLD_LIGHT = Color.parseColor("#F3D27A")
    var GOLD_DARK = Color.parseColor("#8A6A1C")
    var TEXT = Color.parseColor("#F4F1EA")
    var MUTED = Color.parseColor("#B5B1A8")
    var EDGE = Color.parseColor("#050403")
    var LINE = Color.parseColor("#33FFFFFF")
    var INK = Color.parseColor("#1A1405")
    var ON_ACCENT = Color.parseColor("#1A1405")
    var glass = true
    private var top = Color.parseColor("#0B0A08")
    private var bottom = Color.parseColor("#2A2010")
    private var bgPhoto: Bitmap? = null

    private fun blend(a: Int, b: Int, t: Float): Int {
        val r = (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt()
        val g = (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt()
        val bl = (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt()
        return Color.rgb(r, g, bl)
    }

    private fun luminance(c: Int): Float =
        (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density + 0.5f).toInt()

    // ---------------------------------------------------------------- theme loading

    /** Reads the saved theme (accent, gradient, background photo) and sets every colour. */
    fun load(ctx: Context, store: Store) {
        glass = store.glass
        var acc = store.accent
        val g = gradients[store.gradIndex.coerceIn(0, gradients.size - 1)]
        top = g.first
        bottom = g.second
        bgPhoto = null
        if (store.bgPhotoOn && store.bgFile.exists()) {
            try {
                val dm = ctx.resources.displayMetrics
                val bounds = BitmapFactory.Options()
                bounds.inJustDecodeBounds = true
                BitmapFactory.decodeFile(store.bgFile.path, bounds)
                var s = 1
                while (bounds.outWidth / (s * 2) >= 360) s *= 2
                val o = BitmapFactory.Options()
                o.inSampleSize = s
                val raw = BitmapFactory.decodeFile(store.bgFile.path, o)
                if (raw != null) {
                    val ratio = dm.widthPixels.toFloat() / dm.heightPixels.toFloat()
                    var cw = raw.width
                    var ch = (cw / ratio).toInt()
                    if (ch > raw.height) {
                        ch = raw.height
                        cw = (ch * ratio).toInt()
                    }
                    val crop = Bitmap.createBitmap(raw, (raw.width - cw) / 2, (raw.height - ch) / 2, cw, ch)
                    val small = Bitmap.createScaledBitmap(crop, 120, (120 / ratio).toInt(), true)
                    bgPhoto = Blur.blur(small, 4)
                    if (store.autoColors) {
                        val hue = dominantHue(small)
                        if (hue >= 0f) {
                            acc = Color.HSVToColor(floatArrayOf(hue, 0.62f, 0.96f))
                            top = Color.HSVToColor(floatArrayOf(hue, 0.5f, 0.10f))
                            bottom = Color.HSVToColor(floatArrayOf(hue, 0.55f, 0.24f))
                        }
                    }
                }
            } catch (e: Exception) {
                Diag.log("background photo failed: " + e.message)
            }
        }
        GOLD = acc
        GOLD_LIGHT = blend(acc, Color.WHITE, 0.35f)
        GOLD_DARK = blend(acc, Color.BLACK, 0.45f)
        ON_ACCENT = if (luminance(acc) > 0.55f) INK else Color.WHITE
        BG = top
        TEXT = Color.parseColor("#F4F1EA")
        MUTED = Color.parseColor("#B5B1A8")
        if (glass) {
            PANEL = Color.parseColor("#26FFFFFF")
            CARD = Color.parseColor("#1FFFFFFF")
            FIELD = Color.parseColor("#40000000")
            LINE = Color.parseColor("#38FFFFFF")
        } else {
            PANEL = blend(top, Color.WHITE, 0.08f)
            CARD = blend(top, Color.WHITE, 0.10f)
            FIELD = blend(top, Color.BLACK, 0.45f)
            LINE = blend(top, Color.WHITE, 0.20f)
        }
    }

    private fun dominantHue(bmp: Bitmap): Float {
        val bins = FloatArray(24)
        val hsv = FloatArray(3)
        for (y in 0 until bmp.height step 2) {
            for (x in 0 until bmp.width step 2) {
                Color.colorToHSV(bmp.getPixel(x, y), hsv)
                bins[(hsv[0] / 15f).toInt().coerceIn(0, 23)] += hsv[1] * hsv[2]
            }
        }
        var best = 0
        for (i in bins.indices) if (bins[i] > bins[best]) best = i
        return if (bins[best] < 1f) -1f else best * 15f + 7.5f
    }

    // ---------------------------------------------------------------- backgrounds

    fun background(ctx: Context): Drawable {
        val p = bgPhoto
        if (p != null) {
            val d = BitmapDrawable(ctx.resources, p)
            d.isFilterBitmap = true
            val scrim = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.parseColor("#88000000"), Color.parseColor("#CC000000")))
            return LayerDrawable(arrayOf<Drawable>(d, scrim))
        }
        return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, bottom))
    }

    /** Top bar / find bar background. */
    fun barBg(ctx: Context, priv: Boolean): Drawable {
        val base = if (priv) Color.parseColor("#55503070") else PANEL
        val d = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(base, base))
        if (glass) d.setStroke(1, LINE)
        return d
    }

    fun sheetBg(ctx: Context): Drawable {
        val a = blend(bottom, Color.WHITE, 0.08f)
        val b = blend(top, Color.WHITE, 0.03f)
        val d = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.argb(245, Color.red(a), Color.green(a), Color.blue(a)), Color.argb(250, Color.red(b), Color.green(b), Color.blue(b)))
        )
        d.cornerRadius = dp(ctx, 22).toFloat()
        d.setStroke(dp(ctx, 1), LINE)
        return d
    }

    fun roundedBg(ctx: Context, color: Int, radiusDp: Int, stroke: Int = 0): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(color)
        d.cornerRadius = dp(ctx, radiusDp).toFloat()
        if (stroke != 0) d.setStroke(dp(ctx, 1), stroke)
        return d
    }

    // ---------------------------------------------------------------- buttons

    private fun glassFace(ctx: Context, top1: Int, top2: Int, radiusDp: Int, stroke: Int): Drawable {
        val r = dp(ctx, radiusDp).toFloat()
        val base = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top1, top2))
        base.cornerRadius = r
        base.setStroke(dp(ctx, 1), stroke)
        val sheen = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.parseColor("#40FFFFFF"), Color.parseColor("#00FFFFFF")))
        sheen.cornerRadius = r
        return LayerDrawable(arrayOf<Drawable>(base, sheen))
    }

    /** Glass background for tiles and secondary buttons. */
    fun glassBg(ctx: Context, radiusDp: Int): StateListDrawable {
        val s = StateListDrawable()
        s.addState(intArrayOf(android.R.attr.state_pressed), glassFace(ctx, Color.parseColor("#55FFFFFF"), Color.parseColor("#33FFFFFF"), radiusDp, Color.parseColor("#80FFFFFF")))
        s.addState(intArrayOf(), glassFace(ctx, Color.parseColor("#30FFFFFF"), Color.parseColor("#14FFFFFF"), radiusDp, Color.parseColor("#44FFFFFF")))
        return s
    }

    private fun accentGlass(ctx: Context, radiusDp: Int): StateListDrawable {
        val s = StateListDrawable()
        val a1 = Color.argb(255, Color.red(GOLD_LIGHT), Color.green(GOLD_LIGHT), Color.blue(GOLD_LIGHT))
        val a2 = Color.argb(235, Color.red(GOLD), Color.green(GOLD), Color.blue(GOLD))
        s.addState(intArrayOf(android.R.attr.state_pressed), glassFace(ctx, a2, a2, radiusDp, Color.parseColor("#AAFFFFFF")))
        s.addState(intArrayOf(), glassFace(ctx, a1, a2, radiusDp, Color.parseColor("#99FFFFFF")))
        return s
    }

    /** 3D look, used when glass effects are off. */
    private fun raised(ctx: Context, top1: Int, bottom1: Int, edge: Int, radiusDp: Int, stroke: Int): StateListDrawable {
        val r = dp(ctx, radiusDp).toFloat()
        val e = dp(ctx, 4)
        fun face(): GradientDrawable {
            val g = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top1, bottom1))
            g.cornerRadius = r
            if (stroke != 0) g.setStroke(dp(ctx, 1), stroke)
            return g
        }
        fun edgeShape(): GradientDrawable {
            val g = GradientDrawable()
            g.setColor(edge)
            g.cornerRadius = r
            return g
        }
        val normal = LayerDrawable(arrayOf<Drawable>(edgeShape(), face()))
        normal.setLayerInset(1, 0, 0, 0, e)
        val pressed = LayerDrawable(arrayOf<Drawable>(edgeShape(), face()))
        pressed.setLayerInset(1, 0, e, 0, 0)
        val s = StateListDrawable()
        s.addState(intArrayOf(android.R.attr.state_pressed), pressed)
        s.addState(intArrayOf(), normal)
        return s
    }

    fun style(tv: TextView, primary: Boolean, radius: Int = 12) {
        val ctx = tv.context
        if (glass) {
            if (primary) {
                tv.background = accentGlass(ctx, radius)
                tv.setTextColor(ON_ACCENT)
            } else {
                tv.background = glassBg(ctx, radius)
                tv.setTextColor(TEXT)
            }
        } else if (primary) {
            tv.background = raised(ctx, GOLD_LIGHT, GOLD, GOLD_DARK, radius, 0)
            tv.setTextColor(ON_ACCENT)
        } else {
            tv.background = raised(ctx, blend(top, Color.WHITE, 0.16f), blend(top, Color.WHITE, 0.08f), EDGE, radius, LINE)
            tv.setTextColor(TEXT)
        }
    }

    fun button(
        ctx: Context,
        label: String,
        gold: Boolean = false,
        sizeSp: Float = 15f,
        compact: Boolean = false,
        radius: Int = 12,
        onClick: () -> Unit
    ): TextView {
        val tv = TextView(ctx)
        tv.text = label
        tv.gravity = Gravity.CENTER
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        tv.typeface = Typeface.DEFAULT_BOLD
        style(tv, gold, radius)
        val e = if (glass) 0 else dp(ctx, 4)
        if (compact) tv.setPadding(0, 0, 0, e)
        else tv.setPadding(dp(ctx, 14), dp(ctx, 6), dp(ctx, 14), dp(ctx, 6) + e)
        tv.isClickable = true
        tv.setOnClickListener { onClick() }
        return tv
    }

    /** Round profile picture with an accent ring. Uses a letter when there is no photo. */
    fun avatarBitmap(name: String, photo: Bitmap?, size: Int): Bitmap {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val ring = size * 0.06f
        val cx = size / 2f
        val rad = cx - ring
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        if (photo != null) {
            val scaled = Bitmap.createScaledBitmap(photo, size, size, true)
            p.shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cx, rad, p)
            p.shader = null
        } else {
            p.shader = LinearGradient(0f, 0f, 0f, size.toFloat(), GOLD_LIGHT, GOLD, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cx, rad, p)
            p.shader = null
            p.color = ON_ACCENT
            p.textSize = size * 0.45f
            p.textAlign = Paint.Align.CENTER
            p.typeface = Typeface.DEFAULT_BOLD
            val letter = (name.trim().firstOrNull() ?: 'S').uppercaseChar().toString()
            val y = cx - (p.descent() + p.ascent()) / 2f
            c.drawText(letter, cx, y, p)
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = ring
        p.color = GOLD
        c.drawCircle(cx, cx, rad, p)
        return out
    }
}
