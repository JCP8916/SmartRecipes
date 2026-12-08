package com.local.smartrecipesbridge.core.update

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

@OptIn(ExperimentalCoroutinesApi::class)
class AppUpdateClientTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun semVer_comparesNumericAndPrereleaseVersionsCorrectly() {
        assertTrue(SemVer.isNewer("v1.0.1", "1.0.0"))
        assertTrue(SemVer.isNewer("v1.10.0", "1.2.0"))
        assertTrue(SemVer.isNewer("2.0.0", "1.9.9"))
        assertTrue(SemVer.isNewer("1.0.1", "1.0.1-beta.1"))
        assertFalse(SemVer.isNewer("v1.0.0", "1.0.0"))
        assertFalse(SemVer.isNewer("v1.0.0", "1.0.1"))
        assertFalse(SemVer.isNewer("1.0.1-rc.1", "1.0.1"))
        assertNull(SemVer.parse("not-a-version"))
    }

    @Test
    fun isAllowedDownloadUrl_enforcesHttpsAndGitHubHostsOnly() {
        assertTrue(
            AppUpdateClient.isAllowedDownloadUrl(
                "https://github.com/JCP8916/SmartRecipes/releases/download/v1.0.1/app-release.apk",
            ),
        )
        assertTrue(
            AppUpdateClient.isAllowedDownloadUrl(
                "https://objects.githubusercontent.com/github-production-release-asset-123/app-release.apk",
            ),
        )
        assertFalse(
            AppUpdateClient.isAllowedDownloadUrl(
                "http://github.com/JCP8916/SmartRecipes/releases/download/v1.0.1/app-release.apk",
            ),
        )
        assertFalse(
            AppUpdateClient.isAllowedDownloadUrl(
                "https://evil.example.com/app-release.apk",
            ),
        )
        assertFalse(
            AppUpdateClient.isAllowedDownloadUrl(
                "https://github.com.evil.example/app-release.apk",
            ),
        )
    }

    @Test
    fun fetchLatestRelease_parsesReleaseAndExtractsSha256() = runTest {
        val apkUrl = server.url("/download/app-release.apk").toString()
        val sha = "a".repeat(64)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody(
                    """
                    {
                      "tag_name": "v1.0.1",
                      "name": "SmartRecipes v1.0.1",
                      "draft": false,
                      "prerelease": false,
                      "html_url": "https://github.com/JCP8916/SmartRecipes/releases/tag/v1.0.1",
                      "body": "Aggiornamenti in-app.\n- SHA-256: `$sha`",
                      "assets": [
                        {"name": "notes.txt", "size": 100, "browser_download_url": "https://github.com/JCP8916/SmartRecipes/releases/download/v1.0.1/notes.txt"},
                        {"name": "app-release.apk", "size": 1800000, "browser_download_url": "$apkUrl"}
                      ]
                    }
                    """.trimIndent(),
                ),
        )

        val client = AppUpdateClient(
            latestReleaseApiUrl = server.url("/repos/JCP8916/SmartRecipes/releases/latest").toString(),
            allowLoopbackForTests = true,
        )
        val release = client.fetchLatestRelease()
        assertNotNull(release)
        assertEquals("v1.0.1", release!!.tagName)
        assertEquals("app-release.apk", release.apkFileName)
        assertEquals(apkUrl, release.apkDownloadUrl)
        assertEquals(sha, release.expectedSha256)

        val recorded = server.takeRequest()
        assertNull(recorded.getHeader("Cookie"))
        assertEquals("application/vnd.github+json", recorded.getHeader("Accept"))
    }

    @Test
    fun fetchLatestRelease_rejectsUntrustedAssetHost() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody(
                    """
                    {
                      "tag_name": "v1.0.1",
                      "draft": false,
                      "prerelease": false,
                      "assets": [
                        {"name": "app-release.apk", "size": 1000, "browser_download_url": "https://untrusted.example.org/app-release.apk"}
                      ]
                    }
                    """.trimIndent(),
                ),
        )

        val client = AppUpdateClient(
            latestReleaseApiUrl = server.url("/releases/latest").toString(),
            allowLoopbackForTests = true,
        )
        try {
            client.fetchLatestRelease()
            fail("Expected SecurityException for untrusted host")
        } catch (_: SecurityException) {
            // Expected
        }
    }

    @Test
    fun downloadApk_verifiesSha256AndFailsClosedOnMismatch() = runTest {
        val payload = "fake-signed-apk-bytes-for-unit-test".toByteArray()
        val expectedSha = MessageDigest.getInstance("SHA-256")
            .digest(payload)
            .joinToString("") { "%02x".format(it) }

        val downloadUrl = server.url("/app-release.apk").toString()
        val client = AppUpdateClient(
            latestReleaseApiUrl = server.url("/releases/latest").toString(),
            allowLoopbackForTests = true,
        )

        // 1) Matching SHA-256 succeeds
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(Buffer().write(payload)),
        )
        val validRelease = GitHubReleaseInfo(
            tagName = "v1.0.1",
            title = "v1.0.1",
            releaseNotes = "",
            htmlUrl = "https://github.com/JCP8916/SmartRecipes/releases/tag/v1.0.1",
            apkDownloadUrl = downloadUrl,
            apkFileName = "app-release.apk",
            apkSizeBytes = payload.size.toLong(),
            expectedSha256 = expectedSha,
        )
        val target = File(tempFolder.root, "updates/smartrecipes-v1.0.1.apk")
        var lastDownloaded = 0L
        val saved = client.downloadApk(validRelease, target) { downloaded, _ ->
            lastDownloaded = downloaded
        }
        assertTrue(saved.exists())
        assertEquals(payload.size.toLong(), saved.length())
        assertEquals(payload.size.toLong(), lastDownloaded)

        // 2) Mismatched SHA-256 throws SecurityException and leaves no corrupted file
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(Buffer().write(payload)),
        )
        val badTarget = File(tempFolder.root, "updates/bad.apk")
        try {
            client.downloadApk(validRelease.copy(expectedSha256 = "0".repeat(64)), badTarget)
            fail("Expected SecurityException on SHA-256 mismatch")
        } catch (_: SecurityException) {
            assertFalse(badTarget.exists())
        }
    }
}
