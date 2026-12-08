package com.local.smartrecipesbridge.core.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.local.smartrecipesbridge.core.mc.McCatalogs
import com.local.smartrecipesbridge.core.mc.SupportedLocale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

enum class PublishMode(val apiStatus: String) {
    PRIVATE_PUBLISH("private-publish"),
    DRAFT("draft");

    companion object {
        fun fromStored(value: String?): PublishMode = when (value) {
            DRAFT.apiStatus -> DRAFT
            else -> PRIVATE_PUBLISH
        }
    }
}

data class UserPreferences(
    val defaultLocale: SupportedLocale = SupportedLocale.IT_IT,
    val hasFoodProcessor: Boolean = false,
    val defaultPublishMode: PublishMode = PublishMode.PRIVATE_PUBLISH,
)

private val Context.userPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "smartrecipes_user_preferences",
)

interface UserPreferencesStore {
    val preferencesFlow: Flow<UserPreferences>
    suspend fun getSnapshot(): UserPreferences
    suspend fun setDefaultLocale(locale: SupportedLocale)
    suspend fun setHasFoodProcessor(enabled: Boolean)
    suspend fun setDefaultPublishMode(mode: PublishMode)
}

/**
 * Stores the 3 non-secret user preferences in Jetpack DataStore (Preferences).
 */
class UserPreferencesRepo(
    private val dataStore: DataStore<Preferences>,
) : UserPreferencesStore {

    constructor(context: Context) : this(context.userPreferencesDataStore)

    override val preferencesFlow: Flow<UserPreferences> = dataStore.data
        .catch { err ->
            if (err is IOException) {
                emit(emptyPreferences())
            } else {
                throw err
            }
        }
        .map { prefs ->
            UserPreferences(
                defaultLocale = McCatalogs.normalizeSupportedLocale(prefs[KEY_DEFAULT_LOCALE])
                    ?: SupportedLocale.IT_IT,
                hasFoodProcessor = prefs[KEY_HAS_FOOD_PROCESSOR] ?: false,
                defaultPublishMode = PublishMode.fromStored(prefs[KEY_DEFAULT_PUBLISH_MODE]),
            )
        }

    override suspend fun getSnapshot(): UserPreferences = preferencesFlow.first()

    override suspend fun setDefaultLocale(locale: SupportedLocale) {
        dataStore.edit { it[KEY_DEFAULT_LOCALE] = locale.code }
    }

    override suspend fun setHasFoodProcessor(enabled: Boolean) {
        dataStore.edit { it[KEY_HAS_FOOD_PROCESSOR] = enabled }
    }

    override suspend fun setDefaultPublishMode(mode: PublishMode) {
        dataStore.edit { it[KEY_DEFAULT_PUBLISH_MODE] = mode.apiStatus }
    }

    companion object {
        private val KEY_DEFAULT_LOCALE = stringPreferencesKey("default_locale")
        private val KEY_HAS_FOOD_PROCESSOR = booleanPreferencesKey("has_food_processor")
        private val KEY_DEFAULT_PUBLISH_MODE = stringPreferencesKey("default_publish_mode")
    }
}
