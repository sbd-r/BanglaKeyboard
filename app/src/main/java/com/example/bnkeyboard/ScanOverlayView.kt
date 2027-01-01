package com.example.bnkeyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot

// Cyan edge outline with four draggable corner handles.
// Corners are kept in view pixels, in this order: top-left, top-right, bottom-right, bottom-left.
class ScanOverlayView(context: Context) : View(context) {

    // Called when the user drags a corner, so the screen can switch from auto to manual
    var onUserDrag: (() -> Unit)? = null

    var showCrop: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    private val pts = Array(4) { PointF() }
    private var placed = false
    private var dragIndex = -1
    private val grabRadius = context.dp(28).toFloat()
    private val handleRadius = context.dp(9).toFloat()
    private val path = Path()

    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Theme.TEAL
        style = Paint.Style.STROKE
        strokeWidth = context.dp(2).toFloat()
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(34, 46, 196, 201)
        style = Paint.Style.FILL
    }
    private val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Theme.TEAL
        style = Paint.Style.FILL
    }
    private val handleRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Theme.BG
        style = Paint.Style.STROKE
        strokeWidth = context.dp(3).toFloat()
    }

    fun setCorners(list: List<PointF>) {
        for (i in 0..3) pts[i].set(list[i])
        placed = true
        invalidate()
    }

    fun corners(): List<PointF> = pts.map { PointF(it.x, it.y) }

    // Default crop: a centred box with a little margin around the page
    fun resetInset() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w == 0f || h == 0f) return
        val mx = w * 0.10f
        val my = h * 0.12f
        setCorners(listOf(PointF(mx, my), PointF(w - mx, my), PointF(w - mx, h - my), PointF(mx, h - my)))
    }

    // Whole frame, used when cropping is off
    fun resetFull() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w == 0f || h == 0f) return
        setCorners(listOf(PointF(0f, 0f), PointF(w, 0f), PointF(w, h), PointF(0f, h)))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (!placed) resetInset()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!showCrop || !placed) return
        path.reset()
        path.moveTo(pts[0].x, pts[0].y)
        path.lineTo(pts[1].x, pts[1].y)
        path.lineTo(pts[2].x, pts[2].y)
        path.lineTo(pts[3].x, pts[3].y)
        path.close()
        canvas.drawPath(path, fillPaint)
        canvas.drawPath(path, edgePaint)
        for (p in pts) {
            canvas.drawCircle(p.x, p.y, handleRadius, handleFill)
            canvas.drawCircle(p.x, p.y, handleRadius, handleRing)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!showCrop || !placed) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragIndex = nearestHandle(e.x, e.y)
                return dragIndex >= 0
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragIndex < 0) return false
                pts[dragIndex].set(
                    e.x.coerceIn(0f, width.toFloat()),
                    e.y.coerceIn(0f, height.toFloat())
                )
                invalidate()
                onUserDrag?.invoke()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragIndex = -1
                return true
            }
        }
        return false
    }

    private fun nearestHandle(x: Float, y: Float): Int {
        var best = -1
        var bestDistance = grabRadius
        for (i in pts.indices) {
            val d = hypot(pts[i].x - x, pts[i].y - y)
            if (d <= bestDistance) {
                bestDistance = d
                best = i
            }
        }
        return best
    }
}
