package com.example.bnkeyboard

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.OneTimeWorkRequestBuilder
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

// Checks the latest GitHub release in the background and notifies when it is newer
// than the installed app. Android does not allow a normal app to install an update
// silently, so the notification opens the APK download and the user confirms the install.
class UpdateWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    companion object {
        private const val REPO = "sbd-r/SignDoc"
        private const val CHANNEL = "updates"
        private const val PREFS = "updates"
        private const val PERIODIC = "update-check"
        private const val ONCE = "update-check-now"

        // Background check every 12 hours, only when the phone is online
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<UpdateWorker>(12, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        // Check right now, e.g. from the "আপডেট চেক" button
        fun checkNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<UpdateWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                ONCE,
                androidx.work.ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }

    private class Latest(val code: Long, val label: String, val url: String)

    override fun doWork(): Result {
        return try {
            val latest = fetchLatest() ?: return Result.success()
            val installed = PackageInfoCompat.getLongVersionCode(
                applicationContext.packageManager.getPackageInfo(applicationContext.packageName, 0)
            )
            if (latest.code > installed) notifyUpdate(latest)
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }

    // Reads the newest release: its tag is "v<build number>" and its first asset is the APK
    private fun fetchLatest(): Latest? {
        val conn = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 10_000
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (conn.responseCode != 200) return null
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val tag = json.getString("tag_name")
            val code = tag.removePrefix("v").toLongOrNull() ?: return null
            val assets = json.getJSONArray("assets")
            if (assets.length() == 0) return null
            val url = assets.getJSONObject(0).getString("browser_download_url")
            return Latest(code, tag, url)
        } finally {
            conn.disconnect()
        }
    }

    private fun notifyUpdate(latest: Latest) {
        // Always remember the newest version, so the app can show its update popup
        UpdateInstaller.save(applicationContext, latest.code, latest.label, latest.url)
        val prefs = applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Notify once per new version, not on every check
        if (prefs.getLong("last_notified", 0L) >= latest.code) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) return

        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "আপডেট", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val open = PendingIntent.getActivity(
            applicationContext, 0,
            Intent(applicationContext, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("SignDoc-এর নতুন সংস্করণ আছে")
            .setContentText("${latest.label} এসেছে, আপডেট করতে চাপুন")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        manager.notify(1001, notification)
        prefs.edit().putLong("last_notified", latest.code).apply()
    }
}
