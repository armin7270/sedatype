package ir.tipstopnetwork.sedatype.ime

import android.content.Context
import org.json.JSONArray

/**
 * Clipboard history (v0.9.30, Armin's ask): the last 10 texts
 * the user copied, newest first, ready to paste from the
 * keyboard's top bar — like Gboard's clipboard.
 *
 * Privacy: stored ONLY in this app's private SharedPreferences
 * on the device, never uploaded anywhere, and the text itself
 * is never written to the diagnostics log (counts only).
 * Clips the system marks sensitive (passwords, API 33+) are
 * skipped by the caller before they reach here.
 */
object ClipboardHistory {
    private const val PREFS = "sedatype_clipboard"
    private const val KEY_ITEMS = "items"
    const val MAX_ITEMS = 10
    private const val MAX_ITEM_CHARS = 10_000

    /** Newest first. */
    fun items(context: Context): List<String> = runCatching {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ITEMS, null) ?: return emptyList()
        val arr = JSONArray(raw)
        List(arr.length()) { arr.optString(it) }.filter { it.isNotEmpty() }
    }.getOrDefault(emptyList())

    /**
     * Record a copied text: duplicates collapse and move to the
     * top, the list is capped at [MAX_ITEMS]. Returns the new
     * item count (for count-only logging).
     */
    fun add(context: Context, text: String): Int {
        val clean = text.take(MAX_ITEM_CHARS)
        if (clean.isBlank()) return items(context).size
        val next = (listOf(clean) + items(context).filter { it != clean })
            .take(MAX_ITEMS)
        save(context, next)
        return next.size
    }

    fun remove(context: Context, text: String): Int {
        val next = items(context).filter { it != text }
        save(context, next)
        return next.size
    }

    fun clear(context: Context) = save(context, emptyList())

    private fun save(context: Context, items: List<String>) {
        runCatching {
            val arr = JSONArray()
            for (item in items) arr.put(item)
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_ITEMS, arr.toString()).apply()
        }
    }
}
