package ir.tipstopnetwork.sedatype.speech

/**
 * Clean seam between the keyboard UI and the (future) offline speech engine.
 *
 * Planned implementation (v0.2): Telegram's **tinyasr** (GPL-3.0) with the
 * `en-fa` model (~28.7 MB, FA WER 5.87% on FLEURS). Because tinyasr is
 * GPL-3.0, its code/model integration must stay isolated behind this
 * interface so the licensing boundary is obvious in the source tree.
 *
 * v0.1 ships only [PlaceholderSpeechEngine]: it never records audio and
 * never pretends to recognize speech.
 */
interface SpeechEngine {

    enum class State {
        /** Model not downloaded yet (expected state throughout v0.1). */
        MODEL_MISSING,

        /** Model present on device, engine ready to listen. */
        READY,

        /** Actively capturing + decoding audio. */
        LISTENING,

        /** Engine failed to initialize; [SpeechEngine.lastError] has detail. */
        ERROR
    }

    val state: State
    val lastError: String?

    /** True once the Persian offline model (~29 MB) is present on device. */
    fun isModelDownloaded(): Boolean

    /**
     * Start listening. Implementations must deliver partial/final results
     * through [listener]. The placeholder implementation does nothing and
     * reports [State.MODEL_MISSING].
     */
    fun startListening(listener: Listener)

    fun stopListening()

    interface Listener {
        fun onPartialResult(text: String)
        fun onFinalResult(text: String)
        fun onError(message: String)
        fun onStateChanged(state: State)
    }
}

/** v0.1 placeholder — honest "not ready yet", no fake recognition. */
class PlaceholderSpeechEngine : SpeechEngine {

    override val state: SpeechEngine.State = SpeechEngine.State.MODEL_MISSING
    override val lastError: String? = null

    override fun isModelDownloaded(): Boolean = false

    override fun startListening(listener: SpeechEngine.Listener) {
        // No audio is captured in v0.1. Report the real state so the UI can
        // show its "به‌زودی" (coming soon) message instead of faking a result.
        listener.onStateChanged(SpeechEngine.State.MODEL_MISSING)
    }

    override fun stopListening() {
        // Nothing to stop.
    }
}
