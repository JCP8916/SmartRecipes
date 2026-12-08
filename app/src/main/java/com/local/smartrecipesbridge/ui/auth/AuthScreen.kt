package com.local.smartrecipesbridge.ui.auth

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Build
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.local.smartrecipesbridge.core.auth.SessionCookieUtils
import com.local.smartrecipesbridge.core.mc.McCatalogs
import com.local.smartrecipesbridge.core.mc.McProtocolConfig
import com.local.smartrecipesbridge.core.mc.SupportedLocale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuthScreen(
    viewModel: AuthViewModel,
    locale: SupportedLocale = SupportedLocale.IT_IT,
    onAuthenticated: () -> Unit,
    onNavigateBack: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    // Enable FLAG_SECURE while AuthScreen is active to prevent screenshots/recents leakage.
    DisposableEffect(context) {
        val window = context.findActivity()?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    // Wipe WebView cookies/storage/cache immediately after encrypted save succeeds.
    LaunchedEffect(uiState.authenticatedProfile) {
        if (uiState.authenticatedProfile != null) {
            wipeWebViewSession(webViewRef)
            onAuthenticated()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Accesso My Lidl / MC3.0") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Indietro",
                        )
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::openManualCookieDialog) {
                        Icon(
                            imageVector = Icons.Default.Key,
                            contentDescription = "Inserisci cookie manualmente",
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
        ) {
            if (uiState.isLoadingPage || uiState.isValidating) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            uiState.errorMessage?.let { error ->
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = error,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = viewModel::openManualCookieDialog) {
                                Text("Inserisci cookie manualmente")
                            }
                            TextButton(
                                onClick = {
                                    webViewRef?.loadUrl(McCatalogs.ssoLoginUrl(locale))
                                },
                            ) {
                                Text("Ricarica login")
                            }
                        }
                    }
                }
            }

            uiState.blockedHostNotice?.let { notice ->
                Text(
                    text = notice,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }

            Box(modifier = Modifier.weight(1f)) {
                SsoLoginWebView(
                    startUrl = remember(locale) { McCatalogs.ssoLoginUrl(locale) },
                    locale = locale,
                    onWebViewCreated = { webViewRef = it },
                    onLoadingChanged = viewModel::onPageLoadingChanged,
                    onCookieCandidate = viewModel::onWebViewCookieCandidate,
                    onBlockedNavigation = viewModel::onBlockedNavigation,
                    onError = viewModel::onSslOrWebError,
                )

                if (uiState.isValidating) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Card {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CircularProgressIndicator()
                                Text("Verifica sessione in corso...")
                            }
                        }
                    }
                }
            }
        }
    }

    if (uiState.showManualCookieDialog) {
        ManualCookieDialog(
            onDismiss = viewModel::dismissManualCookieDialog,
            onConfirm = { rawCookie ->
                clearClipboardBestEffort(context)
                viewModel.submitManualCookie(rawCookie)
            },
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SsoLoginWebView(
    startUrl: String,
    locale: SupportedLocale,
    onWebViewCreated: (WebView) -> Unit,
    onLoadingChanged: (Boolean) -> Unit,
    onCookieCandidate: (String) -> Unit,
    onBlockedNavigation: (String) -> Unit,
    onError: (String) -> Unit,
) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    setSupportMultipleWindows(false)
                }

                val cookieManager = CookieManager.getInstance()
                cookieManager.setAcceptCookie(true)
                cookieManager.setAcceptThirdPartyCookies(this, true)

                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): Boolean {
                        val uri = request?.url ?: return true
                        val scheme = uri.scheme?.lowercase()
                        val host = uri.host?.lowercase()
                        val allowed = scheme == "https" &&
                            host != null &&
                            host in McProtocolConfig.AUTH_ALLOWED_HOSTS
                        if (!allowed) {
                            onBlockedNavigation(uri.toString())
                            return true
                        }
                        return false
                    }

                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        onLoadingChanged(true)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        onLoadingChanged(false)
                        inspectSessionCookies(url, locale, onCookieCandidate)
                    }

                    override fun doUpdateVisitedHistory(
                        view: WebView?,
                        url: String?,
                        isReload: Boolean,
                    ) {
                        inspectSessionCookies(url, locale, onCookieCandidate)
                    }

                    override fun onReceivedSslError(
                        view: WebView?,
                        handler: SslErrorHandler?,
                        error: SslError?,
                    ) {
                        // Fail-closed on any TLS/SSL error.
                        handler?.cancel()
                        onError("Errore certificato SSL (${error?.primaryError}): connessione interrotta.")
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?,
                    ) {
                        if (request?.isForMainFrame == true) {
                            onError("Errore caricamento pagina login: ${error?.description ?: "rete non disponibile"}")
                        }
                    }
                }

                onWebViewCreated(this)
                loadUrl(startUrl)
            }
        },
    )
}

private fun inspectSessionCookies(
    currentUrl: String?,
    locale: SupportedLocale,
    onCookieCandidate: (String) -> Unit,
) {
    if (currentUrl.isNullOrBlank()) return
    val normalizedUrl = currentUrl.lowercase()
    if (!normalizedUrl.startsWith(McProtocolConfig.DEFAULT_BASE_URL)) return

    val cookieManager = CookieManager.getInstance()
    cookieManager.flush()
    val rootCookies = cookieManager.getCookie(McProtocolConfig.DEFAULT_BASE_URL)
    val langCookies = cookieManager.getCookie("${McProtocolConfig.DEFAULT_BASE_URL}/${locale.languageCode}/")
    val merged = SessionCookieUtils.mergeCookieHeaders(rootCookies, langCookies)
    if (SessionCookieUtils.hasRequiredSessionCookies(merged)) {
        onCookieCandidate(merged)
    }
}

fun wipeWebViewSession(webView: WebView? = null) {
    val cookieManager = CookieManager.getInstance()
    cookieManager.removeAllCookies(null)
    cookieManager.flush()
    WebStorage.getInstance().deleteAllData()
    webView?.apply {
        clearCache(true)
        clearHistory()
        clearFormData()
    }
}

@Composable
fun ManualCookieDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var cookieInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Inserisci cookie di sessione") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Fallback manuale se il login WebView è bloccato. Incolla l'header Cookie di www.monsieur-cuisine.com (contenente wordpress_logged_in_* e lidl_sso_id_token). Non condividere questa stringa.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = cookieInput,
                    onValueChange = { cookieInput = it },
                    label = { Text("Header Cookie") },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(cookieInput) },
                enabled = cookieInput.isNotBlank(),
            ) {
                Text("Verifica e salva")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Annulla")
            }
        },
    )
}

fun clearClipboardBestEffort(context: Context) {
    try {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            clipboard.clearPrimaryClip()
        }
    } catch (_: Exception) {
        // Best-effort clipboard cleanup.
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
