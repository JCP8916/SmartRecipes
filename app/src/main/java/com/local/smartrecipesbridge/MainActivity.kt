package com.local.smartrecipesbridge

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.local.smartrecipesbridge.ui.auth.AuthScreen
import com.local.smartrecipesbridge.ui.auth.AuthViewModel
import com.local.smartrecipesbridge.ui.home.HomeScreen
import com.local.smartrecipesbridge.ui.home.HomeViewModel
import com.local.smartrecipesbridge.ui.home.readTextFromUriSafely
import com.local.smartrecipesbridge.ui.library.AccountRecipesScreen
import com.local.smartrecipesbridge.ui.library.AccountRecipesViewModel
import com.local.smartrecipesbridge.ui.preview.RecipePreviewScreen
import com.local.smartrecipesbridge.ui.preview.RecipePreviewViewModel
import com.local.smartrecipesbridge.ui.settings.SettingsScreen
import com.local.smartrecipesbridge.ui.settings.SettingsViewModel
import com.local.smartrecipesbridge.ui.theme.SmartRecipesTheme
import com.local.smartrecipesbridge.ui.update.AppUpdateViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val incomingSharedText = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (savedInstanceState == null) {
            extractAndConsumeIncomingIntent(intent)
        }

        val container = (application as SmartRecipesApp).container

        setContent {
            SmartRecipesTheme {
                SmartRecipesNavHost(
                    container = container,
                    incomingSharedTextFlow = incomingSharedText.asStateFlow(),
                    onConsumeSharedText = { incomingSharedText.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractAndConsumeIncomingIntent(intent)
    }

    private fun extractAndConsumeIncomingIntent(intent: Intent?) {
        if (intent == null) return

        when (intent.action) {
            Intent.ACTION_SEND -> {
                val streamUri = extractStreamUri(intent)
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                if (streamUri != null) {
                    loadSharedUri(streamUri)
                } else if (!sharedText.isNullOrBlank()) {
                    incomingSharedText.value = sharedText
                }
                intent.removeExtra(Intent.EXTRA_TEXT)
                intent.removeExtra(Intent.EXTRA_STREAM)
                intent.action = Intent.ACTION_MAIN
            }

            Intent.ACTION_VIEW -> {
                val dataUri = intent.data
                if (dataUri != null) {
                    loadSharedUri(dataUri)
                }
                intent.data = null
                intent.action = Intent.ACTION_MAIN
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun extractStreamUri(intent: Intent): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
    }

    private fun loadSharedUri(uri: Uri) {
        lifecycleScope.launch {
            readTextFromUriSafely(applicationContext, uri)
                .onSuccess { text ->
                    if (text.isNotBlank()) {
                        incomingSharedText.value = text
                    }
                }
        }
    }
}

private object Routes {
    const val HOME = "home"
    const val AUTH = "auth"
    const val PREVIEW = "preview"
    const val LIBRARY = "library"
    const val SETTINGS = "settings"
}

private data class TopLevelTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

private val topLevelTabs = listOf(
    TopLevelTab(
        route = Routes.HOME,
        label = "Home",
        selectedIcon = Icons.Rounded.Home,
        unselectedIcon = Icons.Outlined.Home,
    ),
    TopLevelTab(
        route = Routes.LIBRARY,
        label = "Ricette",
        selectedIcon = Icons.AutoMirrored.Rounded.MenuBook,
        unselectedIcon = Icons.AutoMirrored.Outlined.MenuBook,
    ),
    TopLevelTab(
        route = Routes.SETTINGS,
        label = "Impostazioni",
        selectedIcon = Icons.Rounded.Settings,
        unselectedIcon = Icons.Outlined.Settings,
    ),
)

@Composable
private fun SmartRecipesNavHost(
    container: AppContainer,
    incomingSharedTextFlow: kotlinx.coroutines.flow.StateFlow<String?>,
    onConsumeSharedText: () -> Unit,
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val appContext = LocalContext.current.applicationContext

    val appUpdateViewModel: AppUpdateViewModel = viewModel(
        factory = AppUpdateViewModel.Factory(
            appContext = appContext,
            updateClient = container.appUpdateClient,
        ),
    )

    LaunchedEffect(Unit) {
        appUpdateViewModel.checkOnAppStartIfNeeded()
    }

    val homeViewModel: HomeViewModel = viewModel(
        factory = HomeViewModel.Factory(
            cookieStore = container.cookieStore,
            proxyClient = container.proxyClient,
            preferencesStore = container.userPreferences,
            pendingRecipeStore = container.pendingRecipeStore,
        ),
    )
    val previewViewModel: RecipePreviewViewModel = viewModel(
        factory = RecipePreviewViewModel.Factory(
            pendingRecipeStore = container.pendingRecipeStore,
            preferencesStore = container.userPreferences,
            proxyClient = container.proxyClient,
            presignedMediaClient = container.presignedMediaClient,
            imagePreparer = container.imagePreparer,
        ),
    )

    val homeState by homeViewModel.uiState.collectAsStateWithLifecycle()
    val sharedText by incomingSharedTextFlow.collectAsStateWithLifecycle()
    var pendingOverwriteSharedText by remember { mutableStateOf<String?>(null) }
    var authLaunchedFromPreview by remember { mutableStateOf(false) }

    val showBottomBar = currentRoute in setOf(Routes.HOME, Routes.LIBRARY, Routes.SETTINGS)

    val navigateToTopLevelTab: (String) -> Unit = { route ->
        if (currentRoute != route) {
            navController.navigate(route) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    LaunchedEffect(homeState.navigateToPreview, currentRoute) {
        if (homeState.navigateToPreview) {
            homeViewModel.consumePreviewNavigation()
            previewViewModel.reloadFromCache()
            if (currentRoute != Routes.PREVIEW) {
                navController.navigate(Routes.PREVIEW) {
                    launchSingleTop = true
                }
            }
        }
    }

    LaunchedEffect(sharedText, currentRoute) {
        val text = sharedText ?: return@LaunchedEffect
        onConsumeSharedText()
        val hasActivePreview = currentRoute == Routes.PREVIEW || container.pendingRecipeStore.load() != null
        if (hasActivePreview) {
            pendingOverwriteSharedText = text
        } else {
            homeViewModel.importRawText(text)
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (showBottomBar) {
                Column {
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                        tonalElevation = 0.dp,
                    ) {
                        topLevelTabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateToTopLevelTab(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label,
                                    )
                                },
                                label = {
                                    Text(
                                        text = tab.label,
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                            )
                        }
                    }
                }
            }
        },
    ) { rootPadding ->
        NavHost(
            navController = navController,
            startDestination = Routes.HOME,
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = rootPadding.calculateBottomPadding()),
        ) {
            composable(Routes.HOME) {
                LaunchedEffect(Unit) {
                    homeViewModel.refreshPendingState()
                }
                HomeScreen(
                    viewModel = homeViewModel,
                    updateViewModel = appUpdateViewModel,
                    onOpenLogin = {
                        authLaunchedFromPreview = false
                        navController.navigate(Routes.AUTH)
                    },
                    onOpenPreview = {
                        previewViewModel.reloadFromCache()
                        navController.navigate(Routes.PREVIEW)
                    },
                )
            }

            composable(Routes.PREVIEW) {
                RecipePreviewScreen(
                    viewModel = previewViewModel,
                    onRequestReauth = {
                        authLaunchedFromPreview = true
                        navController.navigate(Routes.AUTH)
                    },
                    onNavigateBack = {
                        homeViewModel.refreshPendingState()
                        navController.popBackStack(Routes.HOME, inclusive = false)
                    },
                )
            }

            composable(Routes.LIBRARY) {
                val libraryViewModel: AccountRecipesViewModel = viewModel(
                    factory = AccountRecipesViewModel.Factory(
                        proxyClient = container.proxyClient,
                        preferencesStore = container.userPreferences,
                    ),
                )
                AccountRecipesScreen(
                    viewModel = libraryViewModel,
                    onOpenLogin = {
                        authLaunchedFromPreview = false
                        navController.navigate(Routes.AUTH)
                    },
                )
            }

            composable(Routes.AUTH) {
                val activeLocale = homeState.preferences.defaultLocale
                val authViewModel: AuthViewModel = viewModel(
                    factory = AuthViewModel.Factory(
                        cookieStore = container.cookieStore,
                        proxyClient = container.proxyClient,
                        locale = activeLocale,
                    ),
                )
                AuthScreen(
                    viewModel = authViewModel,
                    locale = activeLocale,
                    onAuthenticated = {
                        homeViewModel.refreshConnection()
                        if (authLaunchedFromPreview) {
                            previewViewModel.onReauthenticated()
                            authLaunchedFromPreview = false
                        }
                        navController.popBackStack()
                    },
                    onNavigateBack = {
                        authLaunchedFromPreview = false
                        navController.popBackStack()
                    },
                )
            }

            composable(Routes.SETTINGS) {
                val settingsViewModel: SettingsViewModel = viewModel(
                    factory = SettingsViewModel.Factory(
                        preferencesStore = container.userPreferences,
                        cookieStore = container.cookieStore,
                        proxyClient = container.proxyClient,
                    ),
                )
                LaunchedEffect(Unit) {
                    settingsViewModel.refreshCookiePresence()
                }
                SettingsScreen(
                    viewModel = settingsViewModel,
                    updateViewModel = appUpdateViewModel,
                    onOpenLogin = {
                        authLaunchedFromPreview = false
                        navController.navigate(Routes.AUTH)
                    },
                    onSessionUpdated = { homeViewModel.refreshConnection() },
                )
            }
        }
    }

    pendingOverwriteSharedText?.let { incoming ->
        AlertDialog(
            onDismissRequest = { pendingOverwriteSharedText = null },
            title = { Text("Sostituire la ricetta attuale?") },
            text = {
                Text("È già presente una ricetta aperta o in sospeso. Vuoi sostituirla con il contenuto condiviso ora?")
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingOverwriteSharedText = null
                        homeViewModel.importRawText(incoming)
                    },
                ) {
                    Text("Sostituisci")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingOverwriteSharedText = null }) {
                    Text("Annulla")
                }
            },
        )
    }
}
