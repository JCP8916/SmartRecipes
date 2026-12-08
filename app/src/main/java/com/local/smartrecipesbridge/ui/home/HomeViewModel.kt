package com.local.smartrecipesbridge.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.local.smartrecipesbridge.core.auth.CookieStore
import com.local.smartrecipesbridge.core.mc.McApiError
import com.local.smartrecipesbridge.core.mc.McProxyClient
import com.local.smartrecipesbridge.core.mc.McUserProfile
import com.local.smartrecipesbridge.core.recipe.JsonSanitizer
import com.local.smartrecipesbridge.core.recipe.PromptBriefGenerator
import com.local.smartrecipesbridge.core.recipe.RecipeInputParser
import com.local.smartrecipesbridge.core.recipe.RecipeParseResult
import com.local.smartrecipesbridge.core.recipe.SanitizeResult
import com.local.smartrecipesbridge.core.storage.PendingRecipeEntry
import com.local.smartrecipesbridge.core.storage.PendingRecipeStore
import com.local.smartrecipesbridge.core.storage.UserPreferences
import com.local.smartrecipesbridge.core.storage.UserPreferencesStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface ConnectionStatus {
    data object Checking : ConnectionStatus
    data object Disconnected : ConnectionStatus
    data class Connected(val profile: McUserProfile) : ConnectionStatus
    data class SessionExpired(val reason: String) : ConnectionStatus
    data class Error(val message: String) : ConnectionStatus
}

data class PendingRecipePreview(
    val title: String,
    val subtitle: String?,
    val hasCreatedDraft: Boolean,
)

data class HomeUiState(
    val connectionStatus: ConnectionStatus = ConnectionStatus.Checking,
    val preferences: UserPreferences = UserPreferences(),
    val isImporting: Boolean = false,
    val importError: String? = null,
    val hasPendingRecipe: Boolean = false,
    val pendingRecipe: PendingRecipePreview? = null,
    val navigateToPreview: Boolean = false,
)

class HomeViewModel(
    private val cookieStore: CookieStore,
    private val proxyClient: McProxyClient,
    private val preferencesStore: UserPreferencesStore,
    private val pendingRecipeStore: PendingRecipeStore,
) : ViewModel() {

    private val _uiState = MutableStateFlow(initialState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            preferencesStore.preferencesFlow.collect { prefs ->
                _uiState.update { it.copy(preferences = prefs) }
            }
        }
        refreshConnection()
    }

    private fun initialState(): HomeUiState {
        val pending = loadPendingPreview()
        return HomeUiState(
            hasPendingRecipe = pending != null,
            pendingRecipe = pending,
        )
    }

    private fun loadPendingPreview(): PendingRecipePreview? {
        val entry = pendingRecipeStore.load() ?: return null
        return when (val parsed = RecipeInputParser.parse(entry.rawJson)) {
            is RecipeParseResult.Success -> {
                val recipe = parsed.recipe
                val metaParts = buildList {
                    add("${recipe.servingSize.amount} ${recipe.servingSize.unit}")
                    if (recipe.servingSize.readyInTime > 0) {
                        add("${recipe.servingSize.readyInTime} min")
                    }
                    if (entry.createdDraftId != null) {
                        add("Bozza #${entry.createdDraftId}")
                    }
                }
                PendingRecipePreview(
                    title = recipe.title.ifBlank { "Ricetta in sospeso" },
                    subtitle = metaParts.joinToString(" · "),
                    hasCreatedDraft = entry.createdDraftId != null,
                )
            }

            is RecipeParseResult.Failure -> PendingRecipePreview(
                title = "Ricetta in sospeso",
                subtitle = entry.createdDraftId?.let { "Bozza #$it" },
                hasCreatedDraft = entry.createdDraftId != null,
            )
        }
    }

    fun refreshPendingState() {
        val pending = loadPendingPreview()
        _uiState.update {
            it.copy(
                hasPendingRecipe = pending != null,
                pendingRecipe = pending,
            )
        }
    }

    fun refreshConnection() {
        val storedCookie = cookieStore.getCookie()
        if (storedCookie.isNullOrBlank()) {
            _uiState.update { it.copy(connectionStatus = ConnectionStatus.Disconnected) }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(connectionStatus = ConnectionStatus.Checking) }
            val locale = _uiState.value.preferences.defaultLocale
            try {
                val profile = proxyClient.getCurrentUser(locale = locale)
                _uiState.update {
                    it.copy(connectionStatus = ConnectionStatus.Connected(profile))
                }
            } catch (err: McApiError.SessionExpired) {
                _uiState.update {
                    it.copy(connectionStatus = ConnectionStatus.SessionExpired(err.message ?: "Sessione scaduta"))
                }
            } catch (err: McApiError) {
                _uiState.update {
                    it.copy(connectionStatus = ConnectionStatus.Error(err.message ?: "Errore API"))
                }
            } catch (err: Exception) {
                _uiState.update {
                    it.copy(connectionStatus = ConnectionStatus.Error(err.message ?: "Errore inatteso"))
                }
            }
        }
    }

    fun buildGeminiPrompt(): String {
        val prefs = _uiState.value.preferences
        return PromptBriefGenerator.buildPrompt(
            locale = prefs.defaultLocale,
            hasFoodProcessor = prefs.hasFoodProcessor,
        )
    }

    fun importRawText(rawText: String?) {
        if (rawText.isNullOrBlank()) {
            _uiState.update {
                it.copy(importError = "Gli appunti sono vuoti o non contengono testo.")
            }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isImporting = true, importError = null) }
            when (val sanitized = JsonSanitizer.sanitizeAsync(rawText)) {
                is SanitizeResult.Failure -> {
                    _uiState.update {
                        it.copy(isImporting = false, importError = sanitized.reason)
                    }
                }

                is SanitizeResult.Success -> {
                    when (val parsed = RecipeInputParser.parse(sanitized.jsonString)) {
                        is RecipeParseResult.Failure -> {
                            _uiState.update {
                                it.copy(isImporting = false, importError = parsed.message)
                            }
                        }

                        is RecipeParseResult.Success -> {
                            pendingRecipeStore.save(
                                PendingRecipeEntry(
                                    rawJson = sanitized.jsonString,
                                    selectedImageUri = null,
                                    createdDraftId = null,
                                ),
                            )
                            val recipe = parsed.recipe
                            val subtitle = buildList {
                                add("${recipe.servingSize.amount} ${recipe.servingSize.unit}")
                                if (recipe.servingSize.readyInTime > 0) {
                                    add("${recipe.servingSize.readyInTime} min")
                                }
                            }.joinToString(" · ")
                            _uiState.update {
                                it.copy(
                                    isImporting = false,
                                    importError = null,
                                    hasPendingRecipe = true,
                                    pendingRecipe = PendingRecipePreview(
                                        title = recipe.title.ifBlank { "Ricetta in sospeso" },
                                        subtitle = subtitle,
                                        hasCreatedDraft = false,
                                    ),
                                    navigateToPreview = true,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    fun consumePreviewNavigation() {
        _uiState.update { it.copy(navigateToPreview = false) }
    }

    fun discardPendingRecipe() {
        pendingRecipeStore.clear()
        _uiState.update { it.copy(hasPendingRecipe = false, pendingRecipe = null) }
    }

    class Factory(
        private val cookieStore: CookieStore,
        private val proxyClient: McProxyClient,
        private val preferencesStore: UserPreferencesStore,
        private val pendingRecipeStore: PendingRecipeStore,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HomeViewModel(
                cookieStore = cookieStore,
                proxyClient = proxyClient,
                preferencesStore = preferencesStore,
                pendingRecipeStore = pendingRecipeStore,
            ) as T
        }
    }
}
