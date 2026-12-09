package ir.tipstopnetwork.sedatype.speech

import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Robust shared downloader (v0.4.1).
 *
 * Why this exists: HttpURLConnection's automatic redirect handling is
 * unreliable for HuggingFace `resolve` URLs, which 302 to a CDN/Xet
 * cas-bridge host (sometimes through more than one hop), and HF is
 * barely reachable from Iran. This downloader therefore:
 *
 *  - follows redirects MANUALLY (301/302/303/307/308, relative
 *    Location resolved, max 8 hops), re-sending the Range header on
 *    every hop,
 *  - RESUMES a partial destination file with `Range: bytes=<len>-`
 *    (if the server answers 200 instead of 206 the file restarts),
 *  - retries each host up to 3 times, keeping the partial file,
 *  - for huggingface.co URLs falls back to the public mirror
 *    hf-mirror.com with the identical path (often reachable from
 *    Iran) after the primary host is exhausted,
 *  - uses a 20 s connect timeout and a 30 s read timeout, so a
 *    stalled read throws and is retried instead of hanging forever.
 *
 * Blocking — call from a background thread. Returns true when the
 * file was fetched via the mirror host. Throws IOException after all
 * hosts/attempts fail; the partial file is left in place so a later
 * attempt (or a manual retry by the user) resumes where it stopped.
 */
object Downloader {

    @Volatile var lastSuccessUsedMirror: Boolean = false
        private set

    private const val MAX_HOPS = 8
    private const val ATTEMPTS_PER_HOST = 3

    fun fetch(
        url: String,
        dest: File,
        expectedTotal: Long = -1L,
        onFraction: ((Float) -> Unit)? = null
    ): Boolean {
        val candidates = ArrayList<Pair<String, Boolean>>() // url, isMirror
        candidates.add(url to false)
        if (url.startsWith("https://huggingface.co/")) {
            candidates.add(
                ("https://hf-mirror.com/" + url.removePrefix("https://huggingface.co/")) to true
            )
        }
        var lastError: Exception? = null
        for ((candidate, isMirror) in candidates) {
            for (attempt in 1..ATTEMPTS_PER_HOST) {
                try {
                    downloadOnce(candidate, dest, expectedTotal, onFraction)
                    lastSuccessUsedMirror = isMirror
                    return isMirror
                } catch (e: Exception) {
                    lastError = e
                    // Range not satisfiable and sizes disagree: the
                    // partial is stale/corrupt — drop it so the next
                    // attempt starts clean.
                    if (e is HttpStatusException && e.code == 416) runCatching { dest.delete() }
                    // A 4xx (other than 408/416/429) will not heal by
                    // retrying the same host — move to the next host.
                    if (e is HttpStatusException && e.code in 400..499 &&
                        e.code != 408 && e.code != 416 && e.code != 429
                    ) break
                }
            }
        }
        throw IOException(lastError?.message ?: "دانلود ناموفق بود")
    }

    private class HttpStatusException(val code: Int) : IOException("HTTP $code")

    private fun downloadOnce(
        url: String,
        dest: File,
        expectedTotal: Long,
        onFraction: ((Float) -> Unit)?
    ) {
        var currentUrl = url
        var hops = 0
        while (true) {
            val resumeFrom = if (dest.exists()) dest.length() else 0L
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "SedaType-Android/0.4.1")
                if (resumeFrom > 0L) setRequestProperty("Range", "bytes=$resumeFrom-")
            }
            try {
                val code = conn.responseCode
                if (code in intArrayOf(301, 302, 303, 307, 308)) {
                    val location = conn.getHeaderField("Location")
                        ?: throw IOException("ریدایرکت بدون مقصد (HTTP $code)")
                    if (++hops > MAX_HOPS) throw IOException("ریدایرکت‌های بیش از حد")
                    currentUrl = URL(URL(currentUrl), location).toString()
                    continue
                }
                if (code == 416 && expectedTotal > 0L && resumeFrom == expectedTotal) {
                    onFraction?.invoke(1f) // already fully downloaded
                    return
                }
                if (code != 200 && code != 206) throw HttpStatusException(code)

                val append = code == 206 && resumeFrom > 0L
                val base = if (append) resumeFrom else 0L
                val total = when {
                    conn.contentLengthLong > 0L -> base + conn.contentLengthLong
                    expectedTotal > 0L -> expectedTotal
                    else -> -1L
                }
                var done = base
                BufferedInputStream(conn.inputStream, 64 * 1024).use { input ->
                    FileOutputStream(dest, append).use { fos ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            fos.write(buf, 0, n)
                            done += n
                            if (total > 0L) {
                                onFraction?.invoke((done.toFloat() / total).coerceIn(0f, 1f))
                            }
                        }
                        fos.flush()
                    }
                }
                if (total > 0L && done < total) {
                    // Stream ended early (silent truncation): retrying
                    // resumes from the partial file.
                    throw IOException("دانلود ناتمام ماند ($done از $total بایت)")
                }
                return
            } finally {
                conn.disconnect()
            }
        }
    }
}
