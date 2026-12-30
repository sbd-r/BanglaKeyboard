package com.example.bnkeyboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View

// A pad where you draw with a finger, like a pen. Colour and thickness apply to the next strokes.
class SignaturePadView(context: Context) : View(context) {

    private class Stroke(val path: Path, val color: Int, val width: Float)

    private val density = context.resources.displayMetrics.density
    private val strokes = mutableListOf<Stroke>()
    private var current: Stroke? = null

    var inkColor: Int = Color.BLACK
    var inkWidthDp: Float = 4f

    init {
        setBackgroundColor(Color.WHITE)
    }

    private fun paintFor(color: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val s = Stroke(Path().apply { moveTo(e.x, e.y) }, inkColor, inkWidthDp * density)
                current = s
                strokes.add(s)
            }
            MotionEvent.ACTION_MOVE -> current?.path?.lineTo(e.x, e.y)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> current = null
        }
        invalidate()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        strokes.forEach { canvas.drawPath(it.path, paintFor(it.color, it.width)) }
    }

    fun clear() {
        strokes.clear()
        current = null
        invalidate()
    }

    fun hasInk(): Boolean = strokes.isNotEmpty()

    // Whole pad with white paper behind the ink (used for keyboard signature insertion)
    fun toBitmap(): Bitmap {
        val bmp = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        strokes.forEach { c.drawPath(it.path, paintFor(it.color, it.width)) }
        return bmp
    }

    // Only the ink, cropped and transparent (used when placing a signature on a document)
    fun toInkBitmap(): Bitmap? {
        if (strokes.isEmpty()) return null
        val bounds = RectF()
        strokes.forEachIndexed { i, s ->
            val r = RectF()
            s.path.computeBounds(r, true)
            r.inset(-s.width / 2, -s.width / 2)
            if (i == 0) bounds.set(r) else bounds.union(r)
        }
        val w = bounds.width().toInt().coerceAtLeast(1)
        val h = bounds.height().toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.translate(-bounds.left, -bounds.top)
        strokes.forEach { c.drawPath(it.path, paintFor(it.color, it.width)) }
        return bmp
    }
}
