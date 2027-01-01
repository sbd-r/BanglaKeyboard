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
import android.view.Gravity
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.io.OutputStream
import kotlin.math.min
import kotlin.math.roundToInt

// The main editor. Opens images and PDFs (from a file manager, gallery or share sheet),
// lets you place signatures, then saves as PDF / JPG / PNG or shares.
class SignEditorActivity : Activity() {

    private lateinit var doc: DocEditorView
    private lateinit var pad: SignaturePadView
    private lateinit var pagerBox: LinearLayout
    private lateinit var pageLabel: TextView
    private lateinit var hintLabel: TextView
    private lateinit var zoomLabel: TextView
    private lateinit var zoomRow: LinearLayout
    private lateinit var cropRow: LinearLayout
    private lateinit var fsButton: Button
    private lateinit var chrome: List<View>
    private lateinit var toolsCard: View
    private lateinit var viewBtn: Button
    private var fullscreen = false
    private var viewMode = false

    private var pfd: ParcelFileDescriptor? = null
    private var pendingExt: String? = null
    private val pickRequest = 101
    private val storageRequest = 202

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

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == pickRequest && resultCode == RESULT_OK) {
            data?.data?.let { openUri(it, null) }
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
            if (isPdf) Recents.add(this, displayName(uri), "pdf")
            oldPfd?.close()
            updatePager()
        } catch (e: Exception) {
            toast("ফাইলটি খোলা যায়নি")
        }
    }

    // The file's own name if the provider gives it, otherwise a generic label
    private fun displayName(uri: Uri): String {
        val found: String? = try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        } catch (e: Exception) {
            null
        }
        return found ?: "PDF নথি"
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
        hintLabel.text = "সইটি টেনে জায়গামতো সরান। দুই আঙুলে ছোট-বড় করুন"
    }

    private fun saveSignatureFromPad() {
        val ink = pad.toInkBitmap()
        if (ink == null) {
            toast("আগে সই আঁকুন")
            return
        }
        SignatureStore.save(this, ink)
        toast("সই সংরক্ষিত হয়েছে। এখন 📌 দিয়ে এক ট্যাপে বসাতে পারবেন")
    }

    private fun placeSaved() {
        if (!doc.hasDocument()) {
            toast("আগে একটি ফাইল খুলুন")
            return
        }
        if (!SignatureStore.exists(this)) {
            toast("আগে সই আঁকুন ও 🖋 সেভ করুন")
            return
        }
        val bmp = BitmapFactory.decodeFile(SignatureStore.file(this).absolutePath)
        if (bmp == null) toast("সংরক্ষিত সই পড়া যাচ্ছে না") else doc.addSignature(bmp)
    }

    private fun updatePager() {
        pagerBox.visibility = if (doc.pageCount > 1 && !doc.cropMode) View.VISIBLE else View.GONE
        pageLabel.text = "${bn(doc.currentPage + 1)} / ${bn(doc.pageCount)}"
    }

    // Refreshes the zoom label and switches between the zoom row and the crop row
    private fun updateChrome() {
        zoomLabel.text = "${bn((doc.zoom * 100).roundToInt())}%"
        val cropping = doc.cropMode
        zoomRow.visibility = if (cropping) View.GONE else View.VISIBLE
        cropRow.visibility = if (cropping) View.VISIBLE else View.GONE
        updatePager()
    }

    // Full screen hides the header and the signing tools, and the document fills the screen
    private fun setFullscreen(on: Boolean) {
        fullscreen = on
        window.decorView.systemUiVisibility = if (on) IMMERSIVE_FLAGS else View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        fsButton.text = if (on) "⛶ বন্ধ" else "⛶ ফুল স্ক্রিন"
        applyVisibility()
        updateChrome()
    }

    // View mode: read only. Hides the signing tools and stops signatures from being moved.
    private fun setViewMode(on: Boolean) {
        viewMode = on
        doc.readOnly = on
        viewBtn.text = if (on) "✍ সই করুন" else "👁 দেখা"
        applyVisibility()
        updateChrome()
    }

    private fun applyVisibility() {
        chrome.forEach { it.visibility = if (fullscreen) View.GONE else View.VISIBLE }
        val signing = !fullscreen && !viewMode
        toolsCard.visibility = if (signing) View.VISIBLE else View.GONE
        hintLabel.visibility = if (signing) View.VISIBLE else View.GONE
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
            Recents.add(this, name, "signed")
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
            val file = File(dir, "swakkhor_share.png")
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

    // ---------- UI ----------

    private fun buildUi(): View {
        doc = DocEditorView(this)
        doc.onChanged = { updateChrome() }
        pad = SignaturePadView(this)
        pageLabel = label("", 13f, Theme.MUTED).apply { setOnClickListener { askPageNumber() } }
        hintLabel = label("ফাইল খুলে সই বসান। PDF হলে ◀ ▶ দিয়ে পৃষ্ঠা বদলান", 12f, Theme.MUTED)
        zoomLabel = label("১০০%", 13f, Theme.MUTED).apply { gravity = Gravity.CENTER }

        fsButton = pill("⛶ ফুল স্ক্রিন", Theme.SURFACE_HI, sp = 13f) { setFullscreen(!fullscreen) }
        viewBtn = pill("👁 দেখা", Theme.SURFACE_HI, sp = 13f) { setViewMode(!viewMode) }

        // Zoom and crop controls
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
            addView(pill("✔ ঠিক আছে", Theme.ACCENT, sp = 13f) { doc.applyCrop() }, cellLp(1.3f))
        }

        pagerBox = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            addView(pill("◀", Theme.SURFACE_HI, sp = 14f) {
                doc.goToPage(doc.currentPage - 1)
                updatePager()
            }, cellLp(1f))
            addView(pageLabel.apply { gravity = Gravity.CENTER }, cellLp(1.4f))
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

        // Colour and thickness
        val styles = row()
        listOf(Color.BLACK, Color.rgb(45, 95, 210), Color.rgb(220, 50, 60), Color.rgb(25, 140, 70))
            .forEach { c -> styles.addView(pill("", c, sp = 12f) { pad.inkColor = c }, cellLp(1f)) }
        styles.addView(pill("চিকন", Theme.SURFACE_HI, sp = 13f) { pad.inkWidthDp = 2f }, cellLp(1.3f))
        styles.addView(pill("মাঝারি", Theme.SURFACE_HI, sp = 13f) { pad.inkWidthDp = 4f }, cellLp(1.3f))
        styles.addView(pill("মোটা", Theme.SURFACE_HI, sp = 13f) { pad.inkWidthDp = 8f }, cellLp(1.3f))

        val actions = row()
        actions.addView(pill("🧹", Theme.SURFACE_HI, sp = 14f) { pad.clear() }, cellLp(0.9f))
        actions.addView(pill("🖋 সেভ", Theme.SURFACE_HI, sp = 13f) { saveSignatureFromPad() }, cellLp(1.2f))
        actions.addView(pill("📌 সংরক্ষিত", Theme.SURFACE_HI, sp = 13f) { placeSaved() }, cellLp(1.5f))
        actions.addView(pill("✍ বসান", Theme.ACCENT, sp = 14f) { placePad() }, cellLp(1.3f))

        val tools = card()
        tools.addView(styles, blockLp(dp(46)))
        tools.addView(pad, blockLp(dp(150)).apply { topMargin = dp(8) })
        tools.addView(actions, blockLp(dp(50)).apply { topMargin = dp(8) })

        val title = label("নথিতে সই", 22f, Theme.TEXT, bold = true)
        chrome = listOf(title, top)
        toolsCard = tools

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Theme.BG)
            setPadding(dp(12), dp(14), dp(12), dp(12))
            addView(title)
            addView(top, blockLp(dp(50)).apply { topMargin = dp(10) })
            addView(pagerBox, blockLp(dp(42)))
            addView(zoomRow, blockLp(dp(46)))
            addView(cropRow, blockLp(dp(46)))
            addView(doc, blockLp(0, 1f).apply { topMargin = dp(6) })
            addView(hintLabel.apply { setPadding(dp(4), dp(8), dp(4), dp(8)) })
            addView(tools)
        }
        updateChrome()
        return content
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
