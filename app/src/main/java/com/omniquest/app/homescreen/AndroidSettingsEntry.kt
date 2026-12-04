package com.omniquest.app.homescreen

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

internal const val ANDROID_SETTINGS_PACKAGE = "com.android.settings"

internal fun openAndroidSettingsDetails(context: Context): Boolean = startAndroidSettings(
    context,
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        .setData(Uri.fromParts("package", ANDROID_SETTINGS_PACKAGE, null)),
)

private fun startAndroidSettings(context: Context, intent: Intent): Boolean = try {
    context.startActivity(intent.setPackage(ANDROID_SETTINGS_PACKAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}
