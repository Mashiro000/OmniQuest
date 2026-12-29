package com.omniquest.app.cleaner

/** Attribution alone never proves uninstall. Only literal package roots are unambiguous. */
internal object CorpseAttributionDb {
    private val packageName = Regex("[a-zA-Z][a-zA-Z0-9_]*(?:\\.[a-zA-Z][a-zA-Z0-9_]*)+")
    fun owner(relativePath: String): String? {
        val parts = relativePath.split('/')
        if (parts.any { it.isBlank() || it == "." || it == ".." || '\\' in it }) return null
        val candidate = when (parts.first()) {
            "ModData" -> parts.getOrNull(1)
            "Android" -> if (parts.getOrNull(1) == "obb") parts.getOrNull(2) else null
            else -> parts.first()
        }
        return candidate?.takeIf(packageName::matches)
    }
}
