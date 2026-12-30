package com.example.bnkeyboard

// Special key tokens (not typed as text)
const val KEY_DEL = "DEL"
const val KEY_SHIFT = "SHIFT"
const val KEY_SPACE = "SPACE"
const val KEY_ENTER = "ENTER"
const val KEY_LANG = "LANG"     // বাংলা <-> English
const val KEY_SYM = "SYM"       // letters <-> symbols (?123)
const val KEY_EMOJI = "EMOJI"   // letters <-> emoji
const val KEY_PAGE = "PAGE"     // symbol page 1 <-> page 2

// Each inner list is one keyboard row. Edit these lists to change the layout.
object Layouts {

    private val DIGITS_EN = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
    private val DIGITS_BN = listOf("১", "২", "৩", "৪", "৫", "৬", "৭", "৮", "৯", "০")

    // Bangla layout: number row, vowels & signs, then consonants grouped by sound.
    val BANGLA = listOf(
        DIGITS_EN,
        listOf("ৌ", "ৈ", "া", "ী", "ূ", "ে", "ো", "ি", "ু", "্"),
        listOf("ক", "খ", "গ", "ঘ", "ঙ", "চ", "ছ", "জ", "ঝ", "ঞ"),
        listOf("ট", "ঠ", "ড", "ঢ", "ণ", "ত", "থ", "দ", "ধ", "ন"),
        listOf("প", "ফ", "ব", "ভ", "ম", "য", "র", "ল", "স", "হ"),
        listOf("ং", "ঃ", "ঁ", "ৎ", "য়", "ড়", "ঢ়", "ষ", "শ", KEY_DEL)
    )

    val ENGLISH = listOf(
        DIGITS_EN,
        listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
        listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
        listOf(KEY_SHIFT, "z", "x", "c", "v", "b", "n", "m", KEY_DEL)
    )

    val ENGLISH_SHIFT = listOf(
        DIGITS_EN,
        listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P"),
        listOf("A", "S", "D", "F", "G", "H", "J", "K", "L"),
        listOf(KEY_SHIFT, "Z", "X", "C", "V", "B", "N", "M", KEY_DEL)
    )

    // Symbols page 1: digits, Bangla digits, common signs
    val SYMBOLS = listOf(
        DIGITS_EN,
        DIGITS_BN,
        listOf("@", "#", "৳", "%", "&", "-", "+", "(", ")", "/"),
        listOf("!", "?", ":", ";", "\"", "'", "*", "~", KEY_PAGE, KEY_DEL)
    )

    // Symbols page 2: brackets, math, currency, punctuation, marks
    val SYMBOLS_2 = listOf(
        listOf("[", "]", "{", "}", "<", ">", "=", "^", "_", "\\"),
        listOf("|", "€", "£", "¥", "•", "°", "±", "×", "÷", "…"),
        listOf("¿", "¡", "§", "©", "®", "™", "✓", "✗", "¶", "†"),
        listOf("“", "”", "‘", "’", "«", "»", "$", "₹", KEY_PAGE, KEY_DEL)
    )

    // Emoji grid (scrollable)
    val EMOJI = listOf(
        listOf("😀", "😃", "😄", "😁", "😆", "😅", "🤣", "😂", "🙂", "😊"),
        listOf("😇", "🙃", "😉", "😍", "🥰", "😘", "😋", "😎", "🤩", "🥳"),
        listOf("😢", "😭", "😡", "🤔", "🙏", "👍", "👎", "👏", "💪", "❤️"),
        listOf("🌸", "🌺", "🌻", "🌹", "🌿", "🌳", "🌞", "🌙", "⭐", "🔥"),
        listOf("🍛", "🍚", "🍎", "🍌", "🍉", "🍕", "🍔", "☕", "🍵", "🥛"),
        listOf("🎉", "🎁", "📚", "✅", "❌", "📱", "💡", "⚽", "🚗", "🏠")
    )
}
