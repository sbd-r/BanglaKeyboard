package com.example.bnkeyboard

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

// One place for the app's colours and shared UI pieces (dark, rounded, modern)
object Theme {
    // Dark is the default. The choice is saved and applied when each screen is created.
    var light: Boolean = false
        private set

    // The camera screen sets this so it always stays dark, without changing the saved choice
    var forceDark: Boolean = false

    private const val PREFS = "ui"

    fun load(c: Context) {
        light = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("light", false)
    }

    fun setLight(c: Context, on: Boolean) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("light", on).apply()
        light = on
    }

    private fun pick(dark: Int, lightValue: Int): Int = if (light && !forceDark) lightValue else dark

    val BG: Int get() = pick(Color.rgb(10, 16, 24), Color.rgb(244, 246, 251))           // navy/charcoal, or paper white
    val SURFACE: Int get() = pick(Color.rgb(18, 27, 39), Color.WHITE)                    // cards
    val SURFACE_HI: Int get() = pick(Color.rgb(28, 40, 56), Color.rgb(232, 236, 243))    // pills, inputs
    val BORDER: Int get() = pick(Color.rgb(35, 48, 68), Color.rgb(212, 219, 230))        // subtle borders
    val ACCENT: Int get() = pick(Color.rgb(79, 140, 255), Color.rgb(45, 110, 235))       // editor buttons
    val GOLD: Int get() = pick(Color.rgb(212, 175, 55), Color.rgb(176, 134, 20))         // gold, deeper on white
    val GOLD_LIGHT: Int get() = pick(Color.rgb(229, 193, 88), Color.rgb(196, 155, 40))
    val TEAL: Int get() = pick(Color.rgb(46, 196, 201), Color.rgb(0, 150, 158))
    val AMBER: Int get() = pick(Color.rgb(245, 166, 35), Color.rgb(214, 128, 0))
    val BLUE: Int get() = pick(Color.rgb(76, 141, 255), Color.rgb(30, 100, 230))
    val TEXT: Int get() = pick(Color.rgb(245, 246, 250), Color.rgb(10, 16, 24))
    val MUTED: Int get() = pick(Color.rgb(150, 156, 172), Color.rgb(96, 104, 120))
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun Context.roundBg(color: Int, radiusDp: Int = 14): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.RECTANGLE
    cornerRadius = dp(radiusDp).toFloat()
    setColor(color)
}

fun Context.pill(
    text: String,
    bg: Int,
    fg: Int = Theme.TEXT,
    sp: Float = 15f,
    onClick: () -> Unit
): Button = Button(this).apply {
    this.text = text
    isAllCaps = false
    textSize = sp
    setTextColor(fg)
    setPadding(dp(8), 0, dp(8), 0)
    minHeight = 0
    minimumHeight = 0
    minWidth = 0
    minimumWidth = 0
    stateListAnimator = null
    background = RippleDrawable(
        ColorStateList.valueOf(Color.argb(60, 255, 255, 255)),
        roundBg(bg),
        null
    )
    setOnClickListener { onClick() }
}

fun Context.label(msg: String, sp: Float, color: Int, bold: Boolean = false): TextView =
    TextView(this).apply {
        text = msg
        textSize = sp
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

fun Context.card(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    background = roundBg(Theme.SURFACE, 18)
    setPadding(dp(14), dp(14), dp(14), dp(14))
}

fun Context.row(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
}

// Equal-width cell inside a horizontal row
fun Context.cellLp(weight: Float): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight).apply {
        setMargins(dp(3), dp(3), dp(3), dp(3))
    }

// Full-width block inside a vertical layout
fun Context.blockLp(height: Int, weight: Float = 0f): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height, weight).apply {
        setMargins(dp(3), dp(3), dp(3), dp(3))
    }

// Bangla digits
fun bn(n: Int): String = n.toString().map { "০১২৩৪৫৬৭৮৯"[it - '0'] }.joinToString("")
