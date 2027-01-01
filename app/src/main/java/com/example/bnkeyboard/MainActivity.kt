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
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

// SignDoc home: search, quick actions, filters, recent documents and bottom navigation
class MainActivity : Activity() {

    private val importRequest = 4001
    private val storageRequest = 5001
    private lateinit var scroll: ScrollView
    private lateinit var chipRow: LinearLayout
    private lateinit var listBox: LinearLayout
    private var filterKind: String? = null
    private var query = ""

    private val chips: List<Pair<String?, String>> = listOf(
        null to "All Docs",
        "scanned" to "স্ক্যান করা",
        "signed" to "সই করা",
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

        content.addView(label("সাম্প্রতিক নথি", 17f, Theme.TEXT, bold = true).apply {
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
        addView(quickCard("📷", "নথি স্ক্যান", Theme.TEAL, false) { startScan() }, cellLp(1f))
        addView(quickCard("✍", "PDF সই", Theme.GOLD, true) { openEditor() }, cellLp(1f))
        addView(quickCard("📂", "ফাইল আনুন", Theme.AMBER, false) { pickImportFile() }, cellLp(1f))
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
            listBox.addView(label("কোনো নথি পাওয়া যায়নি", 13f, Theme.MUTED).apply {
                setPadding(dp(4), dp(12), dp(4), dp(12))
            })
            return
        }
        val now = System.currentTimeMillis()
        items.forEach { item ->
            val badge: Pair<String, Int>? = when {
                item.isSigned -> "সই করা" to Theme.GOLD
                item.isScanned -> "স্ক্যান করা" to Theme.BLUE
                else -> null
            }
            val relative = relativeBn(item.time, now)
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
        if (bytes >= 1_000_000) bnDigits(String.format(Locale.ENGLISH, "%.1f", bytes / 1_000_000.0)) + " এমবি"
        else bnDigits((bytes / 1000).toString()) + " কেবি"

    private fun bnDigits(s: String): String =
        s.map { if (it in '0'..'9') "০১২৩৪৫৬৭৮৯"[it - '0'] else it }.joinToString("")

    // "এইমাত্র", "৫ মিনিট আগে", "২ ঘণ্টা আগে", "৩ দিন আগে"
    private fun relativeBn(time: Long, now: Long): String {
        val mins = ((now - time) / 60_000L).coerceAtLeast(0L)
        return when {
            mins < 1 -> "এইমাত্র"
            mins < 60 -> bnDigits(mins.toString()) + " মিনিট আগে"
            mins < 1440 -> bnDigits((mins / 60).toString()) + " ঘণ্টা আগে"
            else -> bnDigits((mins / 1440).toString()) + " দিন আগে"
        }
    }

    private fun bottomBar(): LinearLayout = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Theme.SURFACE)
        setPadding(dp(6), dp(6), dp(6), dp(6))
        addView(navItem("🏠", "হোম") { scroll.smoothScrollTo(0, 0) }, cellLp(1f))
        addView(navItem("🗂", "নথি") { scroll.smoothScrollTo(0, listBox.top) }, cellLp(1f))
        addView(scanButton { startScan() }, cellLp(1.2f))
        addView(navItem("⚙", "সেটিংস") { settingsDialog() }, cellLp(1f))
    }

    private fun settingsDialog() {
        val options = arrayOf(
            "ভাসমান সই বাটন চালু করুন",
            "ভাসমান সই বাটন বন্ধ করুন",
            "আপডেট চেক করুন",
            if (Theme.light) "কালো থিম ব্যবহার করুন" else "সাদা থিম ব্যবহার করুন"
        )
        AlertDialog.Builder(this)
            .setTitle("সেটিংস")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> startFloating()
                    1 -> stopService(Intent(this, FloatingSignService::class.java))
                    2 -> {
                        UpdateWorker.checkNow(this)
                        Toast.makeText(this, "আপডেট দেখা হচ্ছে…", Toast.LENGTH_SHORT).show()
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

    // Opens the system file picker; the picked PDF or image goes to the editor
    private fun pickImportFile() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/pdf", "image/jpeg", "image/png"))
        }, importRequest)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != importRequest || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        startActivity(Intent(this, SignEditorActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            setData(uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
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
