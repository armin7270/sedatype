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
 * [RecordedBufferEngine] — since v0.8 that means the whisper.cpp
 * packs only; the sherpa/Vosk packs stream live through the shared
 * recognizer/model accessors below instead.
 *
 * Recognizers / contexts / models are cached per pack (model loading
 * is the expensive part); transcription itself is sequential.
 *
 * v0.9.10 MEMORY DIET: OfflineRecognizers are the exception — they
 * are created per [transcribe] call and released immediately after.
 * The old singleton cache retained the Shenava recognizer (131 MB
 * encoder + its ONNX Runtime arena, which only ever grows to the
 * longest utterance's high-water mark) for the WHOLE process life:
 * Armin's 0.9.9 log shows PSS creeping 117 → 248 → 505 MB across
 * sessions even though releaseEngines() ran after every session —
 * the hybrid engine never called [closePack], so nothing ever
 * evicted it. The remaining caches (online recognizer, whisper
 * ctx, Vosk model) are released via [closePack] at session end.
 */
object PackTranscribers {

    private val sherpaOnlineCache = HashMap<String, OnlineRecognizer>()
    private val whisperCtxCache = HashMap<String, Long>()
    private var voskModel: org.vosk.Model? = null
    private var voskModelPath: String? = null

    /** Transcribe [samples] with the given pack. tinyasr-family packs are NOT handled here. */
    @Synchronized
    fun transcribe(
        context: Context, def: PackDef, samples: FloatArray,
        whisper: Boolean = false,
        // v0.9.33: intra-op threads for the offline pass.
        // 0 = default (4 — the big-core count of Armin's
        // Dimensity 920; the hybrid segment pass asks for 3
        // because tinyasr is still decoding live beside it).
        threads: Int = 0
    ): String? {
        val appContext = context.applicationContext
        return runCatching {
            when (def.kind) {
                PackKind.SHERPA_OFFLINE ->
                    sherpaOffline(appContext, def, samples, whisper, threads)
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
        // OfflineRecognizers are no longer cached (v0.9.10) — there
        // is nothing to release for them here.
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

    /**
     * Shared ONLINE recognizer for a sherpa pack (v0.8): the live
     * streaming engines drive it directly, so it is created once and
     * cached exactly like the buffer path did. [closePack] releases
     * it; the next call recreates it. Returns null on load failure.
     */
    @Synchronized
    fun sherpaOnlineRecognizer(context: Context, def: PackDef): OnlineRecognizer? {
        // v0.9.6 defense-in-depth: OFFLINE models (Shenava) must
        // never reach OnlineRecognizer — the native layer aborts on
        // a full-context encoder and kills the process.
        if (def.kind == PackKind.SHERPA_OFFLINE) {
            ErrLog.log(context, "engine", "رد ساخت OnlineRecognizer برای مدل آفلاین ${def.id}")
            return null
        }
        sherpaOnlineCache[def.id]?.let { return it }
        val appContext = context.applicationContext
        return runCatching {
            val dir = Packs.dir(appContext, def)
            val config = OnlineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = File(dir, "encoder.int8.onnx").absolutePath,
                        decoder = File(dir, "decoder.int8.onnx").absolutePath,
                        joiner = File(dir, "joiner.int8.onnx").absolutePath
                    ),
                    tokens = File(dir, "tokens.txt").absolutePath,
                    // v0.9.33: 2 → 4 threads (big cores). The
                    // Nemotron encoder is 658 MB int8 — CPU EP
                    // per the quantized-model guidance, same
                    // reasoning as the offline pass below.
                    numThreads = 4,
                    debug = false,
                    provider = "cpu",
                    modelType = "nemo_transducer"
                ),
                decodingMethod = "greedy_search",
                enableEndpoint = true
            )
            OnlineRecognizer(null, config).also {
                sherpaOnlineCache[def.id] = it
                ErrLog.log(
                    appContext, "accel",
                    "accel: pack=${def.id} provider=cpu threads=4 (online)"
                )
                ErrLog.log(appContext, "engine", "بارگذاری مدل sherpa-online: ${def.id}")
                ExitInfo.logMemory(appContext, "بعد از بارگذاری ${def.id}")
            }
        }.getOrNull()
    }

    /** Shared Vosk model (v0.8), cached like the buffer path had it. */
    @Synchronized
    fun voskModel(context: Context): org.vosk.Model? {
        val appContext = context.applicationContext
        val path = Packs.voskModelDir(appContext).absolutePath
        if (voskModel != null && voskModelPath == path) return voskModel
        return runCatching {
            runCatching { voskModel?.close() }
            org.vosk.Model(path).also {
                voskModel = it
                voskModelPath = path
                ErrLog.log(appContext, "engine", "بارگذاری مدل vosk")
                ExitInfo.logMemory(appContext, "بعد از بارگذاری vosk")
            }
        }.getOrNull()
    }

    // ------------------------------------------------------------ sherpa-onnx

    private fun sherpaOffline(
        context: Context, def: PackDef, samples: FloatArray,
        whisper: Boolean = false,
        threads: Int = 0
    ): String {
        // v0.9.6: validate exact file sizes BEFORE the native call,
        // and record any native-load failure as a broken pack so the
        // engine layer can fall back to tinyasr next session.
        if (!Packs.strictReady(context, def)) {
            if (def.id == Packs.ID_SHENAVA) SpeechSettings.setShenavaBroken(context, true)
            ErrLog.log(context, "engine", "حجم فایل‌های ${def.id} دقیق نیست — بارگذاری نشد")
            return ""
        }
        // v0.9.10: created HERE, at finalise time only (this whole
        // path runs after recording stops), and released in the
        // finally below — never cached across calls.
        //
        // v0.9.33 hardware-acceleration verdict for this pass,
        // with evidence: provider stays "cpu" DELIBERATELY.
        //  - The Shenava set is int8-quantized; ONNX Runtime's
        //    own mobile guidance is "if the model is quantized,
        //    start with the CPU execution provider" — XNNPACK
        //    mainly accelerates FP32/FP16 graphs and would at
        //    best partition around the QLinear nodes.
        //  - NNAPI would pay its graph-compilation cost on
        //    EVERY call here, because the recognizer is created
        //    per pass (v0.9.10 memory diet) and the encoder
        //    shape changes with utterance length; on a
        //    MediaTek/HyperOS NNAPI driver a native abort is
        //    also uncatchable (the v0.9.6 process-kill lesson).
        // What DOES use the device hardware safely: intra-op
        // threads across the big cores (2 → 4 final / 3 segment,
        // whisper already 4). loadMs/decodeMs/rtf are logged
        // per pass so the next device log carries the numbers
        // any future provider experiment must beat.
        val numThreads = if (threads > 0) threads else 4
        val loadStart = android.os.SystemClock.elapsedRealtime()
        val recognizer = try {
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
                    // v0.9.28 «حالت نجوا»: whisper segments get
                    // the accurate decode — modified beam search
                    // (maxActivePaths 8) instead of greedy.
                    // Slight slowness on quiet segments is
                    // accepted for accuracy.
                    // v0.9.33: threads 2 → 4 (3 for the hybrid
                    // segment pass beside live tinyasr) — the
                    // encoder is the cost and it parallelises
                    // across the Dimensity 920's 4×A78 cores.
                    numThreads = numThreads,
                    debug = false,
                    provider = "cpu",
                    modelType = "nemo_transducer"
                ),
                decodingMethod = if (whisper) {
                    "modified_beam_search"
                } else {
                    "greedy_search"
                },
                maxActivePaths = if (whisper) 8 else 4
            )
            OfflineRecognizer(null, config)
        } catch (e: Throwable) {
            if (def.id == Packs.ID_SHENAVA) SpeechSettings.setShenavaBroken(context, true)
            ErrLog.log(context, "engine", "بارگذاری مدل ${def.id} ناموفق: ${e.message}")
            throw e
        }
        if (def.id == Packs.ID_SHENAVA) SpeechSettings.setShenavaBroken(context, false)
        val loadMs = android.os.SystemClock.elapsedRealtime() - loadStart
        ErrLog.log(context, "engine", "بارگذاری مدل sherpa-offline: ${def.id}")
        ExitInfo.logMemory(context, "بعد از بارگذاری ${def.id}")
        try {
            val decodeStart = android.os.SystemClock.elapsedRealtime()
            val stream = recognizer.createStream()
            try {
                stream.acceptWaveform(samples, 16000)
                recognizer.decode(stream)
                val text = recognizer.getResult(stream).text
                // v0.9.33: per-pass timing evidence — provider,
                // threads, model-load vs decode split and RTF,
                // so speed claims are numbers, not vibes.
                val decodeMs =
                    android.os.SystemClock.elapsedRealtime() - decodeStart
                val audioMs = samples.size * 1000L / 16000L
                ErrLog.log(
                    context, "accel",
                    "accel: pack=${def.id} provider=cpu " +
                        "threads=$numThreads loadMs=$loadMs " +
                        "decodeMs=$decodeMs audioMs=$audioMs " +
                        "rtf=${if (audioMs > 0) {
                            String.format(
                                java.util.Locale.US, "%.2f",
                                (loadMs + decodeMs).toDouble() / audioMs
                            )
                        } else "n/a"}"
                )
                return text
            } finally {
                stream.release()
            }
        } finally {
            runCatching { recognizer.release() }
        }
    }

    private fun sherpaOnline(context: Context, def: PackDef, samples: FloatArray): String {
        val recognizer = sherpaOnlineRecognizer(context, def) ?: return ""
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
        val model = voskModel(context) ?: return null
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
