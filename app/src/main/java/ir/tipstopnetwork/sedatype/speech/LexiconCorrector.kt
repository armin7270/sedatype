package ir.tipstopnetwork.sedatype.speech

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream

/**
 * Internal Persian lexicon + confident-only spelling correction
 * (v0.9.9, «فرهنگ لغت داخلی»).
 *
 * Data: assets/fa_lexicon.dat — 100,794 canonical word forms
 * built from the Lilak Persian spell-checking dictionary (the
 * hunspell fa_IR wordlist shipped by LibreOffice; Apache-2.0 —
 * see docs/CREDITS.md). 40k+ entries carry their canonical ZWNJ
 * form, so the lexicon doubles as a نیم‌فاصله authority.
 *
 * Where it runs: on FINAL segment text only, AFTER
 * [PersianTextCleaner] (normalization + ZWNJ rules) and BEFORE the
 * text is committed — wired into the offline finals in
 * ModeSpeechEngine's central listener and into the hybrid Shenava
 * replacement in HybridShenavaEngine. Finals arrive on ASR worker
 * threads, so the (time-boxed) pass never blocks the UI.
 *
 * Policy — confident-only, a wrong "correction" is worse than a
 * typo:
 *  - tokens with Latin/digits, shorter than 3 or longer than 24
 *    chars are never touched;
 *  - a token already in the lexicon is never touched;
 *  - v0.9.14: known tech loanwords (LOANWORDS) are never
 *    touched, and tokens carrying a possessive/enclitic suffix
 *    never get a TYPO fix (form fixes still apply) — see FIX B
 *    in correctLoaded;
 *  - FORM fix: if the token's normalized key (ZWNJ stripped,
 *    ي/ك/ة/ؤ/أ… folded) maps to a canonical entry that differs
 *    only in ZWNJ/normalization, the canonical form replaces it;
 *  - TYPO fix: lexicon entries within edit distance 1 (token
 *    length < 7) or 2 (length ≥ 7) are candidates; the token is
 *    replaced ONLY when exactly one candidate sits at the minimal
 *    distance. Any tie → untouched.
 *
 * Loading is lazy and off-thread: the first final kicks off the
 * load and is itself left uncorrected; later finals are checked
 * against the in-memory set. Any failure anywhere → original text.
 */
object LexiconCorrector {

    private const val ASSET = "fa_lexicon.dat"
    private const val TIME_BUDGET_MS = 150L
    private const val MAX_TOKENS = 40
    private const val MAX_TOKEN_LEN = 24

    // v0.9.14 (FIX B): possessive/enclitic suffixes (longest
    // first) and the built-in loanword guard set — common tech
    // loanwords the Lilak wordlist does not carry, whose absence
    // made the typo pass "correct" them into unrelated words.
    private val SUFFIXES = listOf("شان", "مان", "تان", "ش", "ت", "م")
    private val LOANWORDS = setOf(
        "کیبورد", "موبایل", "اینترنت", "آنلاین", "آفلاین",
        "تلگرام", "اینستاگرام"
    )
    private val LOANWORD_KEYS: Set<String> = LOANWORDS.map { keyOf(it) }.toSet()

    @Volatile private var entries: Set<String>? = null
    @Volatile private var byKey: Map<String, List<String>>? = null
    @Volatile private var byLength: Map<Int, List<String>>? = null
    @Volatile private var loading = false

    @Volatile var entryCount: Int = 0
        private set

    val isLoaded: Boolean get() = entries != null

    private val loader = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SedaType-Lexicon")
    }

    /** Kick off the background load (idempotent, never throws). */
    fun preload(context: Context) {
        if (entries != null || loading) return
        loading = true
        val app = context.applicationContext
        val submitted = runCatching {
            loader.execute {
                try {
                    val set = HashSet<String>(110_000)
                    app.assets.open(ASSET).use { raw ->
                        BufferedReader(
                            InputStreamReader(GZIPInputStream(raw), Charsets.UTF_8)
                        ).use { br ->
                            br.forEachLine { line ->
                                val w = line.trim()
                                if (w.isNotEmpty()) set.add(w)
                            }
                        }
                    }
                    val keyMap = HashMap<String, MutableList<String>>(110_000)
                    val lenMap = HashMap<Int, MutableList<String>>()
                    for (w in set) {
                        keyMap.getOrPut(keyOf(w)) { ArrayList(1) }.add(w)
                        lenMap.getOrPut(w.length) { ArrayList() }.add(w)
                    }
                    byKey = keyMap
                    byLength = lenMap
                    entries = set
                    entryCount = set.size
                    ErrLog.log(app, "lexicon", "lexicon loaded: entries=${set.size}")
                } catch (e: Exception) {
                    ErrLog.log(app, "lexicon", "lexicon load failed: ${e.message}")
                } finally {
                    loading = false
                }
            }
        }.isSuccess
        if (!submitted) loading = false
    }

    /** Normalized lookup key: ZWNJ removed, Arabic letter variants folded. */
    fun keyOf(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) {
            when (c) {
                '‌' -> Unit // ZWNJ
                'ي' -> sb.append('ی')
                'ك' -> sb.append('ک')
                'ة' -> sb.append('ه')
                'ؤ' -> sb.append('و')
                'أ', 'إ', 'ٱ' -> sb.append('ا')
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun isWordChar(c: Char): Boolean =
        c in 'ء'..'٭' || c in 'ـ'..'ۿ' || c == '‌'

    /**
     * Correct [text] in place-value fashion and return the result
     * (or [text] itself when nothing confidently changes). Never
     * throws; if the lexicon is not loaded yet the load is kicked
     * off and the text passes through unchanged.
     */
    fun correct(context: Context, text: String): String {
        val set = entries
        if (set == null) {
            preload(context)
            return text
        }
        if (text.isBlank()) return text
        return try {
            correctLoaded(context, text, set)
        } catch (_: Throwable) {
            text
        }
    }

    private fun correctLoaded(context: Context, text: String, set: Set<String>): String {
        val keyMap = byKey ?: return text
        val lenMap = byLength ?: return text
        val deadline = System.nanoTime() + TIME_BUDGET_MS * 1_000_000L
        val out = StringBuilder(text.length + 8)
        var checked = 0
        var fixed = 0
        var formFix = 0
        val examples = ArrayList<String>(5)
        var i = 0
        var copied = 0
        while (i < text.length) {
            if (!isWordChar(text[i])) {
                i++
                continue
            }
            var j = i + 1
            while (j < text.length && isWordChar(text[j])) j++
            val token = text.substring(i, j)
            var replacement: String? = null
            // Trailing ZWNJ / tatweel are separators, not word chars
            // for lookup purposes.
            val core = token.trimEnd('‌', 'ـ')
            if (checked < MAX_TOKENS && core.length in 3..MAX_TOKEN_LEN &&
                System.nanoTime() < deadline
            ) {
                checked++
                if (!set.contains(core) && !isLoanword(core)) {
                    val key = keyOf(core)
                    val canonicals = keyMap[key]
                    // A whole-token FORM fix (a canonical entry
                    // sharing the token's normalized key — the
                    // same word, respelled) is always safe, even
                    // for suffixed tokens: میروم→می‌روم.
                    val wholeForm = if (!canonicals.isNullOrEmpty()) {
                        canonicals.maxByOrNull { it.length }
                            ?.takeIf { it != core }
                    } else {
                        null
                    }
                    if (wholeForm != null) {
                        replacement = wholeForm
                        formFix++
                    } else {
                        // v0.9.14 (FIX B): tokens carrying a
                        // Persian possessive/enclitic suffix
                        // (ـم ـت ـش ـمان ـتان ـشان) get NO typo
                        // correction — that is what turned
                        // کیبردم into می‌بردم and آفلاینش into
                        // آفلاین in the 0.9.13 log. When the stem
                        // is a known word, a loanword, or ≥ 3
                        // chars, the token counts as stem+suffix
                        // and only a stem FORM fix (same word,
                        // canonical spelling) may be re-attached;
                        // a stem typo fix is never re-attached
                        // (میدونم must not become می‌دونمم).
                        val split = suffixSplit(core)
                        if (split != null &&
                            (set.contains(split.first) ||
                                split.first.length >= 3 ||
                                isLoanword(split.first))
                        ) {
                            if (!isLoanword(split.first) &&
                                !set.contains(split.first)
                            ) {
                                val stemCanon = keyMap[keyOf(split.first)]
                                    ?.maxByOrNull { it.length }
                                if (stemCanon != null &&
                                    stemCanon != split.first
                                ) {
                                    replacement = stemCanon + split.second
                                    formFix++
                                }
                            }
                        } else {
                            val cand = uniqueCandidate(core, key, set, lenMap)
                            if (cand != null) {
                                replacement = cand
                                fixed++
                            }
                        }
                    }
                    if (replacement != null && examples.size < 5) {
                        examples.add("$core→$replacement")
                    }
                }
            }
            out.append(text, copied, i)
            out.append(replacement ?: token)
            copied = j
            i = j
        }
        out.append(text, copied, text.length)
        if (fixed > 0 || formFix > 0) {
            ErrLog.log(
                context, "lexicon",
                "lexicon: checked=$checked fixed=$fixed formFix=$formFix " +
                    examples.joinToString(" ")
            )
            return out.toString()
        }
        return text
    }

    /**
     * v0.9.14 (FIX B): split a token into (stem, tail) at a
     * Persian possessive/enclitic suffix (شان، مان، تان، ش، ت،
     * م — longest first). The tail keeps any ZWNJ that preceded
     * the suffix, so a stem fix can be re-attached verbatim.
     * Null when no suffix leaves a stem of ≥ 2 chars.
     */
    private fun suffixSplit(core: String): Pair<String, String>? {
        for (suffix in SUFFIXES) {
            if (core.length > suffix.length + 1 && core.endsWith(suffix)) {
                val rawStem = core.dropLast(suffix.length)
                val stem = rawStem.trimEnd('‌', 'ـ')
                if (stem.length >= 2) {
                    return stem to core.substring(stem.length)
                }
            }
        }
        return null
    }

    private fun isLoanword(w: String): Boolean = keyOf(w) in LOANWORD_KEYS

    /**
     * The single lexicon entry at the minimal edit distance from
     * the token's normalized [key], or null on tie / none / out of
     * budget. Distances are computed on normalized keys so ZWNJ and
     * Arabic-variant differences never count as typos.
     */
    private fun uniqueCandidate(
        core: String,
        key: String,
        set: Set<String>,
        lenMap: Map<Int, List<String>>
    ): String? {
        val maxDist = if (core.length < 7) 1 else 2
        var best = Int.MAX_VALUE
        var bestWord: String? = null
        var tie = false
        for (dl in -maxDist..maxDist) {
            val bucket = lenMap[key.length + dl] ?: continue
            for (w in bucket) {
                val wk = keyOf(w)
                if (kotlin.math.abs(wk.length - key.length) > maxDist) continue
                val d = editDistance(key, wk, maxDist)
                if (d in 1..maxDist) {
                    if (d < best) {
                        best = d
                        bestWord = w
                        tie = false
                    } else if (d == best) {
                        tie = true
                    }
                }
            }
        }
        return if (bestWord != null && !tie) bestWord else null
    }

    /** Banded Levenshtein with early exit above [maxDist]. */
    private fun editDistance(a: String, b: String, maxDist: Int): Int {
        if (kotlin.math.abs(a.length - b.length) > maxDist) return maxDist + 1
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            var rowMin = cur[0]
            val lo = maxOf(1, i - maxDist)
            val hi = minOf(b.length, i + maxDist)
            for (j in 1..b.length) {
                if (j < lo || j > hi) {
                    cur[j] = maxDist + 1
                    continue
                }
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(
                    prev[j] + 1,
                    cur[j - 1] + 1,
                    prev[j - 1] + cost
                )
                if (cur[j] < rowMin) rowMin = cur[j]
            }
            if (rowMin > maxDist) return maxDist + 1
            val tmp = prev; prev = cur; cur = tmp
        }
        return prev[b.length]
    }
}
