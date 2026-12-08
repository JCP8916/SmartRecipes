package com.local.smartrecipesbridge.ui.library

import com.local.smartrecipesbridge.core.auth.CookieStore
import com.local.smartrecipesbridge.core.mc.McProtocolConfig
import com.local.smartrecipesbridge.core.mc.McProxyClient
import com.local.smartrecipesbridge.core.mc.SupportedLocale
import com.local.smartrecipesbridge.core.storage.PublishMode
import com.local.smartrecipesbridge.core.storage.UserPreferences
import com.local.smartrecipesbridge.core.storage.UserPreferencesStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AccountRecipesViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var server: MockWebServer
    private lateinit var proxyClient: McProxyClient
    private lateinit var prefsStore: FakePrefsStore
    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        server = MockWebServer().apply { start() }
        val cookieStore = object : CookieStore {
            override fun getCookie(): String = "wordpress_logged_in_1=ok; lidl_sso_id_token=jwt"
            override fun saveCookie(cookie: String) = Unit
            override fun clear() = Unit
        }
        proxyClient = McProxyClient(
            cookieStore = cookieStore,
            config = McProtocolConfig(baseUrl = server.url("/").toString().trimEnd('/')),
            ioDispatcher = testDispatcher,
        )
        prefsStore = FakePrefsStore()
    }

    @After
    fun tearDown() {
        server.shutdown()
        Dispatchers.resetMain()
    }

    @Test
    fun loadsPagesAndMovesRecipeToTrashViaPatch() = runTest(testDispatcher) {
        // Page 1 of 2
        server.enqueue(
            MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{"recipes":[{"id":1,"title":"Risotto","status":"private-publish"}],"total":2,"totalPage":2}}"""),
        )
        // Page 2 of 2
        server.enqueue(
            MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{"recipes":[{"id":2,"title":"Bozza Zuppa","status":"draft"}],"total":2,"totalPage":2}}"""),
        )
        // PATCH status: trash
        server.enqueue(
            MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{}}"""),
        )

        val vm = AccountRecipesViewModel(proxyClient, prefsStore)
        advanceUntilIdle()

        assertEquals(1, vm.uiState.value.recipes.size)
        assertTrue(vm.uiState.value.canLoadMore)

        vm.loadMore()
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.recipes.size)
        assertFalse(vm.uiState.value.canLoadMore)

        val draftTarget = vm.uiState.value.recipes[1]
        vm.requestTrashConfirmation(draftTarget)
        assertEquals("2", vm.uiState.value.confirmTrashRecipe?.id)

        vm.confirmMoveToTrash()
        advanceUntilIdle()

        assertEquals(1, vm.uiState.value.recipes.size)
        assertEquals("1", vm.uiState.value.recipes[0].id)

        server.takeRequest() // page 1
        server.takeRequest() // page 2
        val trashReq = json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals("PATCH", trashReq["method"]?.jsonPrimitive?.content)
        assertEquals("api/v3/auth/user/recipes/2", trashReq["endpoint"]?.jsonPrimitive?.content)
        assertEquals("trash", trashReq["payload"]?.jsonObject?.get("status")?.jsonPrimitive?.content)
    }

    private class FakePrefsStore : UserPreferencesStore {
        private val flow = MutableStateFlow(UserPreferences(defaultLocale = SupportedLocale.IT_IT))
        override val preferencesFlow: Flow<UserPreferences> = flow
        override suspend fun getSnapshot(): UserPreferences = flow.value
        override suspend fun setDefaultLocale(locale: SupportedLocale) = Unit
        override suspend fun setHasFoodProcessor(enabled: Boolean) = Unit
        override suspend fun setDefaultPublishMode(mode: PublishMode) = Unit
    }
}
