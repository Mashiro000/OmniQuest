package com.omniquest.app

internal enum class StartupContent { Wait, Guide, Main }

internal fun startupContent(
    landingReady: Boolean,
    probeFinished: Boolean,
    restoring: Boolean,
    canEnter: Boolean
): StartupContent = when {
    !landingReady -> StartupContent.Wait
    canEnter -> StartupContent.Main
    !probeFinished || restoring -> StartupContent.Wait
    else -> StartupContent.Guide
}
