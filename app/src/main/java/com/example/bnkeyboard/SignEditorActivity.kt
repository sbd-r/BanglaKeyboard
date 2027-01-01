package com.example.bnkeyboard

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.io.OutputStream
import kotlin.math.min
import kotlin.math.roundToInt

// The main editor. Opens images and PDFs, lets you place signatures, zoom, crop and view,
// then saves as PDF / JPG / PNG or shares.
class SignEditorActivity : Activity() {

    private lateinit var doc: DocEditorView
    private lateinit var pad: SignaturePadView
    private lateinit var pagerBox: LinearLayout
    private lateinit var pageLabel: TextView
    private lateinit var zoomLabel: TextView
    private lateinit var zoomRow: LinearLayout
    private lateinit var cropRow: LinearLayout
    private lateinit var toolbar: LinearLayout
    private lateinit var studioPanel: ScrollView
    private lateinit var chrome: List<View>
    private lateinit var fsButton: Button
    private lateinit var viewBtn: Button
    private lateinit var applyBtn: Button
    private lateinit var tabRow: LinearLayout
    private lateinit var drawBody: LinearLayout
    private lateinit var typeBody: LinearLayout
    private lateinit var uploadBody: LinearLayout
    private lateinit var savedRow: LinearLayout
    private lateinit var typeInput: EditText

    private var fullscreen = false
    private var viewMode = false
    private var zoomVisible = false
    private var studioOpen = false
    private var tab = 0
    private val tabNames = listOf("✏ আঁকা", "⌨ টাইপ", "🖼 আপলোড")

    private var pfd: ParcelFileDescriptor? = null
    private var pendingExt: String? = null
    private val pickRequest = 101
    private val storageRequest = 202
    private val signPickRequest = 303

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
        handleIncoming(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) handleIncoming(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // The system can bring the bars back after a dialog or the share sheet, so reapply
        if (hasFocus && fullscreen) window.decorView.systemUiVisibility = IMMERSIVE_FLAGS
    }

    override fun onDestroy() {
        doc.release()
        pfd?.close()
        pfd = null
        super.onDestroy()
    }

    // ---------- Opening files ----------

    private fun handleIncoming(intent: Intent) {
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val uri = intent.data
                if (uri != null) openUri(uri, intent.type) else pickFile()
            }
            Intent.ACTION_SEND -> {
                val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                if (uri != null) openUri(uri, intent.type) else pickFile()
            }
            else -> if (intent.getBooleanExtra(EXTRA_PICK, false) || !doc.hasDocument()) pickFile()
        }
    }

    private fun pickFile() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "application/pdf"))
                addCategory(Intent.CATEGORY_OPENABLE)
            },
            pickRequest
        )
    }

    private fun pickSignatureImage() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "image/*"
                addCategory(Intent.CATEGORY_OPENABLE)
            },
            signPickRequest
        )
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            pickRequest -> openUri(uri, null)
            signPickRequest -> {
                val photo = loadBitmap(uri) ?: return
                val sig = signatureFromPhoto(photo)
                SignatureStore.save(this, sig)
                refreshSaved()
                doc.addSignature(sig)
            }
        }
    }

    private fun openUri(uri: Uri, typeHint: String?) {
        val mime = typeHint?.takeIf { it.isNotBlank() && it != "*/*" }
            ?: contentResolver.getType(uri).orEmpty()
        try {
            val isPdf = mime == "application/pdf" || uri.toString().endsWith(".pdf", ignoreCase = true)
            val src: PageSource
            var oldPfd: ParcelFileDescriptor? = null
            if (isPdf) {
                val descriptor = contentResolver.openFileDescriptor(uri, "r")
                    ?: throw IllegalStateException("no descriptor")
                oldPfd = pfd
                pfd = descriptor
                src = PdfSource(PdfRenderer(descriptor))
            } else {
                val bmp = loadBitmap(uri) ?: throw IllegalStateException("no bitmap")
                src = ImageSource(bmp)
            }
            doc.setSource(src)
            oldPfd?.close()
            updatePager()
        } catch (e: Exception) {
            toast("ফাইলটি খোলা যায়নি")
        }
    }

    // Downscales very large photos so they fit in memory
    private fun loadBitmap(uri: Uri): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > 2400 || bounds.outHeight / sample > 2400) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    } catch (e: Exception) {
        null
    }

    // A photo of a signature on white paper: near-white pixels become transparent
    private fun signatureFromPhoto(photo: Bitmap): Bitmap {
        val out = photo.copy(Bitmap.Config.ARGB_8888, true)
        val px = IntArray(out.width * out.height)
        out.getPixels(px, 0, out.width, 0, 0, out.width, out.height)
        for (i in px.indices) {
            val c = px[i]
            if (Color.red(c) > 200 && Color.green(c) > 200 && Color.blue(c) > 200) px[i] = Color.TRANSPARENT
        }
        out.setPixels(px, 0, out.width, 0, 0, out.width, out.height)
        return out
    }

    // ---------- Signing ----------

    private fun placePad() {
        if (!doc.hasDocument()) {
            toast("আগে একটি ফাইল খুলুন")
            return
        }
        val ink = pad.toInkBitmap()
        if (ink == null) {
            toast("আগে সই আঁকুন")
            return
        }
        doc.addSignature(ink)
        pad.clear()
    }

    private fun placeTyped() {
        if (!doc.hasDocument()) {
            toast("আগে একটি ফাইল খুলুন")
            return
        }
        val text = typeInput.text.toString().trim()
        if (text.isEmpty()) {
            toast("আগে নাম লিখুন")
            return
        }
        doc.addSignature(renderText(text))
    }

    // Typed signature: italic serif text on a transparent background
    private fun renderText(text: String): Bitmap {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 140f
            typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
        }
        val fm = paint.fontMetrics
        val w = (paint.measureText(text) + 40f).roundToInt().coerceAtLeast(40)
        val h = (fm.bottom - fm.top + 30f).roundToInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawText(text, 20f, -fm.top + 15f, paint)
        return bmp
    }

    private fun applyCurrent() {
        when (tab) {
            0 -> placePad()
            1 -> placeTyped()
        }
    }

    // A light transparent band to mark text, placed like a signature
    private fun placeHighlight() {
        if (!doc.hasDocument()) {
            toast("আগে একটি ফাইল খুলুন")
            return
        }
        val bmp = Bitmap.createBitmap(300, 60, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.argb(110, 255, 221, 0))
        doc.addSignature(bmp)
    }

    private fun saveSignatureFromPad() {
        val ink = pad.toInkBitmap()
        if (ink == null) {
            toast("আগে সই আঁকুন")
            return
        }
        SignatureStore.save(this, ink)
        refreshSaved()
        toast("সই সংরক্ষিত হয়েছে")
    }

    // Saved signatures as thumbnails: tap to place, long press to delete
    private fun refreshSaved() {
        savedRow.removeAllViews()
        savedRow.addView(pill("＋ নতুন", Theme.SURFACE_HI, sp = 13f) {
            tab = 0
            pad.clear()
            renderStudio()
        }, LinearLayout.LayoutParams(dp(92), dp(60)).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
        SignatureStore.list(this).forEach { file ->
            val bmp = SignatureStore.load(file) ?: return@forEach
            val thumb = ImageView(this).apply {
                setImageBitmap(bmp)
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = roundBg(Theme.SURFACE_HI, 12)
                setPadding(dp(6), dp(6), dp(6), dp(6))
                setOnClickListener { doc.addSignature(bmp) }
                setOnLongClickListener {
                    SignatureStore.delete(file)
                    refreshSaved()
                    toast("সই মুছে গেছে")
                    true
                }
            }
            savedRow.addView(thumb, LinearLayout.LayoutParams(dp(110), dp(60)).apply {
                setMargins(dp(3), dp(3), dp(3), dp(3))
            })
        }
    }

    private fun updatePager() {
        pagerBox.visibility = if (doc.pageCount > 1 && !doc.cropMode) View.VISIBLE else View.GONE
        pageLabel.text = "${bn(doc.currentPage + 1)} / ${bn(doc.pageCount)}"
    }

    // ---------- Save as PDF / JPG / PNG ----------

    private fun chooseSaveFormat() {
        if (!doc.hasDocument()) {
            toast("আগে একটি ফাইল খুলুন")
            return
        }
        val options = arrayOf("PDF (সব পৃষ্ঠা)", "JPG (বর্তমান পৃষ্ঠা)", "PNG (বর্তমান পৃষ্ঠা)")
        AlertDialog.Builder(this)
            .setTitle("কোন ফরম্যাটে সেভ করবেন?")
            .setItems(options) { _, which ->
                saveDocument(
                    when (which) {
                        0 -> "pdf"
                        1 -> "jpg"
                        else -> "png"
                    }
                )
            }
            .show()
    }

    private fun saveDocument(ext: String) {
        if (Build.VERSION.SDK_INT < 29 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            pendingExt = ext
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), storageRequest)
            return
        }
        val mime = when (ext) {
            "pdf" -> "application/pdf"
            "jpg" -> "image/jpeg"
            else -> "image/png"
        }
        val name = "signdoc_${System.currentTimeMillis()}.$ext"
        try {
            val where = writeToDownloads(name, mime) { out ->
                if (ext == "pdf") {
                    writePdf(out)
                } else {
                    val bmp = doc.exportPage(doc.currentPage, 2000)
                        ?: throw IllegalStateException("no page")
                    val format = if (ext == "jpg") Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG
                    bmp.compress(format, if (ext == "jpg") 92 else 100, out)
                    bmp.recycle()
                }
            }
            toast("সেভ হয়েছে: $where")
        } catch (e: Exception) {
            toast("সেভ করা যায়নি")
        }
    }

    // Every page on A4, scaled to fit, so nothing gets cut off
    private fun writePdf(out: OutputStream) {
        val pdf = PdfDocument()
        val pageW = 595
        val pageH = 842
        for (i in 0 until doc.pageCount) {
            val bmp = doc.exportPage(i, 1800) ?: continue
            val pdfPage = pdf.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, i + 1).create())
            val scale = min(pageW.toFloat() / bmp.width, pageH.toFloat() / bmp.height)
            val w = bmp.width * scale
            val h = bmp.height * scale
            val left = (pageW - w) / 2f
            val top = (pageH - h) / 2f
            pdfPage.canvas.drawColor(Color.WHITE)
            pdfPage.canvas.drawBitmap(bmp, null, RectF(left, top, left + w, top + h), null)
            pdf.finishPage(pdfPage)
            bmp.recycle()
        }
        pdf.writeTo(out)
        pdf.close()
    }

    // Saves into Downloads and returns a readable location
    private fun writeToDownloads(name: String, mime: String, write: (OutputStream) -> Unit): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("insert failed")
            contentResolver.openOutputStream(uri)?.use(write) ?: throw IllegalStateException("no stream")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            contentResolver.update(uri, values, null, null)
            return "Downloads/$name"
        } else {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            dir.mkdirs()
            val file = File(dir, name)
            file.outputStream().use(write)
            return file.absolutePath
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == storageRequest) {
            val ext = pendingExt
            pendingExt = null
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED && ext != null) {
                saveDocument(ext)
            } else {
                toast("সেভ করতে স্টোরেজ অনুমতি লাগবে")
            }
        }
    }

    // ---------- Share ----------

    private fun shareCurrent() {
        val bmp = doc.exportPage(doc.currentPage, 2000)
        if (bmp == null) {
            toast("আগে একটি ফাইল খুলুন")
            return
        }
        try {
            val dir = File(cacheDir, "signed").apply { mkdirs() }
            val file = File(dir, "signdoc_share.png")
            file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val clip = ClipData.newUri(contentResolver, "signed document", uri)
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip)
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(share, "সই করা নথি শেয়ার করুন"))
        } catch (e: Exception) {
            toast("শেয়ার করা যায়নি")
        }
    }

    // ---------- Modes and visibility ----------

    // Full screen hides the header and the bottom toolbar; the document fills the screen
    private fun setFullscreen(on: Boolean) {
        fullscreen = on
        window.decorView.systemUiVisibility = if (on) IMMERSIVE_FLAGS else View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        fsButton.text = if (on) "⛶ বন্ধ" else "⛶ ফুল স্ক্রিন"
        updateChrome()
    }

    // View mode: read only. Hides the signing studio and stops signatures from being moved.
    private fun setViewMode(on: Boolean) {
        viewMode = on
        doc.readOnly = on
        if (on) studioOpen = false
        viewBtn.text = if (on) "✍ সই করুন" else "👁 দেখা"
        updateChrome()
    }

    private fun updateChrome() {
        zoomLabel.text = "${bn((doc.zoom * 100).roundToInt())}%"
        applyVisibility()
        updatePager()
    }

    private fun applyVisibility() {
        val cropping = doc.cropMode
        chrome.forEach { it.visibility = if (fullscreen) View.GONE else View.VISIBLE }
        // The zoom row stays in full screen so you can always get back out
        zoomRow.visibility = if (!cropping && (zoomVisible || fullscreen)) View.VISIBLE else View.GONE
        cropRow.visibility = if (cropping) View.VISIBLE else View.GONE
        toolbar.visibility = if (fullscreen || cropping) View.GONE else View.VISIBLE
        studioPanel.visibility = if (!fullscreen && !cropping && !viewMode && studioOpen) View.VISIBLE else View.GONE
    }

    // Tap the page number to jump to a page
    private fun askPageNumber() {
        if (doc.pageCount < 2) return
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "১ থেকে ${bn(doc.pageCount)}"
        }
        AlertDialog.Builder(this)
            .setTitle("কোন পৃষ্ঠায় যাবেন?")
            .setView(input)
            .setPositiveButton("যাই") { _, _ ->
                input.text.toString().toIntOrNull()?.let {
                    doc.goToPage(it - 1)
                    updatePager()
                }
            }
            .setNegativeButton("বাতিল", null)
            .show()
    }

    // ---------- UI ----------

    private fun buildUi(): View {
        doc = DocEditorView(this)
        doc.onChanged = { updateChrome() }
        pad = SignaturePadView(this)
        pageLabel = label("", 13f, Theme.MUTED).apply {
            gravity = Gravity.CENTER
            setOnClickListener { askPageNumber() }
        }
        zoomLabel = label("১০০%", 13f, Theme.MUTED).apply { gravity = Gravity.CENTER }
        fsButton = pill("⛶ ফুল স্ক্রিন", Theme.SURFACE_HI, sp = 13f) { setFullscreen(!fullscreen) }
        viewBtn = pill("👁 দেখা", Theme.SURFACE_HI, sp = 13f) { setViewMode(!viewMode) }

        pagerBox = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            addView(pill("◀", Theme.SURFACE_HI, sp = 14f) {
                doc.goToPage(doc.currentPage - 1)
                updatePager()
            }, cellLp(1f))
            addView(pageLabel, cellLp(1.4f))
            addView(pill("▶", Theme.SURFACE_HI, sp = 14f) {
                doc.goToPage(doc.currentPage + 1)
                updatePager()
            }, cellLp(1f))
        }

        val top = row()
        top.addView(pill("←", Theme.SURFACE_HI, sp = 18f) { finish() }, cellLp(1f))
        top.addView(pill("📂", Theme.SURFACE_HI, sp = 16f) { pickFile() }, cellLp(1f))
        top.addView(pill("💾", Theme.ACCENT, sp = 16f) { chooseSaveFormat() }, cellLp(1f))
        top.addView(pill("↻", Theme.SURFACE_HI, sp = 18f) { doc.rotateSelected() }, cellLp(1f))
        top.addView(pill("📤", Theme.ACCENT, sp = 16f) { shareCurrent() }, cellLp(1f))

        zoomRow = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(pill("➖", Theme.SURFACE_HI, sp = 14f) { doc.zoomBy(0.8f) }, cellLp(1f))
            addView(zoomLabel, cellLp(1.2f))
            addView(pill("➕", Theme.SURFACE_HI, sp = 14f) { doc.zoomBy(1.25f) }, cellLp(1f))
            addView(pill("✂ ক্রপ", Theme.SURFACE_HI, sp = 13f) { doc.startCrop() }, cellLp(1.1f))
            addView(viewBtn, cellLp(1.2f))
            addView(fsButton, cellLp(1.6f))
        }

        cropRow = row().apply {
            visibility = View.GONE
            gravity = Gravity.CENTER_VERTICAL
            addView(pill("✖ বাতিল", Theme.SURFACE_HI, sp = 13f) { doc.cancelCrop() }, cellLp(1f))
            addView(pill("↺ রিসেট", Theme.SURFACE_HI, sp = 13f) { doc.resetCrop() }, cellLp(1f))
            addView(pill("✔ ঠিক আছে", Theme.ACCENT, sp = 13f) { doc.applyCrop() }, cellLp(1f))
        }

        studioPanel = buildStudio()
        toolbar = buildToolbar()

        val title = label("নথিতে সই", 22f, Theme.TEXT, bold = true)
        chrome = listOf(title, top)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Theme.BG)
            setPadding(dp(12), dp(14), dp(12), dp(10))
            addView(title)
            addView(top, blockLp(dp(50)).apply { topMargin = dp(10) })
            addView(pagerBox, blockLp(dp(42)))
            addView(zoomRow, blockLp(dp(46)))
            addView(cropRow, blockLp(dp(46)))
            addView(doc, blockLp(0, 1f).apply { topMargin = dp(6) })
            addView(studioPanel, blockLp(dp(330)).apply { topMargin = dp(6) })
            addView(toolbar, blockLp(dp(62)).apply { topMargin = dp(6) })
        }
        renderStudio()
        refreshSaved()
        updateChrome()
        return content
    }

    // Bottom toolbar: zoom, crop, sign, highlight, export
    private fun buildToolbar(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Theme.SURFACE)
        setPadding(dp(6), dp(4), dp(6), dp(4))
        addView(pill("🔍\nজুম", Theme.SURFACE_HI, sp = 12f) {
            zoomVisible = !zoomVisible
            updateChrome()
        }, cellLp(1f))
        addView(pill("✂\nক্রপ", Theme.SURFACE_HI, sp = 12f) { doc.startCrop() }, cellLp(1f))
        addView(pill("✍\nসই", Theme.ACCENT, sp = 12f) {
            if (viewMode) {
                setViewMode(false)
                studioOpen = true
            } else {
                studioOpen = !studioOpen
            }
            updateChrome()
        }, cellLp(1f))
        addView(pill("🖍\nহাইলাইট", Theme.SURFACE_HI, sp = 12f) { placeHighlight() }, cellLp(1f))
        addView(pill("⬆\nএক্সপোর্ট", Theme.SURFACE_HI, sp = 12f) { chooseSaveFormat() }, cellLp(1f))
    }

    // Signing studio: draw, type or upload a signature, then apply it
    private fun buildStudio(): ScrollView {
        tabRow = row()
        savedRow = row().apply { gravity = Gravity.CENTER_VERTICAL }

        drawBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val styles = row()
            listOf(Color.BLACK, Color.rgb(45, 95, 210), Color.rgb(220, 50, 60), Color.rgb(25, 140, 70))
                .forEach { c -> styles.addView(pill("", c, sp = 12f) { pad.inkColor = c }, cellLp(1f)) }
            styles.addView(pill("চিকন", Theme.SURFACE_HI, sp = 13f) { pad.inkWidthDp = 2f }, cellLp(1.3f))
            styles.addView(pill("মাঝারি", Theme.SURFACE_HI, sp = 13f) { pad.inkWidthDp = 4f }, cellLp(1.3f))
            styles.addView(pill("মোটা", Theme.SURFACE_HI, sp = 13f) { pad.inkWidthDp = 8f }, cellLp(1.3f))
            addView(styles, blockLp(dp(46)))
            addView(pad, blockLp(dp(130)).apply { topMargin = dp(6) })
            val acts = row()
            acts.addView(pill("🧹 মুছুন", Theme.SURFACE_HI, sp = 13f) { pad.clear() }, cellLp(1f))
            acts.addView(pill("🖋 সেভ করুন", Theme.SURFACE_HI, sp = 13f) { saveSignatureFromPad() }, cellLp(1f))
            addView(acts, blockLp(dp(46)))
        }

        typeInput = EditText(this).apply {
            hint = "আপনার নাম লিখুন"
            setSingleLine(true)
            textSize = 22f
            setTextColor(Theme.TEXT)
            setHintTextColor(Theme.MUTED)
            background = roundBg(Theme.SURFACE_HI, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        typeBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(typeInput, blockLp(dp(60)))
            addView(label("লেখাটি সইয়ের মতো বসবে। বসানোর পর টেনে সরান।", 12f, Theme.MUTED).apply {
                setPadding(dp(4), dp(8), dp(4), 0)
            })
        }

        uploadBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(label("সাদা কাগজে লেখা সইয়ের ছবি নিন। সাদা অংশ স্বচ্ছ হয়ে যাবে।", 13f, Theme.MUTED).apply {
                gravity = Gravity.CENTER
            })
            addView(pill("🖼 ছবি বাছুন", Theme.ACCENT, sp = 14f) { pickSignatureImage() },
                blockLp(dp(50)).apply { topMargin = dp(12) })
        }

        applyBtn = pill("✔ সই প্রয়োগ করুন", Theme.GOLD, Color.BLACK, 15f) { applyCurrent() }

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg(Theme.SURFACE, 18)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            addView(tabRow, blockLp(dp(44)))
            addView(drawBody, blockLp(ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(typeBody, blockLp(ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(uploadBody, blockLp(ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(label("সংরক্ষিত সই", 13f, Theme.TEXT, bold = true).apply {
                setPadding(dp(3), dp(6), 0, dp(2))
            })
            addView(HorizontalScrollView(this@SignEditorActivity).apply {
                isHorizontalScrollBarEnabled = false
                addView(savedRow)
            }, blockLp(dp(66)))
            addView(applyBtn, blockLp(dp(50)).apply { topMargin = dp(6) })
        }
        return ScrollView(this).apply { addView(body) }
    }

    // Shows the chosen tab and hides the others
    private fun renderStudio() {
        tabRow.removeAllViews()
        tabNames.forEachIndexed { i, name ->
            val selected = i == tab
            tabRow.addView(pill(name, if (selected) Theme.GOLD else Theme.SURFACE_HI,
                if (selected) Color.BLACK else Theme.TEXT, 13f) {
                tab = i
                renderStudio()
            }, cellLp(1f))
        }
        drawBody.visibility = if (tab == 0) View.VISIBLE else View.GONE
        typeBody.visibility = if (tab == 1) View.VISIBLE else View.GONE
        uploadBody.visibility = if (tab == 2) View.VISIBLE else View.GONE
        applyBtn.visibility = if (tab == 2) View.GONE else View.VISIBLE
        applyBtn.text = if (tab == 1) "✔ লেখাটি বসান" else "✔ সই প্রয়োগ করুন"
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        // Set by the floating button: open straight into the photo/PDF picker
        const val EXTRA_PICK = "pick_file"

        private const val IMMERSIVE_FLAGS =
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
    }
}
