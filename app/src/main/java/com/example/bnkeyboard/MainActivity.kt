package com.example.bnkeyboard

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.content.FileProvider
import com.google.mlkit.vision.documentscanner.GmsDocumentScanner
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.io.File

// Home screen of স্বাক্ষর
class MainActivity : Activity() {

    private val scanRequest = 4001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(32), dp(20), dp(24))
        }

        root.addView(label("স্বাক্ষর", 34f, Theme.TEXT, bold = true))
        root.addView(label("ছবি ও PDF-এ সই বসান, সেভ করুন বা শেয়ার করুন", 15f, Theme.MUTED).apply {
            setPadding(0, dp(4), 0, 0)
        })

        root.addView(
            pill("📂  নথি খুলুন", Theme.ACCENT, sp = 17f) {
                startActivity(Intent(this, SignEditorActivity::class.java))
            },
            blockLp(dp(56)).apply { topMargin = dp(24) }
        )

        // Camera document scanner: edges are found automatically, pages can be added in one go
        root.addView(
            pill("📷  ডকুমেন্ট স্ক্যান করুন", Theme.SURFACE_HI, sp = 17f) { startScan() },
            blockLp(dp(56)).apply { topMargin = dp(10) }
        )

        // Floating signature button over other apps
        val floating = card()
        floating.addView(label("ভাসমান সই বাটন", 17f, Theme.TEXT, bold = true))
        floating.addView(label(
            "অন্য অ্যাপের ওপরে একটি ✍ বাটন থাকবে। তিনবার দ্রুত ক্লিক করলে সই প্যাড খুলবে।",
            13f, Theme.MUTED
        ))
        val floatingRow = row()
        floatingRow.addView(pill("চালু করুন", Theme.ACCENT, sp = 14f) { startFloating() }, cellLp(1f))
        floatingRow.addView(pill("বন্ধ করুন", Theme.SURFACE_HI, sp = 14f) {
            stopService(Intent(this, FloatingSignService::class.java))
        }, cellLp(1f))
        floating.addView(floatingRow, blockLp(dp(48)).apply { topMargin = dp(10) })
        root.addView(floating, blockLp(ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })

        // How to use
        val how = card()
        how.addView(label("কীভাবে ব্যবহার করবেন", 17f, Theme.TEXT, bold = true))
        listOf(
            "১. গ্যালারি বা ফাইল ম্যানেজারে ছবি বা PDF-এর ওপর চাপুন",
            "২. 'স্বাক্ষর' দিয়ে খুলুন বাছুন",
            "৩. সই আঁকুন এবং জায়গামতো বসান",
            "৪. PNG, JPG বা PDF হিসেবে সেভ করুন, অথবা শেয়ার করুন"
        ).forEach { step ->
            how.addView(label(step, 14f, Theme.MUTED).apply { setPadding(0, dp(8), 0, 0) })
        }
        root.addView(how, blockLp(ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })

        // Update check: background every 12 hours, plus a button to check now
        root.addView(
            pill("🔄  আপডেট চেক করুন", Theme.SURFACE_HI, sp = 15f) {
                UpdateWorker.checkNow(this)
                android.widget.Toast.makeText(this, "আপডেট দেখা হচ্ছে…", android.widget.Toast.LENGTH_SHORT).show()
            },
            blockLp(dp(50)).apply { topMargin = dp(16) }
        )
        UpdateWorker.schedule(this)
        requestNotificationPermissionIfNeeded()

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Theme.BG)
            addView(root)
        })
    }

    // Opens the Google ML Kit scanner; its result comes back in onActivityResult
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
                startIntentSenderForResult(sender.intentSender, scanRequest, null, 0, 0, 0)
            }
            .addOnFailureListener {
                android.widget.Toast.makeText(this, "স্ক্যানার চালু করা যায়নি", android.widget.Toast.LENGTH_SHORT).show()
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
            android.widget.Toast.makeText(this, "স্ক্যান করা নথি খোলা যায়নি", android.widget.Toast.LENGTH_SHORT).show()
        }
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
