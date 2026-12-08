package com.local.smartrecipesbridge

import android.app.Application
import android.content.Context
import android.util.Log
import com.local.smartrecipesbridge.core.auth.CookieStore
import com.local.smartrecipesbridge.core.auth.SecureCookieStore
import com.local.smartrecipesbridge.core.mc.ImagePreparer
import com.local.smartrecipesbridge.core.mc.McProtocolConfig
import com.local.smartrecipesbridge.core.mc.McProxyClient
import com.local.smartrecipesbridge.core.mc.PresignedMediaClient
import com.local.smartrecipesbridge.core.storage.PendingRecipeCache
import com.local.smartrecipesbridge.core.storage.PendingRecipeStore
import com.local.smartrecipesbridge.core.storage.UserPreferencesRepo
import com.local.smartrecipesbridge.core.storage.UserPreferencesStore
import com.local.smartrecipesbridge.core.update.AppUpdateClient

/**
 * Manual Dependency Injection container for SmartRecipes.
 */
class AppContainer(appContext: Context) {
    val protocolConfig: McProtocolConfig = McProtocolConfig()
    val cookieStore: CookieStore = SecureCookieStore(appContext)
    val userPreferences: UserPreferencesStore = UserPreferencesRepo(appContext)
    val pendingRecipeStore: PendingRecipeStore = PendingRecipeCache(appContext.cacheDir)
    val presignedMediaClient: PresignedMediaClient = PresignedMediaClient()
    val appUpdateClient: AppUpdateClient = AppUpdateClient()
    val imagePreparer: ImagePreparer = ImagePreparer(appContext)
    val proxyClient: McProxyClient = McProxyClient(
        cookieStore = cookieStore,
        config = protocolConfig,
        debugLogger = if (BuildConfig.DEBUG) {
            { message -> Log.d("McProxyClient", message) }
        } else {
            null
        },
    )
}

class SmartRecipesApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(applicationContext)
    }
}
