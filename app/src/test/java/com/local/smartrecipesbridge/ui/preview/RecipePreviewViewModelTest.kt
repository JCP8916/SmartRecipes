package com.local.smartrecipesbridge.ui.preview

import com.local.smartrecipesbridge.core.auth.CookieStore
import com.local.smartrecipesbridge.core.mc.McProtocolConfig
import com.local.smartrecipesbridge.core.mc.McProxyClient
import com.local.smartrecipesbridge.core.mc.SupportedLocale
import com.local.smartrecipesbridge.core.storage.PendingRecipeEntry
import com.local.smartrecipesbridge.core.storage.PendingRecipeStore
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecipePreviewViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var server: MockWebServer
    private lateinit var pendingStore: FakePendingRecipeStore
    private lateinit var prefsStore: FakePreferencesStore
    private lateinit var cookieStore: FakeCookieStore
    private lateinit var proxyClient: McProxyClient
    private val json = Json { ignoreUnknownKeys = true }

    private val validSoupJson: String by lazy {
        javaClass.classLoader!!.getResource("upstream_valid_soup_input.json")!!.readText()
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        server = MockWebServer()
        server.start()
        pendingStore = FakePendingRecipeStore(PendingRecipeEntry(rawJson = validSoupJson))
        prefsStore = FakePreferencesStore(
            UserPreferences(
                defaultLocale = SupportedLocale.EN_US,
                hasFoodProcessor = false,
                defaultPublishMode = PublishMode.PRIVATE_PUBLISH,
            ),
        )
        cookieStore = FakeCookieStore("wordpress_logged_in_1=ok; lidl_sso_id_token=tok")
        proxyClient = McProxyClient(
            cookieStore = cookieStore,
            config = McProtocolConfig(baseUrl = server.url("/").toString().trimEnd('/')),
            ioDispatcher = testDispatcher,
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
        Dispatchers.resetMain()
    }

    @Test
    fun submitRecipe_privatePublishSuccess_createsDraftPatchesStatusAndClearsCache() = runTest(testDispatcher) {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{"recipe":{"id":501}}}"""),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{}}"""),
        )

        val vm = RecipePreviewViewModel(pendingStore, prefsStore, proxyClient)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.canSubmit)

        vm.submitRecipe()
        // Immediate second tap must be ignored by CTA lock.
        vm.submitRecipe()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(UploadState.Success("501", publishedPrivately = true), state.uploadState)
        assertNull("Cache must be cleared on success", pendingStore.load())
        assertEquals(2, server.requestCount)

        val req1 = json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val req2 = json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals("POST", req1["method"]?.jsonPrimitive?.content)
        assertEquals("api/v3/auth/user/recipes/", req1["endpoint"]?.jsonPrimitive?.content)
        assertEquals("PATCH", req2["method"]?.jsonPrimitive?.content)
        assertEquals("api/v3/auth/user/recipes/501", req2["endpoint"]?.jsonPrimitive?.content)
        assertEquals("private-publish", req2["payload"]?.jsonObject?.get("status")?.jsonPrimitive?.content)
    }

    @Test
    fun submitRecipe_draftOnlyMode_skipsPatchCall() = runTest(testDispatcher) {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{"recipe":{"id":601}}}"""),
        )

        val vm = RecipePreviewViewModel(pendingStore, prefsStore, proxyClient)
        advanceUntilIdle()
        vm.selectPublishMode(PublishMode.DRAFT)
        vm.submitRecipe()
        advanceUntilIdle()

        assertEquals(UploadState.Success("601", publishedPrivately = false), vm.uiState.value.uploadState)
        assertEquals(1, server.requestCount)
        assertNull(pendingStore.load())
    }

    @Test
    fun partialFailureOnPatch_preservesDraftIdAndRetryCallsOnlyPatchWithoutDuplicateDraft() = runTest(testDispatcher) {
        // 1. createRecipe succeeds with ID 701
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{"recipe":{"id":701}}}"""),
        )
        // 2. PATCH private-publish fails transiently (HTTP 500)
        server.enqueue(
            MockResponse()
                .setResponseCode(500)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":500,"message":"Temporary failure"}"""),
        )
        // 3. Retry PATCH succeeds
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":0,"data":{}}"""),
        )

        val vm = RecipePreviewViewModel(pendingStore, prefsStore, proxyClient)
        advanceUntilIdle()
        vm.submitRecipe()
        advanceUntilIdle()

        val afterPartial = vm.uiState.value
        assertTrue(afterPartial.uploadState is UploadState.PartialPublishFailure)
        assertEquals("701", afterPartial.createdDraftId)
        assertEquals("701", pendingStore.load()?.createdDraftId)

        // Simulate process death by recreating ViewModel from persisted cache!
        val restoredVm = RecipePreviewViewModel(pendingStore, prefsStore, proxyClient)
        advanceUntilIdle()
        assertEquals("701", restoredVm.uiState.value.createdDraftId)
        assertTrue(restoredVm.uiState.value.uploadState is UploadState.PartialPublishFailure)

        restoredVm.retryPrivatePublish()
        advanceUntilIdle()

        assertEquals(UploadState.Success("701", publishedPrivately = true), restoredVm.uiState.value.uploadState)
        assertNull(pendingStore.load())
        assertEquals(3, server.requestCount)

        server.takeRequest() // POST create
        server.takeRequest() // failed PATCH
        val retryReq = json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals("PATCH", retryReq["method"]?.jsonPrimitive?.content)
        assertEquals("api/v3/auth/user/recipes/701", retryReq["endpoint"]?.jsonPrimitive?.content)
    }

    @Test
    fun sessionExpiredDuringCreate_preservesRecipeAndSignalsReauth() = runTest(testDispatcher) {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"code":110002,"message":"ExpiredAuthCookieException"}"""),
        )

        val vm = RecipePreviewViewModel(pendingStore, prefsStore, proxyClient)
        advanceUntilIdle()
        vm.submitRecipe()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertNotNull(state.pendingReauthReason)
        assertNotNull("Recipe must stay cached across re-login", pendingStore.load())
        assertNull(state.createdDraftId)

        vm.consumeReauthNavigation()
        vm.onReauthenticated()
        assertNotNull(vm.uiState.value.infoBanner)
        assertNull(vm.uiState.value.pendingReauthReason)
    }

    @Test
    fun invalidRecipe_disablesSubmitAndBuildsGeminiErrorReport() = runTest(testDispatcher) {
        val invalidSpeedJson = validSoupJson.replace("\"speed\": 1", "\"speed\": 6")
        pendingStore.save(PendingRecipeEntry(rawJson = invalidSpeedJson))

        val vm = RecipePreviewViewModel(pendingStore, prefsStore, proxyClient)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.validation.isValid)
        assertFalse(vm.uiState.value.canSubmit)
        val report = vm.buildErrorsReportForGemini()
        assertNotNull(report)
        assertTrue(report!!.contains("/servingSize/steps/6/mode/speed"))
    }

    private class FakePendingRecipeStore(private var entry: PendingRecipeEntry? = null) : PendingRecipeStore {
        override fun load(): PendingRecipeEntry? = entry
        override fun save(entry: PendingRecipeEntry) {
            this.entry = entry
        }

        override fun updateCreatedDraftId(draftId: String?) {
            entry = entry?.copy(createdDraftId = draftId)
        }

        override fun clear() {
            entry = null
        }
    }

    private class FakePreferencesStore(initial: UserPreferences) : UserPreferencesStore {
        private val flow = MutableStateFlow(initial)
        override val preferencesFlow: Flow<UserPreferences> = flow
        override suspend fun getSnapshot(): UserPreferences = flow.value
        override suspend fun setDefaultLocale(locale: SupportedLocale) {
            flow.value = flow.value.copy(defaultLocale = locale)
        }

        override suspend fun setHasFoodProcessor(enabled: Boolean) {
            flow.value = flow.value.copy(hasFoodProcessor = enabled)
        }

        override suspend fun setDefaultPublishMode(mode: PublishMode) {
            flow.value = flow.value.copy(defaultPublishMode = mode)
        }
    }

    private class FakeCookieStore(private var value: String?) : CookieStore {
        override fun getCookie(): String? = value
        override fun saveCookie(cookie: String) {
            value = cookie
        }

        override fun clear() {
            value = null
        }
    }
}
