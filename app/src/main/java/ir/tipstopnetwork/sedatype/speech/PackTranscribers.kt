package ir.tipstopnetwork.sedatype.speech

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import org.json.JSONObject
import java.io.File

/**
 * Buffer-based transcription for the non-tinyasr packs (v0.4).
 *
 * Each function takes the FULL recorded utterance (16 kHz mono float
 * PCM) and returns the final text, or null/empty on failure. Used by
 * [RecordedBufferEngine] (single-pack mode) and by the ensemble path,
 * which feeds the same buffer to every downloaded pack.
 *
 * Recognizers / contexts / models are cached per pack (model loading
 * is the expensive part); transcription itself is sequential.
 */
object PackTranscribers {

    private val sherpaOfflineCache = HashMap<String, OfflineRecognizer>()
    private val sherpaOnlineCache = HashMap<String, OnlineRecognizer>()
    private val whisperCtxCache = HashMap<String, Long>()
    private var voskModel: org.vosk.Model? = null
    private var voskModelPath: String? = null

    /** Transcribe [samples] with the given pack. tinyasr-family packs are NOT handled here. */
    @Synchronized
    fun transcribe(context: Context, def: PackDef, samples: FloatArray): String? {
        val appContext = context.applicationContext
        return runCatching {
            when (def.kind) {
                PackKind.SHERPA_OFFLINE -> sherpaOffline(appContext, def, samples)
                PackKind.SHERPA_ONLINE -> sherpaOnline(appContext, def, samples)
                PackKind.WHISPER -> whisper(appContext, def, samples)
                PackKind.VOSK -> vosk(appContext, samples)
                else -> null
            }
        }.getOrNull()?.trim()?.ifEmpty { null }
    }

    /**
     * Release and forget the cached native handles of one pack
     * (v0.4.1 close ordering). Called from an engine's worker AFTER
     * its queued work has drained; @Synchronized with [transcribe],
     * so a handle is never closed mid-transcription. The pack is
     * transparently recreated on its next use.
     */
    @Synchronized
    fun closePack(packId: String) {
        runCatching { sherpaOfflineCache.remove(packId)?.release() }
        runCatching { sherpaOnlineCache.remove(packId)?.release() }
        val wKeys = whisperCtxCache.keys.filter { it.contains("/packs/$packId/") }
        for (k in wKeys) {
            val ctx = whisperCtxCache.remove(k) ?: 0L
            if (ctx != 0L) runCatching { WhisperNative.nativeFree(ctx) }
        }
        if (packId == Packs.ID_VOSK) {
            runCatching { voskModel?.close() }
            voskModel = null
            voskModelPath = null
        }
    }

    @Synchronized
    fun closeAll() {
        for (def in Packs.ALL) closePack(def.id)
    }

    // ------------------------------------------------------------ sherpa-onnx

    private fun sherpaOffline(context: Context, def: PackDef, samples: FloatArray): String {
        val firstLoad = !sherpaOfflineCache.containsKey(def.id)
        val recognizer = sherpaOfflineCache.getOrPut(def.id) {
            val dir = Packs.dir(context, def)
            val config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(
                        encoder = File(dir, "encoder.int8.onnx").absolutePath,
                        decoder = File(dir, "decoder.int8.onnx").absolutePath,
                        joiner = File(dir, "joiner.int8.onnx").absolutePath
                    ),
                    tokens = File(dir, "tokens.txt").absolutePath,
                    numThreads = 2,
                    debug = false,
                    modelType = "nemo_transducer"
                ),
                decodingMethod = "greedy_search"
            )
            OfflineRecognizer(null, config)
        }
        if (firstLoad) {
            ErrLog.log(context, "engine", "بارگذاری مدل sherpa-offline: ${def.id}")
            ExitInfo.logMemory(context, "بعد از بارگذاری ${def.id}")
        }
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(samples, 16000)
            recognizer.decode(stream)
            return recognizer.getResult(stream).text
        } finally {
            stream.release()
        }
    }

    private fun sherpaOnline(context: Context, def: PackDef, samples: FloatArray): String {
        val firstLoad = !sherpaOnlineCache.containsKey(def.id)
        val recognizer = sherpaOnlineCache.getOrPut(def.id) {
            val dir = Packs.dir(context, def)
            val config = OnlineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = File(dir, "encoder.int8.onnx").absolutePath,
                        decoder = File(dir, "decoder.int8.onnx").absolutePath,
                        joiner = File(dir, "joiner.int8.onnx").absolutePath
                    ),
                    tokens = File(dir, "tokens.txt").absolutePath,
                    numThreads = 2,
                    debug = false,
                    modelType = "nemo_transducer"
                ),
                decodingMethod = "greedy_search",
                enableEndpoint = true
            )
            OnlineRecognizer(null, config)
        }
        if (firstLoad) {
            ErrLog.log(context, "engine", "بارگذاری مدل sherpa-online: ${def.id}")
            ExitInfo.logMemory(context, "بعد از بارگذاری ${def.id}")
        }
        val stream = recognizer.createStream()
        try {
            // Feed the recorded buffer in ~0.5 s chunks, then finalize.
            var offset = 0
            val chunk = 8000
            while (offset < samples.size) {
                val len = minOf(chunk, samples.size - offset)
                stream.acceptWaveform(samples.copyOfRange(offset, offset + len), 16000)
                while (recognizer.isReady(stream)) recognizer.decode(stream)
                offset += len
            }
            stream.inputFinished()
            while (recognizer.isReady(stream)) recognizer.decode(stream)
            return recognizer.getResult(stream).text
        } finally {
            stream.release()
        }
    }

    // ------------------------------------------------------------ whisper.cpp

    private fun whisper(context: Context, def: PackDef, samples: FloatArray): String? {
        val modelFile = Packs.file(context, def, def.files[0].rel)
        val key = modelFile.absolutePath
        var ctx = whisperCtxCache[key] ?: 0L
        if (ctx == 0L) {
            ctx = WhisperNative.nativeInit(key)
            if (ctx == 0L) return null
            whisperCtxCache[key] = ctx
            ErrLog.log(context, "engine", "بارگذاری مدل whisper: ${def.id}")
            ExitInfo.logMemory(context, "بعد از بارگذاری ${def.id}")
        }
        // whisper's window is 30 s; longer utterances are chunked at
        // fixed 30 s boundaries (silence-exact chunking is a future
        // refinement — dictation bursts are normally far shorter).
        if (samples.size <= 30 * 16000) {
            return WhisperNative.nativeTranscribe(ctx, samples)
        }
        val parts = ArrayList<String>()
        var offset = 0
        while (offset < samples.size) {
            val len = minOf(30 * 16000, samples.size - offset)
            val text = WhisperNative.nativeTranscribe(
                ctx, samples.copyOfRange(offset, offset + len)
            )
            if (!text.isNullOrBlank()) parts.add(text.trim())
            offset += len
        }
        return parts.joinToString(" ").ifEmpty { null }
    }

    // ------------------------------------------------------------ Vosk

    private fun vosk(context: Context, samples: FloatArray): String? {
        val dir = Packs.voskModelDir(context)
        val path = dir.absolutePath
        if (voskModel == null || voskModelPath != path) {
            runCatching { voskModel?.close() }
            voskModel = org.vosk.Model(path)
            voskModelPath = path
            ErrLog.log(context, "engine", "بارگذاری مدل vosk")
            ExitInfo.logMemory(context, "بعد از بارگذاری vosk")
        }
        val model = voskModel ?: return null
        val recognizer = org.vosk.Recognizer(model, 16000.0f)
        try {
            // Vosk's Java API consumes little-endian PCM bytes.
            val bytes = ByteArray(samples.size * 2)
            for (i in samples.indices) {
                val v = (samples[i] * 32767.0f).toInt().coerceIn(-32768, 32767)
                bytes[i * 2] = (v and 0xFF).toByte()
                bytes[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
            }
            var offset = 0
            val chunk = 8000 * 2
            while (offset < bytes.size) {
                val len = minOf(chunk, bytes.size - offset)
                recognizer.acceptWaveForm(bytes.copyOfRange(offset, offset + len), len)
                offset += len
            }
            // A short silence tail flushes the final segment.
            recognizer.acceptWaveForm(ByteArray(16000), 16000)
            val json = recognizer.getFinalResult()
            return JSONObject(json).optString("text").takeIf { it.isNotEmpty() }
        } finally {
            recognizer.close()
        }
    }
}
