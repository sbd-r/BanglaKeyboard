package com.example.bnkeyboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.min

// A placed signature. Position and width are in document pixels, so the saved file keeps the original size.
class PlacedSignature(val bitmap: Bitmap, var cx: Float, var cy: Float, var width: Float) {
    val height: Float get() = width * bitmap.height / bitmap.width
    fun rect(): RectF = RectF(cx - width / 2, cy - height / 2, cx + width / 2, cy + height / 2)
}

class DocEditorView(context: Context) : View(context) {

    private val density = context.resources.displayMetrics.density
    private var doc: Bitmap? = null
    private val sigs = mutableListOf<PlacedSignature>()
    var selected: PlacedSignature? = null
        private set

    private var fitScale = 1f
    private var offX = 0f
    private var offY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false

    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(79, 140, 255)
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        pathEffect = DashPathEffect(floatArrayOf(10f * density, 8f * density), 0f)
    }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private val scaleDetector = ScaleGestureDetector(context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val s = selected ?: return true
                val d = doc ?: return true
                s.width = (s.width * detector.scaleFactor).coerceIn(20f, d.width * 1.5f)
                invalidate()
                return true
            }
        })

    init {
        setBackgroundColor(Color.rgb(40, 40, 48))
    }

    fun setDocument(bmp: Bitmap) {
        doc = bmp
        sigs.clear()
        selected = null
        fit()
        invalidate()
    }

    fun hasDocument(): Boolean = doc != null

    fun addSignature(bmp: Bitmap) {
        val d = doc ?: return
        val s = PlacedSignature(bmp, d.width / 2f, d.height / 2f, d.width * 0.3f)
        sigs.add(s)
        selected = s
        invalidate()
    }

    fun deleteSelected() {
        selected?.let { sigs.remove(it) }
        selected = null
        invalidate()
    }

    private fun fit() {
        val d = doc ?: return
        if (width == 0 || height == 0) return
        fitScale = min(width.toFloat() / d.width, height.toFloat() / d.height)
        offX = (width - d.width * fitScale) / 2f
        offY = (height - d.height * fitScale) / 2f
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fit()
    }

    // Document-pixel rect converted to view pixels
    private fun viewRect(s: PlacedSignature): RectF {
        val r = s.rect()
        return RectF(
            offX + r.left * fitScale, offY + r.top * fitScale,
            offX + r.right * fitScale, offY + r.bottom * fitScale
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val d = doc ?: return
        canvas.drawBitmap(d, null,
            RectF(offX, offY, offX + d.width * fitScale, offY + d.height * fitScale), bitmapPaint)
        for (s in sigs) {
            val vr = viewRect(s)
            canvas.drawBitmap(s.bitmap, null, vr, bitmapPaint)
            if (s === selected) canvas.drawRect(vr, selPaint)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val dx = (e.x - offX) / fitScale
                val dy = (e.y - offY) / fitScale
                // top-most (last added) signature under the finger wins
                selected = sigs.asReversed().firstOrNull { it.rect().contains(dx, dy) }
                dragging = selected != null
                lastX = e.x
                lastY = e.y
                invalidate()
            }
            MotionEvent.ACTION_POINTER_DOWN -> dragging = false   // two fingers: resize, not move
            MotionEvent.ACTION_MOVE -> {
                val s = selected
                if (dragging && s != null && e.pointerCount == 1 && !scaleDetector.isInProgress) {
                    s.cx += (e.x - lastX) / fitScale
                    s.cy += (e.y - lastY) / fitScale
                    invalidate()
                }
                lastX = e.x
                lastY = e.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }

    // The document with all signatures drawn at full resolution
    fun exportBitmap(): Bitmap? {
        val d = doc ?: return null
        val result = d.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(result)
        sigs.forEach { c.drawBitmap(it.bitmap, null, it.rect(), null) }
        return result
    }
}
