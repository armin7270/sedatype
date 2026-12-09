package ir.tipstopnetwork.sedatype.speech

import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

/**
 * On-device storage + download of the offline Persian language pack.
 *
 * The pack is tinyasr's official public `en-fa` model (Persian + English,
 * Zipformer2, GPL-3.0-or-later), downloaded from the tinyasr GitHub repo:
 *   en-fa.tzf.gz        30,111,631 bytes (28.7 MiB) -> en-fa.tzf
 *   silero_vad.onnx.gz   1,936,861 bytes            -> silero_vad.onnx
 * Both live in app-private storage: filesDir/models/.
 */
object ModelStore {

    const val MODEL_ID = "en-fa"
    const val MODEL_GZ_URL =
        "https://raw.githubusercontent.com/dkaraush/tinyasr/main/models/en-fa.tzf.gz"
    const val MODEL_GZ_BYTES = 30_111_631L
    const val VAD_GZ_URL =
        "https://raw.githubusercontent.com/dkaraush/tinyasr/main/models/silero_vad.onnx.gz"

    fun modelsDir(context: Context): File =
        File(context.filesDir, "models").apply { if (!exists()) mkdirs() }

    fun modelFile(context: Context): File = File(modelsDir(context), "$MODEL_ID.tzf")

    fun lombaloFile(context: Context): File = File(modelsDir(context), "lombalo.tzf")

    fun isLombaloDownloaded(context: Context): Boolean {
        val f = lombaloFile(context)
        return f.exists() && f.length() > 20_000_000L
    }

    /** The pack the engine should load, per the Settings choice. */
    fun activeModelFile(context: Context): File =
        if (SpeechSettings.getFaModel(context) == SpeechSettings.FA_MODEL_LOMBALO &&
            isLombaloDownloaded(context)
        ) lombaloFile(context) else modelFile(context)

    fun vadFile(context: Context): File = File(modelsDir(context), "silero_vad.onnx")

    fun isDownloaded(context: Context): Boolean {
        val m = modelFile(context)
        val v = vadFile(context)
        return m.exists() && m.length() > 1_000_000L &&
            v.exists() && v.length() > 500_000L
    }

    fun downloadedSize(context: Context): Long =
        if (modelFile(context).exists()) modelFile(context).length() else 0L

    fun delete(context: Context) {
        modelFile(context).delete()
        vadFile(context).delete()
    }

    /**
     * Blocking download + extract. Call from a background thread.
     * Progress: 0-5 VAD, 5-85 model download, 85-100 extraction.
     * Verifies the extracted model: >20 MB and starts with the TZF magic.
     */
    fun download(context: Context, onProgress: (Int) -> Unit): Result<File> {
        val dir = modelsDir(context)
        val gzTmp = File(dir, "$MODEL_ID.tzf.gz.tmp")
        val rawTmp = File(dir, "$MODEL_ID.tzf.tmp")
        val vadGzTmp = File(dir, "silero_vad.onnx.gz.tmp")
        val vadTmp = File(dir, "silero_vad.onnx.tmp")
        return try {
            // 1) VAD (small, needed by tinyasr_load).
            onProgress(1)
            downloadToFile(VAD_GZ_URL, vadGzTmp, onFraction = null)
            gunzip(vadGzTmp, vadTmp)
            vadGzTmp.delete()
            replace(vadTmp, vadFile(context))
            onProgress(5)

            // 2) The Persian pack itself.
            downloadToFile(MODEL_GZ_URL, gzTmp) { frac ->
                onProgress(5 + (frac * 80).toInt())
            }
            onProgress(88)

            // 3) Extract + verify.
            gunzip(gzTmp, rawTmp)
            gzTmp.delete()
            val size = rawTmp.length()
            if (size < 20_000_000L) {
                throw IOException("مدل ناقص دانلود شد ($size بایت)")
            }
            FileInputStream(rawTmp).use { fis ->
                val magic = ByteArray(3)
                if (fis.read(magic) != 3 || magic[0] != 'T'.code.toByte() ||
                    magic[1] != 'Z'.code.toByte() || magic[2] != 'F'.code.toByte()
                ) {
                    throw IOException("قالب فایل مدل معتبر نیست")
                }
            }
            replace(rawTmp, modelFile(context))
            onProgress(100)
            Result.success(modelFile(context))
        } catch (e: Exception) {
            gzTmp.delete(); rawTmp.delete(); vadTmp.delete(); vadGzTmp.delete()
            Result.failure(e)
        }
    }

    // ---- Optional higher-accuracy pack: lombalo/persian-lombalo ----
    // Fine-tune of Shenava-Rizeh-v1.5 (itself a fine-tune of en-fa),
    // GPL-3.0, TZF3 — the SAME container/layout as the stock pack
    // (upstream documents TZF3 packs as drop-in replacements for
    // en-fa.tzf in any tinyasr app, and Telegram Desktop uses this
    // exact file as its fa.tzf). Ships uncompressed on HuggingFace.
    const val LOMBALO_URL =
        "https://huggingface.co/lombalo/persian-lombalo/resolve/main/en-fa.tzf"
    const val LOMBALO_BYTES = 34_619_127L

    /**
     * Blocking download of the lombalo pack. Call from a background
     * thread. Also fetches the VAD if it is somehow missing.
     * Verifies: >20 MB and TZF magic, same as the stock pack.
     */
    fun downloadLombalo(context: Context, onProgress: (Int) -> Unit): Result<File> {
        val dir = modelsDir(context)
        val tmp = File(dir, "lombalo.tzf.tmp")
        val vadGzTmp = File(dir, "silero_vad.onnx.gz.tmp")
        val vadTmp = File(dir, "silero_vad.onnx.tmp")
        return try {
            if (!vadFile(context).exists()) {
                onProgress(1)
                downloadToFile(VAD_GZ_URL, vadGzTmp, onFraction = null)
                gunzip(vadGzTmp, vadTmp)
                vadGzTmp.delete()
                replace(vadTmp, vadFile(context))
            }
            downloadToFile(LOMBALO_URL, tmp, LOMBALO_BYTES) { frac ->
                onProgress(5 + (frac * 90).toInt())
            }
            val size = tmp.length()
            if (size < 20_000_000L) {
                throw IOException("مدل ناقص دانلود شد ($size بایت)")
            }
            FileInputStream(tmp).use { fis ->
                val magic = ByteArray(3)
                if (fis.read(magic) != 3 || magic[0] != 'T'.code.toByte() ||
                    magic[1] != 'Z'.code.toByte() || magic[2] != 'F'.code.toByte()
                ) {
                    throw IOException("قالب فایل مدل معتبر نیست")
                }
            }
            replace(tmp, lombaloFile(context))
            onProgress(100)
            Result.success(lombaloFile(context))
        } catch (e: Exception) {
            tmp.delete(); vadTmp.delete(); vadGzTmp.delete()
            Result.failure(e)
        }
    }

    fun deleteLombalo(context: Context) {
        lombaloFile(context).delete()
        if (SpeechSettings.getFaModel(context) == SpeechSettings.FA_MODEL_LOMBALO) {
            SpeechSettings.setFaModel(context, SpeechSettings.FA_MODEL_STOCK)
        }
    }

    private fun downloadToFile(
        url: String,
        dest: File,
        expectedTotal: Long = MODEL_GZ_BYTES,
        onFraction: ((Float) -> Unit)?
    ) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "SedaType-Android/0.2")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: expectedTotal
            var done = 0L
            BufferedInputStream(conn.inputStream, 64 * 1024).use { input ->
                FileOutputStream(dest).use { fos ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        fos.write(buf, 0, n)
                        done += n
                        onFraction?.invoke((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                    fos.flush()
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun gunzip(src: File, dest: File) {
        GZIPInputStream(BufferedInputStream(FileInputStream(src), 64 * 1024)).use { gz ->
            FileOutputStream(dest).use { fos ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = gz.read(buf)
                    if (n <= 0) break
                    fos.write(buf, 0, n)
                }
                fos.flush()
            }
        }
    }

    private fun replace(tmp: File, target: File) {
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) throw IOException("ذخیره فایل نهایی نشد")
    }
}
