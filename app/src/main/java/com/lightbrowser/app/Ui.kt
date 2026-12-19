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
    val BG = Color.parseColor("#0B0A08")
    val PANEL = Color.parseColor("#15120D")
    val CARD = Color.parseColor("#1C1810")
    val FIELD = Color.parseColor("#0F0D09")
    val GOLD = Color.parseColor("#D4A83A")
    val GOLD_LIGHT = Color.parseColor("#F3D27A")
    val GOLD_DARK = Color.parseColor("#8A6A1C")
    val TEXT = Color.parseColor("#F2E9D0")
    val MUTED = Color.parseColor("#A89B7A")
    val EDGE = Color.parseColor("#050403")
    val LINE = Color.parseColor("#2E2616")
    val INK = Color.parseColor("#1A1405")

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
