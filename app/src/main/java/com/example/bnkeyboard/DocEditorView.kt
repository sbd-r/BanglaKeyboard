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

// A signature on a page. Position and width are fractions of the page, and angle is in degrees,
// so the same layout is kept whatever the display or export size is.
class PlacedSignature(
    val bitmap: Bitmap,
    var cx: Float,
    var cy: Float,
    var widthFrac: Float,
    var angle: Float = 0f
)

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
    private var lastPairAngle = 0.0

    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(79, 140, 255)
        style = Paint.Style.STROKE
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

    // Turns the selected signature by 90 degrees
    fun rotateSelected() {
        selected?.let { it.angle = (it.angle + 90f) % 360f }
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

    // Unrotated signature rectangle in page pixels
    private fun rectInPage(s: PlacedSignature, w: Float, h: Float): RectF {
        val wPx = s.widthFrac * w
        val hPx = wPx * s.bitmap.height / s.bitmap.width
        val cx = s.cx * w
        val cy = s.cy * h
        return RectF(cx - wPx / 2, cy - hPx / 2, cx + wPx / 2, cy + hPx / 2)
    }

    // Does the point (in page pixels) fall inside the rotated signature?
    private fun hit(s: PlacedSignature, px: Float, py: Float, w: Float, h: Float): Boolean {
        val cx = s.cx * w
        val cy = s.cy * h
        val a = Math.toRadians(s.angle.toDouble())
        val ca = Math.cos(a).toFloat()
        val sa = Math.sin(a).toFloat()
        val dx = px - cx
        val dy = py - cy
        // rotate the point back by the signature's angle
        val lx = dx * ca + dy * sa + cx
        val ly = -dx * sa + dy * ca + cy
        return rectInPage(s, w, h).contains(lx, ly)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val p = page ?: return
        val w = p.width.toFloat()
        val h = p.height.toFloat()

        // Draw in page coordinates, then the transform maps them to the screen
        canvas.save()
        canvas.translate(offX, offY)
        canvas.scale(fitScale, fitScale)
        canvas.drawBitmap(p, 0f, 0f, bitmapPaint)
        for (s in currentSigs()) {
            canvas.save()
            canvas.rotate(s.angle, s.cx * w, s.cy * h)
            val r = rectInPage(s, w, h)
            canvas.drawBitmap(s.bitmap, null, r, bitmapPaint)
            if (s === selected) {
                selPaint.strokeWidth = 2f * density / fitScale
                selPaint.pathEffect = DashPathEffect(
                    floatArrayOf(10f * density / fitScale, 8f * density / fitScale), 0f
                )
                canvas.drawRect(r, selPaint)
            }
            canvas.restore()
        }
        canvas.restore()
    }

    // Angle of the line between two fingers
    private fun pairAngle(e: MotionEvent): Double =
        Math.atan2((e.getY(1) - e.getY(0)).toDouble(), (e.getX(1) - e.getX(0)).toDouble())

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(e)
        val p = page ?: return true
        val w = p.width.toFloat()
        val h = p.height.toFloat()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val px = (e.x - offX) / fitScale
                val py = (e.y - offY) / fitScale
                selected = currentSigs().asReversed().firstOrNull { hit(it, px, py, w, h) }
                dragging = selected != null
                lastX = e.x
                lastY = e.y
                invalidate()
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                dragging = false
                if (e.pointerCount == 2) lastPairAngle = pairAngle(e)
            }
            MotionEvent.ACTION_MOVE -> {
                val s = selected
                if (s != null && e.pointerCount == 2) {
                    // two fingers turn the signature
                    val a = pairAngle(e)
                    var d = a - lastPairAngle
                    if (d > Math.PI) d -= 2 * Math.PI
                    if (d < -Math.PI) d += 2 * Math.PI
                    s.angle = ((s.angle + Math.toDegrees(d)) % 360.0).toFloat()
                    lastPairAngle = a
                    invalidate()
                } else if (dragging && s != null && e.pointerCount == 1 && !scaleDetector.isInProgress) {
                    // one finger moves it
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
        for (s in sigs[index].orEmpty()) {
            c.save()
            c.rotate(s.angle, s.cx * w, s.cy * h)
            c.drawBitmap(s.bitmap, null, rectInPage(s, w, h), null)
            c.restore()
        }
        return out
    }
}
