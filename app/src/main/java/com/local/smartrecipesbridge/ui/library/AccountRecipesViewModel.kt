package com.local.smartrecipesbridge.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.local.smartrecipesbridge.core.mc.McApiError
import com.local.smartrecipesbridge.core.mc.McProxyClient
import com.local.smartrecipesbridge.core.mc.McRecipeSummary
import com.local.smartrecipesbridge.core.mc.RecipeListFilter
import com.local.smartrecipesbridge.core.mc.SupportedLocale
import com.local.smartrecipesbridge.core.storage.UserPreferencesStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AccountRecipesUiState(
    val recipes: List<McRecipeSummary> = emptyList(),
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val currentPage: Int = 0,
    val totalPage: Int = 1,
    val totalCount: Int? = null,
    val deletingRecipeId: String? = null,
    val confirmTrashRecipe: McRecipeSummary? = null,
    val errorMessage: String? = null,
    val sessionExpired: Boolean = false,
    val statusMessage: String? = null,
) {
    val canLoadMore: Boolean
        get() = !isLoading && !isLoadingMore && currentPage in 1 until totalPage
}

class AccountRecipesViewModel(
    private val proxyClient: McProxyClient,
    private val preferencesStore: UserPreferencesStore,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AccountRecipesUiState())
    val uiState: StateFlow<AccountRecipesUiState> = _uiState.asStateFlow()

    private var activeLocale: SupportedLocale = SupportedLocale.IT_IT

    init {
        viewModelScope.launch {
            activeLocale = preferencesStore.getSnapshot().defaultLocale
            loadFirstPage()
        }
    }

    fun loadFirstPage() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    errorMessage = null,
                    sessionExpired = false,
                    statusMessage = null,
                )
            }
            try {
                activeLocale = preferencesStore.getSnapshot().defaultLocale
                val page = proxyClient.listDrafts(
                    page = 1,
                    size = PAGE_SIZE,
                    status = RecipeListFilter.ALL,
                    locale = activeLocale,
                )
                _uiState.update {
                    it.copy(
                        recipes = page.recipes,
                        isLoading = false,
                        currentPage = 1,
                        totalPage = page.totalPage ?: 1,
                        totalCount = page.total ?: page.recipes.size,
                    )
                }
            } catch (err: McApiError.SessionExpired) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        sessionExpired = true,
                        errorMessage = err.message ?: "Sessione scaduta.",
                    )
                }
            } catch (err: McApiError) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = "Errore caricamento ricette (HTTP=${err.httpStatus}, code=${err.apiCode}): ${err.message}",
                    )
                }
            } catch (err: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = "Errore caricamento ricette: ${err.message ?: err::class.simpleName}",
                    )
                }
            }
        }
    }

    fun loadMore() {
        val snapshot = _uiState.value
        if (!snapshot.canLoadMore) return
        val nextPage = snapshot.currentPage + 1

        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true, errorMessage = null) }
            try {
                val page = proxyClient.listDrafts(
                    page = nextPage,
                    size = PAGE_SIZE,
                    status = RecipeListFilter.ALL,
                    locale = activeLocale,
                )
                _uiState.update { current ->
                    val existingIds = current.recipes.mapTo(hashSetOf()) { it.id }
                    val merged = current.recipes + page.recipes.filter { it.id !in existingIds }
                    current.copy(
                        recipes = merged,
                        isLoadingMore = false,
                        currentPage = nextPage,
                        totalPage = page.totalPage ?: current.totalPage,
                        totalCount = page.total ?: merged.size,
                    )
                }
            } catch (err: McApiError.SessionExpired) {
                _uiState.update {
                    it.copy(
                        isLoadingMore = false,
                        sessionExpired = true,
                        errorMessage = err.message ?: "Sessione scaduta.",
                    )
                }
            } catch (err: Exception) {
                _uiState.update {
                    it.copy(
                        isLoadingMore = false,
                        errorMessage = "Errore caricamento pagina $nextPage: ${err.message}",
                    )
                }
            }
        }
    }

    fun requestTrashConfirmation(recipe: McRecipeSummary) {
        _uiState.update { it.copy(confirmTrashRecipe = recipe) }
    }

    fun dismissTrashConfirmation() {
        _uiState.update { it.copy(confirmTrashRecipe = null) }
    }

    fun confirmMoveToTrash() {
        val target = _uiState.value.confirmTrashRecipe ?: return
        _uiState.update {
            it.copy(
                confirmTrashRecipe = null,
                deletingRecipeId = target.id,
                errorMessage = null,
                statusMessage = null,
            )
        }

        viewModelScope.launch {
            try {
                proxyClient.setRecipeStatus(
                    recipeId = target.id,
                    status = "trash",
                    locale = activeLocale,
                )
                _uiState.update { current ->
                    val remaining = current.recipes.filterNot { it.id == target.id }
                    current.copy(
                        recipes = remaining,
                        deletingRecipeId = null,
                        totalCount = current.totalCount?.let { (it - 1).coerceAtLeast(0) },
                        statusMessage = "\"${target.title}\" spostata nel cestino.",
                    )
                }
            } catch (err: McApiError.SessionExpired) {
                _uiState.update {
                    it.copy(
                        deletingRecipeId = null,
                        sessionExpired = true,
                        errorMessage = err.message ?: "Sessione scaduta.",
                    )
                }
            } catch (err: McApiError) {
                _uiState.update {
                    it.copy(
                        deletingRecipeId = null,
                        errorMessage = "Spostamento nel cestino fallito (HTTP=${err.httpStatus}, code=${err.apiCode}): ${err.message}",
                    )
                }
            } catch (err: Exception) {
                _uiState.update {
                    it.copy(
                        deletingRecipeId = null,
                        errorMessage = "Errore spostamento nel cestino: ${err.message ?: err::class.simpleName}",
                    )
                }
            }
        }
    }

    class Factory(
        private val proxyClient: McProxyClient,
        private val preferencesStore: UserPreferencesStore,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return AccountRecipesViewModel(proxyClient, preferencesStore) as T
        }
    }

    companion object {
        const val PAGE_SIZE: Int = 50
    }
}
