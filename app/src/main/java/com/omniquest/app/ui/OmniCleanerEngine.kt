package com.omniquest.app.ui

import java.io.File

object OmniCleanerSafetyRules {
    private val PROTECTED_TOP_DIRS = setOf(
        "dcim", "pictures", "movies", "music", "documents", "oculus", "recordings", "alarms", "ringtones", "notifications"
    )
    private val TEMP_EXTENSIONS = setOf("tmp", "temp", "part", "log")
    private val APK_EXTENSIONS = setOf("apk", "apks", "xapk", "apkm")

    const val RECENT_WRITE_GUARD_MS = 10L * 60L * 1000L
    const val TEMP_MIN_AGE_MS = 60L * 60L * 1000L
    const val LARGE_FILE_THRESHOLD_BYTES = 100L * 1024L * 1024L

    fun isProtectedPersonalPath(path: String, sdcardRoot: String = "/sdcard"): Boolean {
        val norm = path.replace('\\', '/').trimEnd('/')
        val root = sdcardRoot.trimEnd('/')
        if (norm == root) return true
        if (!norm.startsWith("$root/")) return false
        val rel = norm.removePrefix("$root/")
        val top = rel.substringBefore('/').lowercase()
        return top in PROTECTED_TOP_DIRS
    }

    fun isProtectedInstalledAppData(path: String, installedPackages: Set<String>, sdcardRoot: String = "/sdcard"): Boolean {
        val norm = path.replace('\\', '/').trimEnd('/')
        val root = sdcardRoot.trimEnd('/')
        val rel = norm.removePrefix("$root/")
        if (rel.startsWith("Android/obb/", ignoreCase = true)) {
            val pkg = rel.removePrefix("Android/obb/").substringBefore('/')
            return pkg in installedPackages
        }
        if (rel.startsWith("Android/data/", ignoreCase = true)) {
            val after = rel.removePrefix("Android/data/")
            val pkg = after.substringBefore('/')
            if (pkg !in installedPackages) return false
            val sub = after.substringAfter('/', "")
            val isSafeCache = sub == "cache" || sub.startsWith("cache/") ||
                sub == "code_cache" || sub.startsWith("code_cache/")
            return !isSafeCache
        }
        return false
    }

    fun isRecentlyModified(lastModifiedMs: Long, nowMs: Long): Boolean =
        lastModifiedMs > 0L && (nowMs - lastModifiedMs) < RECENT_WRITE_GUARD_MS

    fun isSafeTempFile(name: String, lastModifiedMs: Long, nowMs: Long): Boolean {
        if (isRecentlyModified(lastModifiedMs, nowMs)) return false
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in TEMP_EXTENSIONS && (nowMs - lastModifiedMs) >= TEMP_MIN_AGE_MS
    }

    fun isApkFile(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in APK_EXTENSIONS
}

