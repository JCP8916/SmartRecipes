package com.local.smartrecipesbridge.ui.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestaurantMenu
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.local.smartrecipesbridge.core.recipe.JsonSanitizer
import com.local.smartrecipesbridge.ui.theme.SmartRecipesStatusColors
import com.local.smartrecipesbridge.ui.update.AppUpdateViewModel
import com.local.smartrecipesbridge.ui.update.HomeUpdateBanner
import com.local.smartrecipesbridge.ui.update.UpdateStatus
import com.local.smartrecipesbridge.ui.update.launchApkInstallOrRequestPermission
import com.local.smartrecipesbridge.ui.update.openUrlInBrowser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    updateViewModel: AppUpdateViewModel,
    onOpenLogin: () -> Unit,
    onOpenPreview: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val updateState by updateViewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    var autoInstallRequested by remember { mutableStateOf(false) }

    val triggerInstall: (java.io.File) -> Unit = { apkFile ->
        launchApkInstallOrRequestPermission(
            context = context,
            apkFile = apkFile,
            onPermissionRequired = {
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(
                        "Abilita \"Consenti da questa origine\" per SmartRecipes, poi tocca di nuovo \"Installa aggiornamento\".",
                    )
                }
            },
            onInstallError = { msg ->
                coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
            },
        )
    }

    LaunchedEffect(updateState.status) {
        val status = updateState.status
        if (autoInstallRequested && status is UpdateStatus.ReadyToInstall) {
            autoInstallRequested = false
            triggerInstall(status.apkFile)
        } else if (status is UpdateStatus.Error) {
            autoInstallRequested = false
        }
    }

    val jsonFilePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val readResult = readTextFromUriSafely(context, uri)
                readResult.onSuccess { text ->
                    viewModel.importRawText(text)
                }.onFailure { err ->
                    snackbarHostState.showSnackbar(err.message ?: "Impossibile leggere il file selezionato.")
                }
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.statusBars,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Top-right Account Status Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                AccountStatusPill(
                    status = uiState.connectionStatus,
                    onOpenLogin = onOpenLogin,
                    onRefresh = viewModel::refreshConnection,
                )
            }

            // Hero App Title
            Text(
                text = "SmartRecipes",
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(top = 2.dp, bottom = 2.dp),
            )

            // In-App GitHub Release Update Banner (shown only when a newer version is available)
            HomeUpdateBanner(
                updateState = updateState,
                onDownload = {
                    autoInstallRequested = true
                    updateViewModel.downloadUpdate()
                },
                onInstall = triggerInstall,
                onOpenReleasePage = { url -> openUrlInBrowser(context, url) },
                onDismiss = updateViewModel::dismissHomeBanner,
            )

            // Session warning / error inline banner if needed
            when (val status = uiState.connectionStatus) {
                is ConnectionStatus.SessionExpired -> {
                    StatusAlertCard(
                        title = "Sessione scaduta",
                        message = status.reason,
                        actionLabel = "Accedi",
                        onAction = onOpenLogin,
                    )
                }

                is ConnectionStatus.Error -> {
                    StatusAlertCard(
                        title = "Connessione account non riuscita",
                        message = status.message,
                        actionLabel = "Riprova",
                        onAction = viewModel::refreshConnection,
                    )
                }

                else -> Unit
            }

            // 2-Column Square Quick Action Tiles
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                QuickActionTile(
                    icon = Icons.Rounded.ContentPaste,
                    label = "Incolla JSON",
                    enabled = !uiState.isImporting,
                    onClick = {
                        val clipboardText = readClipboardText(context)
                        viewModel.importRawText(clipboardText)
                    },
                    modifier = Modifier.weight(1f),
                )
                QuickActionTile(
                    icon = Icons.Rounded.UploadFile,
                    label = "Importa .json",
                    enabled = !uiState.isImporting,
                    onClick = {
                        jsonFilePickerLauncher.launch(
                            arrayOf("application/json", "text/plain", "*/*"),
                        )
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            if (uiState.isImporting) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape),
                )
            }

            // Full-Width Tonal Gemini Prompt Banner
            Surface(
                onClick = {
                    val prompt = viewModel.buildGeminiPrompt()
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText("Prompt SmartRecipes MC3.0", prompt))
                    coroutineScope.launch {
                        snackbarHostState.showSnackbar("Prompt copiato negli appunti.")
                    }
                },
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "Copia prompt Gemini",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Text(
                            text = "${uiState.preferences.defaultLocale.code} · Affettaverdure ${
                                if (uiState.preferences.hasFoodProcessor) "attivo" else "disattivo"
                            }",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f),
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = "Copia",
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            // Import Error Banner
            uiState.importError?.let { err ->
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            // Recent Activity Card
            RecentActivityCard(
                pendingRecipe = uiState.pendingRecipe,
                onOpenPreview = onOpenPreview,
                onDiscardPending = viewModel::discardPendingRecipe,
            )

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun AccountStatusPill(
    status: ConnectionStatus,
    onOpenLogin: () -> Unit,
    onRefresh: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    val label = when (status) {
        is ConnectionStatus.Connected -> status.profile.displayLabel
        ConnectionStatus.Checking -> "Verifica..."
        ConnectionStatus.Disconnected -> "Accedi"
        is ConnectionStatus.SessionExpired -> "Sessione scaduta"
        is ConnectionStatus.Error -> "Errore account"
    }

    val dotColor = when (status) {
        is ConnectionStatus.Connected -> SmartRecipesStatusColors.connectedDot()
        ConnectionStatus.Checking, is ConnectionStatus.SessionExpired -> SmartRecipesStatusColors.warningDot()
        is ConnectionStatus.Error -> MaterialTheme.colorScheme.error
        ConnectionStatus.Disconnected -> SmartRecipesStatusColors.disconnectedDot()
    }

    val containerColor = when (status) {
        is ConnectionStatus.Connected -> MaterialTheme.colorScheme.primaryContainer
        is ConnectionStatus.SessionExpired, is ConnectionStatus.Error -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }

    val contentColor = when (status) {
        is ConnectionStatus.Connected -> MaterialTheme.colorScheme.onPrimaryContainer
        is ConnectionStatus.SessionExpired, is ConnectionStatus.Error -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onSurface
    }

    val initialLetter = (status as? ConnectionStatus.Connected)
        ?.profile
        ?.displayLabel
        ?.firstOrNull { it.isLetterOrDigit() }
        ?.uppercaseChar()

    Box {
        Surface(
            onClick = {
                if (status is ConnectionStatus.Connected) {
                    menuExpanded = true
                } else {
                    onOpenLogin()
                }
            },
            shape = CircleShape,
            color = containerColor,
            contentColor = contentColor,
        ) {
            Row(
                modifier = Modifier.padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(contentColor.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (initialLetter != null) {
                        Text(
                            text = initialLetter.toString(),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = contentColor,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Person,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = contentColor,
                        )
                    }
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 190.dp),
                )
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
            }
        }

        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
        ) {
            DropdownMenuItem(
                text = { Text("Aggiorna stato") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                    )
                },
                onClick = {
                    menuExpanded = false
                    onRefresh()
                },
            )
            DropdownMenuItem(
                text = { Text("Rieffettua login") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Login,
                        contentDescription = null,
                    )
                },
                onClick = {
                    menuExpanded = false
                    onOpenLogin()
                },
            )
        }
    }
}

@Composable
private fun QuickActionTile(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 1.dp,
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
        modifier = modifier.height(142.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(26.dp),
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RecentActivityCard(
    pendingRecipe: PendingRecipePreview?,
    onOpenPreview: () -> Unit,
    onDiscardPending: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 1.dp,
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Attività recente",
                    style = MaterialTheme.typography.titleMedium,
                )
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ) {
                    Text(
                        text = when {
                            pendingRecipe?.hasCreatedDraft == true -> "Pubblicazione in sospeso"
                            pendingRecipe != null -> "Pronta all'invio"
                            else -> "Share Sheet"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            if (pendingRecipe != null) {
                Surface(
                    onClick = onOpenPreview,
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.RestaurantMenu,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = pendingRecipe.title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            pendingRecipe.subtitle?.let { sub ->
                                Text(
                                    text = sub,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        IconButton(onClick = onDiscardPending) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = "Scarta ricetta in sospeso",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                Text(
                    text = "Condividi direttamente un file .json o un blocco ricetta da Gemini verso SmartRecipes, oppure usa i pulsanti rapidi qui sopra.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun StatusAlertCard(
    title: String,
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onAction) {
                Text(
                    text = actionLabel,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

private fun readClipboardText(context: Context): String? {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    val clip = clipboard.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()
}

suspend fun readTextFromUriSafely(
    context: Context,
    uri: Uri,
    maxBytes: Int = JsonSanitizer.MAX_INPUT_BYTES,
): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) {
                    throw IllegalArgumentException("File troppo grande (limite massimo ${maxBytes / 1024} KB).")
                }
                out.write(buffer, 0, read)
            }
            String(out.toByteArray(), StandardCharsets.UTF_8)
        } ?: throw IllegalArgumentException("Impossibile aprire il file condiviso.")
    }
}
