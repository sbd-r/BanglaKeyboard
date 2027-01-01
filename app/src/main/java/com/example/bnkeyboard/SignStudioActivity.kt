package com.example.bnkeyboard

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import java.io.File
import kotlin.math.roundToInt

// Full-screen signature studio: draw, type or upload a signature.
// The chosen signature is returned to the editor as a saved PNG path.
class SignStudioActivity : Activity() {

    companion object {
        const val EXTRA_SIG = "signature_path"
    }

    private lateinit var pad: SignaturePadView
    private lateinit var tabRow: LinearLayout
    private lateinit var drawBody: LinearLayout
    private lateinit var typeBody: LinearLayout
    private lateinit var uploadBody: LinearLayout
    private lateinit var typeInput: EditText
    private lateinit var savedRow: LinearLayout
    private lateinit var bottom: LinearLayout
    private var tab = 0
    private val tabNames = listOf("✏ আঁকা", "⌨ টাইপ", "🖼 আপলোড")
    private val photoRequest = 501

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
        renderTabs()
        refreshSaved()
    }

    // ---------- Building ----------

    private fun buildUi(): View {
        pad = SignaturePadView(this)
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
            addView(styles, blockLp(dp(48)))
            // The pad takes all the free height, so signing has plenty of room
            addView(pad, blockLp(0, 1f).apply { topMargin = dp(8) })
        }

        typeInput = EditText(this).apply {
            hint = "আপনার নাম লিখুন"
            setSingleLine(true)
            textSize = 24f
            setTextColor(Theme.TEXT)
            setHintTextColor(Theme.MUTED)
            background = roundBg(Theme.SURFACE_HI, 14)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        typeBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(typeInput, blockLp(dp(64)).apply { topMargin = dp(12) })
            addView(label("লেখাটি ইটালিক সইয়ের মতো হবে। প্রয়োগ চাপলে পৃষ্ঠায় বসবে।", 13f, Theme.MUTED).apply {
                setPadding(dp(4), dp(10), dp(4), 0)
            })
        }

        uploadBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(label("সাদা কাগজে লেখা সইয়ের ছবি নিন। সাদা অংশ স্বচ্ছ হয়ে যাবে।", 14f, Theme.MUTED).apply {
                gravity = Gravity.CENTER
            })
            addView(pill("🖼 ছবি বাছুন", Theme.ACCENT, sp = 15f) { pickPhoto() },
                blockLp(dp(52)).apply { topMargin = dp(14) })
        }

        bottom = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(pill("🧹 মুছুন", Theme.SURFACE_HI, sp = 14f) { pad.clear() }, cellLp(1f))
            addView(pill("🖋 সেভ", Theme.SURFACE_HI, sp = 14f) { saveOnly() }, cellLp(1f))
            addView(pill("✔ প্রয়োগ করুন", Theme.GOLD, Color.BLACK, 15f) { applyCurrent() }, cellLp(1.6f))
        }

        val header = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(label("✍ সই স্টুডিও", 22f, Theme.TEXT, bold = true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(pill("✖", Theme.SURFACE_HI, sp = 16f) {
                setResult(RESULT_CANCELED)
                finish()
            }, LinearLayout.LayoutParams(dp(52), dp(44)))
        }

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Theme.BG)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            addView(header, blockLp(dp(46)))
            addView(tabRow, blockLp(dp(46)).apply { topMargin = dp(6) })
            addView(drawBody, blockLp(0, 1f))
            addView(typeBody, blockLp(ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(uploadBody, blockLp(ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(label("সংরক্ষিত সই (ট্যাপ করে বসান, ধরে রাখলে মুছুন)", 13f, Theme.MUTED).apply {
                setPadding(dp(3), dp(10), 0, dp(4))
            })
            addView(HorizontalScrollView(this@SignStudioActivity).apply {
                isHorizontalScrollBarEnabled = false
                addView(savedRow)
            }, blockLp(dp(70)))
            addView(this@SignStudioActivity.bottom, blockLp(dp(54)).apply { topMargin = dp(8) })
        }
    }

    private fun renderTabs() {
        tabRow.removeAllViews()
        tabNames.forEachIndexed { i, name ->
            val selected = i == tab
            tabRow.addView(pill(name, if (selected) Theme.GOLD else Theme.SURFACE_HI,
                if (selected) Color.BLACK else Theme.TEXT, 13f) {
                tab = i
                renderTabs()
            }, cellLp(1f))
        }
        drawBody.visibility = if (tab == 0) View.VISIBLE else View.GONE
        typeBody.visibility = if (tab == 1) View.VISIBLE else View.GONE
        uploadBody.visibility = if (tab == 2) View.VISIBLE else View.GONE
        bottom.visibility = if (tab == 2) View.GONE else View.VISIBLE
    }

    // Saved signatures as thumbnails: tap to use, long press to delete
    private fun refreshSaved() {
        savedRow.removeAllViews()
        SignatureStore.list(this).forEach { file ->
            val bmp = SignatureStore.load(file) ?: return@forEach
            val thumb = ImageView(this).apply {
                setImageBitmap(bmp)
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = roundBg(Theme.SURFACE_HI, 12)
                setPadding(dp(6), dp(6), dp(6), dp(6))
                setOnClickListener { finishWith(file) }
                setOnLongClickListener {
                    SignatureStore.delete(file)
                    refreshSaved()
                    toast("সই মুছে গেছে")
                    true
                }
            }
            savedRow.addView(thumb, LinearLayout.LayoutParams(dp(112), dp(60)).apply {
                setMargins(dp(3), dp(3), dp(3), dp(3))
            })
        }
        if (savedRow.childCount == 0) {
            savedRow.addView(label("এখনো কোনো সই নেই", 13f, Theme.MUTED).apply { setPadding(dp(6), 0, 0, 0) })
        }
    }

    // ---------- Actions ----------

    private fun applyCurrent() {
        if (tab == 0) {
            val ink = pad.toInkBitmap()
            if (ink == null) toast("আগে সই আঁকুন") else finishWith(SignatureStore.save(this, ink))
        } else if (tab == 1) {
            val text = typeInput.text.toString().trim()
            if (text.isEmpty()) toast("আগে নাম লিখুন") else finishWith(SignatureStore.save(this, renderText(text)))
        }
    }

    private fun saveOnly() {
        val ink = pad.toInkBitmap()
        if (ink == null) {
            toast("আগে সই আঁকুন")
            return
        }
        SignatureStore.save(this, ink)
        refreshSaved()
        toast("সই সংরক্ষিত হয়েছে")
    }

    private fun finishWith(file: File) {
        setResult(RESULT_OK, Intent().putExtra(EXTRA_SIG, file.absolutePath))
        finish()
    }

    private fun pickPhoto() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "image/*"
                addCategory(Intent.CATEGORY_OPENABLE)
            },
            photoRequest
        )
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != photoRequest || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        val photo = loadPhoto(uri)
        if (photo == null) {
            toast("ছবিটি খোলা যায়নি")
            return
        }
        finishWith(SignatureStore.save(this, signatureFromPhoto(photo)))
    }

    private fun loadPhoto(uri: Uri): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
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

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
