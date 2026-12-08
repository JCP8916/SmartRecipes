package com.local.smartrecipesbridge.core.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

/**
 * Helper for storing downloaded update APKs in cacheDir/updates/ and launching
 * the Android system package installer via FileProvider.
 */
object ApkInstaller {

    private const val UPDATES_SUBDIR = "updates"
    private const val APK_MIME_TYPE = "application/vnd.android.package-archive"

    fun updatesDir(context: Context): File = File(context.cacheDir, UPDATES_SUBDIR)

    fun targetApkFile(context: Context, tagName: String): File {
        val safeTag = tagName.replace(Regex("[^0-9A-Za-z._-]"), "_")
        return File(updatesDir(context), "smartrecipes-$safeTag.apk")
    }

    fun cleanupOldApks(context: Context, keepFileName: String? = null) {
        val dir = updatesDir(context)
        if (!dir.exists()) return
        dir.listFiles()?.forEach { file ->
            if (keepFileName == null || file.name != keepFileName) {
                file.delete()
            }
        }
    }

    fun canRequestPackageInstalls(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun createUnknownSourcesSettingsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun createInstallApkIntent(context: Context, apkFile: File): Intent {
        val authority = "${context.packageName}.fileprovider"
        val contentUri = FileProvider.getUriForFile(context, authority, apkFile)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
