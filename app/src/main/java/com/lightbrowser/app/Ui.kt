package com.lightbrowser.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.TextView

/** Colours and the 3D "raised" button look used everywhere in Sandy. */
object Ui {
    var BG = Color.parseColor("#0B0A08")
    var PANEL = Color.parseColor("#15120D")
    var CARD = Color.parseColor("#1C1810")
    var FIELD = Color.parseColor("#0F0D09")
    var GOLD = Color.parseColor("#D4A83A")
    var GOLD_LIGHT = Color.parseColor("#F3D27A")
    var GOLD_DARK = Color.parseColor("#8A6A1C")
    var TEXT = Color.parseColor("#F2E9D0")
    var MUTED = Color.parseColor("#A89B7A")
    var EDGE = Color.parseColor("#050403")
    var LINE = Color.parseColor("#2E2616")
    var INK = Color.parseColor("#1A1405")

    /** Glass look on/off (translucent panels and glossy edges). */
    var glass = true

    /** Colour sets: light, main, dark. */
    val accents = listOf(
        Triple("Gold", "#F3D27A", "#D4A83A") to "#8A6A1C",
        Triple("Ocean", "#8FD3FF", "#3FA7F0") to "#1F5F96",
        Triple("Mint", "#9CF0C4", "#36C98A") to "#1B7A52",
        Triple("Violet", "#CDB4FF", "#9A6BFF") to "#5A38A8",
        Triple("Rose", "#FFB3C7", "#F0507F") to "#9A2A4D",
        Triple("Flame", "#FFC48A", "#F28A2E") to "#9A5412"
    )

    fun applyAccent(index: Int) {
        val a = accents[index.coerceIn(0, accents.size - 1)]
        GOLD_LIGHT = Color.parseColor(a.first.second)
        GOLD = Color.parseColor(a.first.third)
        GOLD_DARK = Color.parseColor(a.second)
    }

    fun applyAccentRgb(rgb: Int) {
        val hsv = FloatArray(3)
        Color.colorToHSV(rgb, hsv)
        val s = maxOf(hsv[1], 0.45f)
        GOLD = Color.HSVToColor(floatArrayOf(hsv[0], s, 0.88f))
        GOLD_LIGHT = Color.HSVToColor(floatArrayOf(hsv[0], s * 0.55f, 1f))
        GOLD_DARK = Color.HSVToColor(floatArrayOf(hsv[0], s, 0.55f))
    }

    /** Average colour of a picture (looks at a tiny copy of it). */
    fun averageColor(bmp: Bitmap): Int {
        val t = Bitmap.createScaledBitmap(bmp, 12, 12, true)
        var r = 0L
        var g = 0L
        var b = 0L
        for (x in 0 until 12) for (y in 0 until 12) {
            val c = t.getPixel(x, y)
            r += Color.red(c)
            g += Color.green(c)
            b += Color.blue(c)
        }
        val n = 144
        return Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
    }

    /** Cheap blur for old phones: shrink a lot, then stretch back. */
    fun blurred(src: Bitmap, factor: Int = 16): Bitmap {
        val w = maxOf(2, src.width / factor)
        val h = maxOf(2, src.height / factor)
        val small = Bitmap.createScaledBitmap(src, w, h, true)
        return Bitmap.createScaledBitmap(small, src.width, src.height, true)
    }

    fun withAlpha(color: Int, alpha: Int): Int = Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    /** Panel colour: translucent when glass is on. */
    fun panelColor(): Int = if (glass) withAlpha(PANEL, 215) else PANEL

    /** Rounded glass panel with a light edge on top. */
    fun glassPanel(ctx: Context, radiusDp: Int): GradientDrawable {
        val g = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.argb(150, 52, 46, 34), Color.argb(190, 20, 17, 12))
        )
        g.cornerRadius = dp(ctx, radiusDp).toFloat()
        g.setStroke(dp(ctx, 1), Color.argb(70, 255, 245, 215))
        return g
    }

    /** Glass version of a card background. */
    fun cardBg(ctx: Context, radiusDp: Int): GradientDrawable =
        if (glass) glassPanel(ctx, radiusDp) else roundedBg(ctx, CARD, radiusDp, LINE)

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density + 0.5f).toInt()

    fun roundedBg(ctx: Context, color: Int, radiusDp: Int, stroke: Int = 0): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(color)
        d.cornerRadius = dp(ctx, radiusDp).toFloat()
        if (stroke != 0) d.setStroke(dp(ctx, 1), stroke)
        return d
    }

    /** A button that looks raised, and sinks when pressed. */
    private fun raised(ctx: Context, top: Int, bottom: Int, edge: Int, radiusDp: Int, stroke: Int): StateListDrawable {
        val r = dp(ctx, radiusDp).toFloat()
        val e = dp(ctx, 4)
        fun face(): GradientDrawable {
            val g = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, bottom))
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

    fun style(tv: TextView, gold: Boolean, radius: Int = 12) {
        val ctx = tv.context
        if (gold) {
            tv.background = raised(ctx, GOLD_LIGHT, GOLD, GOLD_DARK, radius, 0)
            tv.setTextColor(INK)
        } else if (glass) {
            tv.background = raised(ctx, Color.argb(190, 64, 56, 40), Color.argb(200, 30, 26, 18), Color.argb(230, 5, 4, 3), radius, Color.argb(90, 255, 240, 200))
            tv.setTextColor(TEXT)
        } else {
            tv.background = raised(ctx, Color.parseColor("#2E271A"), Color.parseColor("#211C12"), EDGE, radius, Color.parseColor("#4A3E22"))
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
        val e = dp(ctx, 4)
        if (compact) tv.setPadding(0, 0, 0, e)
        else tv.setPadding(dp(ctx, 14), dp(ctx, 6), dp(ctx, 14), dp(ctx, 6) + e)
        tv.isClickable = true
        tv.setOnClickListener { onClick() }
        return tv
    }

    /** Round profile picture with a gold ring. Uses a letter when there is no photo. */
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
            p.color = INK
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
