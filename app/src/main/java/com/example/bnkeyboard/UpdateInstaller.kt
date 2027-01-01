package com.example.bnkeyboard

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

// In-app update prompt. The background checker saves the newest release here, the app shows a popup,
// and "আপডেট করুন" downloads the APK and opens the system install screen.
// Android does not let an app install silently, so the user still confirms the install.
object UpdateInstaller {

    private const val PREFS = "updates"

    class Pending(val code: Long, val label: String, val url: String)

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun installedCode(c: Context): Long =
        PackageInfoCompat.getLongVersionCode(c.packageManager.getPackageInfo(c.packageName, 0))

    fun save(c: Context, code: Long, label: String, url: String) {
        prefs(c).edit()
            .putLong("pending_code", code)
            .putString("pending_label", label)
            .putString("pending_url", url)
            .apply()
    }

    // The newer version to show, or null if none exists or the user already chose "পরে" for it
    fun pending(c: Context): Pending? {
        val p = prefs(c)
        val code = p.getLong("pending_code", 0L)
        val url = p.getString("pending_url", null) ?: return null
        if (code <= installedCode(c) || code <= p.getLong("dismissed_code", 0L)) return null
        return Pending(code, p.getString("pending_label", "").orEmpty(), url)
    }

    fun dismiss(c: Context, pending: Pending) {
        prefs(c).edit().putLong("dismissed_code", pending.code).apply()
    }

    // Downloads the APK with a progress popup, then opens the install screen
    fun downloadAndInstall(activity: Activity, pending: Pending) {
        val progress = AlertDialog.Builder(activity)
            .setTitle("ডাউনলোড হচ্ছে…")
            .setMessage("0%")
            .setCancelable(false)
            .show()
        val main = Handler(Looper.getMainLooper())
        Thread {
            val file: File? = try {
                download(activity, pending.url) { pct -> main.post { progress.setMessage("$pct%") } }
            } catch (e: Exception) {
                null
            }
            main.post {
                progress.dismiss()
                if (file == null) {
                    Toast.makeText(activity, "ডাউনলোড ব্যর্থ, আবার চেষ্টা করুন", Toast.LENGTH_LONG).show()
                } else {
                    install(activity, file)
                }
            }
        }.start()
    }

    private fun download(c: Context, url: String, onProgress: (Int) -> Unit): File {
        val dir = File(c.cacheDir, "update").apply { mkdirs() }
        val out = File(dir, "SignDoc-update.apk")
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.instanceFollowRedirects = true
        try {
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                out.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var last = -1
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != last) {
                                last = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
        return out
    }

    fun install(c: Context, file: File) {
        if (Build.VERSION.SDK_INT >= 26 && !c.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(c, "এই অ্যাপকে ইনস্টলের অনুমতি দিন, তারপর আবার আপডেট করুন", Toast.LENGTH_LONG).show()
            c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")))
            return
        }
        val uri = FileProvider.getUriForFile(c, "${c.packageName}.fileprovider", file)
        c.startActivity(Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
    }
}
