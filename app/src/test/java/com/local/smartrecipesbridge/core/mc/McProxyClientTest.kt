package com.local.smartrecipesbridge.core.mc

import com.local.smartrecipesbridge.core.auth.CookieStore
import com.local.smartrecipesbridge.core.auth.SessionCookieUtils
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.nio.charset.StandardCharsets
import java.util.Base64
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class McProxyClientTest {

    private lateinit var server: MockWebServer
    private lateinit var fakeCookieStore: InMemoryCookieStore
    private lateinit var client: McProxyClient

    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        fakeCookieStore = InMemoryCookieStore(
            "wordpress_logged_in_abc=tok123; lidl_sso_id_token=idtok456; wp-wpml_current_language=it",
        )
        client = McProxyClient(
            cookieStore = fakeCookieStore,
            config = McProtocolConfig(baseUrl = server.url("/").toString().trimEnd('/')),
            requestIdGenerator = { "req-fixed-uuid" },
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun getCurrentUser_sendsProxyEnvelopeAndRequiredHeaders() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{"user":{"id":42,"username":"chef_it"}}}"""),
        )

        val profile = client.getCurrentUser(locale = SupportedLocale.IT_IT)

        assertEquals("42", profile.id)
        assertEquals("chef_it", profile.username)
        assertEquals("chef_it", profile.displayLabel)

        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("/proxy-api", recorded.path)
        assertEquals("Mozilla/5.0", recorded.getHeader("User-Agent"))
        assertEquals("req-fixed-uuid", recorded.getHeader("X-Request-ID"))
        assertEquals(McProtocolConfig.DEFAULT_PROXY_BYPASS_TOKEN, recorded.getHeader("x-bypass-cdn"))
        assertEquals("web", recorded.getHeader("device-type"))
        assertEquals("it-IT", recorded.getHeader("Accept-Language"))
        assertTrue(recorded.getHeader("Referer")!!.endsWith("/it/create-recipe?devices=mc-smart"))
        assertEquals(fakeCookieStore.getCookie(), recorded.getHeader("Cookie"))
        assertNull(recorded.getHeader("X-CSRF-Token"))

        val bodyJson = json.parseToJsonElement(recorded.body.readUtf8()).jsonObject
        assertEquals("api/v1/users", bodyJson["endpoint"]?.jsonPrimitive?.content)
        assertEquals("GET", bodyJson["method"]?.jsonPrimitive?.content)
        assertEquals("it-IT", bodyJson["lang"]?.jsonPrimitive?.content)
        assertFalse(bodyJson.containsKey("payload"))
    }

    @Test
    fun getCurrentUser_fallsBackToGenericLabelWhenNameAndEmailMissingOrSyntheticLidl() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{"id":9876,"email":"00000000-0000-4000-8000-000000000000@fake.tecpal.lidl"}}"""),
        )

        val profile = client.getCurrentUser()
        assertEquals("9876", profile.id)
        assertEquals("Account My Lidl", profile.displayLabel)
    }

    @Test
    fun getCurrentUser_prefersApiDisplayNameAndFirstLastNameOverEmail() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{"id":10,"firstName":"Mario","lastName":"Rossi","email":"mario@example.com"}}"""),
        )
        val fromFirstLast = client.getCurrentUser()
        assertEquals("Mario Rossi", fromFirstLast.displayLabel)

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{"id":11,"displayName":"Chef Mario","firstName":"Mario","lastName":"Rossi"}}"""),
        )
        val fromDisplayName = client.getCurrentUser()
        assertEquals("Chef Mario", fromDisplayName.displayLabel)
    }

    @Test
    fun getCurrentUser_extractsNameOrEmailFromLidlOidcJwtWhenApiReturnsSyntheticEmail() = runTest {
        val header = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"alg":"RS256","typ":"JWT"}""".toByteArray(StandardCharsets.UTF_8))
        val namePayload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(
                """{"given_name":"Giulia","family_name":"Bianchi","email":"giulia.bianchi@example.com"}"""
                    .toByteArray(StandardCharsets.UTF_8),
            )
        fakeCookieStore.saveCookie(
            "wordpress_logged_in_abc=tok123; lidl_sso_id_token=$header.$namePayload.sig; wp-wpml_current_language=it",
        )

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{"id":9876,"email":"00000000-0000-4000-8000-000000000000@fake.tecpal.lidl"}}"""),
        )
        val withJwtName = client.getCurrentUser()
        assertEquals("Giulia Bianchi", withJwtName.displayLabel)

        val emailOnlyPayload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"email":"giulia.bianchi@example.com"}""".toByteArray(StandardCharsets.UTF_8))
        fakeCookieStore.saveCookie(
            "wordpress_logged_in_abc=tok123; lidl_sso_id_token=$header.$emailOnlyPayload.sig; wp-wpml_current_language=it",
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{"id":9876,"email":"00000000-0000-4000-8000-000000000000@fake.tecpal.lidl"}}"""),
        )
        val withJwtEmail = client.getCurrentUser()
        assertEquals("giulia.bianchi@example.com", withJwtEmail.displayLabel)
    }

    @Test
    fun listDrafts_sendsLocalizedRefererAndParsesRecipes() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody(
                    """{"code":0,"data":{"recipes":[{"id":101,"title":"Risotto","status":"private-publish"}],"total":5,"totalPage":5}}""",
                ),
        )

        val page = client.listDrafts(page = 1, size = 1, locale = SupportedLocale.FR_FR)

        assertEquals(1, page.recipes.size)
        assertEquals("101", page.recipes[0].id)
        assertEquals("Risotto", page.recipes[0].title)
        assertEquals("private-publish", page.recipes[0].status)
        assertEquals(5, page.total)
        assertEquals(5, page.totalPage)

        val recorded = server.takeRequest()
        assertTrue(recorded.getHeader("Referer")!!.endsWith("/fr/creer-une-recette?devices=mc-smart"))
        val bodyJson = json.parseToJsonElement(recorded.body.readUtf8()).jsonObject
        val endpoint = bodyJson["endpoint"]?.jsonPrimitive?.content.orEmpty()
        assertTrue(endpoint.startsWith("api/v3/auth/user/recipes?"))
        assertTrue(endpoint.contains("size=1"))
        assertTrue(endpoint.contains("page=1"))
        assertTrue(endpoint.contains("draft"))
        assertTrue(endpoint.contains("private-publish"))
    }

    @Test
    fun http200WithCode110002_throwsSessionExpired() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":110002,"message":"Token expired"}"""),
        )

        try {
            client.getCurrentUser()
            fail("Expected SessionExpired")
        } catch (err: McApiError.SessionExpired) {
            assertEquals(110002, err.apiCode)
            assertEquals(200, err.httpStatus)
        }
    }

    @Test
    fun http200WithExpiredAuthCookieExceptionMessage_throwsSessionExpired() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":999,"message":"ExpiredAuthCookieException"}"""),
        )

        try {
            client.getCurrentUser()
            fail("Expected SessionExpired")
        } catch (err: McApiError.SessionExpired) {
            assertEquals("ExpiredAuthCookieException", err.message)
        }
    }

    @Test
    fun http401_throwsSessionExpired() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized"))

        try {
            client.getCurrentUser()
            fail("Expected SessionExpired")
        } catch (err: McApiError.SessionExpired) {
            assertEquals(401, err.httpStatus)
        }
    }

    @Test
    fun htmlLoginResponse_throwsSessionExpired() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/html; charset=utf-8")
                .setBody("<!DOCTYPE html><html><body>Login</body></html>"),
        )

        try {
            client.getCurrentUser()
            fail("Expected SessionExpired")
        } catch (err: McApiError.SessionExpired) {
            assertEquals(200, err.httpStatus)
        }
    }

    @Test
    fun http403_throwsApiBlockedOrChangedInsteadOfSessionExpired() = runTest {
        server.enqueue(MockResponse().setResponseCode(403).setBody("Forbidden by WAF"))

        try {
            client.getCurrentUser()
            fail("Expected ApiBlockedOrChanged")
        } catch (err: McApiError.ApiBlockedOrChanged) {
            assertEquals(403, err.httpStatus)
        }
    }

    @Test
    fun malformedVendorResponse_throwsApiBlockedOrChanged() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":"not-a-number"}"""),
        )

        try {
            client.getCurrentUser()
            fail("Expected ApiBlockedOrChanged")
        } catch (_: McApiError.ApiBlockedOrChanged) {
            // Expected
        }
    }

    @Test
    fun createRecipe_code40008_retriesAutomaticallyWithEmptyCategoryIds() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":40008,"message":"Invalid category"}"""),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{"recipe":{"id":777}}}"""),
        )

        val payload = buildJsonObject {
            put("title", "Risotto")
            put("categoryIds", buildJsonArray { add(json.parseToJsonElement("260")) })
        }

        val recipeId = client.createRecipe(payload, SupportedLocale.IT_IT)
        assertEquals("777", recipeId)

        val firstReq = json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val secondReq = json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals(1, firstReq["payload"]!!.jsonObject["categoryIds"]!!.jsonArray.size)
        assertEquals(0, secondReq["payload"]!!.jsonObject["categoryIds"]!!.jsonArray.size)
    }

    @Test
    fun setRecipeStatus_patchTrashAndCode40004() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{}}"""),
        )
        client.setRecipeStatus("55", "trash", SupportedLocale.CS_CZ)

        val trashReq = server.takeRequest()
        assertTrue(trashReq.getHeader("Referer")!!.endsWith("/cs/vytvorit-recept?devices=mc-smart&recipe-id=55"))
        val trashBody = json.parseToJsonElement(trashReq.body.readUtf8()).jsonObject
        assertEquals("PATCH", trashBody["method"]?.jsonPrimitive?.content)
        assertEquals("api/v3/auth/user/recipes/55", trashBody["endpoint"]?.jsonPrimitive?.content)
        assertEquals("trash", trashBody["payload"]?.jsonObject?.get("status")?.jsonPrimitive?.content)

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":40004,"message":"Unnamed ingredient group"}"""),
        )
        try {
            client.setRecipeStatus("55", "private-publish", SupportedLocale.IT_IT)
            fail("Expected ServerValidationError")
        } catch (err: McApiError.ServerValidationError) {
            assertEquals(40004, err.apiCode)
        }
    }

    @Test
    fun sessionCookieUtils_validatesAndSynthesizesWpmlLanguage() {
        val merged = SessionCookieUtils.mergeCookieHeaders(
            "PHPSESSID=abc; wordpress_logged_in_12345=secret",
            "lidl_sso_id_token=jwt_val",
        )
        assertTrue(SessionCookieUtils.hasRequiredSessionCookies(merged))
        val withLang = SessionCookieUtils.ensureWpmlLanguageCookie(merged, SupportedLocale.IT_IT)
        assertTrue(withLang.contains("wp-wpml_current_language=it"))
        assertFalse(SessionCookieUtils.hasRequiredSessionCookies("PHPSESSID=abc"))
    }

    @Test
    fun catalogs_exposesExpectedItalianAndUpstreamConstants() {
        assertEquals(23, McCatalogs.validCategoryIds.size)
        assertEquals(109, SupportedLocale.IT_IT.complexityEasyId)
        assertEquals(100, SupportedLocale.IT_IT.complexityMediumId)
        assertEquals(105, SupportedLocale.IT_IT.complexityHardId)
        assertEquals("Ingredienti", SupportedLocale.IT_IT.defaultIngredientGroupName)
        assertEquals(
            "https://www.monsieur-cuisine.com/it/sso/login?redirect_uri=https%3A%2F%2Fwww.monsieur-cuisine.com%2Fit%2Fcreate-recipe",
            McCatalogs.ssoLoginUrl(SupportedLocale.IT_IT),
        )
    }

    private class InMemoryCookieStore(private var value: String?) : CookieStore {
        override fun getCookie(): String? = value
        override fun saveCookie(cookie: String) {
            value = cookie
        }

        override fun clear() {
            value = null
        }
    }
}
