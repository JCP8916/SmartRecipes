package com.local.smartrecipesbridge.core.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.local.smartrecipesbridge.core.mc.McProtocolConfig
import com.local.smartrecipesbridge.core.mc.SupportedLocale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface CookieStore {
    fun getCookie(): String?
    fun saveCookie(cookie: String)
    fun clear()
}

data class OidcTokenIdentity(
    val name: String? = null,
    val preferredUsername: String? = null,
    val email: String? = null,
)

/**
 * Pure Kotlin cookie parsing/merging utilities for Monsieur Cuisine SSO sessions.
 */
object SessionCookieUtils {

    private val jwtJson = Json { ignoreUnknownKeys = true }

    fun extractOidcIdentityFromCookie(cookieHeader: String?): OidcTokenIdentity? {
        if (cookieHeader.isNullOrBlank()) return null
        val token = parseCookieMap(cookieHeader)[McProtocolConfig.COOKIE_LIDL_SSO_ID_TOKEN]
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        return decodeJwtIdentity(token)
    }

    fun decodeJwtIdentity(jwt: String): OidcTokenIdentity? {
        val segments = jwt.split('.')
        if (segments.size < 2) return null
        return try {
            val payloadBytes = Base64.getUrlDecoder().decode(segments[1])
            val payloadText = String(payloadBytes, StandardCharsets.UTF_8)
            val obj = jwtJson.parseToJsonElement(payloadText) as? JsonObject ?: return null

            val directName = obj.jwtString("name")
            val givenName = obj.jwtString("given_name")
            val familyName = obj.jwtString("family_name")
            val combinedName = listOfNotNull(givenName, familyName)
                .joinToString(" ")
                .trim()
                .takeIf { it.isNotEmpty() }

            OidcTokenIdentity(
                name = directName ?: combinedName,
                preferredUsername = obj.jwtString("preferred_username"),
                email = obj.jwtString("email"),
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun JsonObject.jwtString(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (primitive is JsonNull || !primitive.isString) return null
        return primitive.content.trim().takeIf { it.isNotEmpty() }
    }

    fun mergeCookieHeaders(vararg rawHeaders: String?): String {
        val merged = linkedMapOf<String, String>()
        for (raw in rawHeaders) {
            if (raw.isNullOrBlank()) continue
            raw.split(';').forEach { part ->
                val trimmed = part.trim()
                val eqIndex = trimmed.indexOf('=')
                if (eqIndex > 0) {
                    val name = trimmed.substring(0, eqIndex).trim()
                    val value = trimmed.substring(eqIndex + 1).trim()
                    if (name.isNotEmpty()) {
                        merged[name] = value
                    }
                }
            }
        }
        return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    fun hasRequiredSessionCookies(cookieHeader: String?): Boolean {
        if (cookieHeader.isNullOrBlank()) return false
        val pairs = parseCookieMap(cookieHeader)
        val hasWordPressLoggedIn = pairs.keys.any {
            it.startsWith(McProtocolConfig.COOKIE_WP_LOGGED_IN_PREFIX) &&
                !pairs[it].isNullOrEmpty()
        }
        val hasLidlSsoToken = !pairs[McProtocolConfig.COOKIE_LIDL_SSO_ID_TOKEN].isNullOrEmpty()
        return hasWordPressLoggedIn && hasLidlSsoToken
    }

    fun ensureWpmlLanguageCookie(cookieHeader: String, locale: SupportedLocale): String {
        val pairs = parseCookieMap(cookieHeader)
        if (!pairs.containsKey(McProtocolConfig.COOKIE_WPML_LANGUAGE)) {
            pairs[McProtocolConfig.COOKIE_WPML_LANGUAGE] = locale.languageCode
        }
        return pairs.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    fun parseCookieMap(cookieHeader: String): LinkedHashMap<String, String> {
        val map = linkedMapOf<String, String>()
        cookieHeader.split(';').forEach { part ->
            val trimmed = part.trim()
            val eqIndex = trimmed.indexOf('=')
            if (eqIndex > 0) {
                val name = trimmed.substring(0, eqIndex).trim()
                val value = trimmed.substring(eqIndex + 1).trim()
                if (name.isNotEmpty()) {
                    map[name] = value
                }
            }
        }
        return map
    }
}

/**
 * Encrypts the single Monsieur Cuisine session cookie string at rest using native
 * AndroidKeyStore AES-256-GCM stored in noBackupFilesDir.
 * Recovers cleanly from GeneralSecurityException or corrupted files by wiping the store.
 */
class SecureCookieStore(
    context: Context,
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
    fileName: String = DEFAULT_FILE_NAME,
) : CookieStore {

    private val storageFile: File = File(context.noBackupFilesDir, fileName)
    private val lock = Any()

    override fun getCookie(): String? = synchronized(lock) {
        if (!storageFile.exists()) return null
        return try {
            val bytes = storageFile.readBytes()
            if (bytes.size <= GCM_IV_LENGTH_BYTES + GCM_TAG_LENGTH_BYTES) {
                wipeFileOnly()
                return null
            }
            val iv = bytes.copyOfRange(0, GCM_IV_LENGTH_BYTES)
            val ciphertext = bytes.copyOfRange(GCM_IV_LENGTH_BYTES, bytes.size)
            val key = getExistingKey() ?: run {
                wipeFileOnly()
                return null
            }
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            val plaintext = cipher.doFinal(ciphertext)
            String(plaintext, StandardCharsets.UTF_8).takeIf { it.isNotBlank() }
        } catch (_: GeneralSecurityException) {
            wipeCorruptedStore()
            null
        } catch (_: Exception) {
            wipeFileOnly()
            null
        }
    }

    override fun saveCookie(cookie: String) = synchronized(lock) {
        val normalized = cookie.trim()
        require(normalized.isNotEmpty()) { "Session cookie cannot be empty." }
        val key = getOrCreateKey()
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(normalized.toByteArray(StandardCharsets.UTF_8))

        val payload = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, payload, 0, iv.size)
        System.arraycopy(ciphertext, 0, payload, iv.size, ciphertext.size)

        storageFile.parentFile?.mkdirs()
        val tempFile = File(storageFile.parentFile, "${storageFile.name}.tmp")
        tempFile.writeBytes(payload)
        if (!tempFile.renameTo(storageFile)) {
            storageFile.writeBytes(payload)
            tempFile.delete()
        }
    }

    override fun clear() = synchronized(lock) {
        wipeFileOnly()
    }

    private fun getExistingKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return keyStore.getKey(keyAlias, null) as? SecretKey
    }

    private fun getOrCreateKey(): SecretKey {
        getExistingKey()?.let { return it }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun wipeCorruptedStore() {
        wipeFileOnly()
        try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(keyAlias)) {
                keyStore.deleteEntry(keyAlias)
            }
        } catch (_: Exception) {
            // Best-effort cleanup; next saveCookie() will regenerate key if needed.
        }
    }

    private fun wipeFileOnly() {
        if (storageFile.exists()) {
            storageFile.delete()
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_LENGTH_BYTES = 12
        private const val GCM_TAG_LENGTH_BITS = 128
        private const val GCM_TAG_LENGTH_BYTES = 16
        private const val DEFAULT_KEY_ALIAS = "mc_session_cookie_key"
        private const val DEFAULT_FILE_NAME = "mc_session.bin"
    }
}
