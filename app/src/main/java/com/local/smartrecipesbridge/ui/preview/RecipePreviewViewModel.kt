package com.local.smartrecipesbridge.ui.preview

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.local.smartrecipesbridge.core.mc.ImagePreparer
import com.local.smartrecipesbridge.core.mc.McApiError
import com.local.smartrecipesbridge.core.mc.McProxyClient
import com.local.smartrecipesbridge.core.mc.PreparedImage
import com.local.smartrecipesbridge.core.mc.PresignedMediaClient
import com.local.smartrecipesbridge.core.mc.SupportedLocale
import com.local.smartrecipesbridge.core.recipe.Mc3HardwareValidator
import com.local.smartrecipesbridge.core.recipe.MonsieurCuisineMapper
import com.local.smartrecipesbridge.core.recipe.PromptBriefGenerator
import com.local.smartrecipesbridge.core.recipe.RecipeInput
import com.local.smartrecipesbridge.core.recipe.RecipeInputParser
import com.local.smartrecipesbridge.core.recipe.RecipeParseResult
import com.local.smartrecipesbridge.core.recipe.SmartRecipePayloadJson
import com.local.smartrecipesbridge.core.recipe.ValidationResult
import com.local.smartrecipesbridge.core.storage.PendingRecipeStore
import com.local.smartrecipesbridge.core.storage.PublishMode
import com.local.smartrecipesbridge.core.storage.UserPreferences
import com.local.smartrecipesbridge.core.storage.UserPreferencesStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface UploadState {
    data object Idle : UploadState
    data object UploadingImage : UploadState
    data object CreatingDraft : UploadState
    data class PublishingPrivate(val draftId: String) : UploadState
    data class Success(val draftId: String, val publishedPrivately: Boolean) : UploadState
    data class PartialPublishFailure(val draftId: String, val message: String) : UploadState
    data class Failed(val message: String) : UploadState
}

data class RecipePreviewUiState(
    val recipe: RecipeInput? = null,
    val resolvedLocale: SupportedLocale = SupportedLocale.IT_IT,
    val validation: ValidationResult = ValidationResult(emptyList()),
    val publishMode: PublishMode = PublishMode.PRIVATE_PUBLISH,
    val createdDraftId: String? = null,
    val preparedImage: PreparedImage? = null,
    val isPreparingImage: Boolean = false,
    val imageError: String? = null,
    val uploadState: UploadState = UploadState.Idle,
    val loadError: String? = null,
    val infoBanner: String? = null,
    val pendingReauthReason: String? = null,
) {
    val isUploading: Boolean
        get() = uploadState is UploadState.UploadingImage ||
            uploadState is UploadState.CreatingDraft ||
            uploadState is UploadState.PublishingPrivate

    val canSubmit: Boolean
        get() = recipe != null &&
            validation.isValid &&
            !isUploading &&
            !isPreparingImage &&
            uploadState !is UploadState.Success
}

class RecipePreviewViewModel(
    private val pendingRecipeStore: PendingRecipeStore,
    private val preferencesStore: UserPreferencesStore,
    private val proxyClient: McProxyClient,
    private val presignedMediaClient: PresignedMediaClient = PresignedMediaClient(),
    private val imagePreparer: ImagePreparer? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(RecipePreviewUiState())
    val uiState: StateFlow<RecipePreviewUiState> = _uiState.asStateFlow()

    private var latestPreferences: UserPreferences = UserPreferences()
    private var publishModeExplicitlySelected: Boolean = false

    init {
        reloadFromCache()
        viewModelScope.launch {
            preferencesStore.preferencesFlow.collect { prefs ->
                latestPreferences = prefs
                _uiState.update { state ->
                    val effectivePublishMode = if (publishModeExplicitlySelected) {
                        state.publishMode
                    } else {
                        prefs.defaultPublishMode
                    }
                    val recipe = state.recipe
                    if (recipe != null) {
                        val resolvedLocale = recipe.settings.resolveLocale(prefs.defaultLocale) ?: prefs.defaultLocale
                        val validation = Mc3HardwareValidator.validate(
                            recipe = recipe,
                            defaultLocale = prefs.defaultLocale,
                            hasFoodProcessor = prefs.hasFoodProcessor,
                        )
                        state.copy(
                            resolvedLocale = resolvedLocale,
                            validation = validation,
                            publishMode = effectivePublishMode,
                        )
                    } else {
                        state.copy(publishMode = effectivePublishMode)
                    }
                }
            }
        }
    }

    fun reloadFromCache() {
        val entry = pendingRecipeStore.load()
        if (entry == null) {
            _uiState.update {
                it.copy(
                    recipe = null,
                    createdDraftId = null,
                    preparedImage = null,
                    loadError = "Nessuna ricetta caricata. Torna alla Home per importarne una.",
                )
            }
            return
        }

        when (val parsed = RecipeInputParser.parse(entry.rawJson)) {
            is RecipeParseResult.Failure -> {
                _uiState.update {
                    it.copy(
                        recipe = null,
                        createdDraftId = null,
                        loadError = parsed.message,
                    )
                }
            }

            is RecipeParseResult.Success -> {
                val recipe = parsed.recipe
                val resolvedLocale = recipe.settings.resolveLocale(latestPreferences.defaultLocale)
                    ?: latestPreferences.defaultLocale
                val validation = Mc3HardwareValidator.validate(
                    recipe = recipe,
                    defaultLocale = latestPreferences.defaultLocale,
                    hasFoodProcessor = latestPreferences.hasFoodProcessor,
                )
                val initialUploadState = if (entry.createdDraftId != null) {
                    UploadState.PartialPublishFailure(
                        draftId = entry.createdDraftId,
                        message = "Bozza già creata (ID ${entry.createdDraftId}). Completa la pubblicazione privata senza creare duplicati.",
                    )
                } else {
                    UploadState.Idle
                }
                _uiState.update {
                    it.copy(
                        recipe = recipe,
                        resolvedLocale = resolvedLocale,
                        validation = validation,
                        createdDraftId = entry.createdDraftId,
                        uploadState = initialUploadState,
                        loadError = null,
                    )
                }
            }
        }
    }

    fun onCoverPhotoSelected(uri: Uri) {
        val preparer = imagePreparer ?: return
        if (_uiState.value.isUploading || _uiState.value.createdDraftId != null) return

        viewModelScope.launch {
            _uiState.update { it.copy(isPreparingImage = true, imageError = null) }
            try {
                val prepared = preparer.prepare(uri)
                _uiState.update {
                    it.copy(
                        preparedImage = prepared,
                        isPreparingImage = false,
                        imageError = null,
                    )
                }
            } catch (err: Exception) {
                _uiState.update {
                    it.copy(
                        isPreparingImage = false,
                        imageError = "Impossibile preparare l'immagine: ${err.message ?: err::class.simpleName}",
                    )
                }
            }
        }
    }

    fun clearCoverPhoto() {
        if (_uiState.value.isUploading) return
        _uiState.update { it.copy(preparedImage = null, imageError = null) }
    }

    fun selectPublishMode(mode: PublishMode) {
        if (_uiState.value.isUploading) return
        publishModeExplicitlySelected = true
        _uiState.update { it.copy(publishMode = mode) }
    }

    fun buildErrorsReportForGemini(): String? {
        val errors = _uiState.value.validation.errors
        if (errors.isEmpty()) return null
        return PromptBriefGenerator.formatErrorsForGemini(errors)
    }

    fun consumeReauthNavigation() {
        _uiState.update { it.copy(pendingReauthReason = null) }
    }

    fun onReauthenticated() {
        _uiState.update {
            it.copy(
                pendingReauthReason = null,
                infoBanner = "Sessione rinnovata. Premi di nuovo il pulsante di invio per completare l'operazione.",
            )
        }
    }

    fun discardPendingRecipe() {
        pendingRecipeStore.clear()
        _uiState.update { RecipePreviewUiState() }
    }

    fun submitRecipe() {
        val snapshot = _uiState.value
        val recipe = snapshot.recipe ?: return
        if (!snapshot.validation.isValid || snapshot.isUploading || snapshot.isPreparingImage) return

        // If a draft was already created previously, execute ONLY PATCH private-publish.
        val existingDraftId = snapshot.createdDraftId
        if (existingDraftId != null) {
            retryPrivatePublishOnly(existingDraftId, snapshot.resolvedLocale)
            return
        }

        val imageToUpload = snapshot.preparedImage
        val initialPhase = if (imageToUpload != null) UploadState.UploadingImage else UploadState.CreatingDraft

        // Lock synchronously before launching coroutine to prevent double-tap duplicate drafts.
        _uiState.update {
            it.copy(
                uploadState = initialPhase,
                infoBanner = null,
            )
        }

        viewModelScope.launch {
            val targetPublishMode = snapshot.publishMode
            val resolvedLocale = snapshot.resolvedLocale

            var detailsMediaId: Int? = null
            var thumbnailMediaId: Int? = null

            // Step 1 (optional): Pre-signed binary JPEG upload BEFORE createRecipe.
            if (imageToUpload != null) {
                try {
                    val uploaded = proxyClient.uploadRecipeImage(
                        jpegBytes = imageToUpload.jpegBytes,
                        presignedMediaClient = presignedMediaClient,
                        locale = resolvedLocale,
                    )
                    detailsMediaId = uploaded.detailsMediaId
                    thumbnailMediaId = uploaded.thumbnailMediaId
                } catch (err: McApiError.SessionExpired) {
                    _uiState.update {
                        it.copy(
                            uploadState = UploadState.Idle,
                            pendingReauthReason = "Sessione scaduta durante il caricamento immagine, rieffettua l'accesso.",
                        )
                    }
                    return@launch
                } catch (err: McApiError) {
                    _uiState.update {
                        it.copy(
                            uploadState = UploadState.Failed(
                                "Caricamento immagine fallito (${err::class.simpleName}, HTTP=${err.httpStatus}, code=${err.apiCode}): ${err.message}",
                            ),
                        )
                    }
                    return@launch
                } catch (err: Exception) {
                    _uiState.update {
                        it.copy(
                            uploadState = UploadState.Failed(
                                "Errore durante il caricamento immagine: ${err.message ?: err::class.simpleName}",
                            ),
                        )
                    }
                    return@launch
                }
            }

            // Step 2: Create draft recipe including media IDs if uploaded.
            _uiState.update { it.copy(uploadState = UploadState.CreatingDraft) }
            val draftId = try {
                val payload = MonsieurCuisineMapper.map(
                    input = recipe,
                    defaultLocale = latestPreferences.defaultLocale,
                    thumbnailMediaId = thumbnailMediaId,
                    detailsImageMediaId = detailsMediaId,
                )
                val payloadJson = SmartRecipePayloadJson.toJsonObject(payload)
                proxyClient.createRecipe(
                    payload = payloadJson,
                    locale = resolvedLocale,
                    retryWithoutCategoriesOn40008 = true,
                )
            } catch (err: McApiError.SessionExpired) {
                _uiState.update {
                    it.copy(
                        uploadState = UploadState.Idle,
                        pendingReauthReason = "Sessione scaduta, rieffettua l'accesso.",
                    )
                }
                return@launch
            } catch (err: McApiError) {
                _uiState.update {
                    it.copy(
                        uploadState = UploadState.Failed(
                            "Creazione bozza fallita (${err::class.simpleName}, HTTP=${err.httpStatus}, code=${err.apiCode}): ${err.message}",
                        ),
                    )
                }
                return@launch
            } catch (err: Exception) {
                _uiState.update {
                    it.copy(
                        uploadState = UploadState.Failed(
                            "Errore imprevisto durante la creazione bozza: ${err.message ?: err::class.simpleName}",
                        ),
                    )
                }
                return@launch
            }

            pendingRecipeStore.updateCreatedDraftId(draftId)
            _uiState.update { it.copy(createdDraftId = draftId) }

            if (targetPublishMode == PublishMode.DRAFT) {
                pendingRecipeStore.clear()
                _uiState.update {
                    it.copy(
                        createdDraftId = null,
                        preparedImage = null,
                        uploadState = UploadState.Success(draftId = draftId, publishedPrivately = false),
                    )
                }
                return@launch
            }

            // Step 3: Private publish PATCH.
            executePrivatePublishPatch(draftId, resolvedLocale)
        }
    }

    fun retryPrivatePublish() {
        val snapshot = _uiState.value
        val draftId = snapshot.createdDraftId ?: return
        if (snapshot.isUploading) return
        retryPrivatePublishOnly(draftId, snapshot.resolvedLocale)
    }

    private fun retryPrivatePublishOnly(draftId: String, resolvedLocale: SupportedLocale) {
        _uiState.update {
            it.copy(
                uploadState = UploadState.PublishingPrivate(draftId),
                infoBanner = null,
            )
        }
        viewModelScope.launch {
            executePrivatePublishPatch(draftId, resolvedLocale)
        }
    }

    private suspend fun executePrivatePublishPatch(draftId: String, resolvedLocale: SupportedLocale) {
        _uiState.update { it.copy(uploadState = UploadState.PublishingPrivate(draftId)) }
        try {
            proxyClient.setRecipeStatus(
                recipeId = draftId,
                status = PublishMode.PRIVATE_PUBLISH.apiStatus,
                locale = resolvedLocale,
            )
            pendingRecipeStore.clear()
            _uiState.update {
                it.copy(
                    createdDraftId = null,
                    preparedImage = null,
                    uploadState = UploadState.Success(draftId = draftId, publishedPrivately = true),
                )
            }
        } catch (err: McApiError.SessionExpired) {
            _uiState.update {
                it.copy(
                    uploadState = UploadState.PartialPublishFailure(
                        draftId = draftId,
                        message = "Bozza creata con ID $draftId, sessione scaduta prima della pubblicazione privata.",
                    ),
                    pendingReauthReason = "Sessione scaduta, rieffettua l'accesso per completare la pubblicazione privata.",
                )
            }
        } catch (err: McApiError) {
            _uiState.update {
                it.copy(
                    uploadState = UploadState.PartialPublishFailure(
                        draftId = draftId,
                        message = "Bozza creata con ID $draftId, pubblicazione privata non riuscita (HTTP=${err.httpStatus}, code=${err.apiCode}): ${err.message}",
                    ),
                )
            }
        } catch (err: Exception) {
            _uiState.update {
                it.copy(
                    uploadState = UploadState.PartialPublishFailure(
                        draftId = draftId,
                        message = "Bozza creata con ID $draftId, pubblicazione privata non riuscita: ${err.message ?: err::class.simpleName}",
                    ),
                )
            }
        }
    }

    class Factory(
        private val pendingRecipeStore: PendingRecipeStore,
        private val preferencesStore: UserPreferencesStore,
        private val proxyClient: McProxyClient,
        private val presignedMediaClient: PresignedMediaClient,
        private val imagePreparer: ImagePreparer,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return RecipePreviewViewModel(
                pendingRecipeStore = pendingRecipeStore,
                preferencesStore = preferencesStore,
                proxyClient = proxyClient,
                presignedMediaClient = presignedMediaClient,
                imagePreparer = imagePreparer,
            ) as T
        }
    }
}
