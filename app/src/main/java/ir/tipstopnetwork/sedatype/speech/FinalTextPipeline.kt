package ir.tipstopnetwork.sedatype.speech

import android.content.Context
import ir.tipstopnetwork.sedatype.ime.KbSettings

/**
 * The single final-text pipeline for offline dictation
 * (v0.9.19). Every offline final — tinyasr-only, buffered
 * Shenava, and the hybrid's segment + whole-session Shenava
 * passes — is produced through here so the stages can never
 * drift apart between call sites:
 *
 *   ASR text
 *     → [PersianTextCleaner.clean]   (normalization, deterministic
 *                                     ZWNJ rules, end punctuation)
 *     → [NeuralTextPasses.applyZwnj] (PerSpaCor neural space/ZWNJ,
 *                                     optional downloadable pack;
 *                                     no-op when absent)
 *     → [PersianTextCleaner.clean]   (re-glue: undo any spacing
 *                                     damage around punctuation —
 *                                     the cleaner is idempotent)
 *     → [LexiconCorrector.correct]   (personal pairs → form fix →
 *                                     confusion → typo, all behind
 *                                     the v0.9.18 protection guards)
 *     → [NeuralTextPasses.applyPunctuation] (reserved slot;
 *                                     PersianPunc is gated, no-op)
 *
 * When the neural pack is not downloaded, stages 2/5 return
 * their input and stage 3 is skipped, so the result is byte-for-
 * byte the v0.9.18 pipeline.
 */
object FinalTextPipeline {

    /** Full pipeline from a raw ASR transcript. */
    fun process(context: Context, raw: String): String =
        processFromCleaned(context, PersianTextCleaner.clean(raw))

    /** Pipeline from already-cleaned text (the central listener
     *  cleans first so it can log the punctuation stats). */
    fun processFromCleaned(context: Context, cleaned: String): String {
        // The neural protection spans consult the lexicon; make
        // sure its bounded load has run before the neural stage,
        // not just inside correct() afterwards.
        LexiconCorrector.ensureLoaded(context)
        val neural = NeuralTextPasses.applyZwnj(context, cleaned)
        val reglued = if (neural != cleaned) {
            PersianTextCleaner.clean(neural)
        } else {
            cleaned
        }
        // v0.9.25 «تصحیح املایی گفتار» switch: OFF keeps the
        // raw ASR wording untouched (precision escape hatch).
        val lexed = if (KbSettings.isSpeechCorrectEnabled(context)) {
            LexiconCorrector.correct(context, reglued)
        } else {
            reglued
        }
        return NeuralTextPasses.applyPunctuation(context, lexed)
    }
}
