package com.tomwi.hybriddash.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

data class ReleaseAsset(
    val name: String,
    val sizeBytes: Long,
    val apiUrl: String,
    val browserDownloadUrl: String,
)

data class ReleaseInfo(
    val tag: String,
    val version: String,
    val notes: String,
    val asset: ReleaseAsset?,
)

sealed interface UpdateCheckResult {
    data class UpdateAvailable(val release: ReleaseInfo) : UpdateCheckResult
    data class UpToDate(val currentVersion: String, val latestTag: String) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

/**
 * Checks GitHub Releases for `Pixelplanet/hybrid-dash`, downloads the matching flavor APK
 * (supporting private repos via an optional read-only GitHub PAT), and opens Android's native installer.
 */
object AppUpdater {
    const val REPO_OWNER = "Pixelplanet"
    const val REPO_NAME = "hybrid-dash"
    private const val LATEST_API = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"

    suspend fun checkLatestRelease(
        flavor: String,
        currentVersion: String,
        githubToken: String = "",
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        try {
            val conn = (URL(LATEST_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "HybridDash-Updater")
                val tok = githubToken.trim()
                if (tok.isNotEmpty()) {
                    setRequestProperty("Authorization", "Bearer $tok")
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            conn.disconnect()

            if (code == 404) {
                return@withContext UpdateCheckResult.Error(
                    if (githubToken.isBlank()) {
                        "No release found (or repo is private — enter a read-only GitHub token below)"
                    } else {
                        "No GitHub releases published yet"
                    },
                )
            }
            if (code !in 200..299) {
                return@withContext UpdateCheckResult.Error("GitHub HTTP $code")
            }

            val release = parseReleaseJson(body, flavor)
            if (compareVersions(release.version, currentVersion) > 0) {
                UpdateCheckResult.UpdateAvailable(release)
            } else {
                UpdateCheckResult.UpToDate(currentVersion = currentVersion, latestTag = release.tag)
            }
        } catch (t: Throwable) {
            UpdateCheckResult.Error(t.message ?: t::class.java.simpleName)
        }
    }

    internal fun parseReleaseJson(jsonText: String, flavor: String): ReleaseInfo {
        val obj = Json.parseToJsonElement(jsonText).jsonObject
        val tag = obj["tag_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val version = normalizeVersion(tag)
        val notes = obj["body"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val assetsArr = obj["assets"]?.jsonArray.orEmpty()
        val apks = buildList {
            for (elem in assetsArr) {
                val a = elem.jsonObject
                val name = a["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (name.endsWith(".apk", ignoreCase = true)) {
                    add(
                        ReleaseAsset(
                            name = name,
                            sizeBytes = a["size"]?.jsonPrimitive?.longOrNull ?: 0L,
                            apiUrl = a["url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            browserDownloadUrl = a["browser_download_url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        ),
                    )
                }
            }
        }
        val preferredName = "app-$flavor-debug.apk"
        val selected = apks.firstOrNull { it.name.equals(preferredName, ignoreCase = true) }
            ?: apks.firstOrNull { it.name.contains(flavor, ignoreCase = true) }
            ?: apks.firstOrNull()
        return ReleaseInfo(tag = tag, version = version, notes = notes, asset = selected)
    }

    suspend fun downloadApk(
        context: Context,
        asset: ReleaseAsset,
        githubToken: String = "",
        onProgress: (Int) -> Unit = {},
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val target = File(dir, "hybriddash-update.apk")
        val tok = githubToken.trim()
        val urlStr = if (tok.isNotEmpty() && asset.apiUrl.isNotBlank()) asset.apiUrl else asset.browserDownloadUrl
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = true
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "HybridDash-Updater")
            if (tok.isNotEmpty()) {
                setRequestProperty("Accept", "application/octet-stream")
                setRequestProperty("Authorization", "Bearer $tok")
            }
        }
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.disconnect()
            throw IOException("Download failed: HTTP $code")
        }
        val total = conn.contentLengthLong.takeIf { it > 0L } ?: asset.sizeBytes
        conn.inputStream.use { input ->
            target.outputStream().use { output ->
                val buf = ByteArray(16_384)
                var downloaded = 0L
                var lastPct = -1
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    output.write(buf, 0, read)
                    downloaded += read
                    if (total > 0L) {
                        val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress(pct)
                        }
                    }
                }
            }
        }
        conn.disconnect()
        onProgress(100)
        target
    }

    /**
     * Launches Android's package installer for [apkFile], or opens "Install unknown apps" settings
     * if permission isn't granted yet (returning `false` in that case).
     */
    fun launchApkInstaller(context: Context, apkFile: File): Boolean {
        if (!context.packageManager.canRequestPackageInstalls()) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(settingsIntent)
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(installIntent)
        return true
    }

    internal fun normalizeVersion(tag: String): String =
        tag.trim().removePrefix("v").removePrefix("V")

    internal fun compareVersions(a: String, b: String): Int {
        val pa = normalizeVersion(a).split(".", "-", "+").mapNotNull { it.toIntOrNull() }
        val pb = normalizeVersion(b).split(".", "-", "+").mapNotNull { it.toIntOrNull() }
        val maxLen = maxOf(pa.size, pb.size)
        for (i in 0 until maxLen) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }
}
