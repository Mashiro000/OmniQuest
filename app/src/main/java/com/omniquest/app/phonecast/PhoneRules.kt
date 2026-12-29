package com.omniquest.app.phonecast

internal fun foreground(raw: String): String? {
    var main = true
    val candidates = mutableListOf<String>()
    for (line in raw.lineSequence()) {
        Regex("""^\s*Display\s+#?(\d+)""").find(line)?.let { main = it.groupValues[1]=="0" }
        if (main && listOf("topResumedActivity","mResumedActivity","mCurrentFocus").any { it in line })
            candidates += line
    }
    return candidates.firstNotNullOfOrNull {
        Regex("""\s([a-zA-Z][\w.]+)/""").find(it)?.groupValues?.get(1)
    }
}

internal fun packagePaths(raw: String) = raw.lineSequence().map { it.trim() }
    .filter { it.startsWith("package:/") && it.endsWith(".apk") }
    .map { it.removePrefix("package:") }.distinct().toList()

internal fun dataPaths(pkg: String): List<String> {
    require(pkg.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)*")))
    return listOf("/sdcard/Android/obb/$pkg","/sdcard/Android/data/$pkg")
}

internal fun requiredBytes(apk: Long, data: Long) = (apk*11+4)/5 + data + 512L*1024*1024

internal data class ImportChoice(val app: Boolean = true, val data: Boolean = true) {
    fun bytes(apk: Long, folders: Long) = (if (app) apk else 0L) + (if (data) folders else 0L)
    suspend fun execute(install: suspend () -> Unit, copyData: suspend () -> Unit) {
        require(app || data)
        if (app) install()
        if (data) copyData()
    }
}
