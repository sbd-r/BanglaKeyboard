package com.example.bnkeyboard

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// AI document scanner: full-screen camera, live edge detection with draggable corners,
// auto-crop on capture, and Original / Magic Color / B&W filters.
// Opens the result in SignEditorActivity. Cancel or Back returns without changes.
class AiScannerActivity : ComponentActivity() {

    companion object {
        private const val FILTER_ORIGINAL = 0
        private const val FILTER_MAGIC = 1
        private const val FILTER_BW = 2
        private const val NEXT_LABEL = "Next: Crop & Process"
        private const val MAX_SIDE = 2400f
    }

    // Maps the upright camera frame onto the view (PreviewView uses FILL_CENTER)
    private class ViewMap(val offX: Float, val offY: Float, val imgW: Float, val imgH: Float)

    private val mainHandler = Handler(Looper.getMainLooper())
    private val captureExec: ExecutorService = Executors.newSingleThreadExecutor()
    private val analysisExec: ExecutorService = Executors.newSingleThreadExecutor()

    private lateinit var previewView: PreviewView
    private lateinit var overlay: ScanOverlayView
    private lateinit var reviewView: ImageView
    private lateinit var pill: LinearLayout
    private lateinit var pillTitle: TextView
    private lateinit var pillSub: TextView
    private lateinit var stripScroll: HorizontalScrollView
    private lateinit var stripRow: LinearLayout
    private lateinit var retakeBtn: TextView
    private lateinit var nextBtn: TextView

    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null

    private var autoMode = true
    private var cropOn = true
    private var flashOn = false
    private var filter = FILTER_ORIGINAL
    private var busy = false
    private var locked = false
    private var detectedBox: FloatArray? = null      // smoothed, in display space (0..1)
    private var detectedRotation = 90
    private var ratio = AspectRatio.RATIO_4_3
    private var frameAspect = 3f / 4f   // upright live frame, width / height (portrait)

    // Review state: the upright frame, its crop corners (0..1) and the processed result
    private var raw: Bitmap? = null
    private var rawCorners: List<PointF>? = null
    private var result: Bitmap? = null
    private lateinit var cropView: CropReviewView
    private lateinit var resetBtn: TextView
    private lateinit var shutterFlash: View
    private var autoCorners: List<PointF>? = null

    // Book mode: the photo is a two-page spread, cut at the spine into two pages
    private var bookMode = false

    // Auto shot: takes the photo once the page has stayed still for about a second
    private var autoShot = true
    private var stableSince = 0L

    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            startCamera()
        } else {
            Toast.makeText(this, "ক্যামেরার অনুমতি ছাড়া স্ক্যান করা যাবে না", Toast.LENGTH_SHORT).show()
            setResult(RESULT_CANCELED)
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.forceDark = true   // the camera screen always stays dark
        buildUi()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = onBack()
        })
    }

    override fun onResume() {
        super.onResume()
        if (raw != null) return   // review state keeps the photo, camera stays off
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            permissionRequest.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onPause() {
        super.onPause()
        // Safe reset: release the camera whenever this screen is not in front
        provider?.unbindAll()
        camera = null
    }

    override fun onDestroy() {
        super.onDestroy()
        Theme.forceDark = false
        captureExec.shutdown()
        analysisExec.shutdown()
    }

    // ---------- Camera ----------

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val p = future.get()
                provider = p
                bindCamera(p)
            } catch (e: Exception) {
                Toast.makeText(this, "ক্যামেরা চালু করা যায়নি", Toast.LENGTH_SHORT).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    // Tall phones get a 16:9 frame, others 4:3. The frame then fills the screen like the preview.
    private fun pickRatio(): Int {
        val dm = resources.displayMetrics
        val long = max(dm.widthPixels, dm.heightPixels).toFloat()
        val short = min(dm.widthPixels, dm.heightPixels).toFloat()
        return if (long / short >= 1.5f) AspectRatio.RATIO_16_9 else AspectRatio.RATIO_4_3
    }

    private fun bindCamera(p: ProcessCameraProvider) {
        ratio = pickRatio()
        frameAspect = if (ratio == AspectRatio.RATIO_16_9) 9f / 16f else 3f / 4f
        val preview = Preview.Builder()
            .setTargetAspectRatio(ratio)
            .build()
            .also { it.setSurfaceProvider(previewView.surfaceProvider) }
        val capture = ImageCapture.Builder()
            .setTargetAspectRatio(ratio)
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setFlashMode(ImageCapture.FLASH_MODE_OFF)   // the torch handles flash
            .build()
        val analysis = ImageAnalysis.Builder()
            .setTargetAspectRatio(ratio)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
            .also { it.setAnalyzer(analysisExec) { frame -> onFrame(frame) } }
        imageCapture = capture
        p.unbindAll()
        camera = p.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture, analysis)
        camera?.cameraControl?.enableTorch(flashOn)
    }

    // Runs on the analysis thread: finds the page and passes the box to the UI thread
    private fun onFrame(frame: ImageProxy) {
        try {
            val rot = frame.imageInfo.rotationDegrees
            // Learn the real shape of the live frame (sensor size, rotated upright)
            val upright = if (rot == 90 || rot == 270) frame.height.toFloat() / frame.width
                          else frame.width.toFloat() / frame.height
            mainHandler.post { frameAspect = upright }
            if (result != null || !autoMode || !cropOn) return
            val box = ScanEdgeDetector.detect(frame)
            if (box == null) {
                mainHandler.post { onNotDetected() }
            } else {
                val display = rawToDisplay(box, rot)
                mainHandler.post { onDetected(display, rot) }
            }
        } finally {
            frame.close()
        }
    }

    // Converts a box from sensor orientation to the upright (portrait) display orientation
    private fun rawToDisplay(b: FloatArray, rot: Int): FloatArray {
        val l = b[0]
        val t = b[1]
        val r = b[2]
        val bo = b[3]
        return when (rot) {
            90 -> floatArrayOf(1f - bo, l, 1f - t, r)
            180 -> floatArrayOf(1f - r, 1f - bo, 1f - l, 1f - t)
            270 -> floatArrayOf(t, 1f - r, bo, 1f - l)
            else -> floatArrayOf(l, t, r, bo)
        }
    }

    private fun onDetected(box: FloatArray, rot: Int) {
        if (raw != null || result != null || !autoMode || !cropOn) return
        detectedRotation = rot
        val prev = detectedBox
        // Still page = edges barely moved since the last frame
        val moved = prev == null || (0 until 4).any { abs(box[it] - prev[it]) > 0.012f }
        if (moved) stableSince = System.currentTimeMillis()
        detectedBox = if (prev == null) box else FloatArray(4) { i -> prev[i] + (box[i] - prev[i]) * 0.4f }
        locked = true
        applyDetectedToOverlay()
        if (autoShot && !busy && System.currentTimeMillis() - stableSince >= 1000L) {
            capture()
        }
        updatePill()
    }

    private fun onNotDetected() {
        if (result != null || !autoMode || !cropOn) return
        locked = false
        updatePill()
    }

    private fun applyDetectedToOverlay() {
        val box = detectedBox ?: return
        val vw = previewView.width.toFloat()
        val vh = previewView.height.toFloat()
        if (vw == 0f || vh == 0f) return
        val m = fillMap(vw, vh, frameAspect)
        overlay.setCorners(
            listOf(
                viewPoint(m, box[0], box[1]),
                viewPoint(m, box[2], box[1]),
                viewPoint(m, box[2], box[3]),
                viewPoint(m, box[0], box[3])
            )
        )
    }

    private fun viewPoint(m: ViewMap, u: Float, v: Float) = PointF(m.offX + u * m.imgW, m.offY + v * m.imgH)

    // Where the upright camera frame sits inside the view when PreviewView uses FILL_CENTER
    private fun fillMap(vw: Float, vh: Float, aspect: Float): ViewMap {
        val imgH = max(vh, vw / aspect)
        val imgW = imgH * aspect
        return ViewMap((vw - imgW) / 2f, (vh - imgH) / 2f, imgW, imgH)
    }

    // ---------- Capture and processing ----------

    private fun onNext() {
        if (busy) return
        when {
            result != null -> openEditor()
            raw != null -> applyCrop()     // photo taken: apply the corners the user set
            else -> capture()
        }
    }

    private fun capture() {
        val cap = imageCapture ?: return
        val vw = previewView.width.toFloat()
        val vh = previewView.height.toFloat()
        if (vw == 0f || vh == 0f) return
        flashShutter()

        // Read the corners and frame shape on the UI thread, before the work moves to the capture thread
        val viewCorners = if (cropOn) {
            overlay.corners()
        } else {
            listOf(PointF(0f, 0f), PointF(vw, 0f), PointF(vw, vh), PointF(0f, vh))
        }
        val aspect = frameAspect

        busy = true
        setNextBusy(true)
        cap.takePicture(captureExec, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val rot = image.imageInfo.rotationDegrees
                val frame: Bitmap? = try {
                    image.toBitmap()
                } catch (e: Exception) {
                    null
                } finally {
                    image.close()
                }
                if (frame == null) {
                    mainHandler.post { failCapture() }
                    return
                }
                val upright = rotateAndScale(frame, rot)
                frame.recycle()
                val m = fillMap(vw, vh, aspect)
                val normalized = viewCorners.map {
                    PointF(
                        ((it.x - m.offX) / m.imgW).coerceIn(0f, 1f),
                        ((it.y - m.offY) / m.imgH).coerceIn(0f, 1f)
                    )
                }
                mainHandler.post { showReview(upright, normalized) }
            }

            override fun onError(exception: ImageCaptureException) {
                mainHandler.post { failCapture() }
            }
        })
    }

    private fun failCapture() {
        busy = false
        setNextBusy(false)
        Toast.makeText(this, "ছবি তোলা যায়নি, আবার চেষ্টা করুন", Toast.LENGTH_SHORT).show()
    }

    // Photo taken: show it with draggable corners so the user can fix the page edges
    private fun showReview(upright: Bitmap, corners: List<PointF>) {
        raw = upright
        rawCorners = corners
        result = null
        busy = false
        locked = false
        provider?.unbindAll()   // free the camera while reviewing
        camera = null

        previewView.visibility = View.GONE
        overlay.visibility = View.GONE
        stripScroll.visibility = View.GONE
        pill.visibility = View.GONE
        reviewView.visibility = View.GONE
        cropView.setImage(upright, corners)
        autoCorners = corners
        resetBtn.visibility = View.VISIBLE
        cropView.visibility = View.VISIBLE
        setNextBusy(false)
    }

    // Applies the corners: perspective fix, then the chosen filter
    private fun applyCrop() {
        val src = raw ?: return
        val corners = cropView.corners()
        rawCorners = corners
        busy = true
        setNextBusy(true)
        val f = filter
        captureExec.execute {
            val out = applyFilter(warpToRect(src, corners), f)
            mainHandler.post { showResult(out) }
        }
    }

    private fun showResult(out: Bitmap) {
        result = out
        busy = false
        cropView.visibility = View.GONE
        resetBtn.visibility = View.GONE
        reviewView.setImageBitmap(out)
        reviewView.visibility = View.VISIBLE
        stripScroll.visibility = View.VISIBLE
        renderStrip()
        setNextBusy(false)
    }

    // Retake: back to the live view with the default crop. Also used as Cancel in review.
    private fun retake() {
        val wasReview = result != null || raw != null
        result = null
        raw = null
        rawCorners = null
        busy = false
        locked = false
        detectedBox = null
        stableSince = 0L
        autoMode = true

        cropView.visibility = View.GONE
        resetBtn.visibility = View.GONE
        reviewView.setImageBitmap(null)
        reviewView.visibility = View.GONE
        previewView.visibility = View.VISIBLE
        overlay.visibility = View.VISIBLE
        stripScroll.visibility = View.VISIBLE
        overlay.showCrop = cropOn
        if (cropOn) overlay.resetInset() else overlay.resetFull()
        setNextBusy(false)
        renderStrip()
        updatePill()
        if (wasReview) startCamera()
    }

    private fun setFilter(index: Int) {
        filter = index
        renderStrip()
        if (result != null && !busy) reprocessReview()
    }

    // Re-renders the review image with the newly chosen filter
    private fun reprocessReview() {
        val src = raw ?: return
        val corners = rawCorners ?: return
        busy = true
        setNextBusy(true)
        val f = filter
        captureExec.execute {
            val out = applyFilter(warpToRect(src, corners), f)
            mainHandler.post {
                result = out
                reviewView.setImageBitmap(out)
                busy = false
                setNextBusy(false)
            }
        }
    }

    // Saves the processed JPEG to cache and opens it in the signature editor
    private fun openEditor() {
        val res = result ?: return
        busy = true
        setNextBusy(true)
        captureExec.execute {
            try {
                val dir = File(cacheDir, "scan").apply { mkdirs() }
                val stamp = System.currentTimeMillis()
                val isBook = bookMode
                val file = if (isBook) File(dir, "ai_book_$stamp.pdf") else File(dir, "ai_scan_$stamp.jpg")
                if (isBook) {
                    writeSpreadPdf(res, file)
                } else {
                    file.outputStream().use { res.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                }
                val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
                val mime = if (isBook) "application/pdf" else "image/jpeg"
                mainHandler.post {
                    startActivity(Intent(this, SignEditorActivity::class.java).apply {
                        action = Intent.ACTION_VIEW
                        setDataAndType(uri, mime)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    })
                    setResult(RESULT_OK)
                    finish()
                }
            } catch (e: Exception) {
                mainHandler.post {
                    busy = false
                    setNextBusy(false)
                    Toast.makeText(this, "ছবি সংরক্ষণ করা যায়নি", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // Shows a white flash for a moment when the shutter fires
    private fun flashShutter() {
        shutterFlash.animate().cancel()
        shutterFlash.alpha = 0.7f
        shutterFlash.animate().alpha(0f).setDuration(260).start()
    }

    // Book mode: the spread is cut at the spine into two pages, saved as one PDF
    private fun writeSpreadPdf(spread: Bitmap, file: File) {
        val half = spread.width / 2
        val pages = listOf(
            Bitmap.createBitmap(spread, 0, 0, half, spread.height),
            Bitmap.createBitmap(spread, half, 0, spread.width - half, spread.height)
        )
        val pdf = android.graphics.pdf.PdfDocument()
        try {
            pages.forEachIndexed { i, pg ->
                // Two pixels per PDF point keeps the page size reasonable
                val pw = pg.width / 2
                val ph = pg.height / 2
                val info = android.graphics.pdf.PdfDocument.PageInfo.Builder(pw, ph, i + 1).create()
                val page = pdf.startPage(info)
                page.canvas.drawBitmap(pg, null, android.graphics.RectF(0f, 0f, pw.toFloat(), ph.toFloat()), null)
                pdf.finishPage(page)
            }
            file.outputStream().use { pdf.writeTo(it) }
        } finally {
            pdf.close()
        }
    }

    private fun onBack() {
        if (result != null || raw != null) {
            retake()
        } else {
            setResult(RESULT_CANCELED)
            finish()
        }
    }

    // Rotates the frame upright and scales very large photos down
    private fun rotateAndScale(src: Bitmap, rot: Int): Bitmap {
        val m = Matrix()
        m.postRotate(rot.toFloat())
        val rect = RectF(0f, 0f, src.width.toFloat(), src.height.toFloat())
        m.mapRect(rect)
        val scale = min(1f, MAX_SIDE / max(rect.width(), rect.height()))
        m.postTranslate(-rect.left, -rect.top)
        m.postScale(scale, scale)
        val w = max(1, (rect.width() * scale).toInt())
        val h = max(1, (rect.height() * scale).toInt())
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    // Perspective fix: maps the four corners (TL, TR, BR, BL, 0..1) onto an upright rectangle,
    // so a tilted page comes out flat. Falls back to the full photo if the corners are too small.
    private fun warpToRect(src: Bitmap, corners: List<PointF>): Bitmap {
        val sw = src.width
        val sh = src.height
        val q = corners.map { PointF(it.x * sw, it.y * sh) }
        val w0 = max(dist(q[0], q[1]), dist(q[3], q[2]))
        val h0 = max(dist(q[0], q[3]), dist(q[1], q[2]))
        if (w0 < 20f || h0 < 20f) return src
        val k = min(1f, MAX_SIDE / max(w0, h0))
        val ow = max(2, (w0 * k).roundToInt())
        val oh = max(2, (h0 * k).roundToInt())

        // Homography from output rectangle to the source quad
        val hm = homography(
            floatArrayOf(0f, 0f, ow.toFloat(), 0f, ow.toFloat(), oh.toFloat(), 0f, oh.toFloat()), q
        )
        val srcPx = IntArray(sw * sh)
        src.getPixels(srcPx, 0, sw, 0, 0, sw, sh)
        val out = IntArray(ow * oh)
        for (y in 0 until oh) {
            for (x in 0 until ow) {
                val fx = x + 0.5f
                val fy = y + 0.5f
                val d = hm[6] * fx + hm[7] * fy + 1f
                val u = (hm[0] * fx + hm[1] * fy + hm[2]) / d
                val v = (hm[3] * fx + hm[4] * fy + hm[5]) / d
                val ix = u.toInt()
                val iy = v.toInt()
                out[y * ow + x] = if (ix in 0 until sw && iy in 0 until sh) srcPx[iy * sw + ix] else 0
            }
        }
        val bmp = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
        bmp.setPixels(out, 0, ow, 0, 0, ow, oh)
        return bmp
    }

    private fun dist(a: PointF, b: PointF): Float =
        Math.hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()).toFloat()

    // Solves for the 3x3 homography (h33 = 1) that sends the four points in dst onto the four points in quad
    private fun homography(dst: FloatArray, quad: List<PointF>): FloatArray {
        val a = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val x = dst[2 * i].toDouble()
            val y = dst[2 * i + 1].toDouble()
            val u = quad[i].x.toDouble()
            val v = quad[i].y.toDouble()
            a[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
            a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
        }
        // Gaussian elimination with partial pivoting
        for (col in 0 until 8) {
            var piv = col
            for (r in col + 1 until 8) if (abs(a[r][col]) > abs(a[piv][col])) piv = r
            val tmp = a[col]
            a[col] = a[piv]
            a[piv] = tmp
            val p = a[col][col]
            if (abs(p) < 1e-12) return floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f)
            for (c in col..8) a[col][c] /= p
            for (r in 0 until 8) {
                if (r == col) continue
                val f = a[r][col]
                if (f != 0.0) for (c in col..8) a[r][c] -= f * a[col][c]
            }
        }
        return FloatArray(8) { a[it][8].toFloat() }
    }

    // Magic Color and B&W run the auto enhance: paper whitened, faint ink darkened, strokes sharpened
    private fun applyFilter(src: Bitmap, f: Int): Bitmap = when (f) {
        FILTER_MAGIC -> DocEnhancer.enhance(src, binarize = false)
        FILTER_BW -> DocEnhancer.enhance(src, binarize = true)
        else -> src
    }

    // ---------- UI state ----------

    private fun setNextBusy(b: Boolean) {
        nextBtn.isEnabled = !b
        nextBtn.text = if (b) "Processing…" else NEXT_LABEL
        nextBtn.alpha = if (b) 0.6f else 1f
    }

    private fun updatePill() {
        if (result != null) {
            pill.visibility = View.GONE
            return
        }
        pill.visibility = View.VISIBLE
        val (title, sub) = when {
            !cropOn -> "Full frame" to "Crop is off, the whole page will be used"
            !autoMode -> "Manual crop" to "Drag the corners to fit the page"
            locked -> "Edges found" to (if (autoShot) "Hold still, photo will be taken" else "Tap Next to capture")
            else -> "Detecting edges..." to "Hold steady"
        }
        pillTitle.text = title
        pillSub.text = sub
    }

    private fun renderStrip() {
        stripRow.removeAllViews()
        stripRow.addView(stripItem("⚡", "Flash", flashOn) {
            flashOn = !flashOn
            camera?.cameraControl?.enableTorch(flashOn)
            renderStrip()
        })
        stripRow.addView(stripItem("🤖", if (autoMode) "Auto" else "Manual", autoMode) {
            autoMode = !autoMode
            locked = false
            renderStrip()
            updatePill()
        })
        stripRow.addView(stripItem("✂", "Crop", cropOn) { toggleCrop() })
        stripRow.addView(stripItem("📖", "Book", bookMode) {
            bookMode = !bookMode
            renderStrip()
        })
        stripRow.addView(stripItem("⏱", "Auto Shot", autoShot) {
            autoShot = !autoShot
            stableSince = 0L
            renderStrip()
            updatePill()
        })
        stripRow.addView(
            View(this).apply { setBackgroundColor(Theme.BORDER) },
            LinearLayout.LayoutParams(dp(1), dp(30)).apply { setMargins(dp(6), dp(6), dp(6), 0) }
        )
        val filters = listOf("◻" to "Original", "🎨" to "Magic Color", "◐" to "B&W")
        filters.forEachIndexed { i, (icon, name) ->
            stripRow.addView(stripItem(icon, name, filter == i) { setFilter(i) })
        }
    }

    private fun toggleCrop() {
        cropOn = !cropOn
        overlay.showCrop = cropOn
        detectedBox = null
        locked = false
        if (cropOn) {
            autoMode = true
            overlay.resetInset()
        } else {
            overlay.resetFull()
        }
        renderStrip()
        updatePill()
    }

    private fun stripItem(icon: String, name: String, selected: Boolean, onClick: () -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = true
            setOnClickListener { onClick() }
            setPadding(dp(8), 0, dp(8), 0)
            addView(TextView(context).apply {
                text = icon
                textSize = 16f
                gravity = Gravity.CENTER
                setTextColor(if (selected) Theme.GOLD else Theme.TEXT)
                background = bordered(
                    if (selected) tint(Theme.GOLD, 36) else Theme.SURFACE_HI,
                    if (selected) Theme.GOLD else Theme.BORDER,
                    20
                )
            }, LinearLayout.LayoutParams(dp(42), dp(42)))
            addView(label(name, 10f, if (selected) Theme.GOLD else Theme.MUTED).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, 0)
            })
        }

    private fun buildUi() {
        previewView = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
        cropView = CropReviewView(this).apply { visibility = View.GONE }
        reviewView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Theme.BG)
            visibility = View.GONE
        }
        overlay = ScanOverlayView(this).apply {
            onUserDrag = {
                if (autoMode) {
                    autoMode = false
                    renderStrip()
                    updatePill()
                }
            }
        }

        pillTitle = label("Detecting edges...", 14f, Theme.TEXT, bold = true).apply { gravity = Gravity.CENTER }
        pillSub = label("Hold steady", 12f, Theme.MUTED).apply { gravity = Gravity.CENTER }
        pill = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = bordered(Color.argb(210, 18, 27, 39), Theme.TEAL, 22)
            setPadding(dp(18), dp(10), dp(18), dp(10))
            addView(pillTitle)
            addView(pillSub)
        }

        val back = TextView(this).apply {
            text = "⬅"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Theme.TEXT)
            background = bordered(Color.argb(170, 18, 27, 39), Theme.BORDER, 18)
            isClickable = true
            setOnClickListener { onBack() }
        }
        val title = label("AI Document Scanner", 15f, Theme.TEXT, bold = true).apply { gravity = Gravity.CENTER }
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.argb(120, 10, 16, 24))
            setPadding(dp(16), dp(30), dp(16), dp(10))
            addView(back, LinearLayout.LayoutParams(dp(36), dp(36)))
            addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(View(this@AiScannerActivity), LinearLayout.LayoutParams(dp(36), dp(36)))
        }

        stripRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        stripScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(stripRow, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        retakeBtn = TextView(this).apply {
            text = "Retake"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Theme.TEXT)
            setTypeface(null, Typeface.BOLD)
            background = bordered(Theme.SURFACE_HI, Theme.BORDER, 16)
            isClickable = true
            setOnClickListener { retake() }
        }
        nextBtn = TextView(this).apply {
            text = NEXT_LABEL
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Theme.BG)
            setTypeface(null, Typeface.BOLD)
            background = bordered(Theme.GOLD, null, 16)
            isClickable = true
            setOnClickListener { onNext() }
        }
        resetBtn = TextView(this).apply {
            text = "↺ Auto"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Theme.TEXT)
            setTypeface(null, Typeface.BOLD)
            background = bordered(Theme.SURFACE_HI, Theme.BORDER, 16)
            visibility = View.GONE
            isClickable = true
            // Puts the corners back where the page was first detected
            setOnClickListener {
                val r = raw
                val a = autoCorners
                if (r != null && a != null) cropView.setImage(r, a)
            }
        }
        val bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(retakeBtn, LinearLayout.LayoutParams(0, dp(52), 1f))
            addView(resetBtn, LinearLayout.LayoutParams(0, dp(52), 0.8f).apply { setMargins(dp(10), 0, 0, 0) })
            addView(nextBtn, LinearLayout.LayoutParams(0, dp(52), 1.6f).apply { setMargins(dp(12), 0, 0, 0) })
        }

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(200, 10, 16, 24))
            setPadding(dp(14), dp(12), dp(14), dp(22))
            addView(stripScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(bottomRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)).apply { topMargin = dp(12) })
        }

        // White flash on capture, a quick sign that the photo was taken
        shutterFlash = View(this).apply {
            setBackgroundColor(Color.WHITE)
            alpha = 0f
        }
        val root = FrameLayout(this).apply { setBackgroundColor(Theme.BG) }
        root.addView(previewView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(reviewView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(cropView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(shutterFlash, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(topBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        root.addView(
            pill,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM)
                .apply { bottomMargin = dp(196) }
        )
        root.addView(controls, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        setContentView(root)

        renderStrip()
        updatePill()
    }
}
