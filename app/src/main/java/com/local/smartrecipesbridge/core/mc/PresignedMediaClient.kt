package com.local.smartrecipesbridge.core.mc

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Isolated OkHttp client exclusively for direct binary HTTP PUT uploads to
 * external pre-signed storage URLs returned by api/v1/media/image/upload-url.
 * Never attaches Monsieur Cuisine cookies or proxy headers.
 */
class PresignedMediaClient(
    httpClient: OkHttpClient? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val client: OkHttpClient = (httpClient?.newBuilder() ?: OkHttpClient.Builder())
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    suspend fun putBinary(
        uploadUrl: String,
        bytes: ByteArray,
        mimeType: String = "image/jpeg",
    ): Unit = withContext(ioDispatcher) {
        val request = Request.Builder()
            .url(uploadUrl)
            .put(bytes.toRequestBody(mimeType.toMediaType()))
            .header("Content-Type", mimeType)
            .build()

        val response = try {
            client.newCall(request).execute()
        } catch (io: IOException) {
            throw McApiError.NetworkError(
                message = "Errore di rete durante upload binario immagine: ${io.message ?: "connessione fallita"}",
                endpoint = uploadUrl,
                cause = io,
            )
        }

        response.use { res ->
            if (!res.isSuccessful) {
                throw McApiError.NetworkError(
                    message = "Upload binario immagine fallito (HTTP ${res.code}).",
                    httpStatus = res.code,
                    endpoint = uploadUrl,
                )
            }
        }
    }
}
