package com.example.bnkeyboard

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView

class BanglaKeyboardService : InputMethodService() {

    private enum class Mode { BANGLA, ENGLISH, SYMBOLS, EMOJI }

    private var letterMode = Mode.BANGLA   // remembers Bangla or English while in symbols/emoji
    private var mode = Mode.BANGLA
    private var shift = false
    private var symPage = 0                // 0 = page 1, 1 = page 2

    private lateinit var root: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private var repeating: Runnable? = null

    override fun onCreateInputView(): View {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COLOR_BG)
            setPadding(dp(3), dp(6), dp(3), dp(6))
        }
        render()
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (::root.isInitialized) render()
    }

    private fun render() {
        root.removeAllViews()
        when (mode) {
            Mode.EMOJI -> {
                val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                Layouts.EMOJI.forEach { content.addView(buildRow(it)) }
                val scroll = ScrollView(this).apply {
                    addView(content, ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT))
                }
                root.addView(scroll, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(260)))
            }
            else -> {
                val rows = when (mode) {
                    Mode.BANGLA -> Layouts.BANGLA
                    Mode.ENGLISH -> if (shift) Layouts.ENGLISH_SHIFT else Layouts.ENGLISH
                    Mode.SYMBOLS -> if (symPage == 0) Layouts.SYMBOLS else Layouts.SYMBOLS_2
                    Mode.EMOJI -> emptyList()
                }
                rows.forEach { root.addView(buildRow(it)) }
            }
        }
        root.addView(buildBottomRow())
    }

    private fun buildRow(keys: List<String>): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        keys.forEach { token ->
            val lp = LinearLayout.LayoutParams(0, dp(52), weightOf(token))
            lp.setMargins(dp(2), dp(3), dp(2), dp(3))
            row.addView(makeKey(token, displayOf(token)), lp)
        }
        return row
    }

    private fun buildBottomRow(): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val symLabel = if (mode == Mode.SYMBOLS) "ABC" else "?123"
        val emojiLabel = if (mode == Mode.EMOJI) "ABC" else "😀"
        val langLabel = if (letterMode == Mode.BANGLA) "EN" else "বাং"
        val punct = if (letterMode == Mode.BANGLA) "।" else "."

        val items = listOf(
            KEY_SYM to symLabel,
            KEY_EMOJI to emojiLabel,
            KEY_LANG to langLabel,
            "," to ",",
            KEY_SPACE to "space",
            punct to punct,
            KEY_ENTER to "⏎"
        )
        items.forEach { (token, label) ->
            val lp = LinearLayout.LayoutParams(0, dp(52), weightOf(token))
            lp.setMargins(dp(2), dp(3), dp(2), dp(3))
            row.addView(makeKey(token, label), lp)
        }
        return row
    }

    private fun makeKey(token: String, label: String): Button {
        val special = token in SPECIAL_TOKENS
        val bg = when (token) {
            KEY_ENTER -> COLOR_ACCENT
            in SPECIAL_TOKENS -> COLOR_SPECIAL
            else -> COLOR_KEY
        }
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = if (special) 16f else 22f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, 0)
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            stateListAnimator = null
            background = RippleDrawable(
                ColorStateList.valueOf(Color.argb(90, 255, 255, 255)),
                roundRect(bg),
                null
            )
            if (token == KEY_DEL) {
                // Delete repeats while held
                setOnTouchListener { _, e ->
                    when (e.action) {
                        MotionEvent.ACTION_DOWN -> {
                            onKey(KEY_DEL)
                            startRepeat()
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> stopRepeat()
                    }
                    false
                }
            } else {
                setOnClickListener { onKey(token) }
            }
        }
    }

    private fun startRepeat() {
        stopRepeat()
        val r = object : Runnable {
            override fun run() {
                onKey(KEY_DEL)
                handler.postDelayed(this, 60)
            }
        }
        repeating = r
        handler.postDelayed(r, 400)
    }

    private fun stopRepeat() {
        repeating?.let { handler.removeCallbacks(it) }
        repeating = null
    }

    private fun onKey(token: String) {
        val ic = currentInputConnection ?: return
        root.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)

        when (token) {
            KEY_DEL -> ic.deleteSurroundingText(1, 0)
            KEY_SPACE -> ic.commitText(" ", 1)
            KEY_ENTER -> performEnter()
            KEY_SHIFT -> {
                shift = !shift
                render()
            }
            KEY_SYM -> {
                mode = if (mode == Mode.SYMBOLS) letterMode else Mode.SYMBOLS
                symPage = 0
                shift = false
                render()
            }
            KEY_EMOJI -> {
                mode = if (mode == Mode.EMOJI) letterMode else Mode.EMOJI
                shift = false
                render()
            }
            KEY_PAGE -> {
                symPage = 1 - symPage
                render()
            }
            KEY_LANG -> {
                letterMode = if (letterMode == Mode.BANGLA) Mode.ENGLISH else Mode.BANGLA
                mode = letterMode
                shift = false
                render()
            }
            else -> {
                ic.commitText(token, 1)
                if (shift) {          // one-shot shift
                    shift = false
                    render()
                }
            }
        }
    }

    private fun performEnter() {
        val info = currentInputEditorInfo
        val imeOptions = info?.imeOptions ?: 0
        val action = imeOptions and EditorInfo.IME_MASK_ACTION
        val noEnterAction = (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0

        if (!noEnterAction && action != EditorInfo.IME_ACTION_NONE &&
            action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            sendDefaultEditorAction(true)   // Search / Go / Send / Done etc.
        } else {
            currentInputConnection?.commitText("\n", 1)
        }
    }

    private fun displayOf(token: String): String = when (token) {
        KEY_SHIFT -> "⇧"
        KEY_DEL -> "⌫"
        KEY_PAGE -> if (symPage == 0) "১/২" else "২/২"
        else -> token
    }

    private fun weightOf(token: String): Float = when (token) {
        KEY_SPACE -> 4f
        KEY_SHIFT, KEY_DEL, KEY_ENTER, KEY_SYM, KEY_LANG, KEY_EMOJI, KEY_PAGE -> 1.5f
        else -> 1f
    }

    private fun roundRect(color: Int) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(10).toFloat()
        setColor(color)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        private val SPECIAL_TOKENS = setOf(
            KEY_DEL, KEY_SHIFT, KEY_SPACE, KEY_ENTER, KEY_LANG, KEY_SYM, KEY_EMOJI, KEY_PAGE
        )

        private const val COLOR_BG = 0xFF1C1C22.toInt()
        private const val COLOR_KEY = 0xFF2E2E38.toInt()
        private const val COLOR_SPECIAL = 0xFF3D3D4B.toInt()
        private const val COLOR_ACCENT = 0xFF4F8CFF.toInt()
    }
}
