package com.local.smartrecipesbridge.ui.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.local.smartrecipesbridge.core.update.ApkInstaller
import java.io.File

fun launchApkInstallOrRequestPermission(
    context: Context,
    apkFile: File,
    onPermissionRequired: () -> Unit,
    onInstallError: (String) -> Unit,
) {
    if (!apkFile.exists() || apkFile.length() == 0L) {
        onInstallError("File di aggiornamento non trovato. Riprova il download.")
        return
    }
    if (!ApkInstaller.canRequestPackageInstalls(context)) {
        runCatching {
            context.startActivity(ApkInstaller.createUnknownSourcesSettingsIntent(context))
        }.onSuccess {
            onPermissionRequired()
        }.onFailure { err ->
            onInstallError("Apri Impostazioni Android e consenti l'installazione da SmartRecipes (${err.message}).")
        }
        return
    }
    runCatching {
        context.startActivity(ApkInstaller.createInstallApkIntent(context, apkFile))
    }.onFailure { err ->
        onInstallError("Impossibile avviare l'installer: ${err.message ?: err::class.simpleName}")
    }
}

fun openUrlInBrowser(context: Context, url: String) {
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}

@Composable
fun HomeUpdateBanner(
    updateState: AppUpdateUiState,
    onDownload: () -> Unit,
    onInstall: (File) -> Unit,
    onOpenReleasePage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    if (updateState.homeBannerDismissed) return

    val status = updateState.status
    val showBanner = status is UpdateStatus.Available ||
        status is UpdateStatus.Downloading ||
        status is UpdateStatus.ReadyToInstall ||
        (status is UpdateStatus.Error && status.failedRelease != null)
    if (!showBanner) return

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 1.dp,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.SystemUpdate,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    val heading = when (status) {
                        is UpdateStatus.Available -> "Aggiornamento disponibile (${status.release.tagName})"
                        is UpdateStatus.Downloading -> "Download ${status.release.tagName} in corso..."
                        is UpdateStatus.ReadyToInstall -> "Aggiornamento ${status.release.tagName} pronto"
                        is UpdateStatus.Error -> "Download non riuscito"
                        else -> ""
                    }
                    Text(
                        text = heading,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (status !is UpdateStatus.Downloading) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Nascondi avviso",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            when (status) {
                is UpdateStatus.Available -> {
                    val summary = status.release.releaseNotes
                        .lineSequence()
                        .map { it.trim() }
                        .firstOrNull { it.isNotEmpty() && !it.startsWith("**Verifica") }
                    if (!summary.isNullOrBlank()) {
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = onDownload,
                            shape = CircleShape,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                modifier = Modifier
                                    .padding(end = 6.dp)
                                    .size(18.dp),
                            )
                            Text("Scarica e aggiorna")
                        }
                        TextButton(onClick = { onOpenReleasePage(status.release.htmlUrl) }) {
                            Text("Dettagli")
                        }
                    }
                }

                is UpdateStatus.Downloading -> {
                    val progress = status.progress
                    if (progress != null) {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(CircleShape),
                        )
                        val pct = (progress * 100).toInt()
                        Text(
                            text = "$pct% · ${formatMegabytes(status.downloadedBytes)} / ${formatMegabytes(status.totalBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(CircleShape),
                        )
                        Text(
                            text = "${formatMegabytes(status.downloadedBytes)} scaricati...",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                is UpdateStatus.ReadyToInstall -> {
                    Text(
                        text = "L'aggiornamento mantiene il tuo accesso My Lidl e le impostazioni salvate.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = { onInstall(status.apkFile) },
                        shape = CircleShape,
                    ) {
                        Text("Installa aggiornamento")
                    }
                }

                is UpdateStatus.Error -> {
                    Text(
                        text = status.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onDownload,
                            shape = CircleShape,
                        ) {
                            Text("Riprova download")
                        }
                        status.failedRelease?.let { rel ->
                            TextButton(onClick = { onOpenReleasePage(rel.htmlUrl) }) {
                                Text("Apri GitHub")
                            }
                        }
                    }
                }

                else -> Unit
            }
        }
    }
}

@Composable
fun SettingsUpdateCardContent(
    updateState: AppUpdateUiState,
    onCheckUpdates: () -> Unit,
    onDownload: () -> Unit,
    onInstall: (File) -> Unit,
    onOpenReleasePage: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Aggiornamenti app",
                style = MaterialTheme.typography.titleMedium,
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ) {
                Text(
                    text = "v${updateState.currentVersion}",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }

        when (val status = updateState.status) {
            UpdateStatus.Idle -> {
                Text(
                    text = "Verifica e installa nuove versioni direttamente dalle GitHub Releases ufficiali.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onCheckUpdates,
                    shape = CircleShape,
                ) {
                    Text("Controlla aggiornamenti")
                }
            }

            UpdateStatus.Checking -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp)
                    Text(
                        text = "Ricerca aggiornamenti su GitHub...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            UpdateStatus.UpToDate -> {
                Text(
                    text = "SmartRecipes è aggiornata all'ultima versione disponibile (v${updateState.currentVersion}).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onCheckUpdates,
                    shape = CircleShape,
                ) {
                    Text("Ricontrolla")
                }
            }

            is UpdateStatus.Available -> {
                Text(
                    text = "Nuova versione disponibile: ${status.release.tagName}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onDownload,
                        shape = CircleShape,
                    ) {
                        Text("Scarica e aggiorna")
                    }
                    TextButton(onClick = { onOpenReleasePage(status.release.htmlUrl) }) {
                        Text("Note release")
                    }
                }
            }

            is UpdateStatus.Downloading -> {
                val progress = status.progress
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CircleShape),
                    )
                    Text(
                        text = "Download ${status.release.tagName}: ${(progress * 100).toInt()}% (${formatMegabytes(status.downloadedBytes)} / ${formatMegabytes(status.totalBytes)})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CircleShape),
                    )
                    Text(
                        text = "Download ${status.release.tagName} in corso...",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            is UpdateStatus.ReadyToInstall -> {
                Text(
                    text = "Versione ${status.release.tagName} scaricata e pronta per l'installazione.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Button(
                    onClick = { onInstall(status.apkFile) },
                    shape = CircleShape,
                ) {
                    Text("Installa aggiornamento")
                }
            }

            is UpdateStatus.Error -> {
                Text(
                    text = status.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = if (status.failedRelease != null) onDownload else onCheckUpdates,
                        shape = CircleShape,
                    ) {
                        Text("Riprova")
                    }
                    status.failedRelease?.let { rel ->
                        TextButton(onClick = { onOpenReleasePage(rel.htmlUrl) }) {
                            Text("Apri GitHub")
                        }
                    }
                }
            }
        }
    }
}

private fun formatMegabytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return String.format(java.util.Locale.US, "%.1f MB", mb)
}
