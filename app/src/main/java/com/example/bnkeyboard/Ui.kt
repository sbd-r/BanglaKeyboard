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
    val BG: Int = Color.rgb(10, 16, 24)          // deep navy/charcoal
    val SURFACE: Int = Color.rgb(18, 27, 39)     // cards
    val SURFACE_HI: Int = Color.rgb(28, 40, 56)  // pills, inputs, raised parts
    val BORDER: Int = Color.rgb(35, 48, 68)      // subtle borders
    val ACCENT: Int = Color.rgb(79, 140, 255)    // editor buttons
    val GOLD: Int = Color.rgb(212, 175, 55)      // primary gold
    val GOLD_LIGHT: Int = Color.rgb(229, 193, 88)
    val TEAL: Int = Color.rgb(46, 196, 201)      // scan icon
    val AMBER: Int = Color.rgb(245, 166, 35)     // import icon
    val BLUE: Int = Color.rgb(76, 141, 255)      // "Scanned" badge
    val TEXT: Int = Color.rgb(245, 246, 250)
    val MUTED: Int = Color.rgb(150, 156, 172)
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
    fg: Int = Color.WHITE,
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
