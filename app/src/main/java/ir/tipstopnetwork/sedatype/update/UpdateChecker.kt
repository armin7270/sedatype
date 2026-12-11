package ir.tipstopnetwork.sedatype.update

import android.app.Activity
import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import ir.tipstopnetwork.sedatype.BuildConfig
import ir.tipstopnetwork.sedatype.speech.ErrLog
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * In-app updater (v0.9) — replicates the TipsTopNetwork pattern.
 *
 * Possible ONLY because signing is now fixed (Part 4a): with a
 * stable signature Android accepts installing the new APK over the
 * old one, keeping all data.
 *
 * Flow: fetch version.json from the rolling "latest" release →
 * if its versionCode > ours, offer «دانلود و نصب» → download the
 * APK into cacheDir/updates → hand it to the system installer via
 * FileProvider. Auto-check runs at most once per process, silently;
 * the manual button reports every outcome. All failures are
 * swallowed into ErrLog — updating must never crash or nag.
 */
object UpdateChecker {

    private const val VERSION_URL =
        "https://github.com/armin7270/sedatype/releases/download/latest/version.json"
    private const val APK_URL =
        "https://github.com/armin7270/sedatype/releases/download/latest/app-debug.apk"
    private const val TIMEOUT_MS = 10_000

    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SedaType-Update").apply { isDaemon = true }
    }
    private val autoChecked = AtomicBoolean(false)

    /** Silent auto-check, at most once per app start. */
    fun checkOnStart(activity: Activity) {
        if (!autoChecked.compareAndSet(false, true)) return
        check(activity, manual = false)
    }

    /** Manual check from the «بررسی به‌روزرسانی» button — reports every outcome. */
    fun checkManual(activity: Activity) = check(activity, manual = true)

    private fun check(activity: Activity, manual: Boolean) {
        io.execute {
            val remote = try {
                fetchRemote()
            } catch (e: Exception) {
                ErrLog.log(activity, "update", "بررسی نسخه ناموفق: ${e.message}")
                null
            }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                when {
                    remote == null -> if (manual) toast(
                        activity, "بررسی به‌روزرسانی ناموفق بود — اینترنت را بررسی کنید"
                    )
                    remote.first > BuildConfig.VERSION_CODE ->
                        showUpdateDialog(activity, remote.first, remote.second)
                    else -> if (manual) toast(activity, "شما آخرین نسخه را دارید ✅")
                }
            }
        }
    }

    /** (versionCode, versionName) of the latest release, or null. Blocking. */
    private fun fetchRemote(): Pair<Int, String>? {
        val url = URL(VERSION_URL + "?t=" + System.currentTimeMillis())
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "SedaType-Updater")
        }
        try {
            if (conn.responseCode !in 200..299) return null
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(text)
            val code = json.optInt("versionCode", -1)
            if (code <= 0) return null
            return code to json.optString("versionName", "")
        } finally {
            conn.disconnect()
        }
    }

    private fun showUpdateDialog(activity: Activity, versionCode: Int, versionName: String) {
        try {
            AlertDialog.Builder(activity)
                .setTitle("نسخه جدید (${faDigits(versionName)}) آماده است")
                .setMessage("نسخه تازه‌ای از صدای من منتشر شده است. همین حالا دانلود و نصب شود؟ (تنظیمات و پک‌هایتان حفظ می‌شود)")
                .setPositiveButton("دانلود و نصب") { _, _ ->
                    startDownload(activity, versionCode)
                }
                .setNegativeButton("بعداً", null)
                .show()
        } catch (e: Exception) {
            ErrLog.log(activity, "update", "نمایش دیالوگ ناموفق: ${e.message}")
        }
    }

    private fun startDownload(activity: Activity, versionCode: Int) {
        // Install-permission gate (Android 8+ per-app toggle).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            toast(activity, "برای نصب خودکار، «نصب برنامه‌های ناشناخته» را برای صدای من فعال کنید و دوباره تلاش کنید")
            try {
                activity.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${activity.packageName}")
                    )
                )
            } catch (e: Exception) {
                ErrLog.log(activity, "update", "بازکردن تنظیمات نصب ناموفق: ${e.message}")
            }
            return
        }

        val progress = ProgressDialog(activity).apply {
            setMessage("در حال دانلود نسخه جدید…")
            setProgressStyle(ProgressDialog.STYLE_HORIZONTAL)
            max = 100
            setCancelable(false)
            show()
        }
        io.execute {
            // v0.9.38: versioned name so a partial of THIS
            // version resumes, never appends onto an older APK.
            val file = File(
                activity.cacheDir, "updates/app-update-$versionCode.apk"
            )
            val ok = try {
                downloadApk(activity.applicationContext, file) { pct ->
                    activity.runOnUiThread { if (progress.isShowing) progress.progress = pct }
                }
            } catch (e: Exception) {
                ErrLog.log(activity, "update", "دانلود ناموفق: ${e.message}")
                false
            }
            activity.runOnUiThread {
                if (progress.isShowing) progress.dismiss()
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (ok) install(activity, file)
                else toast(activity, "دانلود ناموفق بود — دوباره تلاش کنید")
            }
        }
    }

    /**
     * Blocking APK download with 0..100 progress. Returns success.
     *
     * v0.9.38: routed through the pack [Downloader] — the old
     * single-attempt download deleted any partial and restarted
     * from zero on every network drop (the aborted update
     * download in Armin's 0.9.36 log). Now: manual redirects,
     * Range resume from the partial file, up to 15 attempts
     * with backoff. The partial is KEPT on failure so the next
     * try resumes where it stopped.
     */
    private fun downloadApk(
        context: android.content.Context, dest: File,
        onProgress: (Int) -> Unit
    ): Boolean {
        dest.parentFile?.mkdirs()
        return try {
            ir.tipstopnetwork.sedatype.speech.Downloader.fetch(
                context, APK_URL, dest
            ) { fraction -> onProgress((fraction * 100).toInt()) }
            dest.length() > 1_000_000
        } catch (e: Exception) {
            ErrLog.log(context, "update", "downloadApk: ${e.message}")
            false
        }
    }

    private fun install(activity: Activity, file: File) {
        try {
            val uri = FileProvider.getUriForFile(
                activity, "${activity.packageName}.fileprovider", file
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_ACTIVITY_NEW_TASK
                )
            }
            activity.startActivity(intent)
        } catch (e: Exception) {
            ErrLog.log(activity, "update", "نصب ناموفق: ${e.message}")
            toast(activity, "نصب ممکن نشد")
        }
    }

    private fun toast(activity: Activity, msg: String) {
        try {
            Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
        } catch (_: Exception) { /* never throw */ }
    }

    /** Latin digits → Persian digits for display (0.9.0 → ۰٫۹٫۰ style). */
    private fun faDigits(s: String): String = buildString {
        for (ch in s) append(if (ch in '0'..'9') "۰۱۲۳۴۵۶۷۸۹"[ch - '0'] else ch)
    }
}
