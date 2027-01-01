package com.example.bnkeyboard

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.core.content.FileProvider
import com.google.mlkit.vision.documentscanner.GmsDocumentScanner
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.io.File

// Home screen of SignDoc: main actions, filters, phone files and bottom navigation
class MainActivity : Activity() {

    private val scanRequest = 4001
    private val storageRequest = 5001
    private lateinit var scroll: ScrollView
    private lateinit var chipRow: LinearLayout
    private lateinit var recentBox: LinearLayout
    private var filterKind: String? = null

    private val filters: List<Pair<String?, String>> = listOf(
        null to "সব",
        "pdf" to "PDF",
        "image" to "ছবি",
        "signed" to "সই করা"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(24), dp(18), dp(16))
        }
        content.addView(header())
        content.addView(actionRow(), blockLp(dp(118)).apply { topMargin = dp(20) })

        chipRow = row()
        content.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        }, blockLp(dp(46)).apply { topMargin = dp(18) })

        content.addView(label("ফোনের নথি", 17f, Theme.TEXT, bold = true).apply {
            setPadding(dp(3), dp(18), 0, dp(8))
        })
        recentBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(recentBox)
        content.addView(settingsCard(), blockLp(ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(22) })

        scroll = ScrollView(this).apply { addView(content) }
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Theme.BG)
            addView(scroll, blockLp(0, 1f))
            addView(bottomNav(), blockLp(dp(66)))
        }
        setContentView(page)

        requestStorageIfNeeded()
        renderRecents()
        UpdateWorker.schedule(this)
        requestNotificationPermissionIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        renderRecents()
    }

    // ---------- Layout pieces ----------

    private fun header(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(label("Sign", 30f, Theme.TEXT, bold = true))
            addView(label("Doc", 30f, Theme.GOLD, bold = true))
            addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
            addView(label("🔔", 20f, Theme.MUTED))
        })
        addView(label("ছবি ও PDF-এ সই, স্ক্যান ও দেখা", 13f, Theme.MUTED).apply {
            setPadding(0, dp(2), 0, 0)
        })
    }

    private fun actionRow(): LinearLayout = row().apply {
        addView(actionCard("📷", "স্ক্যান\nকরুন", highlight = false) { startScan() }, cellLp(1f))
        addView(actionCard("✍", "PDF-এ\nসই করুন", highlight = true) { openEditor() }, cellLp(1f))
        addView(actionCard("📂", "ফাইল\nইমপোর্ট", highlight = false) { openEditor() }, cellLp(1f))
    }

    private fun actionCard(icon: String, title: String, highlight: Boolean, onClick: () -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(Theme.SURFACE)
                if (highlight) setStroke(dp(2), Theme.GOLD)
            }
            addView(label(icon, 26f, Theme.TEXT).apply { gravity = Gravity.CENTER })
            addView(label(title, 13f, Theme.TEXT, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, 0)
            })
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun renderRecents() {
        chipRow.removeAllViews()
        filters.forEach { (kind, name) ->
            val selected = kind == filterKind
            val chip = pill(name, if (selected) Theme.GOLD else Theme.SURFACE_HI,
                if (selected) Color.BLACK else Theme.TEXT, 13f) {
                filterKind = kind
                renderRecents()
            }
            chipRow.addView(chip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT
            ).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
        }

        recentBox.removeAllViews()
        val items = Recents.list(this, filterKind)
        if (items.isEmpty()) {
            recentBox.addView(label("এখানে কোনো নথি পাওয়া যায়নি। স্ক্যান করুন বা 📂 দিয়ে ফাইল খুলুন।", 13f, Theme.MUTED).apply {
                setPadding(dp(4), dp(10), dp(4), dp(10))
            })
        } else {
            items.forEach { item ->
                recentBox.addView(recentRow(item), blockLp(ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(8)
                })
            }
        }
    }

    private fun recentRow(item: Recents.Item): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = roundBg(Theme.SURFACE, 16)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        setOnClickListener { openItem(item) }
        isClickable = true
        addView(label(if (item.isPdf) "📄" else "🖼", 22f, Theme.TEXT),
            LinearLayout.LayoutParams(dp(40), ViewGroup.LayoutParams.WRAP_CONTENT))
        val text = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        text.addView(label(item.name, 15f, Theme.TEXT, bold = true))
        text.addView(label("${kindLabel(item)} • ${Recents.formatTime(item.time)}", 12f, Theme.MUTED))
        addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(label("›", 20f, Theme.MUTED))
    }

    private fun kindLabel(item: Recents.Item): String = when {
        item.isSigned -> "সই করা"
        item.isPdf -> "PDF"
        else -> "ছবি"
    }

    private fun settingsCard(): LinearLayout = card().apply {
        addView(label("সেটিংস ও সহায়তা", 17f, Theme.TEXT, bold = true))
        addView(label("ভাসমান সই বাটন", 14f, Theme.TEXT, bold = true).apply { setPadding(0, dp(12), 0, 0) })
        addView(label(
            "অন্য অ্যাপের ওপরে ✍ বাটন থাকবে। তিনবার দ্রুত চাপলে নথি খুলবে, ধরে রাখলে সই প্যাড।",
            13f, Theme.MUTED
        ))
        addView(row().apply {
            addView(pill("চালু করুন", Theme.ACCENT, sp = 14f) { startFloating() }, cellLp(1f))
            addView(pill("বন্ধ করুন", Theme.SURFACE_HI, sp = 14f) {
                stopService(Intent(this@MainActivity, FloatingSignService::class.java))
            }, cellLp(1f))
        }, blockLp(dp(48)).apply { topMargin = dp(10) })
        addView(pill("🔄  আপডেট চেক করুন", Theme.SURFACE_HI, sp = 15f) {
            UpdateWorker.checkNow(this@MainActivity)
            Toast.makeText(this@MainActivity, "আপডেট দেখা হচ্ছে…", Toast.LENGTH_SHORT).show()
        }, blockLp(dp(48)).apply { topMargin = dp(10) })

        addView(label("কীভাবে ব্যবহার করবেন", 14f, Theme.TEXT, bold = true).apply { setPadding(0, dp(16), 0, 0) })
        listOf(
            "১. গ্যালারি বা ফাইল ম্যানেজারে ছবি বা PDF-এর ওপর চাপুন",
            "২. 'SignDoc' দিয়ে খুলুন বাছুন",
            "৩. সই আঁকুন এবং জায়গামতো বসান",
            "৪. PNG, JPG বা PDF হিসেবে সেভ করুন, অথবা শেয়ার করুন"
        ).forEach { step ->
            addView(label(step, 13f, Theme.MUTED).apply { setPadding(0, dp(6), 0, 0) })
        }
    }

    private fun bottomNav(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Theme.SURFACE)
        setPadding(dp(8), dp(6), dp(8), dp(6))
        addView(pill("🏠\nহোম", Theme.SURFACE, sp = 12f) { scroll.smoothScrollTo(0, 0) }, cellLp(1f))
        addView(pill("📂\nখুলুন", Theme.SURFACE, sp = 12f) { openEditor() }, cellLp(1f))
        addView(pill("📷\nস্ক্যান", Theme.ACCENT, sp = 12f) { startScan() }, cellLp(1f))
        addView(pill("⚙\nসেটিংস", Theme.SURFACE, sp = 12f) { scroll.fullScroll(View.FOCUS_DOWN) }, cellLp(1f))
    }

    // ---------- Actions ----------

    // The editor asks for a file when none is open
    private fun openEditor() {
        startActivity(Intent(this, SignEditorActivity::class.java))
    }

    // Opens a phone file in the editor
    private fun openItem(item: Recents.Item) {
        startActivity(Intent(this, SignEditorActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            setDataAndType(item.uri, item.mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
    }

    // Lists the phone's PDFs and images once the storage permission is granted
    private fun requestStorageIfNeeded() {
        val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
                   else Manifest.permission.READ_EXTERNAL_STORAGE
        if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(perm), storageRequest)
        }
    }

    // Opens the ML Kit scanner; its result comes back in onActivityResult
    private fun startScan() {
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(30)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
        val scanner: GmsDocumentScanner = GmsDocumentScanning.getClient(options)
        scanner.getStartScanIntent(this)
            .addOnSuccessListener { sender ->
                startIntentSenderForResult(sender, scanRequest, null, 0, 0, 0)
            }
            .addOnFailureListener {
                Toast.makeText(this, "স্ক্যানার চালু করা যায়নি", Toast.LENGTH_SHORT).show()
            }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != scanRequest || resultCode != RESULT_OK || data == null) return
        val pdfUri = GmsDocumentScanningResult.fromActivityResultIntent(data)?.pdf?.uri ?: return
        try {
            // Copy the scanned PDF into our cache so the editor can open it through FileProvider
            val out = File(cacheDir, "scan/scan_${System.currentTimeMillis()}.pdf")
            out.parentFile?.mkdirs()
            contentResolver.openInputStream(pdfUri)?.use { input -> out.outputStream().use { input.copyTo(it) } }
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", out)
            startActivity(Intent(this, SignEditorActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                setDataAndType(uri, "application/pdf")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        } catch (e: Exception) {
            Toast.makeText(this, "স্ক্যান করা নথি খোলা যায়নি", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == storageRequest) renderRecents()
    }

    // Lets update notifications show on Android 13 and newer
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 3)
        }
    }

    // The floating button needs "display over other apps" permission
    private fun startFloating() {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        }
        val intent = Intent(this, FloatingSignService::class.java)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
    }
}
