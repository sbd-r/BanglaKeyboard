package com.example.bnkeyboard

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Auto enhance for scanned pages. For each colour channel it:
//  1. estimates the paper colour and shadow from a small, heavily smoothed background map,
//     and divides the page by it, so the paper turns white and uneven light is removed
//  2. sets a black point from the darkest ink, so text reaches full black and grey haze goes away
//  3. darkens the mid-tones a little, so faint ink reads darker
//  4. sharpens the strokes with a small unsharp mask, so blurry edges look crisper
// binarize = true gives black text on white (the B&W filter).
object DocEnhancer {

    private const val SMALL = 4            // background map is 1/4 of the page size
    private const val BG_RADIUS = 6        // in small-map pixels; wider than a stroke
    private const val INK_SHARE = 0.005    // the darkest 0.5% of pixels are treated as full ink
    private const val MAX_BLACK_POINT = 200
    private const val GAMMA_POWER = 1.35
    private const val SHARPEN_COLOR = 0.6f
    private const val SHARPEN_BW = 0.9f   // B&W text benefits from more edge contrast
    private val GAMMA = IntArray(256) { i -> Math.round(255.0 * Math.pow(i / 255.0, GAMMA_POWER)).toInt() }

    fun enhance(src: Bitmap, binarize: Boolean): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)

        val r = processChannel(IntArray(w * h) { (px[it] shr 16) and 0xFF }, w, h, binarize)
        val g = processChannel(IntArray(w * h) { (px[it] shr 8) and 0xFF }, w, h, binarize)
        val b = processChannel(IntArray(w * h) { px[it] and 0xFF }, w, h, binarize)

        val out = IntArray(w * h)
        for (i in out.indices) {
            if (binarize) {
                val lum = 0.3 * r[i] + 0.59 * g[i] + 0.11 * b[i]
                val v = if (lum > 190) 255 else 0
                out[i] = Color.rgb(v, v, v)
            } else {
                out[i] = Color.rgb(r[i], g[i], b[i])
            }
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.setPixels(out, 0, w, 0, 0, w, h)
        return bmp
    }

    // One colour channel: background removal, black point, mid-tones, then sharpening
    private fun processChannel(ch: IntArray, w: Int, h: Int, binarize: Boolean): IntArray {
        val sw = max(1, w / SMALL)
        val sh = max(1, h / SMALL)
        val small = IntArray(sw * sh) { i ->
            val x = i % sw
            val y = i / sw
            ch[min(h - 1, y * SMALL) * w + min(w - 1, x * SMALL)]
        }
        // Paper is the brightest value nearby; ink is darker, so a max filter skips the ink
        val bg = boxBlur(maxFilter(small, sw, sh, BG_RADIUS), sw, sh, BG_RADIUS)

        val norm = IntArray(w * h)
        for (y in 0 until h) {
            val gy = ((y + 0.5f) / SMALL - 0.5f).coerceIn(0f, sh - 1f)
            val y0 = gy.toInt()
            val y1 = min(y0 + 1, sh - 1)
            val ty = gy - y0
            for (x in 0 until w) {
                val gx = ((x + 0.5f) / SMALL - 0.5f).coerceIn(0f, sw - 1f)
                val x0 = gx.toInt()
                val x1 = min(x0 + 1, sw - 1)
                val tx = gx - x0
                val top = bg[y0 * sw + x0] * (1 - tx) + bg[y0 * sw + x1] * tx
                val bottom = bg[y1 * sw + x0] * (1 - tx) + bg[y1 * sw + x1] * tx
                val paper = max(1f, top * (1 - ty) + bottom * ty)
                norm[y * w + x] = (ch[y * w + x] * 255f / paper).roundToInt().coerceIn(0, 255)
            }
        }

        // Black point: the darkest few pixels become full black, so the ink stops looking grey
        val hist = IntArray(256)
        for (v in norm) hist[v]++
        val target = norm.size * INK_SHARE
        var acc = 0
        var black = 0
        for (i in 0..255) {
            acc += hist[i]
            if (acc >= target) {
                black = i
                break
            }
        }
        black = min(black, MAX_BLACK_POINT)
        val range = 255 - black
        for (i in norm.indices) {
            val stretched = ((norm[i] - black).coerceAtLeast(0) * 255) / range
            norm[i] = GAMMA[stretched.coerceIn(0, 255)]
        }

        // Unsharp mask: adds back the edge contrast that the blur softened
        val amount = if (binarize) SHARPEN_BW else SHARPEN_COLOR
        val blur = boxBlur(norm, w, h, 1)
        return IntArray(w * h) { i ->
            (norm[i] + (norm[i] - blur[i]) * amount).roundToInt().coerceIn(0, 255)
        }
    }

    private fun maxFilter(src: IntArray, w: Int, h: Int, r: Int): IntArray {
        val tmp = IntArray(w * h)
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var m = 0
            for (dx in -r..r) m = max(m, src[y * w + (x + dx).coerceIn(0, w - 1)])
            tmp[y * w + x] = m
        }
        for (y in 0 until h) for (x in 0 until w) {
            var m = 0
            for (dy in -r..r) m = max(m, tmp[(y + dy).coerceIn(0, h - 1) * w + x])
            out[y * w + x] = m
        }
        return out
    }

    private fun boxBlur(src: IntArray, w: Int, h: Int, r: Int): IntArray {
        val n = 2 * r + 1
        val tmp = IntArray(w * h)
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0
            for (dx in -r..r) s += src[y * w + (x + dx).coerceIn(0, w - 1)]
            tmp[y * w + x] = s / n
        }
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0
            for (dy in -r..r) s += tmp[(y + dy).coerceIn(0, h - 1) * w + x]
            out[y * w + x] = s / n
        }
        return out
    }
}
