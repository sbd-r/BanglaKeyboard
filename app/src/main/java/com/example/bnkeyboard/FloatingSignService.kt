package com.example.bnkeyboard

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlin.math.abs

// A small floating ✍ button drawn over other apps. Triple-tap it to open a signature pad.
class FloatingSignService : Service() {

    private lateinit var wm: WindowManager
    private var bubble: View? = null
    private var panel: View? = null
    private val tapTimes = mutableListOf<Long>()
    private val handler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        startForegroundNow()
        addBubble()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        removePanel()
        bubble?.let { safeRemove(it) }
        bubble = null
        super.onDestroy()
    }

    private fun startForegroundNow() {
        val channelId = "floating_sign"
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(channelId, "ভাসমান সই", NotificationManager.IMPORTANCE_MIN)
            )
        }
        val notif: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("লেখনী: ভাসমান সই চালু")
            .setContentText("ট্রিপল-ক্লিক করে সই করুন")
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setOngoing(true)
            .build()
        ServiceCompat.startForeground(this, 1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    // ---------- Bubble ----------

    private fun addBubble() {
        val view = TextView(this).apply {
            text = "✍"
            textSize = 20f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(79, 140, 255))
            }
        }
        val lp = WindowManager.LayoutParams(
            dp(48), dp(48), overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(8)
            y = dp(200)
        }

        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        // Long press opens the signature pad over the screen
        var longPressed = false
        val longPress = Runnable {
            longPressed = true
            showPanel()
        }
        view.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = e.rawX
                    downRawY = e.rawY
                    startX = lp.x
                    startY = lp.y
                    moved = false
                    handler.postDelayed(longPress, 600)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downRawX
                    val dy = e.rawY - downRawY
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) {
                        moved = true
                        handler.removeCallbacks(longPress)
                    }
                    if (moved) {
                        lp.x = startX + dx.toInt()
                        lp.y = startY + dy.toInt()
                        wm.updateViewLayout(view, lp)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(longPress)
                    if (!moved && !longPressed) onBubbleTap()
                    longPressed = false
                }
            }
            true
        }
        try {
            wm.addView(view, lp)
            bubble = view
        } catch (e: Exception) {
            toast("ওভারলে অনুমতি নেই। অ্যাপ খুলে অনুমতি দিন")
            stopSelf()
        }
    }

    // Three taps within about 0.7 seconds opens the pad
    private fun onBubbleTap() {
        val now = System.currentTimeMillis()
        tapTimes.add(now)
        while (tapTimes.size > 3) tapTimes.removeAt(0)
        if (tapTimes.size == 3 && now - tapTimes[0] <= 700) {
            tapTimes.clear()
            openEditor()
        }
    }

    // Opens the editor straight at the photo/PDF picker
    private fun openEditor() {
        val intent = Intent(this, SignEditorActivity::class.java)
            .putExtra(SignEditorActivity.EXTRA_PICK, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent)
        } catch (e: Exception) {
            toast("স্বাক্ষর অ্যাপ খোলা যায়নি")
        }
    }

    // ---------- Signature panel ----------

    private fun showPanel() {
        if (panel != null) return
        val pad = SignaturePadView(this)

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(235, 28, 28, 34))
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        box.addView(TextView(this).apply {
            text = "এখানে সই করুন"
            setTextColor(Color.WHITE)
            textSize = 14f
        })
        box.addView(pad, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(200)).apply {
            topMargin = dp(8)
        })

        val styles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(Color.BLACK, Color.rgb(30, 80, 220), Color.rgb(220, 40, 40)).forEach { c ->
            styles.addView(btn("", c) { pad.inkColor = c }, weight(1f))
        }
        styles.addView(btn("চিকন", Color.rgb(61, 61, 75)) { pad.inkWidthDp = 2f }, weight(1.3f))
        styles.addView(btn("মোটা", Color.rgb(61, 61, 75)) { pad.inkWidthDp = 8f }, weight(1.3f))
        box.addView(styles, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(btn("🗑 মুছুন", Color.rgb(61, 61, 75)) { pad.clear() }, weight(1f))
        actions.addView(btn("💾 সেভ", Color.rgb(79, 140, 255)) { saveSignature(pad) }, weight(1.5f))
        actions.addView(btn("✖ বন্ধ", Color.rgb(61, 61, 75)) { removePanel() }, weight(1f))
        box.addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))

        val lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM }

        try {
            wm.addView(box, lp)
            panel = box
        } catch (e: Exception) {
            toast("সই প্যানেল খোলা যায়নি")
        }
    }

    private fun saveSignature(pad: SignaturePadView) {
        val ink = pad.toInkBitmap()
        if (ink == null) {
            toast("আগে সই করুন")
            return
        }
        SignatureStore.save(this, ink)
        try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newUri(contentResolver, "signature", SignatureStore.uri(this)))
        } catch (e: Exception) {
            // clipboard is optional here
        }
        toast("সই সংরক্ষিত হয়েছে। কিবোর্ডের ✍ বাটনে চাপলে বসবে")
        removePanel()
    }

    private fun removePanel() {
        panel?.let { safeRemove(it) }
        panel = null
    }

    private fun safeRemove(v: View) {
        try {
            wm.removeView(v)
        } catch (e: Exception) {
            // already removed
        }
    }

    // ---------- Helpers ----------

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

    private fun weight(w: Float) = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, w).apply {
        setMargins(dp(2), dp(2), dp(2), dp(2))
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
