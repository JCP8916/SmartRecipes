package com.local.smartrecipesbridge.core.storage

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class PendingRecipeEntry(
    val rawJson: String,
    val selectedImageUri: String? = null,
    val createdDraftId: String? = null,
)

interface PendingRecipeStore {
    fun load(): PendingRecipeEntry?
    fun save(entry: PendingRecipeEntry)
    fun updateCreatedDraftId(draftId: String?)
    fun clear()
}

/**
 * Persists the active pending recipe and partial upload state (`createdDraftId`)
 * in a single temporary JSON file inside `context.cacheDir` so state survives
 * Android process death (e.g. during 2FA / password manager switch in AuthScreen)
 * without Binder Bundle limits or Room overhead.
 */
class PendingRecipeCache(
    cacheDir: File,
    fileName: String = DEFAULT_FILE_NAME,
) : PendingRecipeStore {

    private val cacheFile: File = File(cacheDir, fileName)
    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override fun load(): PendingRecipeEntry? = synchronized(lock) {
        if (!cacheFile.exists()) return null
        return try {
            val text = cacheFile.readText()
            if (text.isBlank()) {
                cacheFile.delete()
                return null
            }
            json.decodeFromString(PendingRecipeEntry.serializer(), text)
        } catch (_: Exception) {
            cacheFile.delete()
            null
        }
    }

    override fun save(entry: PendingRecipeEntry) = synchronized(lock) {
        cacheFile.parentFile?.mkdirs()
        val encoded = json.encodeToString(PendingRecipeEntry.serializer(), entry)
        val tmp = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
        tmp.writeText(encoded)
        if (!tmp.renameTo(cacheFile)) {
            cacheFile.writeText(encoded)
            tmp.delete()
        }
    }

    override fun updateCreatedDraftId(draftId: String?) = synchronized(lock) {
        val current = load() ?: return
        save(current.copy(createdDraftId = draftId))
    }

    override fun clear() = synchronized(lock) {
        if (cacheFile.exists()) {
            cacheFile.delete()
        }
    }

    companion object {
        private const val DEFAULT_FILE_NAME = "pending_recipe.json"
    }
}
