package ir.tipstopnetwork.sedatype.ime

/**
 * Persian (fa-IR) Gboard layout (v0.9.25, from the user's own
 * Gboard screenshot — his hand's habit, superseding the
 * v0.9.23 Samsung reference and its controls-on-the-left
 * decision).
 *
 * Structure from the screenshot, exact VISUAL LEFT-TO-RIGHT
 * screen order, no extra RTL mirroring: a separate Persian
 * digit row (۱ at the left, ۰ at the right), three letter
 * rows of 11 / 11 / 10 keys with the grey backspace at the
 * RIGHT end of row 3, and a Gboard bottom row (symbols pill
 * at the left, blue circle Enter at the right). Each pair is
 * (tap letter, long-press hint/output); the useful secondary
 * hints from before survive (آ on ا, ریال on ل, ZWNJ on پ…),
 * digits are no longer long-press hints because they have
 * their own row. Persian digits are real U+06F1..U+06F0.
 */
object PersianKeyboardLayout {

    /** Digit row, visual left→right: ۱..۰ complete. */
    val NUMBER_ROW: String = "۱۲۳۴۵۶۷۸۹۰"

    /**
     * EN digit row (v0.9.27): digits follow the keyboard
     * language — Latin 1..0 (ASCII U+0031..U+0030) in the EN
     * layout, Persian ۱..۰ in FA. Sites that reject Persian
     * digits get real Latin digits from the EN keyboard.
     */
    val EN_NUMBER_ROW: String = "1234567890"

    /** Row 1 visual left→right: ض ص ث ق ف غ ع ه خ ح ج. */
    val ROW_1: List<Pair<String, String>> = listOf(
        "ض" to "", "ص" to "", "ث" to "`", "ق" to "",
        "ف" to "", "غ" to "", "ع" to "", "ه" to "ة",
        "خ" to "", "ح" to "", "ج" to ""
    )

    /** Row 2 visual left→right: ش س ی ب ل ا ت ن م ک گ. */
    val ROW_2: List<Pair<String, String>> = listOf(
        "ش" to "!", "س" to "@", "ی" to "ئ", "ب" to "#",
        "ل" to "ریال", "ا" to "آ", "ت" to "ة", "ن" to "&",
        "م" to "*", "ک" to "ك", "گ" to ")"
    )

    /**
     * Row 3 letters visual left→right: ظ ط ژ ز ر ذ د پ و چ —
     * the grey backspace sits at the RIGHT end, after چ.
     * پ long-press = ZWNJ (نیم‌فاصله), no hint glyph.
     */
    val ROW_3: List<Pair<String, String>> = listOf(
        "ظ" to "-", "ط" to "'", "ژ" to "\"", "ز" to ":",
        "ر" to "؛", "ذ" to "،", "د" to "؟", "پ" to "\u200C",
        "و" to "ؤ", "چ" to "~"
    )

    val LETTER_ROWS: List<List<Pair<String, String>>> =
        listOf(ROW_1, ROW_2, ROW_3)

    /**
     * Symbols page rows, visual left→right (v0.9.37: THREE rows
     * of 10/10/9 — the old two rows of 13 split the full panel
     * height between fewer, narrower keys, so every symbol key
     * (and the Enter oval) stretched tall; Armin: «قسمت
     * شکلک‌ها چرا انقدر کشیده است؟». With the strip + digits +
     * three symbol rows + bottom row the panel now has the
     * letter panel's exact row rhythm.)
     */
    val SYMBOL_ROW_1: String = "؟!@#٪&*()_"
    val SYMBOL_ROW_2: String = "+-=،.:؛'\""
    val SYMBOL_ROW_3: String = "/\\|~<>«»×"

    /** EN symbols page rows (v0.9.27): Latin punctuation only. */
    val EN_SYMBOL_ROW_1: String = "?!@#\$%^&*("
    val EN_SYMBOL_ROW_2: String = ")_+-=.,:;'"
    val EN_SYMBOL_ROW_3: String = "\"/\\|~<>[]"


    const val SPACE_LABEL = "فارسی"
    const val COMMA = "،"
    const val PERIOD = "."
    const val QUESTION = "؟"
    const val ZWNJ = "\u200C"
    /**
     * Gboard symbols-key label. Logical order ۱۲۳؟ renders in
     * RTL exactly like the user's screenshot (؟ at the left,
     * ۱ at the right end of the pill).
     */
    const val SYMBOLS_LABEL = "۱۲۳؟"
    const val EN_SYMBOLS_LABEL = "?123"
}
