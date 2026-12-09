package ir.tipstopnetwork.sedatype.ime

/**
 * Persian (fa-IR) keyboard rows — standard Iranian layout, letters only.
 * Each string is one row; every character is one key that commits itself.
 * The number row uses Persian digits (۰۱۲۳۴۵۶۷۸۹).
 */
object PersianKeyboardLayout {

    val NUMBER_ROW: String = "۱۲۳۴۵۶۷۸۹۰"

    val LETTER_ROWS: List<String> = listOf(
        "ضصثقفغعهخحجچ",
        "شسیبلاتنمکگ",
        "ظطزرذدپو"
    )

    /** Characters reachable from the bottom utility row. */
    const val SPACE_LABEL = "فارسی" // Gboard-style: space bar shows the language name
    const val COMMA = "،"
    const val PERIOD = "."
    const val QUESTION = "؟"
    const val ZWNJ = "‌" // نیم‌فاصله (zero-width non-joiner)
}
