package com.local.smartrecipesbridge.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.local.smartrecipesbridge.core.auth.CookieStore
import com.local.smartrecipesbridge.core.auth.SessionCookieUtils
import com.local.smartrecipesbridge.core.mc.McApiError
import com.local.smartrecipesbridge.core.mc.McProxyClient
import com.local.smartrecipesbridge.core.mc.McUserProfile
import com.local.smartrecipesbridge.core.mc.SupportedLocale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AuthUiState(
    val isValidating: Boolean = false,
    val isLoadingPage: Boolean = true,
    val errorMessage: String? = null,
    val blockedHostNotice: String? = null,
    val showManualCookieDialog: Boolean = false,
    val authenticatedProfile: McUserProfile? = null,
)

class AuthViewModel(
    private val cookieStore: CookieStore,
    private val proxyClient: McProxyClient,
    private val locale: SupportedLocale = SupportedLocale.IT_IT,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AuthUiState())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    @Volatile
    private var lastValidatedCandidate: String? = null

    fun onPageLoadingChanged(loading: Boolean) {
        _uiState.update { it.copy(isLoadingPage = loading) }
    }

    fun onSslOrWebError(message: String) {
        _uiState.update { it.copy(isLoadingPage = false, errorMessage = message) }
    }

    fun onBlockedNavigation(url: String) {
        _uiState.update {
            it.copy(
                blockedHostNotice = "Navigazione bloccata fuori allowlist HTTPS: $url",
            )
        }
    }

    fun openManualCookieDialog() {
        _uiState.update { it.copy(showManualCookieDialog = true, errorMessage = null) }
    }

    fun dismissManualCookieDialog() {
        _uiState.update { it.copy(showManualCookieDialog = false) }
    }

    fun onWebViewCookieCandidate(rawMergedCookie: String) {
        if (_uiState.value.isValidating || _uiState.value.authenticatedProfile != null) return
        if (!SessionCookieUtils.hasRequiredSessionCookies(rawMergedCookie)) return
        val normalized = SessionCookieUtils.ensureWpmlLanguageCookie(rawMergedCookie, locale)
        if (normalized == lastValidatedCandidate) return
        lastValidatedCandidate = normalized
        validateAndPersist(normalized)
    }

    fun submitManualCookie(rawCookie: String) {
        val cleaned = rawCookie.trim().removePrefix("Cookie:").removePrefix("cookie:").trim()
        if (cleaned.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Inserisci una stringa cookie valida.") }
            return
        }
        val normalized = SessionCookieUtils.ensureWpmlLanguageCookie(cleaned, locale)
        _uiState.update { it.copy(showManualCookieDialog = false) }
        validateAndPersist(normalized)
    }

    private fun validateAndPersist(cookieHeader: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isValidating = true, errorMessage = null) }
            try {
                val profile = proxyClient.getCurrentUser(
                    locale = locale,
                    cookieOverride = cookieHeader,
                )
                cookieStore.saveCookie(cookieHeader)
                _uiState.update {
                    it.copy(
                        isValidating = false,
                        authenticatedProfile = profile,
                        errorMessage = null,
                    )
                }
            } catch (err: McApiError) {
                lastValidatedCandidate = null
                _uiState.update {
                    it.copy(
                        isValidating = false,
                        errorMessage = "Verifica sessione fallita: ${err.message}",
                    )
                }
            } catch (err: Exception) {
                lastValidatedCandidate = null
                _uiState.update {
                    it.copy(
                        isValidating = false,
                        errorMessage = "Errore durante il salvataggio sessione: ${err.message ?: err::class.simpleName}",
                    )
                }
            }
        }
    }

    class Factory(
        private val cookieStore: CookieStore,
        private val proxyClient: McProxyClient,
        private val locale: SupportedLocale = SupportedLocale.IT_IT,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return AuthViewModel(cookieStore, proxyClient, locale) as T
        }
    }
}
