package com.idxtascope.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.idxtascope.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

data class ReleaseInfo(val tag: String, val notes: String, val apkUrl: String, val sizeBytes: Long)

/**
 * Self-update from the app's own GitHub Releases (repo is baked in by CI via -PGITHUB_REPO).
 * Android only installs an update signed with the same key as the installed app and with a higher
 * versionCode; CI guarantees both. Installing still needs the user's confirmation in the system installer.
 */
object Updater {
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    val configured get() = BuildConfig.GITHUB_REPO.isNotBlank()
    val currentVersion: String get() = BuildConfig.VERSION_NAME

    /** Returns the newest release if it is newer than this build, null if up to date. */
    suspend fun check(): Result<ReleaseInfo?> = withContext(Dispatchers.IO) {
        runCatching {
            if (!configured) error("This build was not made by CI, so no update repo is configured.")
            val req = Request.Builder().url("https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases/latest")
                .header("Accept", "application/vnd.github+json").build()
            http.newCall(req).execute().use { r ->
                if (r.code == 404) return@runCatching null // no published release yet
                if (!r.isSuccessful) error("GitHub returned HTTP ${r.code}")
                val j = JSONObject(r.body!!.string())
                val tag = j.getString("tag_name")
                if (!isNewer(tag, currentVersion)) return@runCatching null
                val assets = j.getJSONArray("assets")
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.getString("name").endsWith(".apk")) {
                        return@runCatching ReleaseInfo(tag, j.optString("body"), a.getString("browser_download_url"), a.optLong("size"))
                    }
                }
                error("Release $tag has no APK attached")
            }
        }
    }

    /** Streams the APK into the app cache, reporting 0..1 progress. */
    suspend fun download(ctx: Context, info: ReleaseInfo, onProgress: (Float) -> Unit): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(ctx.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
            val out = File(dir, "update.apk")
            http.newCall(Request.Builder().url(info.apkUrl).build()).execute().use { r ->
                if (!r.isSuccessful) error("Download failed (HTTP ${r.code})")
                val body = r.body ?: error("Empty download")
                val total = body.contentLength().takeIf { it > 0 } ?: info.sizeBytes
                var done = 0L
                body.byteStream().use { input ->
                    out.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            o.write(buf, 0, n); done += n
                            if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
            }
            out
        }
    }

    /** Opens the system installer. If "install unknown apps" isn't allowed yet, opens that setting instead. */
    fun install(ctx: Context, apk: File): Boolean {
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return false
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return true
    }

    fun isNewer(tag: String, current: String) = isNewerVersion(tag, current)
}
