package com.local.smartrecipesbridge.core.mc

import com.local.smartrecipesbridge.core.auth.CookieStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PresignedMediaUploadTest {

    private lateinit var mcProxyServer: MockWebServer
    private lateinit var presignedStorageServer: MockWebServer
    private lateinit var proxyClient: McProxyClient
    private lateinit var presignedMediaClient: PresignedMediaClient

    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        mcProxyServer = MockWebServer().apply { start() }
        presignedStorageServer = MockWebServer().apply { start() }

        var counter = 0
        val cookieStore = object : CookieStore {
            override fun getCookie(): String = "wordpress_logged_in_1=secret_session; lidl_sso_id_token=secret_jwt"
            override fun saveCookie(cookie: String) = Unit
            override fun clear() = Unit
        }
        proxyClient = McProxyClient(
            cookieStore = cookieStore,
            config = McProtocolConfig(baseUrl = mcProxyServer.url("/").toString().trimEnd('/')),
            requestIdGenerator = { "uuid-${++counter}" },
        )
        presignedMediaClient = PresignedMediaClient()
    }

    @After
    fun tearDown() {
        mcProxyServer.shutdown()
        presignedStorageServer.shutdown()
    }

    @Test
    fun uploadRecipeImage_runs3StepFlowWithoutLeakingCookiesToPresignedPut() = runTest {
        val detailsPutUrl = presignedStorageServer.url("/presigned/details.jpg").toString()
        val thumbPutUrl = presignedStorageServer.url("/presigned/thumbnail.jpg").toString()
        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x11, 0x22, 0xFF.toByte(), 0xD9.toByte())

        // 1. Two upload-url responses from /proxy-api
        mcProxyServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{"url":"$detailsPutUrl","mediaId":901}}"""),
        )
        mcProxyServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{"url":"$thumbPutUrl","mediaId":902}}"""),
        )
        // 2. Two presigned binary PUT responses on separate storage host
        presignedStorageServer.enqueue(MockResponse().setResponseCode(200))
        presignedStorageServer.enqueue(MockResponse().setResponseCode(200))
        // 3. First poll not ready (missing url), second poll ready
        mcProxyServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{"media":[{"id":901}]}}"""),
        )
        mcProxyServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{"media":[{"id":901,"url":"https://cdn/901.jpg"},{"id":902,"url":"https://cdn/902.jpg"}]}}"""),
        )

        val result = proxyClient.uploadRecipeImage(
            jpegBytes = fakeJpeg,
            presignedMediaClient = presignedMediaClient,
            locale = SupportedLocale.IT_IT,
            pollAttempts = 3,
            pollDelayMs = 1L,
        )

        assertEquals(901, result.detailsMediaId)
        assertEquals(902, result.thumbnailMediaId)

        // Verify upload-url requests on MC proxy
        val req1 = json.parseToJsonElement(mcProxyServer.takeRequest().body.readUtf8()).jsonObject
        val req2 = json.parseToJsonElement(mcProxyServer.takeRequest().body.readUtf8()).jsonObject
        assertEquals("api/v1/media/image/upload-url", req1["endpoint"]?.jsonPrimitive?.content)
        assertTrue(req1["payload"]!!.jsonObject["fileName"]!!.jsonPrimitive.content.endsWith("_details.jpeg"))
        assertTrue(req2["payload"]!!.jsonObject["fileName"]!!.jsonPrimitive.content.endsWith("_thumbnail.jpeg"))

        // Verify 2 PUT requests on external storage host NEVER leak MC cookies or proxy headers!
        val put1 = presignedStorageServer.takeRequest()
        val put2 = presignedStorageServer.takeRequest()
        for (put in listOf(put1, put2)) {
            assertEquals("PUT", put.method)
            assertEquals("image/jpeg", put.getHeader("Content-Type")?.substringBefore(';'))
            assertNull("Cookie MUST NOT be sent to presigned URL", put.getHeader("Cookie"))
            assertNull("x-bypass-cdn MUST NOT be sent to presigned URL", put.getHeader("x-bypass-cdn"))
            assertNull("device-type MUST NOT be sent to presigned URL", put.getHeader("device-type"))
            assertArrayEquals(fakeJpeg, put.body.readByteArray())
        }

        // Verify 2 polling calls on /proxy-api
        val poll1 = json.parseToJsonElement(mcProxyServer.takeRequest().body.readUtf8()).jsonObject
        val poll2 = json.parseToJsonElement(mcProxyServer.takeRequest().body.readUtf8()).jsonObject
        assertTrue(poll1["endpoint"]!!.jsonPrimitive.content.startsWith("api/v1/media?"))
        assertTrue(poll2["endpoint"]!!.jsonPrimitive.content.contains("901"))
        assertTrue(poll2["endpoint"]!!.jsonPrimitive.content.contains("902"))
    }

    @Test
    fun uploadRecipeImage_proceedsWithObtainedMediaIdsWhenWaitForMediaTimesOut() = runTest {
        val detailsPutUrl = presignedStorageServer.url("/presigned/d.jpg").toString()
        val thumbPutUrl = presignedStorageServer.url("/presigned/t.jpg").toString()

        mcProxyServer.enqueue(
            MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{"url":"$detailsPutUrl","mediaId":11}}"""),
        )
        mcProxyServer.enqueue(
            MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{"url":"$thumbPutUrl","mediaId":12}}"""),
        )
        presignedStorageServer.enqueue(MockResponse().setResponseCode(200))
        presignedStorageServer.enqueue(MockResponse().setResponseCode(200))
        // Two empty poll responses -> timeout after 2 attempts
        mcProxyServer.enqueue(
            MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{"media":[]}}"""),
        )
        mcProxyServer.enqueue(
            MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{"media":[]}}"""),
        )

        val result = proxyClient.uploadRecipeImage(
            jpegBytes = byteArrayOf(1, 2, 3),
            presignedMediaClient = presignedMediaClient,
            locale = SupportedLocale.IT_IT,
            pollAttempts = 2,
            pollDelayMs = 1L,
        )

        assertEquals(11, result.detailsMediaId)
        assertEquals(12, result.thumbnailMediaId)
    }
}
