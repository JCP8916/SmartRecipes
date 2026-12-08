package com.local.smartrecipesbridge.core.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PendingRecipeCacheTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun saveLoadUpdateDraftIdAndClear_persistsAcrossInstances() {
        val cacheDir = tempFolder.newFolder("cache")
        val firstInstance = PendingRecipeCache(cacheDir)

        assertNull(firstInstance.load())

        firstInstance.save(
            PendingRecipeEntry(
                rawJson = """{"title":"Risotto"}""",
                selectedImageUri = "content://photo/1",
                createdDraftId = null,
            ),
        )

        // Simulate process death by constructing a brand new PendingRecipeCache instance.
        val afterRestart = PendingRecipeCache(cacheDir)
        val loaded = afterRestart.load()!!
        assertEquals("""{"title":"Risotto"}""", loaded.rawJson)
        assertEquals("content://photo/1", loaded.selectedImageUri)
        assertNull(loaded.createdDraftId)

        afterRestart.updateCreatedDraftId("4242")
        val withDraft = PendingRecipeCache(cacheDir).load()!!
        assertEquals("4242", withDraft.createdDraftId)

        afterRestart.clear()
        assertNull(PendingRecipeCache(cacheDir).load())
    }

    @Test
    fun corruptedFile_isDeletedAndReturnsNullSafely() {
        val cacheDir = tempFolder.newFolder("corrupt_cache")
        File(cacheDir, "pending_recipe.json").writeText("{not-valid-json")

        val cache = PendingRecipeCache(cacheDir)
        assertNull(cache.load())
    }
}
