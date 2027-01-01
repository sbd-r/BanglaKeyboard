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
import android.graphics.Color
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.io.OutputStream
import kotlin.math.min
import kotlin.math.roundToInt

// The document editor. Opens images and PDFs, places signatures (from the studio),
// zooms, crops, views, then saves as PDF / JPG / PNG or shares.
class SignEditorActivity : Activity() {

    private lateinit var doc: DocEditorView
    private lateinit var titleLabel: TextView
    private lateinit var topRow: LinearLayout
    private lateinit var actionRow: LinearLayout
    private lateinit var exitPill: TextView
    private lateinit var pagerBox: LinearLayout
    private lateinit var pageLabel: TextView
    private lateinit var zoomLabel: TextView
    private lateinit var zoomRow: LinearLayout
    private lateinit var cropRow: LinearLayout
    private lateinit var toolbar: LinearLayout
    private lateinit var chrome: List<View>
    private lateinit var fsButton: Button
    private lateinit var viewBtn: Button
    private lateinit var undoBtn: Button
    private lateinit var redoBtn: Button

    private var fullscreen = false
    private var viewMode = false
    private var zoomVisible = false

    private var pfd: ParcelFileDescriptor? = null
    private var pendingExt: String? = null
    private val pickRequest = 101
    private val storageRequest = 202
    private val studioRequest = 303

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.load(this)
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

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            pickRequest -> data?.data?.let { openUri(it, null) }
            studioRequest -> {
                val path = data?.getStringExtra(SignStudioActivity.EXTRA_SIG) ?: return
                val sig = BitmapFactory.decodeFile(path) ?: return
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
            titleLabel.text = displayName(uri)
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

    // ---------- Signing ----------

    private fun openStudio() {
        if (!doc.hasDocument()) {
            toast("আগে একটি ফাইল খুলুন")
            return
        }
        if (viewMode) setViewMode(false)
        startActivityForResult(Intent(this, SignStudioActivity::class.java), studioRequest)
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

    private fun updatePager() {
        pagerBox.visibility = if (doc.pageCount > 1 && !doc.cropMode && !fullscreen) View.VISIBLE else View.GONE
        pageLabel.text = if (doc.pageCount > 0) "Page ${doc.currentPage + 1} of ${doc.pageCount}" else ""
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

    // View mode: read only. Signatures can't be moved while it is on.
    private fun setViewMode(on: Boolean) {
        viewMode = on
        doc.readOnly = on
        viewBtn.text = if (on) "✍ সই করুন" else "👁 দেখা"
        updateChrome()
    }

    private fun updateChrome() {
        zoomLabel.text = "${(doc.zoom * 100).roundToInt()}%"
        val cropping = doc.cropMode
        chrome.forEach { it.visibility = if (fullscreen) View.GONE else View.VISIBLE }
        // Full screen shows only the page and the floating exit pill
        zoomRow.visibility = if (!cropping && zoomVisible && !fullscreen) View.VISIBLE else View.GONE
        cropRow.visibility = if (cropping) View.VISIBLE else View.GONE
        toolbar.visibility = if (fullscreen || cropping) View.GONE else View.VISIBLE
        exitPill.visibility = if (fullscreen) View.VISIBLE else View.GONE
        fsButton.text = if (fullscreen) "Exit Full Screen" else "⛶ Full Screen"
        viewBtn.text = if (viewMode) "👁 View" else "✍ Edit"
        undoBtn.isEnabled = doc.canUndo
        undoBtn.alpha = if (doc.canUndo) 1f else 0.35f
        redoBtn.isEnabled = doc.canRedo
        redoBtn.alpha = if (doc.canRedo) 1f else 0.35f
        updatePager()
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
        doc.onPlaceHintTapped = { openStudio() }
        doc.onDoubleTapPage = { setFullscreen(!fullscreen) }

        titleLabel = label("Document", 15f, Theme.TEXT, bold = true).apply {
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        pageLabel = label("", 12f, Theme.MUTED).apply {
            setOnClickListener { askPageNumber() }
        }
        zoomLabel = label("100%", 13f, Theme.TEXT, bold = true).apply {
            gravity = Gravity.CENTER
            background = bordered(Theme.SURFACE_HI, Theme.BORDER, 14)
            setPadding(dp(10), 0, dp(10), 0)
        }
        fsButton = goldButton("⛶ Full Screen") { setFullscreen(!fullscreen) }
        viewBtn = pill("✍ Edit", Theme.SURFACE_HI, sp = 12f) { setViewMode(!viewMode) }

        // Top bar: back, title with page counter, zoom, Full Screen
        val titleBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(titleLabel)
            addView(pageLabel)
        }
        topRow = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(pill("⬅", Theme.SURFACE_HI, sp = 18f) { finish() }, LinearLayout.LayoutParams(dp(44), dp(44)))
            addView(titleBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(10), 0, dp(8), 0)
            })
            addView(zoomLabel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)).apply {
                setMargins(0, 0, dp(8), 0)
            })
            addView(fsButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)))
        }

        undoBtn = pill("↶", Theme.SURFACE_HI, sp = 17f) { doc.undo() }
        redoBtn = pill("↷", Theme.SURFACE_HI, sp = 17f) { doc.redo() }

        // Actions: open, undo, redo, erase, rotate the selected item, share, and View / Edit mode
        actionRow = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(pill("📂", Theme.SURFACE_HI, sp = 14f) { pickFile() }, cellLp(1f))
            addView(undoBtn, cellLp(1f))
            addView(redoBtn, cellLp(1f))
            addView(pill("🗑", Theme.SURFACE_HI, sp = 14f) {
                if (doc.selected == null) toast("আগে একটি সই বা চিহ্ন বেছে নিন") else doc.deleteSelected()
            }, cellLp(1f))
            addView(pill("↻", Theme.SURFACE_HI, sp = 16f) { doc.rotateSelected() }, cellLp(1f))
            addView(pill("📤", Theme.ACCENT, sp = 14f) { shareCurrent() }, cellLp(1f))
            addView(viewBtn, cellLp(1.3f))
        }

        // Page steps, shown when the document has more than one page
        pagerBox = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            addView(pill("◀ Prev", Theme.SURFACE_HI, sp = 13f) {
                doc.goToPage(doc.currentPage - 1)
                updatePager()
            }, cellLp(1f))
            addView(View(this@SignEditorActivity), cellLp(1f))
            addView(pill("Next ▶", Theme.SURFACE_HI, sp = 13f) {
                doc.goToPage(doc.currentPage + 1)
                updatePager()
            }, cellLp(1f))
        }

        // Zoom steps, shown from the Zoom tool in the bottom bar
        zoomRow = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(pill("➖", Theme.SURFACE_HI, sp = 14f) { doc.zoomBy(0.8f) }, cellLp(1f))
            addView(pill("Reset", Theme.SURFACE_HI, sp = 13f) { doc.zoomBy(1f / doc.zoom) }, cellLp(1f))
            addView(pill("➕", Theme.SURFACE_HI, sp = 14f) { doc.zoomBy(1.25f) }, cellLp(1f))
        }

        cropRow = row().apply {
            visibility = View.GONE
            gravity = Gravity.CENTER_VERTICAL
            addView(pill("✖ Cancel", Theme.SURFACE_HI, sp = 13f) { doc.cancelCrop() }, cellLp(1f))
            addView(pill("↺ Reset", Theme.SURFACE_HI, sp = 13f) { doc.resetCrop() }, cellLp(1f))
            addView(pill("✔ Apply", Theme.ACCENT, sp = 13f) { doc.applyCrop() }, cellLp(1f))
        }

        // Floating pill that leaves full screen; shown only in full screen
        exitPill = label("⛶ Exit Full Screen", 13f, Theme.GOLD, bold = true).apply {
            gravity = Gravity.CENTER
            background = bordered(Color.argb(225, 18, 27, 39), Theme.GOLD, 22)
            setPadding(dp(18), dp(10), dp(18), dp(10))
            isClickable = true
            setOnClickListener { setFullscreen(false) }
            visibility = View.GONE
        }

        toolbar = buildToolbar()
        chrome = listOf(topRow, actionRow)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Theme.BG)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            addView(topRow, blockLp(dp(54)))
            addView(actionRow, blockLp(dp(46)).apply { topMargin = dp(6) })
            addView(pagerBox, blockLp(dp(42)))
            addView(zoomRow, blockLp(dp(46)))
            addView(cropRow, blockLp(dp(46)))
            addView(doc, blockLp(0, 1f).apply { topMargin = dp(6) })
            addView(toolbar, blockLp(dp(62)).apply { topMargin = dp(6) })
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(Theme.BG)
            addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(
                exitPill,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
                    .apply { bottomMargin = dp(28) }
            )
        }
        updateChrome()
        return root
    }

    // Gold-outlined button used for Full Screen
    private fun goldButton(text: String, onClick: () -> Unit): Button = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 13f
        setTextColor(Theme.GOLD)
        background = bordered(tint(Theme.GOLD, 28), Theme.GOLD, 20, 2)
        setPadding(dp(14), 0, dp(14), 0)
        setOnClickListener { onClick() }
    }

    // File name for the title bar, taken from the content provider
    private fun displayName(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val name = c.getString(0)
                    if (!name.isNullOrBlank()) return name
                }
            }
        } catch (e: Exception) {
            // Fall back to the last part of the path below
        }
        return uri.lastPathSegment ?: "Document"
    }

    // Bottom toolbar: zoom, crop, sign, draw, highlight, export
    // Sign and Draw both open the signature studio, which starts on its drawing tab
    private fun buildToolbar(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Theme.SURFACE)
        setPadding(dp(4), dp(4), dp(4), dp(4))
        addView(pill("🔍\nZoom", Theme.SURFACE_HI, sp = 11f) {
            zoomVisible = !zoomVisible
            updateChrome()
        }, cellLp(1f))
        addView(pill("✂\nCrop", Theme.SURFACE_HI, sp = 11f) { doc.startCrop() }, cellLp(1f))
        addView(pill("✍\nSign", Theme.ACCENT, sp = 11f) { openStudio() }, cellLp(1f))
        addView(pill("🖊\nDraw", Theme.SURFACE_HI, sp = 11f) { openStudio() }, cellLp(1f))
        addView(pill("🖍\nHighlight", Theme.SURFACE_HI, sp = 11f) { placeHighlight() }, cellLp(1f))
        addView(pill("🔤\nOCR", Theme.SURFACE_HI, sp = 11f) { runOcr() }, cellLp(1f))
        addView(pill("⬆\nExport", Theme.SURFACE_HI, sp = 11f) { chooseSaveFormat() }, cellLp(1f))
    }

    // Asks for the language, then reads the current page
    private fun runOcr() {
        val bmp = doc.pageForOcr()
        if (bmp == null) {
            toast("এই পাতা পড়া যায়নি")
            return
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("লেখার ভাষা")
            .setItems(arrayOf("বাংলা", "English")) { _, which ->
                if (which == 0) runBengaliOcr(bmp) else runEnglishOcr(bmp)
            }
            .show()
    }

    // Bengali: Tesseract. The language file is downloaded once on first use.
    private fun runBengaliOcr(bmp: Bitmap) {
        toast("বাংলা লেখা খোঁজা হচ্ছে… প্রথমবার ভাষার ফাইল নামবে")
        Thread {
            try {
                BengaliOcr.ensureModel(this)
                val text = BengaliOcr.recognize(this, bmp)
                runOnUiThread { showOcrResult(text, "bn") }
            } catch (e: Exception) {
                runOnUiThread { toast("বাংলা লেখা পড়া যায়নি। ইন্টারনেট সংযোগ দেখুন") }
            }
        }.start()
    }

    // English: ML Kit, bundled with the app
    private fun runEnglishOcr(bmp: Bitmap) {
        toast("লেখা খোঁজা হচ্ছে…")
        val recognizer = com.google.mlkit.vision.text.TextRecognition.getClient(
            com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS
        )
        recognizer.process(com.google.mlkit.vision.common.InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { visionText -> showOcrResult(visionText.text, "en") }
            .addOnFailureListener { toast("লেখা খোঁজা যায়নি") }
    }

    // Shows the recognised text. lang is "bn" or "en"; the third button translates to the other language.
    private fun showOcrResult(text: String, lang: String) {
        if (text.isBlank()) {
            toast("এই পাতায় কোনো লেখা পাওয়া যায়নি")
            return
        }
        val body = android.widget.TextView(this).apply {
            this.text = text
            setTextColor(Theme.TEXT)
            textSize = 14f
            setTextIsSelectable(true)
            setPadding(dp(18), dp(12), dp(18), dp(12))
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("পাওয়া লেখা")
            .setView(android.widget.ScrollView(this).apply { addView(body) })
            .setPositiveButton("কপি") { _, _ ->
                val cm = getSystemService(android.content.ClipboardManager::class.java)
                cm.setPrimaryClip(android.content.ClipData.newPlainText("ocr", text))
                toast("কপি হয়েছে")
            }
            .setNeutralButton("TXT সেভ") { _, _ ->
                try {
                    val name = "signdoc_ocr_${System.currentTimeMillis()}.txt"
                    val path = writeToDownloads(name, "text/plain") { it.write(text.toByteArray()) }
                    toast("সেভ হয়েছে: $path")
                } catch (e: Exception) {
                    toast("সেভ করা যায়নি")
                }
            }
            .setNegativeButton("অনুবাদ") { _, _ -> translateText(text, lang) }
            .show()
    }

    // Translates on the phone: Bengali to English or English to Bengali
    private fun translateText(text: String, from: String) {
        if (text.isBlank()) {
            toast("অনুবাদের জন্য লেখা নেই")
            return
        }
        val to = if (from == "bn") "en" else "bn"
        val options = com.google.mlkit.nl.translate.TranslatorOptions.Builder()
            .setSourceLanguage(from)
            .setTargetLanguage(to)
            .build()
        val translator = com.google.mlkit.nl.translate.Translation.getClient(options)
        toast("অনুবাদ হচ্ছে… প্রথমবার ভাষার ফাইল নামবে")
        translator.downloadModelIfNeeded(com.google.mlkit.common.model.DownloadConditions.Builder().build())
            .addOnSuccessListener {
                translator.translate(text)
                    .addOnSuccessListener { out ->
                        translator.close()
                        showTranslation(out, to)
                    }
                    .addOnFailureListener {
                        translator.close()
                        toast("অনুবাদ করা যায়নি")
                    }
            }
            .addOnFailureListener {
                translator.close()
                toast("ভাষার ফাইল নামানো যায়নি, ইন্টারনেট সংযোগ দেখুন")
            }
    }

    private fun showTranslation(out: String, lang: String) {
        val body = android.widget.TextView(this).apply {
            this.text = out
            setTextColor(Theme.TEXT)
            textSize = 15f
            setTextIsSelectable(true)
            setPadding(dp(18), dp(12), dp(18), dp(12))
        }
        android.app.AlertDialog.Builder(this)
            .setTitle(if (lang == "bn") "বাংলা অনুবাদ" else "English translation")
            .setView(android.widget.ScrollView(this).apply { addView(body) })
            .setPositiveButton("কপি") { _, _ ->
                val cm = getSystemService(android.content.ClipboardManager::class.java)
                cm.setPrimaryClip(android.content.ClipData.newPlainText("translation", out))
                toast("কপি হয়েছে")
            }
            .setNegativeButton("বন্ধ", null)
            .show()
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
