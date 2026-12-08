package com.local.smartrecipesbridge.core.mc

/**
 * Isolates all Monsieur Cuisine Smart (MC3.0) unofficial web-protocol constants
 * extracted from alexeibespalov/smart-recipe-for-claude@534ad61.
 */
data class McProtocolConfig(
    val baseUrl: String = DEFAULT_BASE_URL,
    val proxyBypassToken: String = DEFAULT_PROXY_BYPASS_TOKEN,
    val deviceTypeId: Int = MONSIEUR_CUISINE_SMART_DEVICE_TYPE_ID,
    val userAgent: String = DEFAULT_USER_AGENT,
    val connectTimeoutSeconds: Long = 20L,
    val readTimeoutSeconds: Long = 30L,
    val writeTimeoutSeconds: Long = 30L,
) {
    val proxyApiUrl: String
        get() = "${baseUrl.trimEnd('/')}/proxy-api"

    companion object {
        const val DEFAULT_BASE_URL: String = "https://www.monsieur-cuisine.com"
        const val DEFAULT_PROXY_BYPASS_TOKEN: String = "cd844315-77c4-46ba-83fe-7702d13b12b2"
        const val MONSIEUR_CUISINE_SMART_DEVICE_TYPE_ID: Int = 13
        const val DEFAULT_USER_AGENT: String = "Mozilla/5.0"
        const val DEVICE_TYPE_HEADER_VALUE: String = "web"

        const val COOKIE_WP_LOGGED_IN_PREFIX: String = "wordpress_logged_in_"
        const val COOKIE_LIDL_SSO_ID_TOKEN: String = "lidl_sso_id_token"
        const val COOKIE_WPML_LANGUAGE: String = "wp-wpml_current_language"

        const val ERROR_CODE_SESSION_EXPIRED: Int = 110002
        const val ERROR_CODE_REJECTED_CATEGORIES: Int = 40008
        const val ERROR_CODE_INCOMPLETE_RECIPE: Int = 40004
        const val ERROR_MESSAGE_EXPIRED_COOKIE: String = "ExpiredAuthCookieException"

        val AUTH_ALLOWED_HOSTS: Set<String> = setOf(
            "www.monsieur-cuisine.com",
            "accounts.lidl.com",
        )
    }
}
