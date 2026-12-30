package com.example.bnkeyboard

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

// Opens a document image, lets you sign at any spot, then shares or copies the result.
class SignEditorActivity : Activity() {

    private lateinit var doc: DocEditorView
    private lateinit var pad: SignaturePadView
    private val pickRequest = 101

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(28, 28, 34))
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }

        // Top bar
        val top = row()
        top.addView(btn("📂 ছবি বাছুন", COLOR_SPECIAL) { pickImage() }, cell(1f))
        top.addView(btn("🗑 সরান", COLOR_SPECIAL) { doc.deleteSelected() }, cell(1f))
        top.addView(btn("💾 শেয়ার", COLOR_ACCENT) { saveAndShare() }, cell(1f))
        root.addView(top, block(dp(48)))

        // Document
        doc = DocEditorView(this)
        root.addView(doc, block(0, 1f))

        root.addView(TextView(this).apply {
            text = "সই টেনে জায়গামতো সরান, দুই আঙুলে ছোট-বড় করুন"
            setTextColor(COLOR_MUTED)
            textSize = 12f
            setPadding(dp(4), dp(4), dp(4), dp(2))
        })

        // Pen controls: colour and thickness
        val controls = row()
        listOf(Color.BLACK, Color.rgb(30, 80, 220), Color.rgb(220, 40, 40), Color.rgb(20, 130, 60))
            .forEach { c -> controls.addView(btn("", c) { pad.inkColor = c }, cell(1f)) }
        listOf("চিকন" to 2f, "মাঝারি" to 4f, "মোটা" to 8f).forEach { (label, w) ->
            controls.addView(btn(label, COLOR_SPECIAL) { pad.inkWidthDp = w }, cell(1.3f))
        }
        root.addView(controls, block(dp(44)))

        // Signing pad
        pad = SignaturePadView(this)
        root.addView(pad, block(dp(150)))

        val actions = row()
        actions.addView(btn("🧹 পরিষ্কার", COLOR_SPECIAL) { pad.clear() }, cell(1f))
        actions.addView(btn("✍ সই বসান", COLOR_ACCENT) { placeSignature() }, cell(2f))
        root.addView(actions, block(dp(48)))

        setContentView(root)
    }

    private fun pickImage() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "image/*"
                addCategory(Intent.CATEGORY_OPENABLE)
            },
            pickRequest
        )
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == pickRequest && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val bmp = loadBitmap(uri)
            if (bmp == null) toast("ছবিটি খোলা যায়নি") else doc.setDocument(bmp)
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

    private fun placeSignature() {
        if (!doc.hasDocument()) {
            toast("আগে একটি ছবি বাছুন")
            return
        }
        val ink = pad.toInkBitmap()
        if (ink == null) {
            toast("আগে সই করুন")
            return
        }
        doc.addSignature(ink)
        pad.clear()
    }

    private fun saveAndShare() {
        val result = doc.exportBitmap()
        if (result == null) {
            toast("আগে একটি ছবি বাছুন")
            return
        }
        try {
            val dir = File(cacheDir, "signed").apply { mkdirs() }
            val file = File(dir, "signed_document.png")
            file.outputStream().use { result.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)

            // Copy to clipboard too, so it can be pasted straight into the app you are typing in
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
            toast("সংরক্ষণ করা যায়নি")
        }
    }

    // ---------- small UI helpers ----------

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

    private fun cell(weight: Float) = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight).apply {
        setMargins(dp(2), dp(2), dp(2), dp(2))
    }

    private fun block(height: Int, weight: Float = 0f) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height, weight).apply {
            setMargins(dp(2), dp(2), dp(2), dp(2))
        }

    private fun btn(label: String, color: Int, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 14f
        setTextColor(Color.WHITE)
        setPadding(0, 0, 0, 0)
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        stateListAnimator = null
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(10).toFloat()
            setColor(color)
        }
        setOnClickListener { onClick() }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        private val COLOR_SPECIAL: Int = Color.rgb(61, 61, 75)
        private val COLOR_ACCENT: Int = Color.rgb(79, 140, 255)
        private val COLOR_MUTED: Int = Color.rgb(154, 154, 168)
    }
}
