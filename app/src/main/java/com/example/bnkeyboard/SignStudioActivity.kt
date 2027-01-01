package com.example.bnkeyboard

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import kotlin.math.roundToInt

// Signature studio: draw, type or upload a signature, then apply it to the open document.
// The chosen signature is returned to the editor as a saved PNG path (EXTRA_SIG).
class SignStudioActivity : Activity() {

    companion object {
        const val EXTRA_SIG = "signature_path"
    }

    private lateinit var pad: SignaturePadView
    private lateinit var typeInput: EditText
    private lateinit var tabButtons: List<Button>
    private lateinit var clearBtn: Button
    private lateinit var applyBtn: Button
    private lateinit var drawBody: LinearLayout
    private lateinit var typeBody: LinearLayout
    private lateinit var uploadBody: LinearLayout
    private lateinit var swatchRow: LinearLayout
    private lateinit var thicknessValue: TextView
    private lateinit var savedRow: LinearLayout

    private var tab = 0                 // 0 Draw, 1 Type, 2 Upload
    private var inkIndex = 0
    private val tabNames = listOf("Draw", "Type", "Upload")
    private val inkColors = listOf(
        Color.BLACK,
        Color.rgb(45, 95, 210),
        Theme.GOLD,
        Color.WHITE
    )
    private val inkNames = listOf("Black", "Blue", "Gold", "White")
    private val photoRequest = 501

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.load(this)
        setContentView(buildUi())
        pad.inkColor = inkColors[inkIndex]
        renderSwatches()
        renderTabs()
        refreshSaved()
    }

    // ---------- Building ----------

    private fun buildUi(): View {
        pad = SignaturePadView(this).apply { showBaseline = true }

        typeInput = EditText(this).apply {
            hint = "Type your name"
            setSingleLine(true)
            textSize = 26f
            typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
            setTextColor(Theme.TEXT)
            setHintTextColor(Theme.MUTED)
            background = roundBg(Theme.SURFACE_HI, 14)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        // Top bar: Draw / Type / Upload tabs and Clear
        tabButtons = tabNames.mapIndexed { i, name ->
            pill(name, Theme.SURFACE_HI, sp = 14f) {
                tab = i
                renderTabs()
            }
        }
        clearBtn = pill("Clear", Theme.SURFACE_HI, Theme.GOLD, 14f) { clearCurrent() }
        val tabBar = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            tabButtons.forEach { addView(it, cellLp(1f)) }
            addView(clearBtn, cellLp(0.9f))
        }

        // Draw tab: ink colours, thickness slider, then the large canvas
        swatchRow = row().apply { gravity = Gravity.CENTER_VERTICAL }
        thicknessValue = label("4", 13f, Theme.TEXT, bold = true).apply { gravity = Gravity.CENTER }
        val thickness = SeekBar(this).apply {
            max = 11
            progress = 3
            progressTintList = ColorStateList.valueOf(Theme.GOLD)
            progressBackgroundTintList = ColorStateList.valueOf(Theme.BORDER)
            thumbTintList = ColorStateList.valueOf(Theme.GOLD)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    val width = (value + 1).toFloat()
                    pad.inkWidthDp = width
                    thicknessValue.text = width.roundToInt().toString()
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        pad.inkWidthDp = 4f
        val controls = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(swatchRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)))
            addView(
                label("Thickness", 12f, Theme.MUTED).apply { setPadding(dp(12), 0, dp(6), 0) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            )
            addView(thickness, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(thicknessValue, LinearLayout.LayoutParams(dp(28), ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        drawBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(controls, blockLp(dp(44)))
            addView(pad, blockLp(0, 1f).apply { topMargin = dp(10) })
        }

        // Type tab
        typeBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(typeInput, blockLp(dp(72)).apply { topMargin = dp(12) })
            addView(label("Your name is drawn in italic script.", 13f, Theme.MUTED).apply {
                setPadding(dp(4), dp(10), dp(4), 0)
            })
        }

        // Upload tab
        uploadBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(label("Use a photo of a signature on white paper. White areas become transparent.", 14f, Theme.MUTED).apply {
                gravity = Gravity.CENTER
            })
            addView(pill("Choose Photo", Theme.ACCENT, sp = 15f) { pickPhoto() },
                blockLp(dp(52)).apply { topMargin = dp(14) })
        }

        val bodyBox = FrameLayout(this).apply {
            addView(drawBody, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(typeBody, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(uploadBody, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        // Saved signatures strip: "+ Create Now" first, then thumbnails
        savedRow = row().apply { gravity = Gravity.CENTER_VERTICAL }
        val savedScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(savedRow)
        }

        applyBtn = pill("Apply Signature", Theme.GOLD, Color.BLACK, 16f) { applyCurrent() }

        val header = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(label("Signature Studio", 20f, Theme.TEXT, bold = true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(pill("✖", Theme.SURFACE_HI, sp = 16f) {
                setResult(RESULT_CANCELED)
                finish()
            }, LinearLayout.LayoutParams(dp(52), dp(44)))
        }

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Theme.BG)
            setPadding(dp(14), dp(12), dp(14), dp(14))
            addView(header, blockLp(dp(46)))
            addView(tabBar, blockLp(dp(46)).apply { topMargin = dp(6) })
            addView(bodyBox, blockLp(0, 1f).apply { topMargin = dp(8) })
            addView(label("Saved signatures", 13f, Theme.MUTED).apply { setPadding(dp(3), dp(10), 0, dp(4)) })
            addView(savedScroll, blockLp(dp(72)))
            addView(applyBtn, blockLp(dp(54)).apply { topMargin = dp(10) })
        }
    }

    // ---------- Tabs, colours, saved signatures ----------

    private fun renderTabs() {
        tabButtons.forEachIndexed { i, b ->
            val selected = i == tab
            b.background = roundBg(if (selected) Theme.GOLD else Theme.SURFACE_HI, 14)
            b.setTextColor(if (selected) Color.BLACK else Theme.TEXT)
        }
        drawBody.visibility = if (tab == 0) View.VISIBLE else View.GONE
        typeBody.visibility = if (tab == 1) View.VISIBLE else View.GONE
        uploadBody.visibility = if (tab == 2) View.VISIBLE else View.GONE
        applyBtn.visibility = if (tab == 2) View.GONE else View.VISIBLE
        clearBtn.visibility = if (tab == 2) View.GONE else View.VISIBLE
    }

    private fun renderSwatches() {
        swatchRow.removeAllViews()
        inkColors.forEachIndexed { i, color ->
            val selected = i == inkIndex
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                    setStroke(if (selected) dp(3) else dp(1), if (selected) Theme.GOLD else Theme.BORDER)
                }
                contentDescription = inkNames[i]
                setOnClickListener {
                    inkIndex = i
                    pad.inkColor = color
                    renderSwatches()
                }
            }
            swatchRow.addView(dot, LinearLayout.LayoutParams(dp(30), dp(30)).apply { setMargins(dp(4), 0, dp(4), 0) })
        }
    }

    // Saved signatures as thumbnails: tap to use, long press to delete
    private fun refreshSaved() {
        savedRow.removeAllViews()
        val create = label("+\nCreate Now", 12f, Theme.GOLD, bold = true).apply {
            gravity = Gravity.CENTER
            background = bordered(Theme.SURFACE, Theme.GOLD, 12)
            isClickable = true
            setOnClickListener {
                tab = 0
                pad.clear()
                renderTabs()
            }
        }
        savedRow.addView(create, LinearLayout.LayoutParams(dp(112), dp(64)).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })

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
                    toast("Signature deleted")
                    true
                }
            }
            savedRow.addView(thumb, LinearLayout.LayoutParams(dp(112), dp(64)).apply {
                setMargins(dp(3), dp(3), dp(3), dp(3))
            })
        }
    }

    // ---------- Actions ----------

    private fun clearCurrent() {
        when (tab) {
            0 -> pad.clear()
            1 -> typeInput.setText("")
        }
    }

    // Saves the signature to the library and returns it to the editor. The document itself is not changed
    // here: the editor places the signature on the page, and saving a copy is a separate step.
    private fun applyCurrent() {
        if (tab == 0) {
            val ink = pad.toInkBitmap()
            if (ink == null) toast("Draw a signature first") else finishWith(SignatureStore.save(this, ink))
        } else if (tab == 1) {
            val text = typeInput.text.toString().trim()
            if (text.isEmpty()) toast("Type your name first") else finishWith(SignatureStore.save(this, renderText(text)))
        }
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
            toast("Could not open the photo")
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
