package com.example.bnkeyboard

import androidx.camera.core.ImageProxy
import kotlin.math.max
import kotlin.math.min

// Finds the bright page in a camera frame and returns its bounding box as fractions (0..1)
// of the raw sensor frame, as [left, top, right, bottom].
// Method: sample a coarse grid of luminance values, threshold at the mean brightness,
// then keep the outermost rows and columns where most cells are bright.
// This is a light heuristic for a page on a darker surface. It is not a full quadrilateral detector.
object ScanEdgeDetector {

    fun detect(image: ImageProxy): FloatArray? {
        val plane = image.planes[0]
        val buf = plane.buffer
        val rowStride = plane.rowStride
        val pixStride = plane.pixelStride
        val w = image.width
        val h = image.height

        val step = max(4, w / 96)
        val gw = w / step
        val gh = h / step
        if (gw < 8 || gh < 8) return null

        val lum = IntArray(gw * gh)
        var sum = 0L
        for (gy in 0 until gh) {
            for (gx in 0 until gw) {
                val v = buf.get(gy * step * rowStride + gx * step * pixStride).toInt() and 0xff
                lum[gy * gw + gx] = v
                sum += v
            }
        }
        val mean = sum.toDouble() / (gw * gh)

        val rowBright = IntArray(gh)
        val colBright = IntArray(gw)
        for (gy in 0 until gh) {
            for (gx in 0 until gw) {
                if (lum[gy * gw + gx] > mean) {
                    rowBright[gy]++
                    colBright[gx]++
                }
            }
        }

        var top = -1
        var bottom = -1
        for (gy in 0 until gh) {
            if (rowBright[gy] > gw * 0.3) {
                if (top < 0) top = gy
                bottom = gy
            }
        }
        var left = -1
        var right = -1
        for (gx in 0 until gw) {
            if (colBright[gx] > gh * 0.3) {
                if (left < 0) left = gx
                right = gx
            }
        }
        if (top < 0 || left < 0 || bottom <= top || right <= left) return null

        val l = (left * step).toFloat() / w
        val t = (top * step).toFloat() / h
        val r = min(w, (right + 1) * step).toFloat() / w
        val b = min(h, (bottom + 1) * step).toFloat() / h
        if ((r - l) * (b - t) < 0.15f) return null
        return floatArrayOf(l, t, r, b)
    }
}
