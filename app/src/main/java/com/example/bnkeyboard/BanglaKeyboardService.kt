package com.example.bnkeyboard

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.inputmethodservice.InputMethodService
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import java.io.File

private data class AiApp(val name: String, val pkg: String, val webUrl: String)

private val AI_APPS = listOf(
    AiApp("Claude", "com.anthropic.claude", "https://claude.ai"),
    AiApp("Gemini", "com.google.android.apps.bard", "https://gemini.google.com"),
    AiApp("ChatGPT", "com.openai.chatgpt", "https://chatgpt.com")
)

class BanglaKeyboardService : InputMethodService() {

    private enum class Mode { BANGLA, ENGLISH, SYMBOLS, EMOJI, AI, SIGN }

    private var letterMode = Mode.BANGLA   // remembers Bangla or English while in other modes
    private var mode = Mode.BANGLA
    private var shift = false
    private var symPage = 0                // 0 = page 1, 1 = page 2

    private lateinit var root: LinearLayout
    private lateinit var body: LinearLayout
    private var signPad: SignaturePadView? = null
    private var recognizer: SpeechRecognizer? = null
    private val prefs by lazy { getSharedPreferences("bk_prefs", Context.MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())
    private var repeating: Runnable? = null

    override fun onCreateInputView(): View {
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COLOR_BG)
            setPadding(dp(3), dp(4), dp(3), dp(6))
            addView(buildToolbar(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)))
            addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        render()
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (::body.isInitialized) render()
    }

    override fun onDestroy() {
        recognizer?.destroy()
        super.onDestroy()
    }

    // ---------- Toolbar: voice, AI, signature, paste ----------

    private fun buildToolbar(): LinearLayout {
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val chips = listOf(
            "🎤" to { startVoice() },
            "✨ এআই" to { toggleMode(Mode.AI) },
            "✍ সই" to { insertSavedSignature() },
            "🖊 আঁকুন" to { toggleMode(Mode.SIGN) },
            "📄 নথি" to { openDocEditor() },
            "📋" to { pasteClipboard() }
        )
        chips.forEach { (label, action) ->
            val b = styledButton(label, 13f, COLOR_SPECIAL, action)
            bar.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                setMargins(dp(2), 0, dp(2), dp(2))
            })
        }
        return bar
    }

    private fun toggleMode(target: Mode) {
        mode = if (mode == target) letterMode else target
        render()
    }

    // ---------- Rendering ----------

    private fun render() {
        body.removeAllViews()
        when (mode) {
            Mode.EMOJI -> {
                body.addView(buildEmojiPanel(), LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(260)))
            }
            Mode.AI -> {
                body.addView(buildAiPanel())
                return
            }
            Mode.SIGN -> {
                body.addView(buildSignPanel())
                return
            }
            else -> {
                val rows = when (mode) {
                    Mode.BANGLA -> Layouts.BANGLA
                    Mode.ENGLISH -> if (shift) Layouts.ENGLISH_SHIFT else Layouts.ENGLISH
                    Mode.SYMBOLS -> if (symPage == 0) Layouts.SYMBOLS else Layouts.SYMBOLS_2
                    else -> emptyList()
                }
                rows.forEach { body.addView(buildRow(it)) }
            }
        }
        body.addView(buildBottomRow())
    }

    private fun buildRow(keys: List<String>): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        keys.forEach { token ->
            val lp = LinearLayout.LayoutParams(0, dp(KEY_HEIGHT_DP), weightOf(token))
            lp.setMargins(dp(2), dp(2), dp(2), dp(2))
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
            val lp = LinearLayout.LayoutParams(0, dp(KEY_HEIGHT_DP), weightOf(token))
            lp.setMargins(dp(2), dp(2), dp(2), dp(2))
            row.addView(makeKey(token, label), lp)
        }
        return row
    }

    private fun buildEmojiPanel(): ScrollView {
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val recent = recentEmojis()
        if (recent.isNotEmpty()) {
            content.addView(TextView(this).apply {
                text = "সাম্প্রতিক ও সুপারিশ"
                setTextColor(COLOR_MUTED)
                textSize = 12f
                setPadding(dp(6), dp(4), 0, 0)
            })
            content.addView(buildRow(recent.take(10)))
        }
        Layouts.EMOJI.forEach { content.addView(buildRow(it)) }
        return ScrollView(this).apply {
            addView(content, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun buildAiPanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        panel.addView(TextView(this).apply {
            text = "এআই অ্যাপ খুলুন, লেখা তৈরি করে কপি করুন, তারপর এখানে ফিরে 📋 পেস্ট চাপুন।"
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(dp(4), dp(4), dp(4), dp(8))
        })
        AI_APPS.forEach { app ->
            panel.addView(fullWidthButton("✨ ${app.name} খুলুন") { openApp(app) })
        }
        panel.addView(fullWidthButton("📋 ক্লিপবোর্ড থেকে পেস্ট") { pasteClipboard() })
        panel.addView(fullWidthButton("⌨ কিবোর্ডে ফিরুন") {
            mode = letterMode
            render()
        })
        return panel
    }

    // Pen-style signature pad. Draw anywhere on the pad, then insert it into the current field.
    private fun buildSignPanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val pad = signPad ?: SignaturePadView(this).also { signPad = it }
        (pad.parent as? ViewGroup)?.removeView(pad)   // detach from a previous panel
        panel.addView(pad, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(180)).apply {
            setMargins(dp(2), dp(2), dp(2), dp(4))
        })

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(styledButton("🗑", 15f, COLOR_SPECIAL) { pad.clear() }, weighted(1f))
        row.addView(styledButton("💾 সেভ", 15f, COLOR_SPECIAL) { saveForKeyboard(pad) }, weighted(1.2f))
        row.addView(styledButton("✍ বসান", 15f, COLOR_ACCENT) { insertSignature() }, weighted(1.6f))
        row.addView(styledButton("⌨ ফিরুন", 15f, COLOR_SPECIAL) {
            mode = letterMode
            render()
        }, weighted(1f))
        panel.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
        return panel
    }

    // ---------- Keys ----------

    private fun makeKey(token: String, label: String): Button {
        val special = token in SPECIAL_TOKENS
        val bg = when (token) {
            KEY_ENTER -> COLOR_ACCENT
            in SPECIAL_TOKENS -> COLOR_SPECIAL
            else -> COLOR_KEY
        }
        return styledButton(label, if (special) 16f else 22f, bg) {
            if (token != KEY_DEL) onKey(token)
        }.apply {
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
            }
        }
    }

    private fun styledButton(label: String, textSp: Float, color: Int, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = textSp
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, 0)
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            stateListAnimator = null
            background = RippleDrawable(
                ColorStateList.valueOf(Color.argb(90, 255, 255, 255)),
                roundRect(color),
                null
            )
            setOnClickListener { onClick() }
        }

    private fun fullWidthButton(label: String, onClick: () -> Unit): Button =
        styledButton(label, 16f, COLOR_KEY, onClick).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
            ).apply { setMargins(dp(2), dp(3), dp(2), dp(3)) }
        }

    private fun weighted(w: Float): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, w).apply {
            setMargins(dp(2), dp(2), dp(2), dp(2))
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
        body.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)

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
                if (mode == Mode.EMOJI) pushRecent(token)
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

    // ---------- Recent emoji (auto recommendation) ----------

    private fun recentEmojis(): List<String> =
        prefs.getString(PREF_RECENT, "").orEmpty().split("|").filter { it.isNotEmpty() }

    private fun pushRecent(emoji: String) {
        val list = (listOf(emoji) + recentEmojis().filter { it != emoji }).take(10)
        prefs.edit().putString(PREF_RECENT, list.joinToString("|")).apply()
    }

    // ---------- Signature ----------

    // Saves the drawn signature as a PNG and inserts it. If the app does not accept
    // images, the signature is copied to the clipboard so it can be pasted instead.
    private fun insertSignature() {
        val pad = signPad ?: return
        if (!pad.hasInk()) {
            toast("আগে সই করুন")
            return
        }
        try {
            val dir = File(cacheDir, "signatures").apply { mkdirs() }
            val file = File(dir, "signature.png")
            file.outputStream().use { out ->
                pad.toBitmap().compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)

            val ic = currentInputConnection
            val info = InputContentInfoCompat(
                uri,
                ClipDescription("signature", arrayOf("image/png")),
                null
            )
            val inserted = ic != null && InputConnectionCompat.commitContent(
                ic,
                currentInputEditorInfo,
                info,
                InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION,
                null
            )

            if (inserted) {
                toast("সই বসানো হয়েছে")
            } else {
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newUri(contentResolver, "signature", uri))
                toast("এই অ্যাপে ছবি বসানো যাচ্ছে না। সই কপি হয়েছে, পেস্ট করুন")
            }
        } catch (e: Exception) {
            toast("সই সংরক্ষণ করা যায়নি")
        }
    }

    // ---------- Saved signature: one-tap insert ----------

    // Keeps the drawn signature (transparent) so the ✍ button can insert it later
    private fun saveForKeyboard(pad: SignaturePadView) {
        val ink = pad.toInkBitmap()
        if (ink == null) {
            toast("আগে সই করুন")
            return
        }
        SignatureStore.save(this, ink)
        toast("সই সংরক্ষিত হয়েছে। ✍ বাটনে চাপলে বসবে")
    }

    private fun insertSavedSignature() {
        if (!SignatureStore.exists(this)) {
            toast("আগে 🖊 আঁকুন থেকে সই করে 💾 সেভ করুন")
            return
        }
        insertImageOrCopy(SignatureStore.uri(this))
    }

    // Inserts an image into the current field. If the app does not accept images, copies it instead.
    private fun insertImageOrCopy(uri: Uri) {
        val ic = currentInputConnection
        val info = InputContentInfoCompat(uri, ClipDescription("signature", arrayOf("image/png")), null)
        val ok = ic != null && InputConnectionCompat.commitContent(
            ic,
            currentInputEditorInfo,
            info,
            InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION,
            null
        )
        if (ok) {
            toast("সই বসানো হয়েছে")
        } else {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newUri(contentResolver, "signature", uri))
            toast("এই অ্যাপে ছবি বসানো যাচ্ছে না। কপি হয়েছে, পেস্ট করুন")
        }
    }

    // ---------- Document signing ----------

    private fun openDocEditor() {
        val intent = Intent(this, SignEditorActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            toast("নথি সম্পাদক খোলা যায়নি")
        }
    }

    // ---------- Clipboard & AI apps ----------

    private fun pasteClipboard() {
        try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            val text = cm.primaryClip
                ?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)
                ?.coerceToText(this)
                ?.toString()
            if (text.isNullOrEmpty()) toast("ক্লিপবোর্ডে কিছু নেই") else currentInputConnection?.commitText(text, 1)
        } catch (e: SecurityException) {
            toast("ক্লিপবোর্ড এই মুহূর্তে পড়া যাচ্ছে না, আবার চেষ্টা করুন")
        }
    }

    private fun openApp(app: AiApp) {
        val intent = packageManager.getLaunchIntentForPackage(app.pkg)
            ?: Intent(Intent.ACTION_VIEW, Uri.parse(app.webUrl))
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            toast("${app.name} খোলা যায়নি")
        }
    }

    // ---------- Voice typing ----------

    private fun startVoice() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast("মাইক্রোফোন অনুমতি নেই। অ্যাপ খুলে অনুমতি দিন")
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            toast("ভয়েস সার্ভিস এই ফোনে পাওয়া যাচ্ছে না")
            return
        }

        recognizer?.destroy()
        val sr = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { toast("শুনছি…") }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onError(error: Int) {
                toast("ভয়েস টাইপিং ব্যর্থ হয়েছে (কোড $error)")
                sr.destroy()
            }

            override fun onResults(results: Bundle?) {
                val text = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                if (!text.isNullOrBlank()) currentInputConnection?.commitText("$text ", 1)
                sr.destroy()
            }
        })

        // Bangla when typing in Bangla, English otherwise
        val lang = if (letterMode == Mode.BANGLA) "bn-BD" else "en-US"
        sr.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        })
    }

    // ---------- Helpers ----------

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

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val KEY_HEIGHT_DP = 44
        private const val PREF_RECENT = "recent"

        private val SPECIAL_TOKENS = setOf(
            KEY_DEL, KEY_SHIFT, KEY_SPACE, KEY_ENTER, KEY_LANG, KEY_SYM, KEY_EMOJI, KEY_PAGE
        )

        private val COLOR_BG: Int = Color.rgb(28, 28, 34)
        private val COLOR_KEY: Int = Color.rgb(46, 46, 56)
        private val COLOR_SPECIAL: Int = Color.rgb(61, 61, 75)
        private val COLOR_ACCENT: Int = Color.rgb(79, 140, 255)
        private val COLOR_MUTED: Int = Color.rgb(154, 154, 168)
    }
}
