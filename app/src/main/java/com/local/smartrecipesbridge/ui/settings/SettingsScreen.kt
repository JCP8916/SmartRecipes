package com.local.smartrecipesbridge.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.local.smartrecipesbridge.core.mc.SupportedLocale
import com.local.smartrecipesbridge.core.storage.PublishMode
import com.local.smartrecipesbridge.ui.auth.ManualCookieDialog
import com.local.smartrecipesbridge.ui.auth.clearClipboardBestEffort
import com.local.smartrecipesbridge.ui.auth.wipeWebViewSession
import com.local.smartrecipesbridge.ui.update.AppUpdateViewModel
import com.local.smartrecipesbridge.ui.update.SettingsUpdateCardContent
import com.local.smartrecipesbridge.ui.update.UpdateStatus
import com.local.smartrecipesbridge.ui.update.launchApkInstallOrRequestPermission
import com.local.smartrecipesbridge.ui.update.openUrlInBrowser
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    updateViewModel: AppUpdateViewModel,
    onOpenLogin: () -> Unit,
    onSessionUpdated: () -> Unit,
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
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "Impostazioni",
                style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(top = 18.dp, bottom = 2.dp),
            )

            // 1. Default Recipe Locale
            SettingsSectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Lingua predefinita ricette",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Usata dal generatore prompt e come fallback se il JSON importato non specifica settings.locale.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        SupportedLocale.entries.forEach { locale ->
                            FilterChip(
                                selected = uiState.preferences.defaultLocale == locale,
                                onClick = { viewModel.selectDefaultLocale(locale) },
                                label = { Text(locale.code) },
                                shape = CircleShape,
                            )
                        }
                    }
                }
            }

            // 2. Accessories
            SettingsSectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "Accessorio affettaverdure",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "Se disattivo, il validatore blocca gli step foodProcessor e il prompt Gemini esclude questa modalità.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = uiState.preferences.hasFoodProcessor,
                        onCheckedChange = viewModel::setHasFoodProcessor,
                    )
                }
            }

            // 3. Default Publish Mode
            SettingsSectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Modalità pubblicazione predefinita",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    PublishModeRow(
                        label = "Pubblica in privato",
                        subtitle = "Visibile sul touchscreen MC3.0 dopo sincronizzazione",
                        selected = uiState.preferences.defaultPublishMode == PublishMode.PRIVATE_PUBLISH,
                        onSelect = { viewModel.selectDefaultPublishMode(PublishMode.PRIVATE_PUBLISH) },
                    )
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                    PublishModeRow(
                        label = "Salva solo come bozza web",
                        subtitle = "Visibile sul portale web come draft",
                        selected = uiState.preferences.defaultPublishMode == PublishMode.DRAFT,
                        onSelect = { viewModel.selectDefaultPublishMode(PublishMode.DRAFT) },
                    )
                }
            }

            // 4. Account Session
            SettingsSectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Account Monsieur Cuisine",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Surface(
                            shape = CircleShape,
                            color = if (uiState.hasStoredCookie) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            },
                            contentColor = if (uiState.hasStoredCookie) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            },
                        ) {
                            Text(
                                text = if (uiState.hasStoredCookie) "Sessione attiva" else "Disconnesso",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }

                    Text(
                        text = if (uiState.hasStoredCookie) {
                            "Cookie di sessione cifrato in AndroidKeyStore."
                        } else {
                            "Nessuna sessione salvata sul dispositivo."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = viewModel::testConnection,
                            enabled = !uiState.isTestingConnection,
                            shape = CircleShape,
                        ) {
                            Text("Test connessione")
                        }
                        if (uiState.isTestingConnection) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        }
                    }

                    uiState.connectionMessage?.let { msg ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }

                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onOpenLogin,
                            shape = CircleShape,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Accedi (WebView)")
                        }
                        OutlinedButton(
                            onClick = viewModel::openManualCookieDialog,
                            shape = CircleShape,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Cookie manuale")
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            viewModel.logout(
                                onWebViewCleared = { wipeWebViewSession() },
                                onSessionUpdated = onSessionUpdated,
                            )
                        },
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Logout e cancella cookie")
                    }
                }
            }

            // 5. App Updates (GitHub Releases)
            SettingsSectionCard {
                SettingsUpdateCardContent(
                    updateState = updateState,
                    onCheckUpdates = { updateViewModel.checkForUpdates(userInitiated = true) },
                    onDownload = {
                        autoInstallRequested = true
                        updateViewModel.downloadUpdate()
                    },
                    onInstall = triggerInstall,
                    onOpenReleasePage = { url -> openUrlInBrowser(context, url) },
                )
            }

            // 6. Info & Open Source Licenses
            SettingsSectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Info & Licenze Open Source",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Progetto indipendente per uso personale, non affiliato né approvato da Lidl, Silvercrest o Hoyer.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = viewModel::openLicensesDialog,
                    ) {
                        Text("Mostra attribuzioni e licenze MIT")
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }

    if (uiState.showManualCookieDialog) {
        ManualCookieDialog(
            onDismiss = viewModel::dismissManualCookieDialog,
            onConfirm = { rawCookie ->
                clearClipboardBestEffort(context)
                viewModel.submitManualCookie(rawCookie, onSessionUpdated)
            },
        )
    }

    if (uiState.showLicensesDialog) {
        AlertDialog(
            onDismissRequest = viewModel::dismissLicensesDialog,
            title = { Text("Licenze Open Source (MIT)") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Attribuzioni protocollo API MC3.0, cataloghi e regole di validazione:\n" +
                            "- gerkensm/smart-recipe (Copyright (c) 2026 SmartRecipe contributors / Torben Gerkensmeyer)\n" +
                            "- alexeibespalov/smart-recipe-for-claude (commit 534ad61, Copyright (c) 2026 SmartRecipe contributors & Torben Gerkensmeyer)",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = MIT_PERMISSION_NOTICE,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::dismissLicensesDialog) {
                    Text("Chiudi")
                }
            },
        )
    }
}

@Composable
private fun SettingsSectionCard(
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 1.dp,
        border = BorderStroke(
            0.5.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            content()
        }
    }
}

@Composable
private fun PublishModeRow(
    label: String,
    subtitle: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onSelect)
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private const val MIT_PERMISSION_NOTICE =
    "Permission is hereby granted, free of charge, to any person obtaining a copy of this software " +
        "and associated documentation files (the \"Software\"), to deal in the Software without restriction, " +
        "including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, " +
        "and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, " +
        "subject to the following conditions:\n\n" +
        "The above copyright notice and this permission notice shall be included in all copies or substantial " +
        "portions of the Software.\n\n" +
        "THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT " +
        "NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT."
