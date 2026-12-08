package com.local.smartrecipesbridge.core.mc

sealed class McApiError(
    message: String,
    val httpStatus: Int? = null,
    val apiCode: Int? = null,
    val endpoint: String? = null,
    cause: Throwable? = null,
) : Exception(message, cause) {

    class SessionExpired(
        message: String,
        httpStatus: Int? = null,
        apiCode: Int? = null,
        endpoint: String? = null,
    ) : McApiError(message, httpStatus, apiCode, endpoint)

    class ApiBlockedOrChanged(
        message: String,
        httpStatus: Int? = null,
        apiCode: Int? = null,
        endpoint: String? = null,
    ) : McApiError(message, httpStatus, apiCode, endpoint)

    class RejectedCategories(
        message: String,
        httpStatus: Int? = null,
        apiCode: Int? = McProtocolConfig.ERROR_CODE_REJECTED_CATEGORIES,
        endpoint: String? = null,
    ) : McApiError(message, httpStatus, apiCode, endpoint)

    class ServerValidationError(
        message: String,
        httpStatus: Int? = null,
        apiCode: Int? = null,
        endpoint: String? = null,
    ) : McApiError(message, httpStatus, apiCode, endpoint)

    class NetworkError(
        message: String,
        httpStatus: Int? = null,
        apiCode: Int? = null,
        endpoint: String? = null,
        cause: Throwable? = null,
    ) : McApiError(message, httpStatus, apiCode, endpoint, cause)
}
