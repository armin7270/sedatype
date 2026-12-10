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

    override val state: SpeechEngine.State get() = tiny.state
    override val lastError: String? get() = tiny.lastError

    override fun isModelDownloaded(): Boolean =
        Packs.isReady(appContext, Packs.byId(Packs.ID_SHENAVA)) &&
            tiny.isModelDownloaded()

    private val tap: (FloatArray, Int) -> Unit = { samples, count ->
        synchronized(chunks) {
            if (bufferedSamples < MAX_SAMPLES) {
                chunks.add(if (count == samples.size) samples else samples.copyOf(count))
                bufferedSamples += count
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
            outer?.onPartialResult(text)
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
            // v0.9.14 (FIX A): clean the draft FIRST (same
            // cleaner + lexicon pipeline the surface expects),
            // keep it as the segment baseline, and deliver the
            // CLEANED text — the surface's guard baseline
            // (lastFinalText) and the editor content are then
            // this exact string by construction. (The central
            // listener in ModeSpeechEngine re-runs the same
            // deterministic passes on it; they are idempotent.)
            val cleanedDraft = LexiconCorrector.correct(
                appContext, PersianTextCleaner.clean(text)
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
                target.onHybridProcessingChanged(false)
            }
        }
    }

    override fun startListening(listener: SpeechEngine.Listener, english: Boolean) {
        outer = listener
        replaceInvalidated = false
        baselineDraft = ""
        sessionSeq.incrementAndGet()
        clearBuffer()
        tiny.chunkTap = tap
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
        clearBuffer()
        tiny.restartSegment()
    }

    override fun release() {
        sessionSeq.incrementAndGet()
        tiny.chunkTap = null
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
