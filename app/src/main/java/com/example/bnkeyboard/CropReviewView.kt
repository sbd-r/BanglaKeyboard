package com.example.bnkeyboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.min

// Photo review after a capture: the whole photo with four draggable corners (like CamScanner's crop).
// Corners are stored as fractions (0..1) of the photo, in the order TL, TR, BR, BL.
class CropReviewView(context: Context) : View(context) {

    private val density = context.resources.displayMetrics.density
    private var image: Bitmap? = null
    private val pts = mutableListOf(PointF(0f, 0f), PointF(1f, 0f), PointF(1f, 1f), PointF(0f, 1f))
    private var active = -1
    private val imgRect = RectF()
    private val path = Path()

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Theme.GOLD
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val fillPaint = Paint().apply {
        color = tint(Theme.GOLD, 40)
        style = Paint.Style.FILL
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Theme.GOLD
        style = Paint.Style.FILL
    }

    fun setImage(bmp: Bitmap, corners: List<PointF>) {
        image = bmp
        corners.forEachIndexed { i, p -> pts[i].set(p.x, p.y) }
        invalidate()
    }

    fun corners(): List<PointF> = pts.map { PointF(it.x, it.y) }

    // Fits the photo in the view, keeping its shape
    private fun fit(bmp: Bitmap) {
        val s = min(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
        val w = bmp.width * s
        val h = bmp.height * s
        val left = (width - w) / 2f
        val top = (height - h) / 2f
        imgRect.set(left, top, left + w, top + h)
    }

    private fun toView(p: PointF) =
        PointF(imgRect.left + p.x * imgRect.width(), imgRect.top + p.y * imgRect.height())

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = image ?: return
        fit(bmp)
        canvas.drawBitmap(bmp, null, imgRect, null)
        val q = pts.map { toView(it) }
        path.reset()
        path.moveTo(q[0].x, q[0].y)
        for (i in 1..3) path.lineTo(q[i].x, q[i].y)
        path.close()
        canvas.drawPath(path, fillPaint)
        canvas.drawPath(path, linePaint)
        val radius = 11f * density
        q.forEach { canvas.drawCircle(it.x, it.y, radius, handlePaint) }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val bmp = image ?: return false
        fit(bmp)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                var best = -1
                var bestD = Float.MAX_VALUE
                pts.forEachIndexed { i, p ->
                    val v = toView(p)
                    val d = Math.hypot((e.x - v.x).toDouble(), (e.y - v.y).toDouble()).toFloat()
                    if (d < bestD) {
                        bestD = d
                        best = i
                    }
                }
                active = if (bestD <= 48f * density) best else -1
            }
            MotionEvent.ACTION_MOVE -> if (active >= 0 && imgRect.width() > 0f) {
                val nx = ((e.x - imgRect.left) / imgRect.width()).coerceIn(0f, 1f)
                val ny = ((e.y - imgRect.top) / imgRect.height()).coerceIn(0f, 1f)
                pts[active].set(nx, ny)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> active = -1
        }
        return true
    }
}
