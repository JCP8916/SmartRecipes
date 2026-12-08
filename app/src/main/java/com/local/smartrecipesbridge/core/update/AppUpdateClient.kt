package com.local.smartrecipesbridge.core.update

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

data class SemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: String? = null,
) : Comparable<SemVer> {

    override fun compareTo(other: SemVer): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)
        return when {
            preRelease == null && other.preRelease == null -> 0
            preRelease == null -> 1
            other.preRelease == null -> -1
            else -> preRelease.compareTo(other.preRelease, ignoreCase = true)
        }
    }

    companion object {
        private val SEMVER_REGEX = Regex("^[vV]?(\\d+)\\.(\\d+)(?:\\.(\\d+))?(?:-([0-9A-Za-z.-]+))?(?:\\+.*)?$")

        fun parse(raw: String?): SemVer? {
            val trimmed = raw?.trim() ?: return null
            val match = SEMVER_REGEX.matchEntire(trimmed) ?: return null
            val major = match.groupValues[1].toIntOrNull() ?: return null
            val minor = match.groupValues[2].toIntOrNull() ?: return null
            val patch = match.groupValues[3].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
            val preRelease = match.groupValues[4].takeIf { it.isNotEmpty() }
            return SemVer(major = major, minor = minor, patch = patch, preRelease = preRelease)
        }

        fun isNewer(candidateVersion: String, currentVersion: String): Boolean {
            val candidate = parse(candidateVersion) ?: return false
            val current = parse(currentVersion) ?: return false
            return candidate > current
        }
    }
}

data class GitHubReleaseInfo(
    val tagName: String,
    val title: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkDownloadUrl: String,
    val apkFileName: String,
    val apkSizeBytes: Long,
    val expectedSha256: String? = null,
)

/**
 * Isolated, cookie-less OkHttp client for checking and downloading SmartRecipes
 * updates exclusively from official GitHub Releases.
 */
class AppUpdateClient(
    private val latestReleaseApiUrl: String = DEFAULT_LATEST_RELEASE_URL,
    private val allowLoopbackForTests: Boolean = false,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val okHttpClient: OkHttpClient = defaultClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchLatestRelease(): GitHubReleaseInfo? = withContext(ioDispatcher) {
        val request = Request.Builder()
            .url(latestReleaseApiUrl)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", USER_AGENT)
            .get()
            .build()

        okHttpClient.newCall(request).execute().use { response ->
            if (response.code == 404) return@withContext null
            if (!response.isSuccessful) {
                throw IOException("GitHub API ha risposto con HTTP ${response.code}.")
            }
            val body = response.body?.string().orEmpty()
            val root = json.parseToJsonElement(body) as? JsonObject
                ?: throw IOException("Risposta GitHub Release non valida.")

            val isDraft = root.bool("draft") == true
            val isPrerelease = root.bool("prerelease") == true
            if (isDraft || isPrerelease) return@withContext null

            val tagName = root.str("tag_name")
                ?: throw IOException("Tag release mancante nella risposta GitHub.")
            val htmlUrl = root.str("html_url") ?: DEFAULT_RELEASES_PAGE_URL
            val title = root.str("name") ?: tagName
            val releaseNotes = root.str("body").orEmpty()

            val assets = root["assets"] as? JsonArray ?: return@withContext null
            val apkAsset = pickApkAsset(assets) ?: return@withContext null
            val downloadUrl = apkAsset.str("browser_download_url") ?: return@withContext null
            val apkName = apkAsset.str("name") ?: "app-release.apk"
            val apkSize = apkAsset.longVal("size") ?: -1L

            if (!isAllowedDownloadUrl(downloadUrl, allowLoopbackForTests)) {
                throw SecurityException("URL di download APK non attendibile: $downloadUrl")
            }

            GitHubReleaseInfo(
                tagName = tagName,
                title = title,
                releaseNotes = releaseNotes,
                htmlUrl = htmlUrl,
                apkDownloadUrl = downloadUrl,
                apkFileName = apkName,
                apkSizeBytes = apkSize,
                expectedSha256 = extractSha256FromNotes(releaseNotes),
            )
        }
    }

    suspend fun downloadApk(
        release: GitHubReleaseInfo,
        destinationFile: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): File = withContext(ioDispatcher) {
        if (!isAllowedDownloadUrl(release.apkDownloadUrl, allowLoopbackForTests)) {
            throw SecurityException("URL di download APK non attendibile.")
        }

        destinationFile.parentFile?.mkdirs()
        val tempFile = File(destinationFile.parentFile, "${destinationFile.name}.part")
        if (tempFile.exists()) tempFile.delete()

        val request = Request.Builder()
            .url(release.apkDownloadUrl)
            .header("Accept", "application/octet-stream")
            .header("User-Agent", USER_AGENT)
            .get()
            .build()

        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Download APK fallito (HTTP ${response.code}).")
            }
            val finalUrl = response.request.url.toString()
            if (!isAllowedDownloadUrl(finalUrl, allowLoopbackForTests)) {
                throw SecurityException("Redirect di download non attendibile: $finalUrl")
            }

            val body = response.body ?: throw IOException("Corpo risposta APK vuoto.")
            val contentLength = body.contentLength().takeIf { it > 0L }
                ?: release.apkSizeBytes.takeIf { it > 0L }
                ?: -1L
            if (contentLength > MAX_APK_BYTES) {
                throw IOException("File APK troppo grande (${contentLength / (1024 * 1024)} MB).")
            }

            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            var lastReported = 0L

            try {
                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            downloaded += read
                            if (downloaded > MAX_APK_BYTES) {
                                throw IOException("Limite dimensione APK superato (${MAX_APK_BYTES / (1024 * 1024)} MB).")
                            }
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                            if (downloaded - lastReported >= 64 * 1024 || downloaded == contentLength) {
                                lastReported = downloaded
                                onProgress(downloaded, contentLength)
                            }
                        }
                        output.flush()
                    }
                }
                onProgress(downloaded, contentLength)

                if (downloaded == 0L) {
                    throw IOException("File APK scaricato vuoto.")
                }

                val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
                val expectedSha256 = release.expectedSha256?.lowercase(Locale.ROOT)
                if (expectedSha256 != null && actualSha256 != expectedSha256) {
                    throw SecurityException(
                        "Verifica SHA-256 fallita: il file scaricato non corrisponde al checksum della release.",
                    )
                }

                if (destinationFile.exists()) destinationFile.delete()
                if (!tempFile.renameTo(destinationFile)) {
                    tempFile.copyTo(destinationFile, overwrite = true)
                    tempFile.delete()
                }
                destinationFile
            } catch (err: Exception) {
                if (tempFile.exists()) tempFile.delete()
                throw err
            }
        }
    }

    private fun pickApkAsset(assets: JsonArray): JsonObject? {
        val objects = assets.mapNotNull { it as? JsonObject }
        return objects.firstOrNull {
            it.str("name").equals("app-release.apk", ignoreCase = true)
        } ?: objects.firstOrNull {
            it.str("name")?.endsWith(".apk", ignoreCase = true) == true
        }
    }

    private fun JsonObject.str(key: String): String? {
        val p = this[key] as? JsonPrimitive ?: return null
        if (p is JsonNull || !p.isString) return null
        return p.content.trim().takeIf { it.isNotEmpty() }
    }

    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    private fun JsonObject.longVal(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

    companion object {
        const val GITHUB_OWNER = "JCP8916"
        const val GITHUB_REPO = "SmartRecipes"
        const val DEFAULT_LATEST_RELEASE_URL =
            "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
        const val DEFAULT_RELEASES_PAGE_URL =
            "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
        private const val USER_AGENT = "SmartRecipes-Android"
        private const val MAX_APK_BYTES = 50L * 1024L * 1024L

        private val SHA256_NOTES_REGEX = Regex(
            pattern = """SHA-?256\s*:\s*`?([0-9a-fA-F]{64})`?""",
            option = RegexOption.IGNORE_CASE,
        )

        fun extractSha256FromNotes(notes: String?): String? {
            if (notes.isNullOrBlank()) return null
            return SHA256_NOTES_REGEX.find(notes)
                ?.groupValues
                ?.getOrNull(1)
                ?.lowercase(Locale.ROOT)
        }

        fun isAllowedDownloadUrl(rawUrl: String, allowLoopbackForTests: Boolean = false): Boolean {
            val parsed = rawUrl.toHttpUrlOrNull() ?: return false
            val host = parsed.host.lowercase(Locale.ROOT)
            if (allowLoopbackForTests && (host == "localhost" || host == "127.0.0.1")) {
                return parsed.scheme == "http" || parsed.scheme == "https"
            }
            if (parsed.scheme != "https") return false
            return host == "github.com" ||
                host == "api.github.com" ||
                host == "githubusercontent.com" ||
                host.endsWith(".githubusercontent.com")
        }

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}
