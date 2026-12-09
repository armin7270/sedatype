package ir.tipstopnetwork.sedatype.speech

/**
 * Lightweight Persian post-processing for FINAL dictation results.
 *
 * Applied once, centrally, in [ModeSpeechEngine] so both engines
 * (offline tinyasr and the online system recognizer) and both surfaces
 * (IME voice panel + DictationActivity) get the same cleaned text.
 *
 * Rules are deliberately conservative — character normalization,
 * punctuation spacing, and ZWNJ only for a small list of well-known
 * patterns (می/نمی prefixes; ها/های/تر/ترین/ام/ای/است suffixes).
 * No aggressive rewriting. Runs once per final transcript, so it is
 * written allocation-light: a couple of linear passes, no regex.
 */
object PersianTextCleaner {

    private const val ZWNJ = '‌'

    private val PREFIXES = setOf("می", "نمی")
    private val SUFFIXES = setOf("ها", "های", "تر", "ترین", "ام", "ای", "است")
    private const val PUNCT = "،.؟!؛:"

    fun clean(input: String): String {
        if (input.isBlank()) return ""

        // Pass 1 — normalize Arabic look-alikes to Persian, drop
        // tatweel and Arabic diacritics (fatha/damma/shadda/…).
        val norm = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                'ي' -> norm.append('ی')
                'ك' -> norm.append('ک')
                'ة' -> norm.append('ه')
                'ؤ' -> norm.append('و')
                'إ', 'أ' -> norm.append('ا')
                'ـ' -> Unit // tatweel
                in 'ً'..'ٟ', 'ٰ' -> Unit // diacritics U+064B..U+065F, U+0670
                else -> norm.append(ch)
            }
        }

        // Pass 2 — tokenize on whitespace (collapses repeated spaces),
        // split trailing punctuation off each token, apply ZWNJ rules
        // on whole words only, then re-join with single spaces and
        // punctuation glued to the previous token (no space before it,
        // exactly one space after via the token join).
        val rawTokens = norm.split(' ', '\t', '\n', '\r')
        val cores = ArrayList<String>(rawTokens.size)
        val puncts = ArrayList<String>(rawTokens.size)
        for (tok in rawTokens) {
            if (tok.isEmpty()) continue
            var end = tok.length
            while (end > 0 && (tok[end - 1] in PUNCT || tok[end - 1] == ZWNJ)) end--
            // A trailing ZWNJ with nothing after it is an artifact — drop it.
            cores.add(tok.substring(0, end))
            puncts.add(tok.substring(end).trim(ZWNJ))
        }

        val outCores = ArrayList<String>(cores.size)
        val outPuncts = ArrayList<String>(cores.size)
        var i = 0
        while (i < cores.size) {
            val core = cores[i]
            val punct = puncts[i]
            when {
                // Lone punctuation token → glue onto previous token.
                core.isEmpty() && punct.isNotEmpty() && outCores.isNotEmpty() -> {
                    val last = outPuncts.lastIndex
                    outPuncts[last] = outPuncts[last] + punct
                }
                // Prefix می / نمی + verb → join forward with ZWNJ.
                core in PREFIXES && punct.isEmpty() &&
                    i + 1 < cores.size && cores[i + 1].isNotEmpty() -> {
                    outCores.add(core + ZWNJ + cores[i + 1])
                    outPuncts.add(puncts[i + 1])
                    i++ // consumed the next token too
                }
                // Suffix (ها، تر، است…) → join backward with ZWNJ.
                core in SUFFIXES && outCores.isNotEmpty() &&
                    outPuncts.last().isEmpty() -> {
                    val last = outCores.lastIndex
                    outCores[last] = outCores[last] + ZWNJ + core
                    outPuncts[last] = punct
                }
                else -> {
                    outCores.add(core)
                    outPuncts.add(punct)
                }
            }
            i++
        }

        val out = StringBuilder(norm.length)
        for (j in outCores.indices) {
            if (j > 0) out.append(' ')
            out.append(outCores[j])
            out.append(outPuncts[j])
        }
        return out.toString().trim()
    }
}
