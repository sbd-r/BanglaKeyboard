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

// A signature on a page. Position and width are fractions of the page,
// so the same layout is kept whatever the display or export size is.
class PlacedSignature(val bitmap: Bitmap, var cx: Float, var cy: Float, var widthFrac: Float)

class DocEditorView(context: Context) : View(context) {

    companion object {
        const val DISPLAY_WIDTH = 1200
    }

    private val density = context.resources.displayMetrics.density
    private var source: PageSource? = null
    private var pageIndex = 0
    private var page: Bitmap? = null
    private val sigs = HashMap<Int, MutableList<PlacedSignature>>()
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
                s.widthFrac = (s.widthFrac * detector.scaleFactor).coerceIn(0.03f, 1f)
                invalidate()
                return true
            }
        })

    init {
        setBackgroundColor(Theme.SURFACE)
    }

    val pageCount: Int get() = source?.count ?: 0
    val currentPage: Int get() = pageIndex

    fun hasDocument(): Boolean = source != null

    private fun currentSigs(): MutableList<PlacedSignature> =
        sigs.getOrPut(pageIndex) { mutableListOf() }

    fun setSource(src: PageSource) {
        source?.close()
        source = src
        sigs.clear()
        selected = null
        pageIndex = 0
        loadPage()
    }

    fun goToPage(i: Int) {
        if (pageCount == 0) return
        pageIndex = i.coerceIn(0, pageCount - 1)
        selected = null
        loadPage()
    }

    fun release() {
        source?.close()
        source = null
        page = null
    }

    private fun loadPage() {
        val src = source ?: return
        page = src.render(pageIndex, DISPLAY_WIDTH)
        fit()
        invalidate()
    }

    fun addSignature(bmp: Bitmap) {
        if (page == null) return
        val s = PlacedSignature(bmp, 0.5f, 0.5f, 0.3f)
        currentSigs().add(s)
        selected = s
        invalidate()
    }

    fun deleteSelected() {
        selected?.let { currentSigs().remove(it) }
        selected = null
        invalidate()
    }

    private fun fit() {
        val p = page ?: return
        if (width == 0 || height == 0) return
        fitScale = min(width.toFloat() / p.width, height.toFloat() / p.height)
        offX = (width - p.width * fitScale) / 2f
        offY = (height - p.height * fitScale) / 2f
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fit()
    }

    // Signature rectangle in page pixels
    private fun rectInPage(s: PlacedSignature, w: Float, h: Float): RectF {
        val wPx = s.widthFrac * w
        val hPx = wPx * s.bitmap.height / s.bitmap.width
        val cx = s.cx * w
        val cy = s.cy * h
        return RectF(cx - wPx / 2, cy - hPx / 2, cx + wPx / 2, cy + hPx / 2)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val p = page ?: return
        val w = p.width.toFloat()
        val h = p.height.toFloat()
        canvas.drawBitmap(p, null,
            RectF(offX, offY, offX + w * fitScale, offY + h * fitScale), bitmapPaint)
        for (s in currentSigs()) {
            val r = rectInPage(s, w, h)
            val vr = RectF(
                offX + r.left * fitScale, offY + r.top * fitScale,
                offX + r.right * fitScale, offY + r.bottom * fitScale
            )
            canvas.drawBitmap(s.bitmap, null, vr, bitmapPaint)
            if (s === selected) canvas.drawRect(vr, selPaint)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(e)
        val p = page ?: return true
        val w = p.width.toFloat()
        val h = p.height.toFloat()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val px = (e.x - offX) / fitScale
                val py = (e.y - offY) / fitScale
                selected = currentSigs().asReversed().firstOrNull {
                    rectInPage(it, w, h).contains(px, py)
                }
                dragging = selected != null
                lastX = e.x
                lastY = e.y
                invalidate()
            }
            MotionEvent.ACTION_POINTER_DOWN -> dragging = false   // two fingers: resize, not move
            MotionEvent.ACTION_MOVE -> {
                val s = selected
                if (dragging && s != null && e.pointerCount == 1 && !scaleDetector.isInProgress) {
                    s.cx += (e.x - lastX) / fitScale / w
                    s.cy += (e.y - lastY) / fitScale / h
                    invalidate()
                }
                lastX = e.x
                lastY = e.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }

    // One page with its signatures drawn at the requested width
    fun exportPage(index: Int, targetW: Int): Bitmap? {
        val src = source ?: return null
        if (index !in 0 until src.count) return null
        val rendered = src.render(index, targetW)
        val out = rendered.copy(Bitmap.Config.ARGB_8888, true) ?: return null
        val w = out.width.toFloat()
        val h = out.height.toFloat()
        val c = Canvas(out)
        sigs[index]?.forEach { s -> c.drawBitmap(s.bitmap, null, rectInPage(s, w, h), null) }
        return out
    }
}
