package ir.tipstopnetwork.sedatype.speech

import android.content.Context
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Hybrid Shenava dictation (v0.9.7) — «پیش‌نویس زنده + متن نهایی شنوا».
 *
 * Armin's complaint: with Shenava active, NOTHING is written while
 * he speaks (v0.9.6 routes Shenava to the offline recognizer, which
 * needs the whole utterance). The hybrid keeps ONE audio capture —
 * the tinyasr engine's — and uses it twice:
 *
 *  (a) LIVE: the tinyasr streaming session runs as usual; its
 *      partials and final are the visible draft (all existing
 *      behaviours apply: edit-rebaseline, word delete, ZWNJ pass).
 *  (b) FINAL: every captured chunk is ALSO accumulated here via
 *      [TinyAsrSpeechEngine.chunkTap]. When the tinyasr final
 *      lands, the buffer goes to Shenava's OfflineRecognizer
 *      ([PackTranscribers.transcribe]); that recognizer is created
 *      lazily inside the finalise call and released immediately
 *      after (v0.9.10 memory diet — during recording the ONLY
 *      resident model is tinyasr); a non-empty result is
 *      Persian-cleaned and offered to the surface via
 *      [SpeechEngine.Listener.onSegmentReplacement]. The surface
 *      applies it only if the user has not edited since (its own
 *      epoch + exact-text guard), so user edits are never
 *      overwritten. Empty/failed Shenava results silently keep
 *      the tinyasr text (hard native failures still flow through
 *      the v0.9.6 shenava_broken handling inside PackTranscribers).
 *
 * The [EngineSessionGuard] is held by the tinyasr engine alone —
 * this wrapper never acquires it separately.
 */
class HybridShenavaEngine(
    context: Context,
    private val tiny: TinyAsrSpeechEngine
) : SpeechEngine, SegmentRestartable {

    private val appContext: Context = context.applicationContext
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SedaType-HybridASR")
    }

    private val chunks = ArrayList<FloatArray>()
    private var bufferedSamples = 0
    private val sessionSeq = AtomicInteger(0)
    @Volatile private var replaceInvalidated = false
    @Volatile private var outer: SpeechEngine.Listener? = null
    // v0.9.14 (FIX A): the CLEANED tinyasr draft of the current
    // segment — exactly the string the surface commits and
    // stores as its replacement-guard baseline (lastFinalText).
    // The raw draft is never forwarded anymore: cleanup used to
    // happen only downstream of this forward, so the committed
    // text and the text this engine accounted for could diverge
    // (lexicon/ZWNJ mutations) around the guard comparison.
    @Volatile private var baselineDraft = ""

    // ---------------------------------------------------------------
    // v0.9.17: segment-wise Shenava correction.
    //
    // Armin's complaint: dictation corrected only at the END of
    // a session is useless when he sends mid-dictation with an
    // app's own send button (the IME never sees that send — an
    // Android limitation). So at every tinyasr segment rotation
    // (~8 s) the just-CLOSED segment immediately gets the full
    // offline Shenava pass on its own audio slice; the corrected
    // text replaces the segment's prefix in every partial this
    // engine forwards from then on, so everything except the
    // still-open tail is already corrected in the editor.
    // ---------------------------------------------------------------
    private val segLock = Any()
    private val segChunks = ArrayList<FloatArray>()
    private var segBufferedSamples = 0
    private val closedOriginal = StringBuilder()
    private val closedCorrected = StringBuilder()
    @Volatile private var segEpoch = 0
    private var lastTinyDisplay = ""

    override val state: SpeechEngine.State get() = tiny.state
    override val lastError: String? get() = tiny.lastError

    override fun isModelDownloaded(): Boolean =
        Packs.isReady(appContext, Packs.byId(Packs.ID_SHENAVA)) &&
            tiny.isModelDownloaded()

    private val tap: (FloatArray, Int) -> Unit = { samples, count ->
        val copy = if (count == samples.size) samples else samples.copyOf(count)
        synchronized(chunks) {
            if (bufferedSamples < MAX_SAMPLES) {
                chunks.add(copy)
                bufferedSamples += count
            }
        }
        // v0.9.17: the same chunk also feeds the current
        // segment's slice (rotations cut it into segments).
        synchronized(segLock) {
            if (segBufferedSamples < MAX_SAMPLES) {
                segChunks.add(copy)
                segBufferedSamples += count
            }
        }
    }

    /** v0.9.17: drain the current segment's audio slice. */
    private fun takeSegBuffer(): FloatArray {
        synchronized(segLock) {
            val out = FloatArray(segBufferedSamples)
            var pos = 0
            for (c in segChunks) {
                c.copyInto(out, pos)
                pos += c.size
            }
            segChunks.clear()
            segBufferedSamples = 0
            return out
        }
    }

    /** v0.9.17: reset all segment-correction state (new session / user edit). */
    private fun resetSegments() {
        synchronized(segLock) {
            segChunks.clear()
            segBufferedSamples = 0
            closedOriginal.setLength(0)
            closedCorrected.setLength(0)
            lastTinyDisplay = ""
        }
    }

    /**
     * v0.9.17: swap the corrected closed-segment prefix into a
     * tinyasr display string. Caller must hold [segLock]. Falls
     * back to the untouched display when the prefix no longer
     * matches (safe no-op).
     */
    private fun rewriteLocked(display: String): String {
        if (closedOriginal.isEmpty() || display.isEmpty()) return display
        val orig = closedOriginal.toString()
        return if (display.startsWith(orig)) {
            closedCorrected.toString() + display.substring(orig.length)
        } else {
            display
        }
    }

    /**
     * v0.9.17: tinyasr closed a segment (rotation). Snapshot
     * its audio slice and queue the Shenava pass on the hybrid
     * worker (single thread → segments register in order). The
     * pass result replaces the segment in the closed-prefix
     * bookkeeping; the next forwarded partial — and an immediate
     * re-emit when the display changes — carry the correction.
     */
    private val segTap: (String) -> Unit = { delta ->
        val audio = takeSegBuffer()
        val epoch = segEpoch
        try {
            worker.execute {
                var correctedDelta = delta
                if (epoch == segEpoch && audio.size >= 1600 && delta.isNotBlank()) {
                    try {
                        val raw = PackTranscribers.transcribe(
                            appContext, Packs.byId(Packs.ID_SHENAVA), audio
                        )
                        if (!raw.isNullOrBlank()) {
                            val c = LexiconCorrector.correct(
                                appContext, PersianTextCleaner.clean(raw)
                            ).trim()
                            val deltaTokens = delta.trim()
                                .split(' ').count { it.isNotEmpty() }
                            val cTokens = c.split(' ').count { it.isNotEmpty() }
                            // Sanity gate: the offline pass must
                            // cover (roughly) the same words —
                            // otherwise keep the tinyasr text.
                            if (c.isNotEmpty() &&
                                kotlin.math.abs(cTokens - deltaTokens) <= 1
                            ) {
                                correctedDelta =
                                    (if (delta.startsWith(" ")) " " else "") + c
                            }
                        }
                    } catch (e: Exception) {
                        ErrLog.log(appContext, "hybrid", "segment pass: ${e.message}")
                    }
                }
                var emit: String? = null
                synchronized(segLock) {
                    if (epoch == segEpoch) {
                        closedOriginal.append(delta)
                        closedCorrected.append(correctedDelta)
                        if (correctedDelta != delta) {
                            val rewritten = rewriteLocked(lastTinyDisplay)
                            if (rewritten != lastTinyDisplay) emit = rewritten
                        }
                    }
                }
                ErrLog.log(
                    appContext, "hybrid",
                    "segment: chars=${delta.length} " +
                        "corrected=${if (correctedDelta != delta) 1 else 0}"
                )
                emit?.let { outer?.onPartialResult(it) }
            }
        } catch (e: Exception) {
            // Worker already shut down (release raced the
            // rotation): register the segment uncorrected so
            // the prefix bookkeeping stays consistent.
            synchronized(segLock) {
                if (epoch == segEpoch) {
                    closedOriginal.append(delta)
                    closedCorrected.append(delta)
                }
            }
        }
    }

    private fun takeBuffer(): FloatArray {
        synchronized(chunks) {
            val out = FloatArray(bufferedSamples)
            var pos = 0
            for (c in chunks) {
                c.copyInto(out, pos)
                pos += c.size
            }
            chunks.clear()
            bufferedSamples = 0
            return out
        }
    }

    private fun clearBuffer() {
        synchronized(chunks) {
            chunks.clear()
            bufferedSamples = 0
        }
    }

    private val tinyListener = object : SpeechEngine.Listener {
        override fun onPartialResult(text: String) {
            // v0.9.17: forward with the corrected closed-segment
            // prefix swapped in (tinyasr itself keeps emitting
            // its original committed text).
            val out = synchronized(segLock) {
                lastTinyDisplay = text
                rewriteLocked(text)
            }
            outer?.onPartialResult(out)
        }

        override fun onStateChanged(state: SpeechEngine.State) {
            outer?.onStateChanged(state)
        }

        override fun onError(message: String) {
            outer?.onError(message)
        }

        override fun onFinalResult(text: String) {
            // The final is the new reference point: edits made
            // BEFORE it belong to the discarded segment and must
            // not block this segment's replacement; edits after
            // it (restartSegment during the Shenava pass) do.
            replaceInvalidated = false
            val target = outer
            // v0.9.17: the final text first gets the corrected
            // closed-segment prefix (the still-open tail is the
            // only part the whole-session pass below still owns).
            val segRewritten = synchronized(segLock) { rewriteLocked(text) }
            // v0.9.14 (FIX A): clean the draft FIRST (same
            // cleaner + lexicon pipeline the surface expects),
            // keep it as the segment baseline, and deliver the
            // CLEANED text — the surface's guard baseline
            // (lastFinalText) and the editor content are then
            // this exact string by construction. (The central
            // listener in ModeSpeechEngine re-runs the same
            // deterministic passes on it; they are idempotent.)
            val cleanedDraft = LexiconCorrector.correct(
                appContext, PersianTextCleaner.clean(segRewritten)
            )
            baselineDraft = cleanedDraft
            // The tinyasr final is delivered FIRST — it is the
            // visible fallback text, committed by the surface.
            target?.onFinalResult(cleanedDraft)
            val samples = takeBuffer()
            if (target == null || samples.size < 1600) {
                ErrLog.log(
                    appContext, "hybrid",
                    "hybrid: tinyasrChars=${cleanedDraft.length} shenavaChars=0 replaced=0"
                )
                return
            }
            val seq = sessionSeq.get()
            target.onHybridProcessingChanged(true)
            try {
                worker.execute {
                    var replaced = 0
                    var shenavaChars = 0
                    var beforePss = -1
                    var afterPss = -1
                    try {
                        // v0.9.10 memory diet: the Shenava
                        // OfflineRecognizer does NOT exist yet at
                        // this point — PackTranscribers creates it
                        // inside the transcribe call (finalise time)
                        // and releases it before returning. During
                        // recording only tinyasr was resident.
                        beforePss = ExitInfo.pssMb(appContext)
                        val raw = PackTranscribers.transcribe(
                            appContext, Packs.byId(Packs.ID_SHENAVA), samples
                        )
                        afterPss = ExitInfo.pssMb(appContext)
                        if (!raw.isNullOrBlank()) {
                            // v0.9.9: lexicon pass on the Shenava
                            // replacement too (same pipeline as a
                            // normal offline final).
                            val cleaned = LexiconCorrector.correct(
                                appContext, PersianTextCleaner.clean(raw)
                            )
                            shenavaChars = cleaned.length
                            if (cleaned.isNotEmpty() &&
                                seq == sessionSeq.get() && !replaceInvalidated
                            ) {
                                target.onSegmentReplacement(cleaned)
                                replaced = 1
                            }
                        }
                    } catch (e: Exception) {
                        ErrLog.log(appContext, "hybrid", "hybrid pass: ${e.message}")
                    } finally {
                        ErrLog.log(
                            appContext, "hybrid",
                            "hybrid: tinyasrChars=${cleanedDraft.length} " +
                                "shenavaChars=$shenavaChars replaced=$replaced"
                        )
                        if (beforePss >= 0) {
                            ErrLog.log(
                                appContext, "mem",
                                "mem hybrid: beforeShenavaPass PSS=${beforePss}MB " +
                                    "afterRelease PSS=${afterPss}MB"
                            )
                        }
                        target.onHybridProcessingChanged(false)
                    }
                }
            } catch (e: Exception) { // worker shut down (released)
                // v0.9.17 (ج): log the dropped replacement on
                // EVERY finalisation path, not just enter-finalise.
                ErrLog.log(
                    appContext, "hybrid",
                    "hybrid-guard: delivered=0 reason=workerReleased"
                )
                target.onHybridProcessingChanged(false)
            }
        }
    }

    override fun startListening(listener: SpeechEngine.Listener, english: Boolean) {
        outer = listener
        replaceInvalidated = false
        baselineDraft = ""
        sessionSeq.incrementAndGet()
        segEpoch++
        resetSegments()
        clearBuffer()
        tiny.chunkTap = tap
        tiny.segmentTap = segTap
        tiny.startListening(tinyListener, english)
    }

    override fun stopListening() {
        tiny.stopListening()
    }

    /**
     * Mid-session user edit: the tinyasr segment restarts as usual,
     * and the recorded audio for the discarded segment is dropped
     * too — the Shenava final must only cover post-edit speech.
     * An edit after the final invalidates the pending replacement.
     */
    override fun restartSegment() {
        replaceInvalidated = true
        // v0.9.17: pending segment passes belong to the
        // discarded pre-edit text — invalidate + reset.
        segEpoch++
        resetSegments()
        clearBuffer()
        tiny.restartSegment()
    }

    override fun release() {
        sessionSeq.incrementAndGet()
        segEpoch++
        tiny.chunkTap = null
        tiny.segmentTap = null
        runCatching { tiny.release() }
        // v0.9.10 belt-and-braces: nothing Shenava-related may stay
        // cached after this engine dies (offline recognizers are
        // per-call now, so this is a cheap no-op safety net).
        runCatching { PackTranscribers.closePack(Packs.ID_SHENAVA) }
        worker.shutdown()
    }

    private companion object {
        const val MAX_SAMPLES = 16000 * 180 // same 180 s cap as AudioBufferRecorder
    }
}
