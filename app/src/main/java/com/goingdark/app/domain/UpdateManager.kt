package com.goingdark.app.domain

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.goingdark.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class UpdateInfo(
    /** 0 when the source only provides a version name. */
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val notes: String,
    val mandatory: Boolean = false,
    val sha256: String? = null,
) {
    /** Stable identity for "user already skipped this one". */
    val key: String get() = if (versionCode > 0) "code:$versionCode" else "name:$versionName"
}

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class Available(val info: UpdateInfo) : UpdateUiState
    data class Downloading(val info: UpdateInfo, val percent: Int) : UpdateUiState
    data class Downloaded(val info: UpdateInfo, val file: File) : UpdateUiState
    data class Failed(val message: String, val info: UpdateInfo?) : UpdateUiState
}

/**
 * In-app updates. The manifest URL comes from
 * BuildConfig.UPDATE_MANIFEST_URL (app/build.gradle.kts) and may be:
 *  - a GitHub "latest release" API URL (APK attached as a release asset), or
 *  - any static JSON: {"versionCode":2,"versionName":"1.1.0",
 *     "apkUrl":"https://…/app.apk","notes":"…","mandatory":false,"sha256":"…"}
 *
 * Everything is HTTPS-only. A downloaded APK is never installed unless it
 * downloaded completely and, when the manifest provides a sha256, matches.
 */
object UpdateManager {

    fun isConfigured(): Boolean = BuildConfig.UPDATE_MANIFEST_URL.isNotBlank()

    fun isNewer(info: UpdateInfo): Boolean =
        isNewer(info, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)

    internal fun isNewer(info: UpdateInfo, installedCode: Int, installedName: String): Boolean {
        if (info.versionCode > 0 && installedCode > 0) {
            return info.versionCode > installedCode
        }
        return compareVersionNames(info.versionName, installedName) > 0
    }

    suspend fun fetchLatest(): UpdateInfo? = withContext(Dispatchers.IO) {
        val url = BuildConfig.UPDATE_MANIFEST_URL
        if (url.isBlank()) return@withContext null
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "GoingDark/${BuildConfig.VERSION_NAME}")
            setRequestProperty("Accept", "application/vnd.github+json, application/json")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("Update server returned HTTP $code")
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            parseManifest(body)
        } finally {
            connection.disconnect()
        }
    }

    fun parseManifest(body: String): UpdateInfo? {
        val root = JSONObject(body)
        return if (root.has("assets")) parseGitHubRelease(root) else parseCustomJson(root)
    }

    private fun parseGitHubRelease(root: JSONObject): UpdateInfo? {
        val tag = root.optString("tag_name").trim()
        val versionName = tag.removePrefix("v").removePrefix("V").ifBlank { return null }
        val assets = root.optJSONArray("assets") ?: return null
        var bestUrl: String? = null
        var bestScore = -1
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name")
            val url = asset.optString("browser_download_url")
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            if (!url.startsWith("https://")) continue
            val lower = name.lowercase()
            var score = 0
            if (lower.contains("arm64")) score += 2
            if (lower.contains("universal")) score += 2
            if (lower.contains("release")) score += 1
            if (lower.contains("debug")) score -= 2
            if (score > bestScore) {
                bestScore = score
                bestUrl = url
            }
        }
        val apkUrl = bestUrl ?: return null
        return UpdateInfo(
            versionCode = root.optInt("version_code", 0),
            versionName = versionName,
            apkUrl = apkUrl,
            notes = root.optString("body").trim().take(2_000),
            mandatory = false,
        )
    }

    private fun parseCustomJson(root: JSONObject): UpdateInfo? {
        val apkUrl = listOf("apkUrl", "downloadUrl", "apk_url", "url")
            .firstNotNullOfOrNull { root.optString(it).trim().ifBlank { null } }
            ?: return null
        if (!apkUrl.startsWith("https://")) return null
        val versionName = root.optString("versionName").ifBlank {
            root.optString("version").ifBlank { return null }
        }
        return UpdateInfo(
            versionCode = root.optInt("versionCode", 0),
            versionName = versionName,
            apkUrl = apkUrl,
            notes = root.optString("notes")
                .ifBlank { root.optString("releaseNotes") }
                .ifBlank { root.optString("body") }
                .trim().take(2_000),
            mandatory = root.optBoolean("mandatory", false) || root.optBoolean("force", false),
            sha256 = root.optString("sha256").trim().ifBlank { null },
        )
    }

    private fun compareVersionNames(a: String, b: String): Int {
        val pa = a.split(".").map { it.takeWhile { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        val pb = b.split(".").map { it.takeWhile { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val diff = pa.getOrElse(i) { 0 }.compareTo(pb.getOrElse(i) { 0 })
            if (diff != 0) return diff
        }
        return 0
    }

    suspend fun downloadApk(
        context: Context,
        info: UpdateInfo,
        onProgress: (percent: Int) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        if (!info.apkUrl.startsWith("https://")) {
            throw IOException("Update URL must be HTTPS")
        }
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, "going-dark-${info.versionName}.apk")
        val part = File(dir, "going-dark-${info.versionName}.apk.part")
        if (part.exists()) part.delete()

        val connection = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "GoingDark/${BuildConfig.VERSION_NAME}")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("Download server returned HTTP $code")
            val total = connection.contentLengthLong
            var downloaded = 0L
            var lastPercent = -1
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (total > 0) {
                            val percent = ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                    }
                }
            }
            if (total > 0 && downloaded != total) {
                throw IOException("Download incomplete ($downloaded of $total bytes)")
            }
            if (downloaded <= 0) throw IOException("Downloaded file is empty")

            val expectedSha = info.sha256?.lowercase()
            if (!expectedSha.isNullOrBlank()) {
                val actualSha = sha256(part)
                if (actualSha != expectedSha) {
                    part.delete()
                    throw IOException("Downloaded file failed its integrity check. Nothing was installed.")
                }
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            onProgress(100)
            target
        } catch (e: CancellationException) {
            part.delete()
            throw e
        } catch (e: Exception) {
            part.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun canInstallPackages(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    /** Intent that opens the system installer for a downloaded APK. */
    fun installIntent(context: Context, apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            context.packageName + ".fileprovider",
            apkFile,
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /** Settings screen where the user allows installs from this app. */
    fun installPermissionIntent(context: Context): Intent =
        Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
            data = Uri.parse("package:" + context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
}
