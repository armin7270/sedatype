package ir.tipstopnetwork.sedatype.speech

/**
 * ROVER-style voting combiner for the ensemble mode (v0.4).
 *
 * Several offline engines transcribe the SAME recorded audio; their
 * word-level hypotheses are aligned and voted on, which reduces the
 * word error rate versus any single engine (classic ROVER, NIST).
 *
 * Algorithm (deterministic, pure Kotlin, sized for < 200 words):
 *  1. Each hypothesis is character-normalized (Arabic look-alikes →
 *     Persian, tatweel/diacritics dropped — the same normalization
 *     [PersianTextCleaner] performs) so superficial spelling
 *     differences don't split votes, then split into word tokens.
 *  2. The hypothesis with the MEDIAN token count becomes the
 *     scaffold (ties → the higher-priority engine wins the tie).
 *  3. Every other hypothesis is aligned to the scaffold with a
 *     word-level Levenshtein alignment (substitution cost 0/1,
 *     insertion/deletion cost 1). Inserted words are recorded per
 *     scaffold "gap" (position between scaffold words).
 *  4. Per scaffold column, the engines' aligned words vote:
 *     - majority word wins; ties are broken by engine priority
 *       (the word proposed by the highest-priority engine among the
 *       tied candidates wins);
 *     - "deletion" also votes: if more engines align NOTHING to the
 *       column than propose any single word, the word is dropped;
 *     - a column where ONLY the scaffold engine has a word keeps
 *       that word only if the scaffold engine is the top-priority
 *       participant (otherwise a lone, unconfirmed word is dropped).
 *  5. Gap insertions: if at least half of the non-scaffold engines
 *     insert a word at the same gap and a majority of those inserters
 *     agree on the same word, that word is inserted there.
 *  6. The voted word sequence is joined and returned. Callers run
 *     [PersianTextCleaner.clean] on it centrally, like every engine.
 *
 * @param hypotheses engine pack-id → raw hypothesis text (may be
 *        empty; empty ones are ignored). Priority order is
 *        [Packs.PRIORITY] (research WER ranking).
 */
object RoverCombiner {

    fun combine(hypotheses: Map<String, String>): String {
        val usable = hypotheses.entries
            .map { (id, text) -> id to tokenize(text) }
            .filter { it.second.isNotEmpty() }
            .sortedBy { priorityRank(it.first) }
        if (usable.isEmpty()) return ""
        if (usable.size == 1) return usable[0].second.joinToString(" ")

        // Scaffold = median length; ties resolved toward higher priority
        // (list is already priority-sorted, so the first of the median
        // band wins).
        val sortedByLen = usable.sortedBy { it.second.size }
        val medianLen = sortedByLen[sortedByLen.size / 2].second.size
        val scaffoldIdx = usable.indexOfFirst { it.second.size == medianLen }
            .let { if (it >= 0) it else 0 }
        val (scaffoldId, scaffold) = usable[scaffoldIdx]
        val others = usable.filterIndexed { i, _ -> i != scaffoldIdx }

        val n = scaffold.size
        // columns[i] = list of (engineId, word?) aligned to scaffold word i
        val columns = Array(n) { mutableListOf<Pair<String, String?>>() }
        for (i in 0 until n) columns[i].add(scaffoldId to scaffold[i])
        // gaps[g] = words inserted before scaffold word g (g in 0..n)
        val gapInserts = Array(n + 1) { mutableListOf<Pair<String, String>>() }

        for ((engineId, hyp) in others) {
            val (aligned, inserts) = align(scaffold, hyp)
            for (i in 0 until n) columns[i].add(engineId to aligned[i])
            for ((gap, word) in inserts) gapInserts[gap].add(engineId to word)
        }

        val out = ArrayList<String>(n + 4)
        fun maybeInsertGap(gap: Int) {
            val ins = gapInserts[gap]
            if (ins.isEmpty() || others.isEmpty()) return
            if (ins.size * 2 < others.size) return // need >= half of others
            val counts = ins.groupingBy { it.second }.eachCount()
            val maxCount = counts.values.maxOrNull() ?: 0
            if (maxCount * 2 <= ins.size && counts.size > 1) return // need majority
            val winner = counts.entries
                .filter { it.value == maxCount }
                .minBy { (w, _) -> ins.filter { it.second == w }.minOf { priorityRank(it.first) } }
                .key
            out.add(winner)
        }

        val topParticipant = usable[0].first // highest-priority engine overall
        for (i in 0 until n) {
            maybeInsertGap(i)
            val col = columns[i]
            val present = col.filter { it.second != null }
            if (present.size == 1) {
                // Lone word (only the scaffold has it): keep only if
                // the scaffold engine is the top-priority participant.
                if (scaffoldId == topParticipant) out.add(present[0].second!!)
                continue
            }
            val nullVotes = col.size - present.size
            val counts = present.groupingBy { it.second!! }.eachCount()
            val maxCount = counts.values.maxOrNull() ?: 0
            if (nullVotes > maxCount) continue // deletion wins
            val winner = counts.entries
                .filter { it.value == maxCount }
                .minBy { (w, _) ->
                    present.filter { it.second == w }.minOf { priorityRank(it.first) }
                }
                .key
            out.add(winner)
        }
        maybeInsertGap(n)
        return out.joinToString(" ")
    }

    private fun priorityRank(engineId: String): Int =
        Packs.PRIORITY.indexOf(engineId).let { if (it < 0) Int.MAX_VALUE else it }

    /** Character normalization only (no ZWNJ joining — tokens stay words). */
    private fun tokenize(text: String): List<String> {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when (ch) {
                'ي' -> sb.append('ی')
                'ك' -> sb.append('ک')
                'ة' -> sb.append('ه')
                'ؤ' -> sb.append('و')
                'إ', 'أ' -> sb.append('ا')
                'ـ' -> Unit
                in 'ً'..'ٟ', 'ٰ' -> Unit
                else -> sb.append(ch)
            }
        }
        return sb.split(' ', '\t', '\n', '\r').filter { it.isNotEmpty() }
    }

    /**
     * Word-level Levenshtein alignment of [hyp] onto [scaffold].
     * Returns aligned words per scaffold position (null = deletion)
     * and insertions as (gapIndex, word) pairs.
     */
    private fun align(
        scaffold: List<String>, hyp: List<String>
    ): Pair<Array<String?>, List<Pair<Int, String>>> {
        val n = scaffold.size
        val m = hyp.size
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in 0..n) dp[i][0] = i
        for (j in 0..m) dp[0][j] = j
        for (i in 1..n) {
            for (j in 1..m) {
                val sub = dp[i - 1][j - 1] + if (scaffold[i - 1] == hyp[j - 1]) 0 else 1
                dp[i][j] = minOf(sub, dp[i - 1][j] + 1, dp[i][j - 1] + 1)
            }
        }
        val aligned = arrayOfNulls<String>(n)
        val inserts = ArrayList<Pair<Int, String>>()
        var i = n
        var j = m
        while (i > 0 || j > 0) {
            when {
                i > 0 && j > 0 &&
                    dp[i][j] == dp[i - 1][j - 1] + if (scaffold[i - 1] == hyp[j - 1]) 0 else 1 -> {
                    aligned[i - 1] = hyp[j - 1]; i--; j--
                }
                i > 0 && dp[i][j] == dp[i - 1][j] + 1 -> {
                    aligned[i - 1] = null; i-- // deletion: engine missed this word
                }
                j > 0 -> {
                    inserts.add(i to hyp[j - 1]); j-- // insertion before scaffold word i
                }
                else -> {
                    aligned[i - 1] = null; i--
                }
            }
        }
        inserts.reverse()
        return aligned to inserts
    }
}
