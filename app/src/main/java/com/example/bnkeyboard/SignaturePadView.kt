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
// Strokes are drawn as smooth curves through the touch points.
class SignaturePadView(context: Context) : View(context) {

    private class Stroke(val color: Int, val width: Float, val paint: Paint, startX: Float, startY: Float) {
        val path = Path().apply { moveTo(startX, startY) }
        var lastX = startX
        var lastY = startY
    }

    private val density = context.resources.displayMetrics.density
    private val strokes = mutableListOf<Stroke>()
    private var current: Stroke? = null

    var inkColor: Int = Color.BLACK
    var inkWidthDp: Float = 4f

    // Studio only: a baseline with a "Sign here on the line" hint. Never part of the saved ink.
    var showBaseline: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private val baselinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(200, 205, 215)
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(150, 156, 172)
        textSize = 14f * density
        textAlign = Paint.Align.CENTER
    }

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
                val width = inkWidthDp * density
                val s = Stroke(inkColor, width, paintFor(inkColor, width), e.x, e.y)
                current = s
                strokes.add(s)
            }
            MotionEvent.ACTION_MOVE -> {
                val s = current ?: return true
                // Batched historical samples first, so fast strokes stay smooth
                for (i in 0 until e.historySize) addPoint(s, e.getHistoricalX(i), e.getHistoricalY(i))
                addPoint(s, e.x, e.y)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                current?.let { it.path.lineTo(it.lastX, it.lastY) }
                current = null
            }
        }
        invalidate()
        return true
    }

    // Quadratic curve from the last point to the midpoint of the new one
    private fun addPoint(s: Stroke, x: Float, y: Float) {
        val mx = (s.lastX + x) / 2f
        val my = (s.lastY + y) / 2f
        s.path.quadTo(s.lastX, s.lastY, mx, my)
        s.lastX = x
        s.lastY = y
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (showBaseline) {
            val y = height * 0.72f
            canvas.drawLine(width * 0.08f, y, width * 0.92f, y, baselinePaint)
            if (strokes.isEmpty()) {
                canvas.drawText("Sign here on the line", width / 2f, y - 10f * density, hintPaint)
            }
        }
        strokes.forEach { canvas.drawPath(it.path, it.paint) }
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
        strokes.forEach { c.drawPath(it.path, it.paint) }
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
        strokes.forEach { c.drawPath(it.path, it.paint) }
        return bmp
    }
}
