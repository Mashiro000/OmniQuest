package com.omniquest.app.qgo

/** Quest keeps a resumed activity for each spatial panel. Only the primary
 * display owns the immersive foreground, never the secondary shell panels. */
internal object QgoForeground {
    const val QUERY = "dumpsys window displays | grep -E 'Display: mDisplayId=|mCurrentFocus=|mFocusedApp='"
    private val component = Regex("""\bu(\d+)\s+([A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+)/""")

    fun parse(output: String, user: Int): String? {
        val lines = output.lineSequence().map { it.trim() }.toList()
        if (lines.any { it.startsWith("Display: mDisplayId=") }) {
            val primary = lines.dropWhile { it != "Display: mDisplayId=0" }
                .drop(1).takeWhile { !it.startsWith("Display: mDisplayId=") }
            val focus = primary.filter { it.startsWith("mCurrentFocus=") || it.startsWith("mFocusedApp=") }
            if (focus.none { it.startsWith("mCurrentFocus=") }) return null
            return focus.map { line ->
                val match = component.find(line) ?: return null
                if (match.groupValues[1].toIntOrNull() != user) return null
                match.groupValues[2]
            }.distinct().singleOrNull()
        }
        val hasDisplays = lines.any { it.startsWith("Display #") }
        val primary = if (hasDisplays) lines.dropWhile { !it.startsWith("Display #0 ") }
            .drop(1).takeWhile { !it.startsWith("Display #") } else lines
        val candidates = primary.filter { it.startsWith("topResumedActivity=") }
            .ifEmpty { primary.filter { it.startsWith("mResumedActivity:") } }
        return candidates.mapNotNull { line ->
            component.find(line)?.groupValues?.takeIf { it[1].toIntOrNull() == user }?.get(2)
        }.distinct().singleOrNull()
    }
}
