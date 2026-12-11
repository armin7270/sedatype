package ir.tipstopnetwork.sedatype.ime

import android.content.Context

/**
 * Keyboard appearance settings (v0.9.7) — selectable IME themes
 * and the key-haptics toggle, chosen in the app's Settings and
 * read by the IME. Kept in their OWN prefs file/object so the
 * speech stack (SpeechSettings, engine routing) is untouched.
 *
 * Themes: «روشن» Samsung light (default), «تیره AMOLED»
 * true-black, and «شفق قطبی» Aurora — deep navy + brand blue,
 * matching TipsTopNetwork. Everything is drawn in code with the
 * system font — no paid fonts, icons or assets.
 */
enum class KeyboardTheme(val id: String, val labelFa: String) {
    LIGHT("light", "روشن"),
    AMOLED("amoled", "تیره AMOLED"),
    AURORA("aurora", "شفق قطبی");

    companion object {
        fun fromId(id: String?): KeyboardTheme =
            entries.firstOrNull { it.id == id } ?: LIGHT
    }
}

/**
 * Keyboard height presets (v0.9.22). The dp value is the TOTAL
 * keyboard budget (toolbar + suggestion strip + digits + letter
 * rows + bottom row). MEDIUM is the Gboard-class default: the
 * old 245dp budget squeezed six rows into LatinIME's five-row
 * height, so letter keys landed near 40dp tall and ~26dp wide
 * (13-key FA row) — the user's «دکمه‌ها خیلی کوچیکه» mistaps.
 * LatinIME itself budgets 205.6dp for 4 rows + a 40dp strip;
 * SedaType carries a toolbar and a digit row on top of that,
 * hence 280dp medium / 315dp large. v0.9.25: the Gboard
 * layout brings the separate digit row back, so every preset
 * grows (288/320/356) — letter rows keep their Samsung-era
 * height instead of shrinking into mistap territory.
 */
enum class KeyboardSize(val id: String, val labelFa: String, val heightDp: Int) {
    SMALL("small", "کوچک", 288),
    MEDIUM("medium", "متوسط", 320),
    LARGE("large", "بزرگ", 356);

    companion object {
        fun fromId(id: String?): KeyboardSize =
            entries.firstOrNull { it.id == id } ?: MEDIUM
    }
}

/**
 * «حالت نجوا» quiet-voice dictation (v0.9.28): AUTO detects
 * soft speech from the input level and switches the sensitive
 * listening path on by itself; ON forces it; OFF disables it.
 * Accuracy comes from hearing better (gain + sensitive VAD +
 * wider beam), never from extra lexicon correction.
 */
enum class WhisperSetting(val id: String, val labelFa: String) {
    AUTO("auto", "خودکار"),
    ON("on", "روشن"),
    OFF("off", "خاموش");

    companion object {
        fun fromId(id: String?): WhisperSetting =
            // v0.9.29: default OFF. The 0.9.28 AUTO default is
            // retired after the dictation regression — normal
            // dictation must be healthy with whisper off, and
            // Armin turns it on explicitly in Settings. A
            // stored "auto" (the old default) reads as OFF.
            when (id) {
                ON.id -> ON
                else -> OFF
            }
    }
}

/**
 * «سطح تصحیح دیکته» (v0.9.31, مرکز کنترل): how much the
 * speech pipeline may touch dictated text.
 *  - OFF: NOTHING touches it — no lexicon/formFix/confFix/
 *    personal pass, no cleaner token fixes, no neural ZWNJ,
 *    no Shenava segment/final replacement, no cloud polish.
 *    Only the Persian language lock (Latin tokens dropped)
 *    still applies. Raw ASR wording lands exactly as heard.
 *  - LOW (default): precision over coverage — cleaner +
 *    neural ZWNJ + the strictest lexicon guards (anchor-only
 *    phonetic swaps); Shenava segment/final replacement on.
 *  - HIGH: the fuller v0.9.25 correction (wider confusion /
 *    typo allowances) for users who want maximum fixing.
 */
enum class CorrectionLevel(val id: String, val labelFa: String) {
    OFF("off", "خاموش"),
    LOW("low", "کم"),
    HIGH("high", "زیاد");

    companion object {
        fun fromId(id: String?): CorrectionLevel =
            entries.firstOrNull { it.id == id } ?: LOW
    }
}

/** «اعداد» (v0.9.31): which digits the number row shows/types. */
enum class DigitsMode(val id: String, val labelFa: String) {
    FOLLOW("follow", "تابع زبان"),
    ALWAYS_FA("fa", "همیشه فارسی"),
    ALWAYS_LATIN("latin", "همیشه لاتین");

    companion object {
        fun fromId(id: String?): DigitsMode =
            entries.firstOrNull { it.id == id } ?: ALWAYS_LATIN
    }

    /** True when the digit row must be Latin 1-0 for [englishLayout]. */
    fun latinFor(englishLayout: Boolean): Boolean = when (this) {
        FOLLOW -> englishLayout
        ALWAYS_FA -> false
        ALWAYS_LATIN -> true
    }
}

object KbSettings {
    private const val PREFS = "sedatype_keyboard"
    private const val KEY_THEME = "kb_theme"
    private const val KEY_HAPTICS = "kb_haptics"
    private const val KEY_SUGGEST = "kb_suggest"
    private const val KEY_AUTOCORRECT = "kb_autocorrect"
    private const val KEY_SIZE = "kb_size"
    private const val KEY_SPEECH_CORRECT = "kb_speech_correct"
    private const val KEY_WHISPER = "kb_whisper"
    private const val KEY_CORRECTION_LEVEL = "kb_correction_level"
    private const val KEY_CLIPBOARD = "kb_clipboard_history"
    private const val KEY_DIGITS = "kb_digits_mode"
    private const val KEY_DIGITS_LATIN_DEFAULT = "kb_digits_latin_default_v0937"

    fun getTheme(context: Context): KeyboardTheme =
        KeyboardTheme.fromId(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_THEME, KeyboardTheme.LIGHT.id)
        )

    fun setTheme(context: Context, theme: KeyboardTheme) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_THEME, theme.id).apply()
    }

    /** Key-press vibration; default ON. The actual buzz also honours the system haptic setting. */
    fun isHapticsEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_HAPTICS, true)

    fun setHapticsEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_HAPTICS, enabled).apply()
    }

    /** Suggestion strip above the keyboard (v0.9.22); default ON. */
    fun isSuggestEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SUGGEST, true)

    fun setSuggestEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SUGGEST, enabled).apply()
    }

    /** Autocorrect on space/punctuation (v0.9.22); default ON, independent of the strip. */
    fun isAutocorrectEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTOCORRECT, true)

    fun setAutocorrectEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTOCORRECT, enabled).apply()
    }

    /** Keyboard height preset (v0.9.22); default MEDIUM (Gboard-class). */
    fun getSize(context: Context): KeyboardSize =
        KeyboardSize.fromId(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_SIZE, KeyboardSize.MEDIUM.id)
        )

    /**
     * Speech spelling correction (v0.9.25, «تصحیح املایی
     * گفتار»): when ON (default) dictation finals pass the
     * conservative lexicon guards; when OFF the raw ASR text
     * is kept exactly as recognized (cleaner + neural ZWNJ
     * only) — the user's escape hatch if correction ever
     * mangles healthy words again.
     */
    /**
     * Dictation correction level (v0.9.31). Migration: a user
     * who had the old «تصحیح املایی گفتار» switch OFF stays
     * OFF; everyone else lands on LOW (the new default).
     */
    fun getCorrectionLevel(context: Context): CorrectionLevel {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = prefs.getString(KEY_CORRECTION_LEVEL, null)
        if (stored != null) return CorrectionLevel.fromId(stored)
        return if (prefs.contains(KEY_SPEECH_CORRECT) &&
            !prefs.getBoolean(KEY_SPEECH_CORRECT, true)
        ) CorrectionLevel.OFF else CorrectionLevel.LOW
    }

    fun setCorrectionLevel(context: Context, level: CorrectionLevel) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CORRECTION_LEVEL, level.id)
            .putBoolean(KEY_SPEECH_CORRECT, level != CorrectionLevel.OFF)
            .apply()
    }

    /** Legacy view: any correction at all (level != OFF). */
    fun isSpeechCorrectEnabled(context: Context): Boolean =
        getCorrectionLevel(context) != CorrectionLevel.OFF

    fun setSpeechCorrectEnabled(context: Context, enabled: Boolean) {
        setCorrectionLevel(
            context,
            if (enabled) CorrectionLevel.LOW else CorrectionLevel.OFF
        )
    }

    /** Clipboard history (v0.9.30 feature, v0.9.31 switch); default ON. */
    fun isClipboardHistoryEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_CLIPBOARD, true)

    fun setClipboardHistoryEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_CLIPBOARD, enabled).apply()
    }

    /**
     * Digit-row mode. v0.9.37 (Armin, 2026-12-11): «کلا از اعداد
     * فارسی استفاده نکن، برنامه‌ها قبول نمی‌کنن» — Latin digits
     * are the default EVERYWHERE (FA row, EN row, symbols page,
     * display and typed output). A one-time migration moves his
     * stored «همیشه فارسی» to «همیشه لاتین»; after that the
     * مرکز کنترل choice is respected exactly, so deliberately
     * re-selecting Persian there sticks.
     */
    fun getDigitsMode(context: Context): DigitsMode {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_DIGITS_LATIN_DEFAULT, false)) {
            prefs.edit()
                .putString(KEY_DIGITS, DigitsMode.ALWAYS_LATIN.id)
                .putBoolean(KEY_DIGITS_LATIN_DEFAULT, true)
                .apply()
            return DigitsMode.ALWAYS_LATIN
        }
        return DigitsMode.fromId(
            prefs.getString(KEY_DIGITS, DigitsMode.ALWAYS_LATIN.id)
        )
    }

    fun setDigitsMode(context: Context, mode: DigitsMode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DIGITS, mode.id)
            .putBoolean(KEY_DIGITS_LATIN_DEFAULT, true)
            .apply()
    }

    /** Whisper (quiet-voice) mode (v0.9.28); default OFF (v0.9.29). */
    fun getWhisperSetting(context: Context): WhisperSetting =
        WhisperSetting.fromId(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_WHISPER, WhisperSetting.OFF.id)
        )

    fun setWhisperSetting(context: Context, setting: WhisperSetting) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_WHISPER, setting.id).apply()
    }

    fun setSize(context: Context, size: KeyboardSize) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_SIZE, size.id).apply()
    }
}
