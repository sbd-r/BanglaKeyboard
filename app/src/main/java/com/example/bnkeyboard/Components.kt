package com.example.bnkeyboard

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

// Reusable dashboard pieces. Colours come from Theme; nothing here knows about a screen.

fun tint(c: Int, alpha: Int): Int = Color.argb(alpha, Color.red(c), Color.green(c), Color.blue(c))

// Rounded box with an optional border
fun Context.bordered(fill: Int, stroke: Int?, radiusDp: Int, strokeDp: Int = 1): GradientDrawable =
    GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(radiusDp).toFloat()
        setColor(fill)
        if (stroke != null) setStroke(dp(strokeDp), stroke)
    }

// Dark pill-shaped search field with a leading icon
fun Context.searchField(hint: String, onChange: (String) -> Unit): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = bordered(Theme.SURFACE, Theme.BORDER, 24)
        setPadding(dp(16), 0, dp(12), 0)
        addView(label("🔍", 15f, Theme.MUTED))
        val input = EditText(context).apply {
            this.hint = hint
            setSingleLine(true)
            textSize = 15f
            setTextColor(Theme.TEXT)
            setHintTextColor(Theme.MUTED)
            background = null
            setPadding(dp(10), 0, 0, 0)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    onChange(s?.toString().orEmpty())
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
    }

// Quick action card: tinted round icon, title, optional gold border for the main action
fun Context.quickCard(icon: String, title: String, iconTint: Int, active: Boolean, onClick: () -> Unit): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        background = bordered(Theme.SURFACE, if (active) Theme.GOLD else Theme.BORDER, 18, if (active) 2 else 1)
        setPadding(dp(6), dp(12), dp(6), dp(12))
        addView(TextView(context).apply {
            text = icon
            textSize = 20f
            gravity = Gravity.CENTER
            background = bordered(tint(iconTint, 40), null, 24)
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        addView(label(title, 13f, Theme.TEXT, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
        })
        isClickable = true
        setOnClickListener { onClick() }
    }

// Filter chip: gold outline and tint when selected
fun Context.filterChip(text: String, selected: Boolean, onClick: () -> Unit): TextView =
    TextView(this).apply {
        this.text = text
        textSize = 13f
        gravity = Gravity.CENTER
        setTextColor(if (selected) Theme.GOLD else Theme.MUTED)
        background = bordered(
            if (selected) tint(Theme.GOLD, 36) else Theme.SURFACE,
            if (selected) Theme.GOLD else Theme.BORDER,
            18
        )
        setPadding(dp(14), 0, dp(14), 0)
        isClickable = true
        setOnClickListener { onClick() }
    }

// Recent document row: icon, name, meta line with optional status badge, chevron
fun Context.docRow(
    name: String,
    meta: String,
    badge: String?,
    badgeColor: Int,
    icon: String,
    onClick: () -> Unit
): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    background = bordered(Theme.SURFACE, Theme.BORDER, 16)
    setPadding(dp(12), dp(12), dp(12), dp(12))
    isClickable = true
    setOnClickListener { onClick() }
    addView(TextView(context).apply {
        text = icon
        textSize = 18f
        gravity = Gravity.CENTER
        background = bordered(Theme.SURFACE_HI, null, 12)
    }, LinearLayout.LayoutParams(dp(44), dp(44)))
    val text = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), 0, dp(8), 0)
    }
    text.addView(TextView(context).apply {
        this.text = name
        textSize = 15f
        setTextColor(Theme.TEXT)
        setSingleLine(true)
        ellipsize = android.text.TextUtils.TruncateAt.END
    })
    val metaRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(3), 0, 0)
    }
    metaRow.addView(label(meta, 12f, Theme.MUTED))
    if (badge != null) {
        metaRow.addView(TextView(context).apply {
            this.text = badge
            textSize = 11f
            setTextColor(badgeColor)
            gravity = Gravity.CENTER
            background = bordered(tint(badgeColor, 36), null, 10)
            setPadding(dp(8), dp(2), dp(8), dp(2))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(8), 0, 0, 0)
        })
    }
    text.addView(metaRow)
    addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    addView(label("›", 22f, Theme.MUTED))
}

// Bottom navigation tab: icon over a small label
fun Context.navItem(icon: String, title: String, onClick: () -> Unit): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        isClickable = true
        setOnClickListener { onClick() }
        addView(label(icon, 18f, Theme.MUTED).apply { gravity = Gravity.CENTER })
        addView(label(title, 11f, Theme.MUTED).apply { gravity = Gravity.CENTER })
    }

// Centre scan button: gold-framed circle that sits above the bar
fun Context.scanButton(onClick: () -> Unit): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        isClickable = true
        setOnClickListener { onClick() }
        addView(TextView(context).apply {
            text = "📷"
            textSize = 24f
            gravity = Gravity.CENTER
            background = bordered(Theme.SURFACE_HI, Theme.GOLD, 30, 2)
        }, LinearLayout.LayoutParams(dp(60), dp(60)).apply { topMargin = dp(-22) })
        addView(label("স্ক্যান", 11f, Theme.GOLD).apply { gravity = Gravity.CENTER })
    }
