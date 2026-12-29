package com.omniquest.app.ui

fun formatUptime(sec: Long): String {
    val h = sec / 3600
    val m = (sec % 3600) / 60
    return "${h}小时${m}分"
}

fun formatSpeed(bytesPerSec: Long): String = when {
    bytesPerSec >= 1024 * 1024 -> "${"%.1f".format(bytesPerSec / (1024f * 1024f))} MB/s"
    bytesPerSec >= 1024 -> "${bytesPerSec / 1024} KB/s"
    else -> "$bytesPerSec B/s"
}

fun formatSize(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> "${"%.2f".format(bytes / (1024.0 * 1024 * 1024))} GB"
    bytes >= 1024L * 1024 -> "${"%.1f".format(bytes / (1024.0 * 1024))} MB"
    bytes >= 1024L -> "${bytes / 1024} KB"
    else -> "$bytes B"
}
