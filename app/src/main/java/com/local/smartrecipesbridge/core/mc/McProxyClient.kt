package com.local.smartrecipesbridge.core.mc

import com.local.smartrecipesbridge.core.auth.CookieStore
import com.local.smartrecipesbridge.core.auth.SessionCookieUtils
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.TimeUnit

enum class RecipeListFilter {
    ALL,
    DRAFT,
    PRIVATE_PUBLISH,
}

data class McUserProfile(
    val id: String?,
    val displayName: String? = null,
    val nickname: String? = null,
    val firstName: String? = null,
    val lastName: String? = null,
    val username: String? = null,
    val email: String? = null,
    val name: String? = null,
    val jwtName: String? = null,
    val jwtEmail: String? = null,
) {
    /**
     * Resolves the best human-readable label for the My Lidl account:
     * 1) Real account display/full name (from api/v1/users or OIDC JWT claims)
     * 2) Real email address (from api/v1/users or OIDC JWT claims, filtering synthetic @fake.tecpal.lidl)
     * 3) Generic "Account My Lidl" fallback (never exposes synthetic UUIDs or raw numeric IDs)
     */
    val displayLabel: String
        get() {
            val fullName = listOfNotNull(
                firstName?.trim()?.takeIf { it.isNotEmpty() },
                lastName?.trim()?.takeIf { it.isNotEmpty() },
            ).joinToString(" ").takeIf { it.isNotEmpty() }

            val nameCandidates = listOf(
                displayName,
                nickname,
                fullName,
                name,
                jwtName,
            )
            nameCandidates.firstOrNull { isUsableIdentityValue(it) }?.let { return it!!.trim() }

            val emailOrUsernameCandidates = listOf(
                email,
                jwtEmail,
                username,
            )
            emailOrUsernameCandidates.firstOrNull { isUsableIdentityValue(it) }?.let { return it!!.trim() }

            return "Account My Lidl"
        }

    private fun isUsableIdentityValue(value: String?): Boolean {
        val trimmed = value?.trim() ?: return false
        if (trimmed.isEmpty()) return false
        if (trimmed.endsWith(SYNTHETIC_LIDL_EMAIL_SUFFIX, ignoreCase = true)) return false
        if (UUID_REGEX.matches(trimmed)) return false
        return true
    }

    companion object {
        private const val SYNTHETIC_LIDL_EMAIL_SUFFIX = "@fake.tecpal.lidl"
        private val UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    }
}

data class McRecipeSummary(
    val id: String,
    val title: String,
    val status: String?,
    val thumbnailUrl: String? = null,
)

data class McImageUploadTarget(
    val url: String,
    val mediaId: Int,
)

data class McUploadedMediaIds(
    val detailsMediaId: Int,
    val thumbnailMediaId: Int,
)

data class McRecipeListPage(
    val recipes: List<McRecipeSummary>,
    val total: Int?,
    val totalPage: Int?,
)

/**
 * Direct OkHttp 4.x client for the single Monsieur Cuisine RPC gateway:
 *   POST https://www.monsieur-cuisine.com/proxy-api
 *
 * Scopes session cookies strictly to /proxy-api requests and validates vendor
 * response envelopes to detect expired sessions (HTTP 401, code 110002,
 * ExpiredAuthCookieException, HTML login redirects) separately from WAF/403
 * or breaking vendor schema changes.
 */
class McProxyClient(
    private val cookieStore: CookieStore,
    private val config: McProtocolConfig = McProtocolConfig(),
    httpClient: OkHttpClient? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val requestIdGenerator: () -> String = { UUID.randomUUID().toString() },
    private val debugLogger: ((String) -> Unit)? = null,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = false
    }

    private val client: OkHttpClient = (httpClient?.newBuilder() ?: OkHttpClient.Builder())
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(config.connectTimeoutSeconds, TimeUnit.SECONDS)
        .readTimeout(config.readTimeoutSeconds, TimeUnit.SECONDS)
        .writeTimeout(config.writeTimeoutSeconds, TimeUnit.SECONDS)
        .build()

    suspend fun getCurrentUser(
        locale: SupportedLocale = SupportedLocale.IT_IT,
        cookieOverride: String? = null,
    ): McUserProfile {
        val effectiveCookie = cookieOverride ?: cookieStore.getCookie()
        val root = proxy(
            endpoint = "api/v1/users",
            method = "GET",
            locale = locale,
            cookieOverride = cookieOverride,
        )
        val data = root["data"] as? JsonObject
        val user = (data?.get("user") as? JsonObject) ?: data ?: root
        assertUserShape(user, "api/v1/users")

        val jwtIdentity = SessionCookieUtils.extractOidcIdentityFromCookie(effectiveCookie)
        val nestedProfile = user["profile"] as? JsonObject

        return McUserProfile(
            id = user.stringOrNumber("id"),
            displayName = user.optionalString("displayName")
                ?: user.optionalString("display_name")
                ?: nestedProfile?.optionalString("displayName"),
            nickname = user.optionalString("nickname")
                ?: user.optionalString("nickName")
                ?: nestedProfile?.optionalString("nickname"),
            firstName = user.optionalString("firstName")
                ?: user.optionalString("first_name")
                ?: user.optionalString("givenName")
                ?: nestedProfile?.optionalString("firstName"),
            lastName = user.optionalString("lastName")
                ?: user.optionalString("last_name")
                ?: user.optionalString("familyName")
                ?: nestedProfile?.optionalString("lastName"),
            username = user.optionalString("username") ?: user.optionalString("userName"),
            email = user.optionalString("email") ?: nestedProfile?.optionalString("email"),
            name = user.optionalString("name") ?: user.optionalString("fullName"),
            jwtName = jwtIdentity?.name ?: jwtIdentity?.preferredUsername,
            jwtEmail = jwtIdentity?.email,
        )
    }

    suspend fun listDrafts(
        page: Int = 1,
        size: Int = 20,
        status: RecipeListFilter = RecipeListFilter.ALL,
        locale: SupportedLocale = SupportedLocale.IT_IT,
    ): McRecipeListPage {
        val queryParts = mutableListOf(
            "size=${encodeQuery(size.toString())}",
            "page=${encodeQuery(page.toString())}",
        )
        when (status) {
            RecipeListFilter.ALL -> {
                queryParts += "${encodeQuery("filters[status][]")}=draft"
                queryParts += "${encodeQuery("filters[status][]")}=private-publish"
            }
            RecipeListFilter.DRAFT -> {
                queryParts += "${encodeQuery("filters[status][]")}=draft"
            }
            RecipeListFilter.PRIVATE_PUBLISH -> {
                queryParts += "${encodeQuery("filters[status][]")}=private-publish"
            }
        }
        val endpoint = "api/v3/auth/user/recipes?${queryParts.joinToString("&")}"
        val root = proxy(
            endpoint = endpoint,
            method = "GET",
            locale = locale,
            referer = McCatalogs.createRecipeUrl(locale, config.baseUrl),
        )
        assertDraftListShape(root, endpoint)

        val data = root["data"] as? JsonObject
        val recipesJson = data?.get("recipes") as? JsonArray
        val summaries = recipesJson?.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj.stringOrNumber("id") ?: return@mapNotNull null
            val title = obj.optionalString("title") ?: ""
            val itemStatus = obj.optionalString("status")
            val thumbUrl = extractThumbnailUrl(obj)
            McRecipeSummary(id = id, title = title, status = itemStatus, thumbnailUrl = thumbUrl)
        }.orEmpty()

        return McRecipeListPage(
            recipes = summaries,
            total = data?.optionalInt("total"),
            totalPage = data?.optionalInt("totalPage"),
        )
    }

    suspend fun createRecipe(
        payload: JsonObject,
        locale: SupportedLocale,
        retryWithoutCategoriesOn40008: Boolean = true,
    ): String {
        val endpoint = "api/v3/auth/user/recipes/"
        val referer = McCatalogs.createRecipeUrl(locale, config.baseUrl)
        val root = try {
            proxy(
                endpoint = endpoint,
                method = "POST",
                locale = locale,
                payload = payload,
                referer = referer,
            )
        } catch (err: McApiError.RejectedCategories) {
            val currentCategories = payload["categoryIds"] as? JsonArray
            if (retryWithoutCategoriesOn40008 && !currentCategories.isNullOrEmpty()) {
                val strippedPayload = JsonObject(payload + ("categoryIds" to JsonArray(emptyList())))
                proxy(
                    endpoint = endpoint,
                    method = "POST",
                    locale = locale,
                    payload = strippedPayload,
                    referer = referer,
                )
            } else {
                throw err
            }
        }
        val data = root["data"] as? JsonObject
        val recipe = (data?.get("recipe") as? JsonObject) ?: data ?: root
        val id = recipe.stringOrNumber("id")
            ?: throw McApiError.ApiBlockedOrChanged(
                message = "Risposta createRecipe priva di campo id.",
                endpoint = endpoint,
            )
        return id
    }

    suspend fun setRecipeStatus(
        recipeId: String,
        status: String,
        locale: SupportedLocale,
    ) {
        val endpoint = "api/v3/auth/user/recipes/$recipeId"
        proxy(
            endpoint = endpoint,
            method = "PATCH",
            locale = locale,
            payload = buildJsonObject { put("status", status) },
            referer = McCatalogs.recipeUrl(recipeId, locale, config.baseUrl),
        )
    }

    suspend fun requestImageUploadUrl(
        fileName: String,
        mimeType: String = "image/jpeg",
        locale: SupportedLocale = SupportedLocale.IT_IT,
    ): McImageUploadTarget {
        val endpoint = "api/v1/media/image/upload-url"
        val root = proxy(
            endpoint = endpoint,
            method = "POST",
            locale = locale,
            payload = buildJsonObject {
                put("fileName", fileName)
                put("mimeType", mimeType)
            },
            referer = McCatalogs.createRecipeUrl(locale, config.baseUrl),
        )
        val data = (root["data"] as? JsonObject) ?: root
        val url = data.optionalString("url")
        val mediaId = data.optionalInt("mediaId")
        if (url.isNullOrBlank() || mediaId == null) {
            throw McApiError.ApiBlockedOrChanged(
                message = "Forma risposta api/v1/media/image/upload-url modificata: url o mediaId mancanti.",
                endpoint = endpoint,
            )
        }
        return McImageUploadTarget(url = url, mediaId = mediaId)
    }

    suspend fun getMedia(
        mediaIds: List<Int>,
        locale: SupportedLocale = SupportedLocale.IT_IT,
    ): List<Pair<String?, String?>> {
        val query = mediaIds.joinToString("&") { id -> "ids[]=${encodeQuery(id.toString())}" }
        val endpoint = "api/v1/media?$query"
        val root = proxy(
            endpoint = endpoint,
            method = "GET",
            locale = locale,
        )
        val dataObj = root["data"] as? JsonObject
        val mediaArr = (dataObj?.get("media") as? JsonArray)
            ?: (root["data"] as? JsonArray)
            ?: (root["media"] as? JsonArray)
            ?: throw McApiError.ApiBlockedOrChanged(
                message = "Forma risposta api/v1/media modificata: array media assente.",
                endpoint = endpoint,
            )

        return mediaArr.map { el ->
            val item = el as? JsonObject ?: throw McApiError.ApiBlockedOrChanged(
                message = "Forma risposta api/v1/media modificata: elemento media non oggetto.",
                endpoint = endpoint,
            )
            item.stringOrNumber("id") to item.optionalString("url")
        }
    }

    suspend fun waitForMedia(
        mediaIds: List<Int>,
        locale: SupportedLocale = SupportedLocale.IT_IT,
        attempts: Int = 30,
        delayMs: Long = 1000L,
    ): Boolean {
        repeat(attempts) { attempt ->
            val items = getMedia(mediaIds, locale)
            if (items.size == mediaIds.size &&
                items.all { !it.first.isNullOrBlank() && !it.second.isNullOrBlank() }
            ) {
                return true
            }
            if (attempt < attempts - 1) {
                delay(delayMs)
            }
        }
        return false
    }

    /**
     * Full 3-step pre-createRecipe cover image upload protocol:
     * 1) POST api/v1/media/image/upload-url x2 (_details.jpg and _thumbnail.jpg)
     * 2) Direct binary PUT of the same JPEG bytes via cookie-less PresignedMediaClient
     * 3) Poll GET api/v1/media?ids[]=... (proceeding with obtained mediaIds even on timeout)
     */
    suspend fun uploadRecipeImage(
        jpegBytes: ByteArray,
        presignedMediaClient: PresignedMediaClient,
        locale: SupportedLocale = SupportedLocale.IT_IT,
        mimeType: String = "image/jpeg",
        waitForProcessing: Boolean = true,
        pollAttempts: Int = 30,
        pollDelayMs: Long = 1000L,
    ): McUploadedMediaIds {
        val ext = mimeType.substringAfter('/', "jpg").ifBlank { "jpg" }
        val detailsFile = "${requestIdGenerator()}_details.$ext"
        val thumbFile = "${requestIdGenerator()}_thumbnail.$ext"

        val detailsTarget = requestImageUploadUrl(detailsFile, mimeType, locale)
        val thumbTarget = requestImageUploadUrl(thumbFile, mimeType, locale)

        presignedMediaClient.putBinary(detailsTarget.url, jpegBytes, mimeType)
        presignedMediaClient.putBinary(thumbTarget.url, jpegBytes, mimeType)

        if (waitForProcessing) {
            waitForMedia(
                mediaIds = listOf(detailsTarget.mediaId, thumbTarget.mediaId),
                locale = locale,
                attempts = pollAttempts,
                delayMs = pollDelayMs,
            )
        }

        return McUploadedMediaIds(
            detailsMediaId = detailsTarget.mediaId,
            thumbnailMediaId = thumbTarget.mediaId,
        )
    }

    internal suspend fun proxy(
        endpoint: String,
        method: String = "GET",
        locale: SupportedLocale = SupportedLocale.IT_IT,
        payload: JsonElement? = null,
        referer: String? = null,
        cookieOverride: String? = null,
    ): JsonObject = withContext(ioDispatcher) {
        val cookie = (cookieOverride ?: cookieStore.getCookie())?.trim()
        if (cookie.isNullOrEmpty()) {
            throw McApiError.SessionExpired(
                message = "Nessun cookie di sessione configurato.",
                endpoint = endpoint,
            )
        }

        val envelope = buildJsonObject {
            put("endpoint", endpoint)
            put("method", method)
            put("lang", locale.code)
            if (payload != null) {
                put("payload", payload)
            }
        }

        val effectiveReferer = referer ?: McCatalogs.createRecipeUrl(locale, config.baseUrl)
        val request = Request.Builder()
            .url(config.proxyApiUrl)
            .post(envelope.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json")
            .header("User-Agent", config.userAgent)
            .header("X-Request-ID", requestIdGenerator())
            .header("x-bypass-cdn", config.proxyBypassToken)
            .header("device-type", McProtocolConfig.DEVICE_TYPE_HEADER_VALUE)
            .header("Accept-Language", locale.code)
            .header("Referer", effectiveReferer)
            .header("Cookie", cookie)
            .build()

        // Debug log redacts Cookie/Set-Cookie by logging only method, endpoint and status.
        debugLogger?.invoke("MC proxy -> $method $endpoint (lang=${locale.code})")

        val response = try {
            client.newCall(request).execute()
        } catch (io: IOException) {
            throw McApiError.NetworkError(
                message = "Errore di rete verso /proxy-api: ${io.message ?: "connessione fallita"}",
                endpoint = endpoint,
                cause = io,
            )
        }

        response.use { res ->
            val httpStatus = res.code
            val contentType = res.header("Content-Type").orEmpty().lowercase()
            val bodyText = res.body?.string().orEmpty()
            debugLogger?.invoke("MC proxy <- HTTP $httpStatus $method $endpoint")

            if (httpStatus in 300..399) {
                throw McApiError.SessionExpired(
                    message = "Redirect HTTP $httpStatus durante la chiamata autenticata (sessione scaduta).",
                    httpStatus = httpStatus,
                    endpoint = endpoint,
                )
            }

            if (httpStatus == 401) {
                throw McApiError.SessionExpired(
                    message = "Sessione scaduta (HTTP 401).",
                    httpStatus = httpStatus,
                    endpoint = endpoint,
                )
            }

            if (httpStatus == 403) {
                throw McApiError.ApiBlockedOrChanged(
                    message = "Accesso rifiutato dal proxy/WAF (HTTP 403). Possibile blocco WAF o cambio x-bypass-cdn.",
                    httpStatus = httpStatus,
                    endpoint = endpoint,
                )
            }

            val trimmed = bodyText.trimStart()
            if (contentType.contains("text/html") || trimmed.startsWith("<")) {
                throw McApiError.SessionExpired(
                    message = "Risposta HTML ricevuta dal proxy (probabile redirect alla pagina di login).",
                    httpStatus = httpStatus,
                    endpoint = endpoint,
                )
            }

            val parsed = parseProxyEnvelope(bodyText, httpStatus, endpoint)
            val apiCode = parsed.optionalInt("code")
            val apiMessage = parsed.optionalString("message")

            if (isSessionExpiredError(apiCode, apiMessage)) {
                throw McApiError.SessionExpired(
                    message = apiMessage ?: "Sessione scaduta (code $apiCode).",
                    httpStatus = httpStatus,
                    apiCode = apiCode,
                    endpoint = endpoint,
                )
            }

            if (apiCode == McProtocolConfig.ERROR_CODE_REJECTED_CATEGORIES) {
                throw McApiError.RejectedCategories(
                    message = apiMessage ?: "Categorie rifiutate dal server (code 40008).",
                    httpStatus = httpStatus,
                    apiCode = apiCode,
                    endpoint = endpoint,
                )
            }

            if (apiCode == McProtocolConfig.ERROR_CODE_INCOMPLETE_RECIPE) {
                throw McApiError.ServerValidationError(
                    message = apiMessage ?: "Controllo completezza ricetta fallito (code 40004).",
                    httpStatus = httpStatus,
                    apiCode = apiCode,
                    endpoint = endpoint,
                )
            }

            if (httpStatus !in 200..299) {
                throw McApiError.NetworkError(
                    message = apiMessage ?: "Errore HTTP $httpStatus da /proxy-api.",
                    httpStatus = httpStatus,
                    apiCode = apiCode,
                    endpoint = endpoint,
                )
            }

            if (apiCode != null && apiCode != 0) {
                throw McApiError.ServerValidationError(
                    message = apiMessage ?: "Errore applicativo Monsieur Cuisine (code $apiCode).",
                    httpStatus = httpStatus,
                    apiCode = apiCode,
                    endpoint = endpoint,
                )
            }

            parsed
        }
    }

    private fun parseProxyEnvelope(bodyText: String, httpStatus: Int, endpoint: String): JsonObject {
        if (bodyText.isBlank()) {
            throw McApiError.ApiBlockedOrChanged(
                message = "Risposta vuota da /proxy-api (HTTP $httpStatus).",
                httpStatus = httpStatus,
                endpoint = endpoint,
            )
        }
        val element = try {
            json.parseToJsonElement(bodyText)
        } catch (_: Exception) {
            throw McApiError.ApiBlockedOrChanged(
                message = "Risposta JSON non valida da /proxy-api (HTTP $httpStatus).",
                httpStatus = httpStatus,
                endpoint = endpoint,
            )
        }
        val obj = element as? JsonObject ?: throw McApiError.ApiBlockedOrChanged(
            message = "Forma risposta /proxy-api modificata: atteso oggetto JSON.",
            httpStatus = httpStatus,
            endpoint = endpoint,
        )
        // Validate McProxyResponseSchema types for code and message if present.
        obj["code"]?.let { codeEl ->
            if (codeEl !is JsonNull && (codeEl !is JsonPrimitive || codeEl.isString || codeEl.intOrNull == null)) {
                throw McApiError.ApiBlockedOrChanged(
                    message = "Forma risposta /proxy-api modificata: campo 'code' non numerico.",
                    httpStatus = httpStatus,
                    endpoint = endpoint,
                )
            }
        }
        obj["message"]?.let { msgEl ->
            if (msgEl !is JsonNull && (msgEl !is JsonPrimitive || !msgEl.isString)) {
                throw McApiError.ApiBlockedOrChanged(
                    message = "Forma risposta /proxy-api modificata: campo 'message' non stringa.",
                    httpStatus = httpStatus,
                    endpoint = endpoint,
                )
            }
        }
        return obj
    }

    private fun assertUserShape(user: JsonObject, endpoint: String) {
        val idEl = user["id"]
        if (idEl != null && idEl !is JsonNull && idEl !is JsonPrimitive) {
            throw McApiError.ApiBlockedOrChanged(
                message = "Forma risposta api/v1/users modificata: campo 'id' non primitivo.",
                endpoint = endpoint,
            )
        }
    }

    private fun assertDraftListShape(root: JsonObject, endpoint: String) {
        val dataEl = root["data"] ?: return
        if (dataEl is JsonNull) return
        val dataObj = dataEl as? JsonObject ?: throw McApiError.ApiBlockedOrChanged(
            message = "Forma risposta listDrafts modificata: campo 'data' non oggetto.",
            endpoint = endpoint,
        )
        val recipesEl = dataObj["recipes"] ?: return
        if (recipesEl is JsonNull) return
        val recipesArr = recipesEl as? JsonArray ?: throw McApiError.ApiBlockedOrChanged(
            message = "Forma risposta listDrafts modificata: campo 'recipes' non array.",
            endpoint = endpoint,
        )
        for (item in recipesArr) {
            if (item !is JsonObject) {
                throw McApiError.ApiBlockedOrChanged(
                    message = "Forma risposta listDrafts modificata: elemento di 'recipes' non oggetto.",
                    endpoint = endpoint,
                )
            }
        }
    }

    private fun isSessionExpiredError(code: Int?, message: String?): Boolean {
        return code == McProtocolConfig.ERROR_CODE_SESSION_EXPIRED ||
            message.equals(McProtocolConfig.ERROR_MESSAGE_EXPIRED_COOKIE, ignoreCase = true)
    }

    private fun JsonObject.optionalString(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return if (primitive.isString) primitive.content else null
    }

    private fun JsonObject.optionalInt(key: String): Int? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (primitive is JsonNull || primitive.isString) return null
        return primitive.intOrNull
    }

    private fun JsonObject.stringOrNumber(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.content
    }

    private fun extractThumbnailUrl(recipeObj: JsonObject): String? {
        val direct = recipeObj.optionalString("thumbnailUrl")
            ?: recipeObj.optionalString("imageUrl")
        if (!direct.isNullOrBlank()) return normalizeMediaCdnUrl(direct)

        val thumbObj = recipeObj["thumbnail"] as? JsonObject ?: return null
        val nested = thumbObj.optionalString("url")
            ?: thumbObj.optionalString("landscapeUrl")
            ?: thumbObj.optionalString("portraitUrl")
            ?: (thumbObj["landscapeMedia"] as? JsonObject)?.optionalString("url")
            ?: (thumbObj["portraitMedia"] as? JsonObject)?.optionalString("url")
        return nested?.takeIf { it.isNotBlank() }?.let { normalizeMediaCdnUrl(it) }
    }

    private fun normalizeMediaCdnUrl(raw: String): String {
        if (raw.startsWith("https://") || raw.startsWith("http://")) return raw
        return "https://mc-web-user-content-cdn.tecpal.com/${raw.trimStart('/')}"
    }

    private fun encodeQuery(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
