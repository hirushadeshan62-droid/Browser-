package com.lightbrowser.app

import android.graphics.Bitmap
import android.graphics.Color

/** Cheap box blur for small bitmaps (used for the frosted background). */
object Blur {
    fun blur(src: Bitmap, radius: Int): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        for (i in 0 until 3) {
            boxH(px, w, h, radius)
            boxV(px, w, h, radius)
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    private fun cl(v: Int, max: Int): Int = if (v < 0) 0 else if (v > max) max else v

    private fun boxH(px: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        val tmp = IntArray(w)
        for (y in 0 until h) {
            val row = y * w
            var rs = 0
            var gs = 0
            var bs = 0
            for (i in -r..r) {
                val c = px[row + cl(i, w - 1)]
                rs += Color.red(c)
                gs += Color.green(c)
                bs += Color.blue(c)
            }
            for (x in 0 until w) {
                tmp[x] = Color.rgb(rs / div, gs / div, bs / div)
                val add = px[row + cl(x + r + 1, w - 1)]
                val sub = px[row + cl(x - r, w - 1)]
                rs += Color.red(add) - Color.red(sub)
                gs += Color.green(add) - Color.green(sub)
                bs += Color.blue(add) - Color.blue(sub)
            }
            System.arraycopy(tmp, 0, px, row, w)
        }
    }

    private fun boxV(px: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        val tmp = IntArray(h)
        for (x in 0 until w) {
            var rs = 0
            var gs = 0
            var bs = 0
            for (i in -r..r) {
                val c = px[cl(i, h - 1) * w + x]
                rs += Color.red(c)
                gs += Color.green(c)
                bs += Color.blue(c)
            }
            for (y in 0 until h) {
                tmp[y] = Color.rgb(rs / div, gs / div, bs / div)
                val add = px[cl(y + r + 1, h - 1) * w + x]
                val sub = px[cl(y - r, h - 1) * w + x]
                rs += Color.red(add) - Color.red(sub)
                gs += Color.green(add) - Color.green(sub)
                bs += Color.blue(add) - Color.blue(sub)
            }
            for (y in 0 until h) px[y * w + x] = tmp[y]
        }
    }
}
