package com.example.bnkeyboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// A signature on a page. Position and width are fractions of the page, and angle is in degrees,
// so the same layout is kept whatever the display or export size is.
class PlacedSignature(
    val bitmap: Bitmap,
    var cx: Float,
    var cy: Float,
    var widthFrac: Float,
    var angle: Float = 0f
)

// The page view. Shows one page at a time with signatures on top.
// Supports zoom (buttons or pinch on empty space), pan when zoomed,
// and a crop mode whose result is applied to the page when saving or sharing.
class DocEditorView(context: Context) : View(context) {

    companion object {
        const val DISPLAY_WIDTH = 1200
        const val MAX_ZOOM = 5f
        const val MIN_CROP = 0.1f // smallest crop side, as a fraction of the page
        const val MAX_HISTORY = 60 // undo steps kept
    }

    private val density = context.resources.displayMetrics.density
    private var source: PageSource? = null
    private var pageIndex = 0
    private var page: Bitmap? = null
    private val sigs = HashMap<Int, MutableList<PlacedSignature>>()

    // Crop per page, normalized 0..1 of the page
    private val crops = HashMap<Int, RectF>()

    // Undo and redo: full copies of all signatures before each change
    private val undoStack = ArrayDeque<Map<Int, List<PlacedSignature>>>()
    private val redoStack = ArrayDeque<Map<Int, List<PlacedSignature>>>()
    private var gestureBefore: Map<Int, List<PlacedSignature>>? = null
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    var selected: PlacedSignature? = null
        private set

    // Zoom factor and pan offset (screen pixels)
    var zoom = 1f
        private set
    private var panX = 0f
    private var panY = 0f

    // Crop mode
    var cropMode = false
        private set

    // Read-only: signatures can't be picked or moved, only zoom and pan work
    var readOnly = false
    private val cropTmp = RectF(0f, 0f, 1f, 1f)
    private var activeCorner = -1

    // Layout values, recomputed by relayout()
    private var scale = 1f          // screen pixels per page pixel, including zoom
    private var originX = 0f        // screen position of the visible region's top-left
    private var originY = 0f
    private var cropL = 0f         // visible region's top-left in page pixels
    private var cropT = 0f
    private var visW = 0f          // visible region size in page pixels
    private var visH = 0f

    // Called whenever zoom, pan, crop or page changes so the activity can refresh its buttons
    var onChanged: (() -> Unit)? = null

    // "Place Signature Here" box, as page fractions (left, top, right, bottom). Shown in edit mode
    // on a page that has no signature yet. It is part of the page, so zoom moves it with the page.
    var placeHint: RectF? = RectF(0.56f, 0.60f, 0.92f, 0.66f)
    var onPlaceHintTapped: (() -> Unit)? = null
    var onDoubleTapPage: (() -> Unit)? = null

    private var tapX = 0f
    private var tapY = 0f
    private var tapOnHint = false
    private var tapMoved = false
    private val doubleTap = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            onDoubleTapPage?.invoke()
            return true
        }
    })
    private val hintLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Theme.GOLD
        style = Paint.Style.STROKE
    }
    private val hintFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(34, 212, 175, 55)
        style = Paint.Style.FILL
    }
    private val hintHandle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Theme.GOLD
        style = Paint.Style.FILL
    }
    private val hintText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Theme.GOLD
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false
    private var panning = false
    private var zoomGesture = false
    private var lastPairAngle = 0.0

    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(79, 140, 255)
        style = Paint.Style.STROKE
    }
    private val dimPaint = Paint().apply { color = Color.argb(150, 0, 0, 0) }
    private val cropPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(79, 140, 255)
        style = Paint.Style.FILL
    }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private val scaleDetector = ScaleGestureDetector(context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (zoomGesture) {
                    zoomBy(detector.scaleFactor)
                    return true
                }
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
        crops.clear()
        undoStack.clear()
        redoStack.clear()
        gestureBefore = null
        selected = null
        cropMode = false
        pageIndex = 0
        loadPage()
    }

    fun goToPage(i: Int) {
        if (pageCount == 0) return
        pageIndex = i.coerceIn(0, pageCount - 1)
        selected = null
        cropMode = false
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
        zoom = 1f
        panX = 0f
        panY = 0f
        relayout()
        invalidate()
    }

    fun addSignature(bmp: Bitmap) {
        if (page == null || cropMode) return
        recordBefore()
        // Lands inside the "Place Signature Here" box when it is showing, otherwise in the middle
        val hint = placeHint
        val s = if (hint != null && !readOnly && currentSigs().isEmpty()) {
            PlacedSignature(bmp, (hint.left + hint.right) / 2f, (hint.top + hint.bottom) / 2f, hint.width())
        } else {
            PlacedSignature(bmp, 0.5f, 0.5f, 0.3f)
        }
        currentSigs().add(s)
        selected = s
        invalidate()
        onChanged?.invoke()
    }

    // Removes the selected signature or highlight (undoable)
    fun deleteSelected() {
        val s = selected ?: return
        recordBefore()
        currentSigs().remove(s)
        selected = null
        invalidate()
        onChanged?.invoke()
    }

    // Turns the selected signature by 90 degrees (undoable)
    fun rotateSelected() {
        val s = selected ?: return
        recordBefore()
        s.angle = (s.angle + 90f) % 360f
        invalidate()
        onChanged?.invoke()
    }

    // ---------- Undo / redo ----------

    // Copies every page's items, so later edits don't change the saved state
    private fun copyAll(): Map<Int, List<PlacedSignature>> {
        val out = HashMap<Int, List<PlacedSignature>>()
        for ((k, list) in sigs) {
            out[k] = list.map { PlacedSignature(it.bitmap, it.cx, it.cy, it.widthFrac, it.angle) }
        }
        return out
    }

    // True when both states hold the same items in the same places (empty pages count as none)
    private fun sameAs(a: Map<Int, List<PlacedSignature>>, b: Map<Int, List<PlacedSignature>>): Boolean {
        for (p in (a.keys + b.keys).toSet()) {
            val x = a[p].orEmpty()
            val y = b[p].orEmpty()
            if (x.size != y.size) return false
            for (i in x.indices) {
                val s = x[i]
                val t = y[i]
                if (s.bitmap !== t.bitmap || s.cx != t.cx || s.cy != t.cy ||
                    s.widthFrac != t.widthFrac || s.angle != t.angle) return false
            }
        }
        return true
    }

    // Called before a change: saves the current state and clears redo
    private fun recordBefore() = pushHistory(copyAll())

    private fun pushHistory(before: Map<Int, List<PlacedSignature>>) {
        undoStack.addLast(before)
        if (undoStack.size > MAX_HISTORY) undoStack.removeFirst()
        redoStack.clear()
        onChanged?.invoke()
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        val state = undoStack.removeLast()
        redoStack.addLast(copyAll())
        restore(state)
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val state = redoStack.removeLast()
        undoStack.addLast(copyAll())
        restore(state)
    }

    private fun restore(state: Map<Int, List<PlacedSignature>>) {
        sigs.clear()
        for ((k, list) in state) {
            sigs[k] = list.map { PlacedSignature(it.bitmap, it.cx, it.cy, it.widthFrac, it.angle) }.toMutableList()
        }
        selected = null
        invalidate()
        onChanged?.invoke()
    }

    // ---------- Zoom ----------

    fun zoomBy(factor: Float) {
        val z = (zoom * factor).coerceIn(1f, MAX_ZOOM)
        if (z == zoom) return
        zoom = z
        if (zoom == 1f) {
            panX = 0f
            panY = 0f
        }
        relayout()
        invalidate()
    }

    // ---------- Crop ----------

    fun startCrop() {
        if (page == null) return
        cropMode = true
        selected = null
        cropTmp.set(crops[pageIndex] ?: RectF(0f, 0f, 1f, 1f))
        zoom = 1f
        panX = 0f
        panY = 0f
        relayout()
        invalidate()
    }

    fun applyCrop() {
        if (!cropMode) return
        val full = cropTmp.left <= 0.001f && cropTmp.top <= 0.001f &&
            cropTmp.right >= 0.999f && cropTmp.bottom >= 0.999f
        if (full) crops.remove(pageIndex) else crops[pageIndex] = RectF(cropTmp)
        cropMode = false
        zoom = 1f
        panX = 0f
        panY = 0f
        relayout()
        invalidate()
    }

    fun cancelCrop() {
        if (!cropMode) return
        cropMode = false
        relayout()
        invalidate()
    }

    // Removes the crop of this page (in crop mode it resets the box to the full page)
    fun resetCrop() {
        crops.remove(pageIndex)
        cropTmp.set(0f, 0f, 1f, 1f)
        relayout()
        invalidate()
    }

    // ---------- Layout ----------

    // Works out the scale and origin for the visible region of the page
    private fun relayout() {
        val p = page
        if (p != null && width > 0 && height > 0) {
            val vc = if (cropMode) RectF(0f, 0f, 1f, 1f)
                     else crops[pageIndex] ?: RectF(0f, 0f, 1f, 1f)
            cropL = vc.left * p.width
            cropT = vc.top * p.height
            visW = vc.width() * p.width
            visH = vc.height() * p.height
            val fit = min(width / visW, height / visH)
            scale = fit * zoom
            val dw = visW * scale
            val dh = visH * scale
            // Pan stays within the page edges
            val mx = max(0f, (dw - width) / 2f)
            val my = max(0f, (dh - height) / 2f)
            panX = panX.coerceIn(-mx, mx)
            panY = panY.coerceIn(-my, my)
            originX = (width - dw) / 2f + panX
            originY = (height - dh) / 2f + panY
        }
        onChanged?.invoke()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        relayout()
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

    private fun toPageX(sx: Float) = (sx - originX) / scale + cropL
    private fun toPageY(sy: Float) = (sy - originY) / scale + cropT

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val p = page ?: return
        val w = p.width.toFloat()
        val h = p.height.toFloat()

        canvas.save()
        if (!cropMode) {
            // Only the cropped part of the page is visible
            canvas.clipRect(originX, originY, originX + visW * scale, originY + visH * scale)
        }
        canvas.translate(originX, originY)
        canvas.scale(scale, scale)
        canvas.translate(-cropL, -cropT)
        canvas.drawBitmap(p, 0f, 0f, bitmapPaint)
        for (s in currentSigs()) {
            canvas.save()
            canvas.rotate(s.angle, s.cx * w, s.cy * h)
            val r = rectInPage(s, w, h)
            canvas.drawBitmap(s.bitmap, null, r, bitmapPaint)
            if (s === selected) {
                selPaint.strokeWidth = 2f * density / scale
                selPaint.pathEffect = DashPathEffect(
                    floatArrayOf(10f * density / scale, 8f * density / scale), 0f
                )
                canvas.drawRect(r, selPaint)
            }
            canvas.restore()
        }
        val hint = placeHint
        if (!readOnly && !cropMode && hint != null && currentSigs().isEmpty()) {
            drawPlaceHint(canvas, hint, w, h)
        }
        canvas.restore()

        if (cropMode) drawCropOverlay(canvas, w, h)
    }

    // Gold box with corner handles. Sizes are divided by the scale so they stay the same on screen.
    private fun drawPlaceHint(canvas: Canvas, hint: RectF, w: Float, h: Float) {
        val r = RectF(hint.left * w, hint.top * h, hint.right * w, hint.bottom * h)
        hintLine.strokeWidth = 2f * density / scale
        canvas.drawRect(r, hintFill)
        canvas.drawRect(r, hintLine)
        val radius = 5f * density / scale
        canvas.drawCircle(r.left, r.top, radius, hintHandle)
        canvas.drawCircle(r.right, r.top, radius, hintHandle)
        canvas.drawCircle(r.right, r.bottom, radius, hintHandle)
        canvas.drawCircle(r.left, r.bottom, radius, hintHandle)
        hintText.textSize = 13f * density / scale
        canvas.drawText("Place Signature Here", r.centerX(), r.centerY() + hintText.textSize / 3f, hintText)
    }

    // True when a page point is inside the placement box and the box is showing
    private fun hintContains(px: Float, py: Float, w: Float, h: Float): Boolean {
        val hint = placeHint ?: return false
        if (readOnly || currentSigs().isNotEmpty()) return false
        return px in hint.left * w..hint.right * w && py in hint.top * h..hint.bottom * h
    }

    private fun drawCropOverlay(canvas: Canvas, w: Float, h: Float) {
        val l = originX + cropTmp.left * w * scale
        val t = originY + cropTmp.top * h * scale
        val r = originX + cropTmp.right * w * scale
        val b = originY + cropTmp.bottom * h * scale
        val vw = width.toFloat()
        val vh = height.toFloat()
        // Dim everything outside the crop box
        canvas.drawRect(0f, 0f, vw, t, dimPaint)
        canvas.drawRect(0f, b, vw, vh, dimPaint)
        canvas.drawRect(0f, t, l, b, dimPaint)
        canvas.drawRect(r, t, vw, b, dimPaint)
        canvas.drawRect(l, t, r, b, cropPaint)
        val radius = 9f * density
        canvas.drawCircle(l, t, radius, handlePaint)
        canvas.drawCircle(r, t, radius, handlePaint)
        canvas.drawCircle(l, b, radius, handlePaint)
        canvas.drawCircle(r, b, radius, handlePaint)
    }

    // Angle of the line between two fingers
    private fun pairAngle(e: MotionEvent): Double =
        Math.atan2((e.getY(1) - e.getY(0)).toDouble(), (e.getX(1) - e.getX(0)).toDouble())

    // In crop mode, dragging a corner moves that corner of the crop box
    private fun handleCrop(e: MotionEvent): Boolean {
        val p = page ?: return true
        val w = p.width.toFloat()
        val h = p.height.toFloat()
        val left = originX + cropTmp.left * w * scale
        val right = originX + cropTmp.right * w * scale
        val top = originY + cropTmp.top * h * scale
        val bottom = originY + cropTmp.bottom * h * scale
        val xs = floatArrayOf(left, right, left, right)
        val ys = floatArrayOf(top, top, bottom, bottom)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                var best = -1
                var bestD = Float.MAX_VALUE
                for (i in 0..3) {
                    val d = hypot(e.x - xs[i], e.y - ys[i])
                    if (d < bestD) {
                        bestD = d
                        best = i
                    }
                }
                activeCorner = if (bestD <= 48f * density) best else -1
            }
            MotionEvent.ACTION_MOVE -> if (activeCorner >= 0) {
                val nx = ((e.x - originX) / (w * scale)).coerceIn(0f, 1f)
                val ny = ((e.y - originY) / (h * scale)).coerceIn(0f, 1f)
                when (activeCorner) {
                    0 -> {
                        cropTmp.left = min(nx, cropTmp.right - MIN_CROP)
                        cropTmp.top = min(ny, cropTmp.bottom - MIN_CROP)
                    }
                    1 -> {
                        cropTmp.right = max(nx, cropTmp.left + MIN_CROP)
                        cropTmp.top = min(ny, cropTmp.bottom - MIN_CROP)
                    }
                    2 -> {
                        cropTmp.left = min(nx, cropTmp.right - MIN_CROP)
                        cropTmp.bottom = max(ny, cropTmp.top + MIN_CROP)
                    }
                    3 -> {
                        cropTmp.right = max(nx, cropTmp.left + MIN_CROP)
                        cropTmp.bottom = max(ny, cropTmp.top + MIN_CROP)
                    }
                }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> activeCorner = -1
        }
        return true
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (cropMode) return handleCrop(e)
        doubleTap.onTouchEvent(e)
        scaleDetector.onTouchEvent(e)
        val p = page ?: return true
        val w = p.width.toFloat()
        val h = p.height.toFloat()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val px = toPageX(e.x)
                val py = toPageY(e.y)
                selected = if (readOnly) null
                    else currentSigs().asReversed().firstOrNull { hit(it, px, py, w, h) }
                // A drag, pinch or turn on a signature is one undo step, saved when the finger lifts
                gestureBefore = if (selected != null) copyAll() else null
                tapX = e.x
                tapY = e.y
                tapMoved = false
                tapOnHint = selected == null && hintContains(px, py, w, h)
                dragging = selected != null
                // Pinch zooms the page when no signature is under the fingers
                zoomGesture = selected == null
                panning = selected == null && zoom > 1f
                lastX = e.x
                lastY = e.y
                invalidate()
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                dragging = false
                panning = false
                tapOnHint = false
                if (e.pointerCount == 2) lastPairAngle = pairAngle(e)
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(e.x - tapX, e.y - tapY) > 10f * density) tapMoved = true
                val s = selected
                if (s != null && e.pointerCount == 2 && !zoomGesture) {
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
                    s.cx += (e.x - lastX) / scale / w
                    s.cy += (e.y - lastY) / scale / h
                    invalidate()
                } else if (panning && e.pointerCount == 1 && !scaleDetector.isInProgress) {
                    // one finger pans a zoomed page
                    panX += e.x - lastX
                    panY += e.y - lastY
                    relayout()
                    invalidate()
                }
                lastX = e.x
                lastY = e.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                gestureBefore?.let { before ->
                    if (!sameAs(before, sigs)) pushHistory(before)
                }
                gestureBefore = null
                // A plain tap on the placement box opens the signature studio
                if (e.actionMasked == MotionEvent.ACTION_UP && tapOnHint && !tapMoved) {
                    onPlaceHintTapped?.invoke()
                }
                tapOnHint = false
                dragging = false
                panning = false
            }
        }
        return true
    }

    // The current page without signatures, for text recognition
    fun pageForOcr(): Bitmap? {
        val src = source ?: return null
        if (pageIndex !in 0 until src.count) return null
        return src.render(pageIndex, 1600)
    }

    // One page with its signatures drawn at the requested width, cropped if a crop is set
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
        val crop = crops[index] ?: return out
        val l = (crop.left * w).roundToInt().coerceIn(0, out.width - 1)
        val t = (crop.top * h).roundToInt().coerceIn(0, out.height - 1)
        val r = (crop.right * w).roundToInt().coerceIn(l + 1, out.width)
        val b = (crop.bottom * h).roundToInt().coerceIn(t + 1, out.height)
        val cut = Bitmap.createBitmap(out, l, t, r - l, b - t)
        if (cut !== out) out.recycle()
        return cut
    }
}
