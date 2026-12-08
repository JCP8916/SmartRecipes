package com.local.smartrecipesbridge.ui.preview

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeviceThermostat
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Scale
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.local.smartrecipesbridge.core.recipe.RecipeInput
import com.local.smartrecipesbridge.core.recipe.RecipeStep
import com.local.smartrecipesbridge.core.recipe.StepMode
import com.local.smartrecipesbridge.core.storage.PublishMode
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecipePreviewScreen(
    viewModel: RecipePreviewViewModel,
    onRequestReauth: () -> Unit,
    onNavigateBack: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            viewModel.onCoverPhotoSelected(uri)
        }
    }

    LaunchedEffect(uiState.pendingReauthReason) {
        val reason = uiState.pendingReauthReason
        if (reason != null) {
            viewModel.consumeReauthNavigation()
            snackbarHostState.showSnackbar(reason)
            onRequestReauth()
        }
    }

    val recipe = uiState.recipe

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {},
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    navigationIconContentColor = MaterialTheme.colorScheme.onBackground,
                    actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Indietro",
                        )
                    }
                },
                actions = {
                    if (recipe != null && !uiState.isUploading) {
                        IconButton(
                            onClick = {
                                viewModel.discardPendingRecipe()
                                onNavigateBack()
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = "Scarta ricetta",
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (recipe != null) {
                AnchoredPublishBar(
                    uiState = uiState,
                    onTogglePrivatePublish = { isPrivate ->
                        viewModel.selectPublishMode(
                            if (isPrivate) PublishMode.PRIVATE_PUBLISH else PublishMode.DRAFT,
                        )
                    },
                    onSubmit = viewModel::submitRecipe,
                    onRetryPrivatePublish = viewModel::retryPrivatePublish,
                    onDoneReturnHome = onNavigateBack,
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        if (recipe == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = uiState.loadError ?: "Nessuna ricetta attiva.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onNavigateBack,
                    shape = CircleShape,
                ) {
                    Text("Torna alla Home")
                }
            }
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Info banner (e.g. session renewed)
            uiState.infoBanner?.let { banner ->
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = banner,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }
            }

            // Hero Card (with optional full-bleed cover photo)
            item {
                RecipeHeroCard(
                    recipe = recipe,
                    uiState = uiState,
                    onPickPhoto = {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    onRemovePhoto = viewModel::clearCoverPhoto,
                )
            }

            // Upload status feedback banners (success / error)
            when (val upload = uiState.uploadState) {
                is UploadState.Success -> {
                    item {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(22.dp),
                                )
                                Text(
                                    text = if (upload.publishedPrivately) {
                                        "Ricetta pubblicata in privato (ID ${upload.draftId}). Comparirà sul touchscreen MC3.0 dopo la sincronizzazione."
                                    } else {
                                        "Bozza salvata sul portale web (ID ${upload.draftId})."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }

                is UploadState.PartialPublishFailure -> {
                    item {
                        ErrorStatusBanner(message = upload.message)
                    }
                }

                is UploadState.Failed -> {
                    item {
                        ErrorStatusBanner(message = upload.message)
                    }
                }

                else -> Unit
            }

            // Hardware Validation Box
            if (!uiState.validation.isValid) {
                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Errori validazione hardware MC3.0 (${uiState.validation.errors.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            uiState.validation.errors.forEach { issue ->
                                val prefix = issue.stepIndex?.let { "Step ${it + 1} " } ?: ""
                                Text(
                                    text = "• $prefix(${issue.fieldPath}): ${issue.message}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    val report = viewModel.buildErrorsReportForGemini()
                                    if (report != null) {
                                        copyTextToClipboard(context, "Errori MC3.0 per Gemini", report)
                                        coroutineScope.launch {
                                            snackbarHostState.showSnackbar("Report errori copiato negli appunti.")
                                        }
                                    }
                                },
                                shape = CircleShape,
                                modifier = Modifier.padding(top = 4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = null,
                                    modifier = Modifier
                                        .padding(end = 6.dp)
                                        .size(18.dp),
                                )
                                Text("Copia errori per Gemini")
                            }
                        }
                    }
                }
            }

            // Unified Ingredients Card (name left, quantity right)
            item {
                IngredientsCard(
                    recipe = recipe,
                    defaultGroupName = uiState.resolvedLocale.defaultIngredientGroupName,
                )
            }

            // Passaggi Header
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Passaggi",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ) {
                        Text(
                            text = "${recipe.servingSize.steps.size}",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                        )
                    }
                }
            }

            // Step Cards
            itemsIndexed(recipe.servingSize.steps) { index, step ->
                val stepHasError = uiState.validation.errors.any { it.stepIndex == index }
                StepPreviewCard(
                    index = index,
                    step = step,
                    hasError = stepHasError,
                )
            }

            item {
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecipeHeroCard(
    recipe: RecipeInput,
    uiState: RecipePreviewUiState,
    onPickPhoto: () -> Unit,
    onRemovePhoto: () -> Unit,
) {
    val prepared = uiState.preparedImage
    val canEditPhoto = !uiState.isUploading && !uiState.isPreparingImage && uiState.createdDraftId == null

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (prepared != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .clip(RoundedCornerShape(24.dp)),
            ) {
                Image(
                    bitmap = prepared.previewBitmap.asImageBitmap(),
                    contentDescription = recipe.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to Color.Black.copy(alpha = 0.16f),
                                    0.45f to Color.Transparent,
                                    1.0f to Color.Black.copy(alpha = 0.78f),
                                ),
                            ),
                        ),
                )

                // Top-right overlay actions
                if (canEditPhoto) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Surface(
                            onClick = onPickPhoto,
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.55f),
                            contentColor = Color.White,
                        ) {
                            Text(
                                text = "Cambia",
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                        Surface(
                            onClick = onRemovePhoto,
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.55f),
                            contentColor = Color.White,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Rimuovi foto",
                                modifier = Modifier
                                    .padding(6.dp)
                                    .size(16.dp),
                            )
                        }
                    }
                }

                // Bottom title overlay
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = recipe.title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${recipe.servingSize.amount} ${recipe.servingSize.unit} · ${recipe.servingSize.readyInTime} min · ${uiState.resolvedLocale.code}",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.88f),
                    )
                }
            }

            if (recipe.description.isNotBlank() || recipe.nutrients.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(
                        0.5.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (recipe.description.isNotBlank()) {
                            Text(
                                text = recipe.description,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (recipe.nutrients.isNotEmpty()) {
                            Text(
                                text = recipe.nutrients.joinToString(" · ") { n ->
                                    "${n.name}: ${n.amount.roundToInt()} ${n.unit}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        } else {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                shadowElevation = 1.dp,
                border = BorderStroke(
                    0.5.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = recipe.title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (recipe.description.isNotBlank()) {
                        Text(
                            text = recipe.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        MetaPill(text = "${recipe.servingSize.amount} ${recipe.servingSize.unit}")
                        MetaPill(
                            text = "Prep ${recipe.servingSize.preparationTime}m · Tot ${recipe.servingSize.readyInTime}m",
                        )
                        MetaPill(text = uiState.resolvedLocale.code)
                    }
                    if (recipe.nutrients.isNotEmpty()) {
                        Text(
                            text = recipe.nutrients.joinToString(" · ") { n ->
                                "${n.name}: ${n.amount.roundToInt()} ${n.unit}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    // Compact Add Cover Photo tonal pill
                    Surface(
                        onClick = onPickPhoto,
                        enabled = canEditPhoto,
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AddPhotoAlternate,
                                contentDescription = null,
                                modifier = Modifier
                                    .padding(end = 8.dp)
                                    .size(18.dp),
                            )
                            Text(
                                text = "Aggiungi foto copertina (opzionale)",
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }
        }

        if (uiState.isPreparingImage) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CircleShape),
            )
            Text(
                text = "Ridimensionamento JPEG e rimozione metadati EXIF...",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        uiState.imageError?.let { err ->
            ErrorStatusBanner(message = err)
        }
    }
}

@Composable
private fun MetaPill(text: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun IngredientsCard(
    recipe: RecipeInput,
    defaultGroupName: String,
) {
    val groups = recipe.servingSize.ingredientGroups
    val showGroupHeaders = groups.size > 1 || (
        groups.size == 1 &&
            groups[0].name.isNotBlank() &&
            !groups[0].name.equals(defaultGroupName, ignoreCase = true)
        )

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shadowElevation = 1.dp,
        border = BorderStroke(
            0.5.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Ingredienti",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )

            groups.forEachIndexed { groupIndex, group ->
                if (groupIndex > 0) {
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                }

                if (showGroupHeaders) {
                    val headerName = group.name.trim().ifEmpty {
                        if (groupIndex == 0) defaultGroupName else "$defaultGroupName ${groupIndex + 1}"
                    }
                    Text(
                        text = headerName,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    group.ingredients.forEach { ing ->
                        val qty = "${ing.amount.content} ${ing.unit}".trim()
                        val displayName = if (ing.isOptional) "${ing.name} (opzionale)" else ing.name
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = displayName,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp),
                            )
                            if (qty.isNotBlank()) {
                                Text(
                                    text = qty,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class StepParamPill(
    val text: String,
    val icon: ImageVector? = null,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepPreviewCard(
    index: Int,
    step: RecipeStep,
    hasError: Boolean,
) {
    val containerColor = if (hasError) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }
    val contentColor = if (hasError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = containerColor,
        contentColor = contentColor,
        shadowElevation = if (hasError) 0.dp else 1.dp,
        border = BorderStroke(
            0.5.dp,
            if (hasError) MaterialTheme.colorScheme.error.copy(alpha = 0.4f)
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "${index + 1}. ${step.title}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                if (step.description.isNotBlank()) {
                    Text(
                        text = step.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (hasError) contentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            val pills = buildStepModePills(step.mode)
            if (pills.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    pills.forEach { pill ->
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                pill.icon?.let { iconVec ->
                                    Icon(
                                        imageVector = iconVec,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                                Text(
                                    text = pill.text,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnchoredPublishBar(
    uiState: RecipePreviewUiState,
    onTogglePrivatePublish: (Boolean) -> Unit,
    onSubmit: () -> Unit,
    onRetryPrivatePublish: () -> Unit,
    onDoneReturnHome: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
            ) {
                when (val upload = uiState.uploadState) {
                    UploadState.UploadingImage -> {
                        UploadProgressBarContent(
                            label = "Fase 1/3 · Caricamento foto copertina...",
                        )
                    }

                    UploadState.CreatingDraft -> {
                        UploadProgressBarContent(
                            label = if (uiState.preparedImage != null) {
                                "Fase 2/3 · Creazione bozza..."
                            } else {
                                "Fase 1/2 · Creazione bozza..."
                            },
                        )
                    }

                    is UploadState.PublishingPrivate -> {
                        UploadProgressBarContent(
                            label = if (uiState.preparedImage != null) {
                                "Fase 3/3 · Pubblicazione privata #${upload.draftId}..."
                            } else {
                                "Fase 2/2 · Pubblicazione privata #${upload.draftId}..."
                            },
                        )
                    }

                    is UploadState.Success -> {
                        Button(
                            onClick = onDoneReturnHome,
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                        ) {
                            Text("Torna alla Home")
                        }
                    }

                    is UploadState.PartialPublishFailure -> {
                        Button(
                            onClick = onRetryPrivatePublish,
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                        ) {
                            Text("Riprova pubblicazione (ID ${upload.draftId})")
                        }
                    }

                    UploadState.Idle, is UploadState.Failed -> {
                        val isPrivatePublish = uiState.publishMode == PublishMode.PRIVATE_PUBLISH
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp),
                            ) {
                                Switch(
                                    checked = isPrivatePublish,
                                    onCheckedChange = onTogglePrivatePublish,
                                    enabled = !uiState.isUploading && uiState.createdDraftId == null,
                                )
                                Column {
                                    Text(
                                        text = if (isPrivatePublish) "Pubblica in privato" else "Solo bozza web",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = if (isPrivatePublish) "Visibile sul robot" else "Salvata sul portale",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                            }
                            Button(
                                onClick = onSubmit,
                                enabled = uiState.canSubmit,
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
                            ) {
                                Text(
                                    text = if (upload is UploadState.Failed) "Riprova invio" else "Invia ricetta",
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UploadProgressBarContent(label: String) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LinearProgressIndicator(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CircleShape),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ErrorStatusBanner(message: String) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

private fun buildStepModePills(mode: StepMode): List<StepParamPill> = when (mode) {
    StepMode.None -> emptyList()
    is StepMode.Scale -> listOf(
        StepParamPill("Bilancia", Icons.Rounded.Scale),
        StepParamPill("${mode.grams} g"),
    )
    is StepMode.Turbo -> listOf(
        StepParamPill("Turbo", Icons.Rounded.Speed),
        StepParamPill("${mode.seconds} s", Icons.Rounded.Schedule),
    )
    is StepMode.ManualCooking -> buildList {
        if (mode.temperature > 0) {
            add(StepParamPill("${mode.temperature}°C", Icons.Rounded.DeviceThermostat))
        }
        add(StepParamPill(formatDuration(mode.minutes, mode.seconds), Icons.Rounded.Schedule))
        add(StepParamPill("Vel ${mode.speed}", Icons.Rounded.Speed))
        if (mode.rotationDirection == "left") {
            add(StepParamPill("Antiorario", Icons.Rounded.Replay))
        }
    }
    is StepMode.Roast -> listOf(
        StepParamPill("Rosolare", Icons.Rounded.AutoMode),
        StepParamPill("${mode.temperature}°C", Icons.Rounded.DeviceThermostat),
        StepParamPill(formatDuration(mode.minutes, mode.seconds), Icons.Rounded.Schedule),
    )
    is StepMode.SolidDoughKnead -> listOf(
        StepParamPill("Impasto solido", Icons.Rounded.AutoMode),
        StepParamPill(formatDuration(mode.minutes, mode.seconds), Icons.Rounded.Schedule),
    )
    is StepMode.SoftDoughKnead -> listOf(
        StepParamPill("Impasto morbido", Icons.Rounded.AutoMode),
        StepParamPill(formatDuration(mode.minutes, mode.seconds), Icons.Rounded.Schedule),
    )
    is StepMode.LiquidDoughKnead -> listOf(
        StepParamPill("Impasto liquido", Icons.Rounded.AutoMode),
        StepParamPill(formatDuration(mode.minutes, mode.seconds), Icons.Rounded.Schedule),
    )
    is StepMode.Steam -> listOf(
        StepParamPill("Vapore", Icons.Rounded.AutoMode),
        StepParamPill(formatDuration(mode.minutes, mode.seconds), Icons.Rounded.Schedule),
    )
    is StepMode.SousVide -> listOf(
        StepParamPill("Sous-vide", Icons.Rounded.AutoMode),
        StepParamPill("${mode.temperature}°C", Icons.Rounded.DeviceThermostat),
        StepParamPill(formatDuration(mode.minutes, mode.seconds), Icons.Rounded.Schedule),
    )
    is StepMode.SlowCooking -> listOf(
        StepParamPill("Slow cooking", Icons.Rounded.AutoMode),
        StepParamPill("${mode.temperature}°C", Icons.Rounded.DeviceThermostat),
        StepParamPill(formatDuration(mode.minutes, mode.seconds), Icons.Rounded.Schedule),
    )
    is StepMode.CookingEggs -> listOf(
        StepParamPill("Cuoci uova", Icons.Rounded.AutoMode),
        StepParamPill(mode.size),
        StepParamPill(mode.texture),
    )
    is StepMode.Precleaning -> listOf(
        StepParamPill("Pre-pulizia", Icons.Rounded.AutoMode),
        StepParamPill(mode.duration, Icons.Rounded.Schedule),
    )
    is StepMode.Fermentation -> listOf(
        StepParamPill("Fermentazione", Icons.Rounded.AutoMode),
        StepParamPill("${mode.temperature}°C", Icons.Rounded.DeviceThermostat),
        StepParamPill(formatDuration(mode.minutes, mode.seconds), Icons.Rounded.Schedule),
    )
    is StepMode.RiceCooking -> listOf(
        StepParamPill("Cottura riso", Icons.Rounded.AutoMode),
        StepParamPill(formatDuration(mode.minutes, mode.seconds), Icons.Rounded.Schedule),
    )
    is StepMode.FoodProcessor -> listOf(
        StepParamPill("Affettaverdure", Icons.Rounded.AutoMode),
        StepParamPill(formatDuration(mode.minutes, mode.seconds), Icons.Rounded.Schedule),
    )
    is StepMode.Puree -> listOf(
        StepParamPill("Purea", Icons.Rounded.AutoMode),
        StepParamPill(formatDuration(mode.minutes, mode.seconds), Icons.Rounded.Schedule),
    )
    is StepMode.Smoothie -> listOf(
        StepParamPill("Smoothie", Icons.Rounded.AutoMode),
        StepParamPill(formatDuration(mode.minutes, mode.seconds), Icons.Rounded.Schedule),
    )
    is StepMode.HeatWater -> listOf(
        StepParamPill("Riscalda acqua", Icons.Rounded.AutoMode),
        StepParamPill("${mode.temperature}°C", Icons.Rounded.DeviceThermostat),
    )
}

private fun formatDuration(minutes: Int, seconds: Int): String = when {
    minutes > 0 && seconds > 0 -> "${minutes}m ${seconds}s"
    minutes > 0 -> "$minutes min"
    else -> "${seconds}s"
}

private fun copyTextToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}
