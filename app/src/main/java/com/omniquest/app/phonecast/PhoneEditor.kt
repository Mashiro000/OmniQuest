package com.omniquest.app.phonecast

/** Only editor metadata crosses the ADB stream. Never read text, suggestions or selection. */
internal data class PhoneEditor(val inputType: Int, val options: Int) {
    val password: Boolean get() = when (inputType and 0xfff) {
        0x81, 0x91, 0xe1, 0x12 -> true
        else -> false
    }

    companion object {
        // Keep only the last startInput record. Earlier records may belong to another window.
        const val QUERY = """dumpsys input_method | sed -nE 's/.*mCurClient=ClientState.*mSelfReportedDisplayId=([0-9]+).*/client=\1/p;s/.*(mInputShown=(true|false)).*/\1/p;s/.*mCurFocusedWindow=([^ ]+).*mSelfReportedDisplayId=([0-9]+).*/focus=\1 display=\2/p;s/.*targetWin=([^ ]+) \[([^]]+)\].*targetDisplayId=([0-9]+).*/target=\1 pkg=\2 display=\3/p;s/.*inputType=(0x[0-9a-fA-F]+) imeOptions=(0x[0-9a-fA-F]+).*/type=\1 options=\2/p' | sed -n '/^client=/p;/^focus=/p;/^mInputShown=/p;/^target=/h;/^type=/{H;};$ {x;p;}'"""
        fun parse(metadata: String, display: Int, pkg: String): PhoneEditor? {
            if (display <= 0 || pkg.isBlank()) return null
            val lines = metadata.trim().lines().map { it.trim() }
            val shown = "mInputShown=true" in lines
            // A hardware keyboard or display policy may suppress the phone IME.
            // Require both current client and focused window in that case.
            if (!shown && "client=$display" !in lines) return null
            val target = lines.indexOfLast { it.startsWith("target=") }
            if (target < 0) return null
            val window = lines[target].substringAfter("target=").substringBefore(' ')
            if (window == "null" || lines[target] != "target=$window pkg=$pkg display=$display") return null
            val focus = lines.lastOrNull { it.startsWith("focus=") }
            if ((!shown || focus != null) && focus != "focus=$window display=$display") return null
            val editor = lines.getOrNull(target + 1) ?: return null
            val type = editor.substringBefore(' ').removePrefix("type=0x").toIntOrNull(16) ?: return null
            if (type and 15 !in 1..4) return null
            val options = editor.substringAfter("options=0x", "").toLongOrNull(16)?.toInt() ?: 0
            return PhoneEditor(type, options)
        }
    }
}

/** Pre-edit belongs to the headset. Only committed text is forwarded. */
internal class PhoneComposition(private val send: (String) -> Unit) {
    private var pending = ""
    fun compose(value: String) { pending = value }
    fun commit(value: String) {
        pending = ""
        if (value.isNotEmpty()) send(value)
    }
    fun finish() = commit(pending)
    fun cancel() { pending = "" }
    fun backspace(): Boolean {
        if (pending.isEmpty()) return false
        pending = pending.substring(0, pending.offsetByCodePoints(pending.length, -1))
        return true
    }
}
