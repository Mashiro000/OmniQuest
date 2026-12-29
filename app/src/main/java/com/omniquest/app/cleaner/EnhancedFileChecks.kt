package com.omniquest.app.cleaner

import com.omniquest.app.shizuku.ShizukuController

/** Recheck on the server immediately before unlink, even after a successful preview. */
internal data class EnhancedSnapshot(val path: String, val identity: String, val size: Long, val seconds: Long, val mode: Int = 0) {
    init {
        require(path.startsWith('/') && path.none { it.isISOControl() })
        require(identity.matches(Regex("[0-9]+:[0-9]+:1")) && size >= 0L && seconds > 0)
    }
    private val quoted get() = "'" + path.replace("'", "'\\''") + "'"

    fun matches() = """
        p=$quoted
        [ -f "${'$'}p" ] && [ ! -L "${'$'}p" ] &&
        [ "${'$'}(realpath "${'$'}p")" = "${'$'}p" ] &&
        [ "${'$'}(stat -c '%d:%i:%h %s %Y' "${'$'}p")" = '$identity $size $seconds' ]
    """.trimIndent() + if (path.startsWith(SIDELOAD_ROOT)) {
        " && [ \"\$(stat -c '%f' \"\$p\")\" = '${mode.toString(16)}' ]"
    } else ""

    fun remove() = matches() + " && rm \"\$p\""

    // A failed stat alone may just mean that permission was revoked.
    fun absent() = """
        p=$quoted
        d=${'$'}{p%/*}
        [ -r "${'$'}d" ] && [ -x "${'$'}d" ] && [ "${'$'}(realpath "${'$'}d")" = "${'$'}d" ] &&
        ! stat -c '%i' "${'$'}p" >/dev/null 2>&1 && [ ! -e "${'$'}p" ] && [ ! -L "${'$'}p" ]
    """.trimIndent()
}

internal suspend fun verifyEnhancedBatch(
    shell: ShizukuController, files: List<EnhancedSnapshot>, after: Boolean
): Set<String> {
    val passed = hashSetOf<String>()
    // Keep even long Unicode paths below Android's argument length limit.
    for (batch in files.chunked(12)) {
        val command = buildString {
            batch.forEachIndexed { index, file ->
                appendLine(if (after) file.absent() else file.matches())
                appendLine("[ \$? -eq 0 ] && echo $index")
            }
            appendLine("echo done")
        }
        val lines = shell.runShell(command).getOrNull()?.trim()?.lines() ?: continue
        if (lines.lastOrNull() != "done") continue
        for (line in lines.dropLast(1)) {
            val index = line.toIntOrNull() ?: continue
            batch.getOrNull(index)?.let { passed.add(it.path) }
        }
    }
    return passed
}
