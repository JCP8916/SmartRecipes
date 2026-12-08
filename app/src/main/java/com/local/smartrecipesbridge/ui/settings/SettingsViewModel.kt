package com.local.smartrecipesbridge.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.local.smartrecipesbridge.core.auth.CookieStore
import com.local.smartrecipesbridge.core.auth.SessionCookieUtils
import com.local.smartrecipesbridge.core.mc.McApiError
import com.local.smartrecipesbridge.core.mc.McProxyClient
import com.local.smartrecipesbridge.core.mc.SupportedLocale
import com.local.smartrecipesbridge.core.storage.PublishMode
import com.local.smartrecipesbridge.core.storage.UserPreferences
import com.local.smartrecipesbridge.core.storage.UserPreferencesStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val preferences: UserPreferences = UserPreferences(),
    val isTestingConnection: Boolean = false,
    val connectionMessage: String? = null,
    val hasStoredCookie: Boolean = false,
    val showManualCookieDialog: Boolean = false,
    val showLicensesDialog: Boolean = false,
)

class SettingsViewModel(
    private val preferencesStore: UserPreferencesStore,
    private val cookieStore: CookieStore,
    private val proxyClient: McProxyClient,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        SettingsUiState(hasStoredCookie = !cookieStore.getCookie().isNullOrBlank()),
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            preferencesStore.preferencesFlow.collect { prefs ->
                _uiState.update { it.copy(preferences = prefs) }
            }
        }
    }

    fun refreshCookiePresence() {
        _uiState.update { it.copy(hasStoredCookie = !cookieStore.getCookie().isNullOrBlank()) }
    }

    fun selectDefaultLocale(locale: SupportedLocale) {
        viewModelScope.launch {
            preferencesStore.setDefaultLocale(locale)
        }
    }

    fun setHasFoodProcessor(enabled: Boolean) {
        viewModelScope.launch {
            preferencesStore.setHasFoodProcessor(enabled)
        }
    }

    fun selectDefaultPublishMode(mode: PublishMode) {
        viewModelScope.launch {
            preferencesStore.setDefaultPublishMode(mode)
        }
    }

    fun testConnection() {
        viewModelScope.launch {
            _uiState.update { it.copy(isTestingConnection = true, connectionMessage = null) }
            val locale = _uiState.value.preferences.defaultLocale
            try {
                val profile = proxyClient.getCurrentUser(locale = locale)
                _uiState.update {
                    it.copy(
                        isTestingConnection = false,
                        hasStoredCookie = true,
                        connectionMessage = "Connessione attiva: ${profile.displayLabel}",
                    )
                }
            } catch (err: McApiError.SessionExpired) {
                _uiState.update {
                    it.copy(
                        isTestingConnection = false,
                        connectionMessage = "Sessione scaduta: ${err.message}",
                    )
                }
            } catch (err: McApiError) {
                _uiState.update {
                    it.copy(
                        isTestingConnection = false,
                        connectionMessage = "Errore (${err::class.simpleName}, HTTP=${err.httpStatus}, code=${err.apiCode}): ${err.message}",
                    )
                }
            } catch (err: Exception) {
                _uiState.update {
                    it.copy(
                        isTestingConnection = false,
                        connectionMessage = "Errore: ${err.message ?: err::class.simpleName}",
                    )
                }
            }
        }
    }

    fun openManualCookieDialog() {
        _uiState.update { it.copy(showManualCookieDialog = true) }
    }

    fun dismissManualCookieDialog() {
        _uiState.update { it.copy(showManualCookieDialog = false) }
    }

    fun submitManualCookie(rawCookie: String, onSessionUpdated: () -> Unit) {
        val cleaned = rawCookie.trim().removePrefix("Cookie:").removePrefix("cookie:").trim()
        if (cleaned.isEmpty()) return
        val locale = _uiState.value.preferences.defaultLocale
        val normalized = SessionCookieUtils.ensureWpmlLanguageCookie(cleaned, locale)
        _uiState.update { it.copy(showManualCookieDialog = false, isTestingConnection = true, connectionMessage = null) }

        viewModelScope.launch {
            try {
                val profile = proxyClient.getCurrentUser(locale = locale, cookieOverride = normalized)
                cookieStore.saveCookie(normalized)
                _uiState.update {
                    it.copy(
                        isTestingConnection = false,
                        hasStoredCookie = true,
                        connectionMessage = "Cookie validato e salvato (${profile.displayLabel}).",
                    )
                }
                onSessionUpdated()
            } catch (err: McApiError) {
                _uiState.update {
                    it.copy(
                        isTestingConnection = false,
                        connectionMessage = "Cookie non valido: ${err.message}",
                    )
                }
            }
        }
    }

    fun logout(onWebViewCleared: () -> Unit, onSessionUpdated: () -> Unit) {
        cookieStore.clear()
        onWebViewCleared()
        _uiState.update {
            it.copy(
                hasStoredCookie = false,
                connectionMessage = "Logout completato: cookie cifrato e WebView svuotati.",
            )
        }
        onSessionUpdated()
    }

    fun openLicensesDialog() {
        _uiState.update { it.copy(showLicensesDialog = true) }
    }

    fun dismissLicensesDialog() {
        _uiState.update { it.copy(showLicensesDialog = false) }
    }

    class Factory(
        private val preferencesStore: UserPreferencesStore,
        private val cookieStore: CookieStore,
        private val proxyClient: McProxyClient,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SettingsViewModel(preferencesStore, cookieStore, proxyClient) as T
        }
    }
}
