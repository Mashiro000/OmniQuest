package com.omniquest.app.keymapper

import android.view.KeyEvent

// Foreground tracking (OmniBoost) can stay connected without filtering input.
internal fun KeyMapperConfig.needsKeyFilter(
    recording: Boolean = false,
    dryRun: Boolean = false,
    popup: Boolean = false,
    detecting: Boolean = false
): Boolean = recording || detecting || dryRun || popup || (masterEnabled && !paused && (
    rules.any { it.enabled && it.triggerKeyCodes.isNotEmpty() } ||
        scenes.any { it.enabled && it.holdLayerKeyCode != null }
    ))

internal fun canRecordKey(code: Int, action: Int): Boolean =
    (action == KeyEvent.ACTION_DOWN || action == KeyEvent.ACTION_UP) &&
        !KeyProtection.binding(code).unsupported

internal fun isAuthorizationWindow(pkg: String, window: String): Boolean =
    pkg == "com.android.permissioncontroller" || pkg == "com.google.android.permissioncontroller" ||
        window.contains("UsbDebugging", ignoreCase = true) ||
        window.contains("WirelessDebugging", ignoreCase = true) ||
        window.contains("AdbDebugging", ignoreCase = true)
