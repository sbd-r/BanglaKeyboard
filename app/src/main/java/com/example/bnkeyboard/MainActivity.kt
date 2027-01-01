package com.example.bnkeyboard

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import com.google.mlkit.vision.documentscanner.GmsDocumentScanner
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.io.File
import java.util.Locale

// SignDoc home: search, quick actions, filters, recent documents and bottom navigation
class MainActivity : Activity() {

    private val scanRequest = 4001
    private val storageRequest = 5001
    private lateinit var scroll: ScrollView
    private lateinit var chipRow: LinearLayout
    private lateinit var listBox: LinearLayout
    private var filterKind: String? = null
    private var query = ""

    private val chips: List<Pair<String?, String>> = listOf(
        null to "All Docs",
        "scanned" to "Scanned",
        "signed" to "Signed",
        "pdf" to "PDFs",
        "recent" to "Recent"
    )

    private var updateShowing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.load(this)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(12))
        }
        content.addView(header())
        content.addView(searchField("Search documents, tags, folders...") {
            query = it
            renderList()
        }, blockLp(dp(50)).apply { topMargin = dp(16) })
        content.addView(quickRow(), blockLp(dp(108)).apply { topMargin = dp(14) })

        chipRow = row()
        content.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        }, blockLp(dp(42)).apply { topMargin = dp(16) })

        content.addView(label("Recent Documents", 17f, Theme.TEXT, bold = true).apply {
            setPadding(dp(3), dp(16), 0, dp(6))
        })
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(listBox)

        scroll = ScrollView(this).apply { addView(content) }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Theme.BG)
            addView(scroll, blockLp(0, 1f))
            addView(bottomBar(), blockLp(dp(74)))
        })

        renderChips()
        renderList()
        requestStorageIfNeeded()
        UpdateWorker.schedule(this)
        requestNotificationPermissionIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        renderList()
        checkPendingUpdate()
    }

    // Shows the update popup when a newer release was found in the background
    private fun checkPendingUpdate() {
        if (updateShowing) return
        val pending = UpdateInstaller.pending(this) ?: return
        updateShowing = true
        AlertDialog.Builder(this)
            .setTitle("নতুন আপডেট এসেছে")
            .setMessage("${pending.label} এখন পাওয়া যাচ্ছে। এখনই আপডেট করবেন?")
            .setPositiveButton("আপডেট করুন") { _, _ ->
                UpdateInstaller.downloadAndInstall(this, pending)
            }
            .setNegativeButton("পরে") { _, _ ->
                UpdateInstaller.dismiss(this, pending)
            }
            .setOnDismissListener { updateShowing = false }
            .show()
    }

    // ---------- Dashboard pieces ----------

    private fun header(): LinearLayout = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(label("Sign", 26f, Theme.TEXT, bold = true))
        addView(label("Doc", 26f, Theme.GOLD, bold = true))
        addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
        addView(TextView(context).apply {
            text = "S"
            textSize = 15f
            setTextColor(Theme.GOLD)
            gravity = Gravity.CENTER
            background = bordered(Theme.SURFACE_HI, Theme.GOLD, 18)
        }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { setMargins(0, 0, dp(10), 0) })
        addView(TextView(context).apply {
            text = "🔔"
            textSize = 16f
            gravity = Gravity.CENTER
            background = bordered(Theme.SURFACE, Theme.BORDER, 18)
        }, LinearLayout.LayoutParams(dp(36), dp(36)))
    }

    private fun quickRow(): LinearLayout = row().apply {
        addView(quickCard("📷", "Scan Document", Theme.TEAL, false) { startScan() }, cellLp(1f))
        addView(quickCard("✍", "Sign PDF", Theme.GOLD, true) { openEditor() }, cellLp(1f))
        addView(quickCard("📂", "Import File", Theme.AMBER, false) { openEditor() }, cellLp(1f))
    }

    private fun renderChips() {
        chipRow.removeAllViews()
        chips.forEach { (kind, name) ->
            chipRow.addView(
                filterChip(name, kind == filterKind) {
                    filterKind = kind
                    renderChips()
                    renderList()
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    .apply { setMargins(dp(4), dp(2), dp(4), dp(2)) }
            )
        }
    }

    private fun renderList() {
        listBox.removeAllViews()
        val items = Recents.list(this, filterKind, query)
        if (items.isEmpty()) {
            listBox.addView(label("No documents found", 13f, Theme.MUTED).apply {
                setPadding(dp(4), dp(12), dp(4), dp(12))
            })
            return
        }
        val now = System.currentTimeMillis()
        items.forEach { item ->
            val badge: Pair<String, Int>? = when {
                item.isSigned -> "Signed" to Theme.GOLD
                item.isScanned -> "Scanned" to Theme.BLUE
                else -> null
            }
            val relative = DateUtils.getRelativeTimeSpanString(
                item.time, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE
            ).toString()
            val meta = "${formatSize(item.size)} • $relative"
            listBox.addView(
                docRow(item.name, meta, badge?.first, badge?.second ?: 0, if (item.isPdf) "📄" else "🖼") {
                    openItem(item)
                },
                blockLp(ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
            )
        }
    }

    private fun formatSize(bytes: Long): String =
        if (bytes >= 1_000_000) String.format(Locale.ENGLISH, "%.2f MB", bytes / 1_000_000.0)
        else String.format(Locale.ENGLISH, "%d KB", bytes / 1000)

    private fun bottomBar(): LinearLayout = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Theme.SURFACE)
        setPadding(dp(6), dp(6), dp(6), dp(6))
        addView(navItem("🏠", "Home") { scroll.smoothScrollTo(0, 0) }, cellLp(1f))
        addView(navItem("🗂", "Documents") { scroll.smoothScrollTo(0, listBox.top) }, cellLp(1f))
        addView(scanButton { startScan() }, cellLp(1.2f))
        addView(navItem("⚙", "Settings") { settingsDialog() }, cellLp(1f))
    }

    private fun settingsDialog() {
        val options = arrayOf(
            "ভাসমান সই বাটন চালু করুন",
            "ভাসমান সই বাটন বন্ধ করুন",
            "আপডেট চেক করুন",
            if (Theme.light) "কালো থিম ব্যবহার করুন" else "সাদা থিম ব্যবহার করুন"
        )
        AlertDialog.Builder(this)
            .setTitle("Settings")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> startFloating()
                    1 -> stopService(Intent(this, FloatingSignService::class.java))
                    2 -> {
                        UpdateWorker.checkNow(this)
                        Toast.makeText(this, "Checking for updates…", Toast.LENGTH_SHORT).show()
                    }
                    3 -> {
                        Theme.setLight(this, !Theme.light)
                        recreate()
                    }
                }
            }
            .show()
    }

    // ---------- Actions ----------

    private fun openEditor() {
        startActivity(Intent(this, SignEditorActivity::class.java))
    }

    private fun openItem(item: Recents.Item) {
        startActivity(Intent(this, SignEditorActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            setDataAndType(item.uri, item.mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
    }

    private fun requestStorageIfNeeded() {
        val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
                   else Manifest.permission.READ_EXTERNAL_STORAGE
        if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(perm), storageRequest)
        }
    }

    // Opens the AI document scanner (live edge detection, auto-crop, filters)
    private fun startScan() {
        startActivity(Intent(this, AiScannerActivity::class.java))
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
            Toast.makeText(this, "Scanned document could not be opened", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == storageRequest) renderList()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 3)
        }
    }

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
