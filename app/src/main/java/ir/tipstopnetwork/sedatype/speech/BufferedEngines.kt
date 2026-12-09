package ir.tipstopnetwork.sedatype.speech

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Recording front-end shared by the buffer-based engines (v0.4).
 * Records 16 kHz mono PCM into memory (little-endian shorts); the
 * caller converts to a FloatArray when recording stops. Dictation
 * bursts are short, so an in-memory buffer is fine (hard cap 180 s).
 */
class AudioBufferRecorder {

    private val recording = AtomicBoolean(false)
    @Volatile private var recorder: AudioRecord? = null

    fun stop() {
        recording.set(false)
    }

    /** Blocking record loop; returns the captured samples. */
    @SuppressLint("MissingPermission") // caller checks RECORD_AUDIO first
    fun record(): FloatArray {
        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return FloatArray(0)
        val rec = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            sampleRate, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuf * 4, sampleRate * 2)
        )
        recorder = rec
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return FloatArray(0)
        }
        val pcm = ByteArrayOutputStream()
        val buf = ShortArray(1600)
        // 180 s hard cap, ENFORCED by the loop condition below: at
        // the cap the loop exits cleanly and the caller transcribes
        // whatever was captured (verified v0.4.1).
        val maxSamples = sampleRate * 180
        var total = 0
        recording.set(true)
        try {
            rec.startRecording()
            while (recording.get() && total < maxSamples) {
                val read = rec.read(buf, 0, buf.size)
                if (read > 0) {
                    for (i in 0 until read) {
                        val v = buf[i].toInt()
                        pcm.write(v and 0xFF)
                        pcm.write((v shr 8) and 0xFF)
                    }
                    total += read
                } else if (read < 0) {
                    break
                }
            }
        } finally {
            try { rec.stop() } catch (_: Exception) {}
            rec.release()
            recorder = null
            recording.set(false)
        }
        val bytes = pcm.toByteArray()
        val out = FloatArray(bytes.size / 2)
        for (i in out.indices) {
            val v = (bytes[i * 2].toInt() and 0xFF) or (bytes[i * 2 + 1].toInt() shl 8)
            out[i] = v.toShort() / 32768.0f
        }
        return out
    }
}

/** Base class: record → transcribe buffer on a worker → final result. */
abstract class BufferSpeechEngine(context: Context) : SpeechEngine {

    protected val appContext: Context = context.applicationContext
    protected val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "SedaType-BufASR") }

    @Volatile override var state: SpeechEngine.State = SpeechEngine.State.READY
        protected set
    @Volatile override var lastError: String? = null
        protected set

    @Volatile protected var listener: SpeechEngine.Listener? = null
    protected val recorder = AudioBufferRecorder()
    @Volatile private var sessionActive = false

    protected abstract fun transcribe(samples: FloatArray): String?
    protected open fun readyCheck(): String? = null // returns error if not usable

    override fun startListening(listener: SpeechEngine.Listener) {
        this.listener = listener
        val err = readyCheck()
        if (err != null) {
            state = SpeechEngine.State.ERROR
            listener.onStateChanged(state)
            listener.onError(err)
            return
        }
        if (sessionActive) return
        if (!EngineSessionGuard.tryAcquire()) {
            state = SpeechEngine.State.ERROR
            listener.onStateChanged(state)
            listener.onError(EngineSessionGuard.BUSY_MESSAGE)
            return
        }
        sessionActive = true
        try {
            worker.execute {
            try {
                state = SpeechEngine.State.LISTENING
                listener.onStateChanged(state)
                val samples = recorder.record()
                if (samples.size < 1600) { // < 0.1 s: treat as no speech
                    state = SpeechEngine.State.READY
                    listener.onStateChanged(state)
                    listener.onError("صدایی تشخیص داده نشد — دوباره تلاش کنید")
                } else {
                    onProcessingStart(listener)
                    val text = transcribe(samples)?.trim().orEmpty()
                    state = SpeechEngine.State.READY
                    listener.onStateChanged(state)
                    if (text.isEmpty()) {
                        listener.onError("صدایی تشخیص داده نشد — دوباره تلاش کنید")
                    } else {
                        listener.onFinalResult(text)
                    }
                }
            } catch (e: SecurityException) {
                fail("مجوز میکروفون داده نشده است")
            } catch (e: Exception) {
                fail(e.message ?: "خطای موتور گفتار")
            } finally {
                sessionActive = false
                EngineSessionGuard.release()
            }
            }
        } catch (e: Exception) { // worker already shut down (released)
            sessionActive = false
            EngineSessionGuard.release()
        }
    }

    protected open fun onProcessingStart(listener: SpeechEngine.Listener) {}

    /** Runs on the worker AFTER all queued session work has drained. */
    protected open fun onWorkerDrained() {}

    protected fun fail(message: String) {
        lastError = message
        state = SpeechEngine.State.ERROR
        listener?.onStateChanged(state)
        listener?.onError(message)
    }

    override fun stopListening() {
        recorder.stop()
    }

    override fun release() {
        recorder.stop()
        // Close ordering (v0.4.1): stop flag first, then the drain
        // hook runs ON the worker after in-flight transcription
        // finishes — native handles are closed there, never from the
        // caller's thread while a session might still use them.
        runCatching { worker.execute { runCatching { onWorkerDrained() } } }
        worker.shutdown()
    }
}

/** Single-pack engine for the sherpa-onnx / whisper.cpp / Vosk packs. */
class RecordedBufferEngine(context: Context, private val packId: String) :
    BufferSpeechEngine(context) {

    override fun isModelDownloaded(): Boolean =
        Packs.isReady(appContext, Packs.byId(packId))

    override fun readyCheck(): String? =
        if (isModelDownloaded()) null else "پکیج این موتور دانلود نشده است"

    override fun transcribe(samples: FloatArray): String? =
        PackTranscribers.transcribe(appContext, Packs.byId(packId), samples)

    override fun onWorkerDrained() {
        PackTranscribers.closePack(packId)
    }
}

/**
 * Ensemble engine (ROVER): records once, runs EVERY downloaded pack
 * over the same buffer sequentially (safer for RAM with the big
 * models), then votes with [RoverCombiner]. Engines that fail or
 * return empty are excluded; a single surviving hypothesis is used
 * as-is; none → the standard "no speech" error.
 */
class EnsembleEngine(
    context: Context,
    private val tiny: TinyAsrSpeechEngine
) : BufferSpeechEngine(context) {

    override fun isModelDownloaded(): Boolean =
        Packs.readyPacks(appContext).size >= 2

    override fun readyCheck(): String? =
        if (isModelDownloaded()) null
        else "برای حالت ترکیبی حداقل ۲ پک لازم است"

    override fun onProcessingStart(listener: SpeechEngine.Listener) {
        val n = Packs.readyPacks(appContext).size
        listener.onPartialResult("⏳ در حال ترکیب $n موتور…")
    }

    override fun transcribe(samples: FloatArray): String? {
        val ready = Packs.readyPacks(appContext)
            .sortedBy { Packs.PRIORITY.indexOf(it.id) }
        val hypotheses = LinkedHashMap<String, String>()
        for (def in ready) {
            val text = when (def.kind) {
                PackKind.TINYASR_STOCK ->
                    tiny.transcribeBuffer(samples, lombalo = false)
                PackKind.TINYASR_LOMBALO ->
                    tiny.transcribeBuffer(samples, lombalo = true)
                else -> PackTranscribers.transcribe(appContext, def, samples)
            }
            if (!text.isNullOrBlank()) hypotheses[def.id] = text
        }
        if (hypotheses.isEmpty()) return null
        if (hypotheses.size == 1) return hypotheses.values.first()
        return RoverCombiner.combine(hypotheses).ifEmpty { null }
    }

    override fun onWorkerDrained() {
        PackTranscribers.closeAll()
    }
}
