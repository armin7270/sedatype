package ir.tipstopnetwork.sedatype.speech

import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Downloadable offline engine packs (v0.4).
 *
 * Every pack lives in app-private storage under filesDir/packs/<id>/
 * — except the two tinyasr-family packs, which keep using the
 * long-standing [ModelStore] location (filesDir/models/).
 *
 * All sizes/URLs below were verified against the live repos on
 * 2026-12-09 (HuggingFace API / alphacephei.com):
 *  - shenava   Reza2kn/Shenava-Koochik-v1.5-RNNT-sherpa-onnx (int8 set)
 *  - nemotron  mentisialog/sherpa-onnx-nemotron-asr-streaming-farsi-1120ms-int8
 *  - givia     pejmans21/whisper-large-v3-turbo-persian-ggml (q5_0)
 *  - nava      Nimruz/Nava-ggml (q5_0)
 *  - vosk      alphacephei.com/vosk/models/vosk-model-small-fa-0.42.zip
 *
 * Accuracy notes are the authors' published numbers; the research
 * report stresses they come from DIFFERENT test sets/normalisers and
 * are not directly comparable — the UI says the same.
 */
enum class PackKind { TINYASR_STOCK, TINYASR_LOMBALO, SHERPA_OFFLINE, SHERPA_ONLINE, WHISPER, VOSK }

data class PackFile(val url: String, val rel: String, val bytes: Long)

data class PackDef(
    val id: String,
    val nameFa: String,
    val familyFa: String,
    val noteFa: String,
    val licenseFa: String,
    val kind: PackKind,
    val files: List<PackFile>
) {
    val totalBytes: Long get() = files.sumOf { it.bytes }
}

private fun hf(repo: String, file: String, bytes: Long) =
    PackFile("https://huggingface.co/$repo/resolve/main/$file", file, bytes)

object Packs {

    const val ID_TINYASR = "tinyasr"
    const val ID_LOMBALO = "lombalo"
    const val ID_SHENAVA = "shenava"
    const val ID_NEMOTRON = "nemotron"
    const val ID_GIVIA = "givia"
    const val ID_NAVA = "nava"
    const val ID_VOSK = "vosk"

    /** Engine priority for ensemble tie-breaking (research WER order). */
    val PRIORITY: List<String> = listOf(
        ID_GIVIA, ID_NAVA, ID_LOMBALO, ID_TINYASR, ID_NEMOTRON, ID_SHENAVA, ID_VOSK
    )

    val ALL: List<PackDef> = listOf(
        PackDef(
            ID_TINYASR, "tinyasr استاندارد (فارسی+انگلیسی)", "tinyasr",
            "سبک و سریع؛ خطای گزارش‌شده ۵٫۸۷٪ روی FLEURS (بنچمارک سازنده)",
            "GPL-3.0", PackKind.TINYASR_STOCK, emptyList()
        ),
        PackDef(
            ID_LOMBALO, "lombalo دقیق‌تر", "tinyasr",
            "ریزتنظیم فارسی؛ خطای گزارش‌شده ۴٫۹۹٪ روی Neyshekar (داده آزمایشی سازنده)",
            "GPL-3.0", PackKind.TINYASR_LOMBALO, emptyList()
        ),
        PackDef(
            ID_SHENAVA, "شنوا کوچیک (Shenava-Koochik)", "sherpa-onnx",
            "خطای گزارش‌شده ~۱۰٫۶٪ روی FLEURS-fa؛ سریع و استریمی",
            "Apache-2.0", PackKind.SHERPA_OFFLINE,
            listOf(
                hf("Reza2kn/Shenava-Koochik-v1.5-RNNT-sherpa-onnx", "encoder.int8.onnx", 131_342_912L),
                hf("Reza2kn/Shenava-Koochik-v1.5-RNNT-sherpa-onnx", "decoder.int8.onnx", 3_956_194L),
                hf("Reza2kn/Shenava-Koochik-v1.5-RNNT-sherpa-onnx", "joiner.int8.onnx", 1_408_514L),
                hf("Reza2kn/Shenava-Koochik-v1.5-RNNT-sherpa-onnx", "tokens.txt", 12_236L)
            )
        ),
        PackDef(
            ID_NEMOTRON, "نمترون فارسی (Nemotron)", "sherpa-onnx",
            "خطای گزارش‌شده ۸٫۸۱٪ روی FLEURS؛ استریمی ولی سنگین (~۱٫۷ گیگ رم)",
            "OpenMDW-1.1", PackKind.SHERPA_ONLINE,
            listOf(
                hf("mentisialog/sherpa-onnx-nemotron-asr-streaming-farsi-1120ms-int8", "encoder.int8.onnx", 657_573_705L),
                hf("mentisialog/sherpa-onnx-nemotron-asr-streaming-farsi-1120ms-int8", "decoder.int8.onnx", 7_257_753L),
                hf("mentisialog/sherpa-onnx-nemotron-asr-streaming-farsi-1120ms-int8", "joiner.int8.onnx", 1_735_861L),
                hf("mentisialog/sherpa-onnx-nemotron-asr-streaming-farsi-1120ms-int8", "tokens.txt", 15_037L)
            )
        ),
        PackDef(
            ID_GIVIA, "ویس‌پر فارسی givia", "whisper.cpp",
            "دقیق‌ترین عدد منتشرشده: ۶٫۴٪ روی زیرمجموعه FLEURS (داده هم‌دامنه آموزش)؛ کند و سنگین",
            "مدل CC-BY-4.0 / کد MIT", PackKind.WHISPER,
            listOf(
                hf("pejmans21/whisper-large-v3-turbo-persian-ggml", "ggml-large-v3-turbo-persian-q5_0.bin", 574_041_195L)
            )
        ),
        PackDef(
            ID_NAVA, "ناوا (Nava)", "whisper.cpp",
            "خطای گزارش‌شده ۸٫۷٪ روی FLEURS و ۱۱٫۷٪ روی گفت‌وگوی واقعی؛ کند و سنگین",
            "MIT", PackKind.WHISPER,
            listOf(
                hf("Nimruz/Nava-ggml", "ggml-nava-q5_0.bin", 574_041_195L)
            )
        ),
        PackDef(
            ID_VOSK, "واسک فارسی (Vosk)", "Vosk",
            "سبک‌ترین پک؛ خطای گزارش‌شده ۱۴٪ روی FLEURS — مناسب گوشی‌های ضعیف",
            "Apache-2.0", PackKind.VOSK,
            listOf(
                PackFile(
                    "https://alphacephei.com/vosk/models/vosk-model-small-fa-0.42.zip",
                    "vosk-model-small-fa-0.42.zip", 53_431_220L
                )
            )
        )
    )

    fun byId(id: String): PackDef = ALL.first { it.id == id }

    fun dir(context: Context, def: PackDef): File =
        File(context.filesDir, "packs/${def.id}").apply { if (!exists()) mkdirs() }

    fun file(context: Context, def: PackDef, rel: String): File = File(dir(context, def), rel)

    /** The extracted Vosk model directory. */
    fun voskModelDir(context: Context): File =
        File(dir(context, byId(ID_VOSK)), "vosk-model-small-fa-0.42")

    fun isReady(context: Context, def: PackDef): Boolean = when (def.kind) {
        PackKind.TINYASR_STOCK -> ModelStore.isDownloaded(context)
        PackKind.TINYASR_LOMBALO -> ModelStore.isLombaloDownloaded(context)
        PackKind.VOSK -> {
            val d = voskModelDir(context)
            d.isDirectory && File(d, "conf").isDirectory
        }
        else -> def.files.all {
            val f = file(context, def, it.rel)
            f.exists() && sizeOk(f.length(), it.bytes)
        }
    }

    fun readyPacks(context: Context): List<PackDef> = ALL.filter { isReady(context, it) }

    /** Bytes currently on disk for this pack (best effort). */
    fun diskSize(context: Context, def: PackDef): Long = when (def.kind) {
        PackKind.TINYASR_STOCK -> ModelStore.downloadedSize(context) +
            (if (ModelStore.vadFile(context).exists()) ModelStore.vadFile(context).length() else 0L)
        PackKind.TINYASR_LOMBALO ->
            if (ModelStore.lombaloFile(context).exists()) ModelStore.lombaloFile(context).length() else 0L
        else -> dir(context, def).walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun totalDiskSize(context: Context): Long = ALL.sumOf { diskSize(context, it) }

    fun delete(context: Context, def: PackDef) {
        when (def.kind) {
            PackKind.TINYASR_STOCK -> ModelStore.delete(context)
            PackKind.TINYASR_LOMBALO -> ModelStore.deleteLombalo(context)
            else -> dir(context, def).deleteRecursively()
        }
        if (SpeechSettings.getActivePack(context) == def.id) {
            SpeechSettings.setActivePack(context, ID_TINYASR)
        }
    }

    private fun sizeOk(actual: Long, expected: Long): Boolean {
        if (expected <= 0L) return actual > 0L
        val tol = maxOf(1_000_000L, expected / 100)
        return kotlin.math.abs(actual - expected) <= tol
    }

    /**
     * Blocking download of a generic pack. Progress 0..100 across all
     * files. Verifies each file's size (±1% / 1 MB tolerance) and, for
     * ONNX files, the protobuf magic byte 0x08 in the first bytes.
     */
    fun download(context: Context, def: PackDef, onProgress: (Int) -> Unit): Result<Unit> {
        return try {
            when (def.kind) {
                PackKind.TINYASR_STOCK ->
                    return ModelStore.download(context, onProgress).map { }
                PackKind.TINYASR_LOMBALO ->
                    return ModelStore.downloadLombalo(context, onProgress).map { }
                else -> Unit
            }
            val dir = dir(context, def)
            val total = def.totalBytes.coerceAtLeast(1L)
            var doneBefore = 0L
            for (pf in def.files) {
                val tmp = File(dir, pf.rel + ".tmp")
                downloadToFile(pf.url, tmp, pf.bytes) { frac ->
                    onProgress(((doneBefore + (frac * pf.bytes).toLong()) * 100 / total).toInt())
                }
                if (!sizeOk(tmp.length(), pf.bytes)) {
                    tmp.delete()
                    throw IOException("حجم فایل ${pf.rel} با مخزن مطابقت ندارد (${tmp.length()})")
                }
                if (pf.rel.endsWith(".onnx")) checkOnnxMagic(tmp)
                val target = File(dir, pf.rel)
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) throw IOException("ذخیره ${pf.rel} نشد")
                doneBefore += pf.bytes
            }
            if (def.kind == PackKind.VOSK) {
                unzip(File(dir, def.files[0].rel), dir)
                File(dir, def.files[0].rel).delete()
                if (!voskModelDir(context).isDirectory) {
                    throw IOException("استخراج مدل Vosk کامل نشد")
                }
            }
            if (!isReady(context, def)) throw IOException("راستی‌آزمایی پک کامل نشد")
            onProgress(100)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun checkOnnxMagic(f: File) {
        FileInputStream(f).use { fis ->
            val b = fis.read()
            if (b != 0x08) throw IOException("قالب ONNX معتبر نیست (${f.name})")
        }
    }

    private fun unzip(zip: File, destDir: File) {
        ZipInputStream(BufferedInputStream(FileInputStream(zip), 64 * 1024)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val out = File(destDir, entry.name)
                if (!out.canonicalPath.startsWith(destDir.canonicalPath)) {
                    throw IOException("مسیر نامعتبر در زیپ")
                }
                if (entry.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    FileOutputStream(out).use { fos ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = zis.read(buf)
                            if (n <= 0) break
                            fos.write(buf, 0, n)
                        }
                    }
                }
                entry = zis.nextEntry
            }
        }
    }

    private fun downloadToFile(
        url: String, dest: File, expectedTotal: Long,
        onFraction: ((Float) -> Unit)?
    ) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "SedaType-Android/0.4")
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
}
