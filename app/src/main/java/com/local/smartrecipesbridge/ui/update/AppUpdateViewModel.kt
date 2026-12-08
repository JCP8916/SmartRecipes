package com.local.smartrecipesbridge.ui.update

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.local.smartrecipesbridge.BuildConfig
import com.local.smartrecipesbridge.core.update.ApkInstaller
import com.local.smartrecipesbridge.core.update.AppUpdateClient
import com.local.smartrecipesbridge.core.update.GitHubReleaseInfo
import com.local.smartrecipesbridge.core.update.SemVer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

sealed interface UpdateStatus {
    data object Idle : UpdateStatus
    data object Checking : UpdateStatus
    data object UpToDate : UpdateStatus
    data class Available(val release: GitHubReleaseInfo) : UpdateStatus
    data class Downloading(
        val release: GitHubReleaseInfo,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : UpdateStatus {
        val progress: Float?
            get() = if (totalBytes > 0L) {
                (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            } else {
                null
            }
    }
    data class ReadyToInstall(
        val release: GitHubReleaseInfo,
        val apkFile: File,
    ) : UpdateStatus
    data class Error(
        val message: String,
        val failedRelease: GitHubReleaseInfo? = null,
    ) : UpdateStatus
}

data class AppUpdateUiState(
    val currentVersion: String = BuildConfig.VERSION_NAME,
    val status: UpdateStatus = UpdateStatus.Idle,
    val homeBannerDismissed: Boolean = false,
)

class AppUpdateViewModel(
    private val appContext: Context,
    private val updateClient: AppUpdateClient,
    private val currentVersion: String = BuildConfig.VERSION_NAME,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AppUpdateUiState(currentVersion = currentVersion))
    val uiState: StateFlow<AppUpdateUiState> = _uiState.asStateFlow()

    private var initialAutoCheckStarted = false

    fun checkOnAppStartIfNeeded() {
        if (initialAutoCheckStarted) return
        initialAutoCheckStarted = true
        checkForUpdates(userInitiated = false)
    }

    fun checkForUpdates(userInitiated: Boolean) {
        val currentStatus = _uiState.value.status
        if (currentStatus is UpdateStatus.Checking || currentStatus is UpdateStatus.Downloading) {
            return
        }

        viewModelScope.launch {
            if (userInitiated) {
                _uiState.update { it.copy(status = UpdateStatus.Checking) }
            }
            try {
                val latest = updateClient.fetchLatestRelease()
                if (latest != null && SemVer.isNewer(latest.tagName, currentVersion)) {
                    val existingApk = ApkInstaller.targetApkFile(appContext, latest.tagName)
                    val nextStatus = if (existingApk.exists() && existingApk.length() > 0L) {
                        UpdateStatus.ReadyToInstall(latest, existingApk)
                    } else {
                        UpdateStatus.Available(latest)
                    }
                    _uiState.update {
                        it.copy(
                            status = nextStatus,
                            homeBannerDismissed = if (userInitiated) false else it.homeBannerDismissed,
                        )
                    }
                } else {
                    ApkInstaller.cleanupOldApks(appContext)
                    _uiState.update {
                        it.copy(
                            status = if (userInitiated) UpdateStatus.UpToDate else UpdateStatus.Idle,
                        )
                    }
                }
            } catch (err: Exception) {
                if (userInitiated) {
                    _uiState.update {
                        it.copy(
                            status = UpdateStatus.Error(
                                message = "Impossibile verificare aggiornamenti: ${err.message ?: "errore di rete"}",
                            ),
                        )
                    }
                }
            }
        }
    }

    fun downloadUpdate() {
        val release = when (val current = _uiState.value.status) {
            is UpdateStatus.Available -> current.release
            is UpdateStatus.Error -> current.failedRelease
            is UpdateStatus.ReadyToInstall -> current.release
            else -> null
        } ?: return

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    status = UpdateStatus.Downloading(
                        release = release,
                        downloadedBytes = 0L,
                        totalBytes = release.apkSizeBytes,
                    ),
                    homeBannerDismissed = false,
                )
            }
            val targetFile = ApkInstaller.targetApkFile(appContext, release.tagName)
            ApkInstaller.cleanupOldApks(appContext, keepFileName = targetFile.name)
            try {
                val downloaded = updateClient.downloadApk(
                    release = release,
                    destinationFile = targetFile,
                    onProgress = { bytes, total ->
                        _uiState.update { state ->
                            if (state.status is UpdateStatus.Downloading) {
                                state.copy(
                                    status = UpdateStatus.Downloading(
                                        release = release,
                                        downloadedBytes = bytes,
                                        totalBytes = total,
                                    ),
                                )
                            } else {
                                state
                            }
                        }
                    },
                )
                _uiState.update {
                    it.copy(status = UpdateStatus.ReadyToInstall(release = release, apkFile = downloaded))
                }
            } catch (err: Exception) {
                _uiState.update {
                    it.copy(
                        status = UpdateStatus.Error(
                            message = err.message ?: "Download aggiornamento non riuscito.",
                            failedRelease = release,
                        ),
                    )
                }
            }
        }
    }

    fun dismissHomeBanner() {
        _uiState.update { it.copy(homeBannerDismissed = true) }
    }

    class Factory(
        private val appContext: Context,
        private val updateClient: AppUpdateClient,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return AppUpdateViewModel(
                appContext = appContext.applicationContext,
                updateClient = updateClient,
            ) as T
        }
    }
}
