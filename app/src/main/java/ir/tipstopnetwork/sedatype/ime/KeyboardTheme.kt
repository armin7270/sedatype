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

object KbSettings {
    private const val PREFS = "sedatype_keyboard"
    private const val KEY_THEME = "kb_theme"
    private const val KEY_HAPTICS = "kb_haptics"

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
}
