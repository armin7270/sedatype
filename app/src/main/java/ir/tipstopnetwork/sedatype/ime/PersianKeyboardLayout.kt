package ir.tipstopnetwork.sedatype.ime

/**
 * Persian (fa-IR) Samsung Keyboard layout (v0.9.23, from the
 * user's own Samsung reference photo).
 *
 * Structure from the reference: NO separate number row — digits
 * and secondary symbols are long-press hints in the corner of
 * the letter keys; three letter rows over a Samsung bottom row.
 * Direction from the user's explicit decision (which overrides
 * the possibly-mirrored photo): controls on the LEFT and the
 * standard Persian right-to-left letter order (ض at the right
 * end of row 1). The key specs below are therefore written in
 * exact VISUAL LEFT-TO-RIGHT screen order and rows are laid
 * out LTR. Each pair is (tap letter, long-press hint/output);
 * digit hints commit real Persian digits U+06F1..U+06F0.
 */
object PersianKeyboardLayout {

    /** Symbols-page digit row, visual left→right: ۱..۰ complete. */
    val NUMBER_ROW: String = "۱۲۳۴۵۶۷۸۹۰"

    /** Row 1 visual left→right; long-press = digits ۰..۱ + ~. */
    val ROW_1: List<Pair<String, String>> = listOf(
        "چ" to "~", "ج" to "۰", "ح" to "۹", "خ" to "۸",
        "ه" to "۷", "ع" to "۶", "غ" to "۵", "ف" to "۴",
        "ق" to "۳", "ص" to "۲", "ض" to "۱"
    )

    /** Row 2 visual left→right with Samsung secondary hints. */
    val ROW_2: List<Pair<String, String>> = listOf(
        "گ" to ")", "ک" to "ك", "م" to "*", "ن" to "&",
        "ت" to "ة", "ا" to "آ", "ل" to "ریال", "ب" to "#",
        "ی" to "ئ", "س" to "@", "ش" to "!"
    )

    /**
     * Row 3 letters visual left→right (the wide backspace sits
     * at the left end, before ث). پ long-press = ZWNJ (نیم‌فاصله),
     * which has no hint glyph in the reference.
     */
    val ROW_3: List<Pair<String, String>> = listOf(
        "ث" to "`", "و" to "ؤ", "پ" to "\u200C", "د" to "؟",
        "ذ" to "،", "ر" to "؛", "ز" to ":", "ژ" to "\"",
        "ط" to "'", "ظ" to "-"
    )

    val LETTER_ROWS: List<List<Pair<String, String>>> =
        listOf(ROW_1, ROW_2, ROW_3)

    /** Symbols page rows, visual left→right (Samsung-style). */
    val SYMBOL_ROW_1: String = "؟!@#٪&*()_+-="
    val SYMBOL_ROW_2: String = ".،:؛'\"/\\|~<>"

    const val SPACE_LABEL = "فارسی"
    const val COMMA = "،"
    const val PERIOD = "."
    const val QUESTION = "؟"
    const val ZWNJ = "\u200C"
    /** Samsung symbols-key label; rendered forced-LTR. */
    const val SYMBOLS_LABEL = "!#1"
}
