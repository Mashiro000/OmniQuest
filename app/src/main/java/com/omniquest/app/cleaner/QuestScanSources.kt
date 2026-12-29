package com.omniquest.app.cleaner

import java.io.File
import java.util.zip.ZipFile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// Toybox stat has -c but no --printf. Keep names in argv and only parse numeric lines.
// If any stat fails, retry that batch separately so names can never shift against metadata.
internal fun questStatCommand(root: String, sideload: Boolean = false): String {
    val quoted = root.replace("'", "'\\''")
    val scope = if (sideload) "/data/local/tmp -maxdepth 1 -type f" else "Android/data Android/media Android/obb"
    return """
        cd '$quoted' || exit 1
        set -o pipefail
        find $scope -print0 2>/dev/null | xargs -0 -r -n 128 sh -c '
          if rows=‡(stat -c "%f %d:%i:%h %s %Y" "‡@" 2>/dev/null); then
            printf "B %s %s\000" "‡#" "‡rows"
            printf "%s\000" "‡@"
          else
            for p in "‡@"; do
              if row=‡(stat -c "%f %d:%i:%h %s %Y" "‡p" 2>/dev/null); then
                printf "B 1 %s\000%s\000" "‡row" "‡p"
              else
                printf "ERROR\000"
              fi
            done
          fi
        ' sh 2>/dev/null || exit 1
        printf 'END\000'
    """.trimIndent().replace('‡', '$')
}

internal fun parsePackageList(text: String): Set<String>? {
    val packages = mutableSetOf<String>()
    for (line in text.trim().lines()) {
        if (!line.startsWith("package:")) return null
        val pkg = line.removePrefix("package:").substringBefore(' ')
        if (pkg.isEmpty() || pkg.any { !it.isLetterOrDigit() && it !in "._" }) return null
        packages += pkg
    }
    return packages.takeIf { "android" in it && it.size > 1 }
}

internal fun archivePackage(file: File): Pair<String, String>? = runCatching {
    ZipFile(file).use { zip ->
        val entry = zip.getEntry("manifest.json") ?: zip.getEntry("info.json") ?: return null
        if (entry.size !in 1L..262144L) return null
        val bytes = ByteArray(entry.size.toInt())
        zip.getInputStream(entry).use { java.io.DataInputStream(it).readFully(bytes) }
        val json = Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject
        fun field(vararg keys: String) = keys.firstNotNullOfOrNull { json[it]?.jsonPrimitive?.content }
        val pkg = field("package_name","packageName","package","pname") ?: return null
        if (!pkg.matches(Regex("[A-Za-z0-9_]+([.][A-Za-z0-9_]+)+"))) return null
        val version = field("version_name","versionName","version_code","versionCode","version")
            ?.takeIf { it.length in 1..64 && it.none(Char::isISOControl) } ?: "未知版本"
        pkg to version
    }
}.getOrNull()
