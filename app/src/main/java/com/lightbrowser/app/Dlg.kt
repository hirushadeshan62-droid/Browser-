package com.lightbrowser.app

import android.app.Activity
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Shared dialog pieces: glass sheets, headings, buttons, small prompts. */
object Dlg {
    const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    fun lp(w: Int, h: Int): LinearLayout.LayoutParams = LinearLayout.LayoutParams(w, h)

    fun column(a: Activity): LinearLayout {
        val c = LinearLayout(a)
        c.orientation = LinearLayout.VERTICAL
        c.setPadding(Ui.dp(a, 16), Ui.dp(a, 16), Ui.dp(a, 16), Ui.dp(a, 16))
        return c
    }

    fun heading(a: Activity, text: String): TextView {
        val t = TextView(a)
        t.text = text
        t.setTextColor(Ui.GOLD)
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        t.typeface = Typeface.DEFAULT_BOLD
        t.setPadding(Ui.dp(a, 4), 0, 0, Ui.dp(a, 4))
        return t
    }

    fun note(a: Activity, text: String): TextView {
        val t = TextView(a)
        t.text = text
        t.setTextColor(Ui.MUTED)
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        t.setPadding(Ui.dp(a, 4), Ui.dp(a, 10), Ui.dp(a, 4), Ui.dp(a, 4))
        return t
    }

    /** A blurred, darkened picture of the current screen. Falls back to plain dark. */
    private fun backdrop(a: Activity): Drawable {
        val dark = ColorDrawable(Color.argb(170, 6, 5, 3))
        try {
            val dec = a.window.decorView
            val w = dec.width
            val h = dec.height
            if (w > 60 && h > 60) {
                val small = Bitmap.createBitmap(w / 8, h / 8, Bitmap.Config.ARGB_8888)
                val c = Canvas(small)
                c.scale(1f / 8f, 1f / 8f)
                dec.draw(c)
                val big = Bitmap.createScaledBitmap(small, w / 3, h / 3, true)
                return LayerDrawable(arrayOf(BitmapDrawable(a.resources, big), dark))
            }
        } catch (e: Throwable) {
            // some views cannot be drawn; use plain dark
        }
        return ColorDrawable(Color.argb(190, 6, 5, 3))
    }

    /** A sheet dialog around [content]. With glass on it floats over a blurred copy of the screen. */
    fun sheet(a: Activity, content: View): Dialog {
        val d = Dialog(a, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
        val sv = ScrollView(a)
        sv.addView(content)
        val win = d.window
        if (Ui.glass) {
            sv.background = Ui.glassPanel(a, 22)
            sv.isClickable = true
            val root = FrameLayout(a)
            root.background = backdrop(a)
            val m = Ui.dp(a, 14)
            val lp = FrameLayout.LayoutParams((a.resources.displayMetrics.widthPixels * 0.92).toInt(), WRAP, Gravity.CENTER)
            lp.topMargin = m
            lp.bottomMargin = m
            root.addView(sv, lp)
            root.setOnClickListener { d.dismiss() }
            d.setContentView(root)
            if (win != null) {
                win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                win.setLayout(MATCH, MATCH)
                win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
        } else {
            sv.background = Ui.roundedBg(a, Ui.PANEL, 20, Color.parseColor("#3A2F18"))
            d.setContentView(sv)
            if (win != null) {
                win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                win.setLayout((a.resources.displayMetrics.widthPixels * 0.92).toInt(), WRAP)
                win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
        }
        return d
    }

    /** A full-width button that closes the dialog first and then runs [action]. */
    fun addBtn(a: Activity, col: LinearLayout, d: Dialog, label: String, gold: Boolean = false, action: () -> Unit) {
        val b = Ui.button(a, label, gold) {
            d.dismiss()
            action()
        }
        val l = lp(MATCH, Ui.dp(a, 52))
        l.topMargin = Ui.dp(a, 8)
        col.addView(b, l)
    }

    fun input(a: Activity, initial: String, hint: String = ""): EditText {
        val e = EditText(a)
        e.setText(initial)
        e.hint = hint
        e.setTextColor(Ui.TEXT)
        e.setHintTextColor(Ui.MUTED)
        e.isSingleLine = true
        e.setSelectAllOnFocus(true)
        e.setPadding(Ui.dp(a, 14), 0, Ui.dp(a, 14), 0)
        e.background = Ui.roundedBg(a, Ui.FIELD, 14, Ui.GOLD_DARK)
        return e
    }

    fun askText(a: Activity, title: String, initial: String, onOk: (String) -> Unit) {
        val col = column(a)
        val d = sheet(a, col)
        col.addView(heading(a, title))
        val input = input(a, initial)
        col.addView(input, lp(MATCH, Ui.dp(a, 48)).also { it.topMargin = Ui.dp(a, 10) })
        addBtn(a, col, d, "Save", true) { onOk(input.text.toString().trim()) }
        d.show()
    }

    fun askPin(a: Activity, title: String, onOk: (String) -> Unit) {
        val col = column(a)
        val d = sheet(a, col)
        col.addView(heading(a, title))
        val input = input(a, "", "PIN")
        input.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        col.addView(input, lp(MATCH, Ui.dp(a, 48)).also { it.topMargin = Ui.dp(a, 10) })
        addBtn(a, col, d, "OK", true) { onOk(input.text.toString().trim()) }
        d.show()
        input.requestFocus()
    }

    fun confirm(a: Activity, title: String, message: String, yes: String, gold: Boolean = true, onNo: (() -> Unit)? = null, onYes: () -> Unit) {
        val col = column(a)
        val d = sheet(a, col)
        col.addView(heading(a, title))
        col.addView(note(a, message))
        addBtn(a, col, d, yes, gold) { onYes() }
        addBtn(a, col, d, "Cancel") { onNo?.invoke() }
        d.show()
    }

    fun toast(a: Activity, msg: String) = android.widget.Toast.makeText(a, msg, android.widget.Toast.LENGTH_SHORT).show()
}
