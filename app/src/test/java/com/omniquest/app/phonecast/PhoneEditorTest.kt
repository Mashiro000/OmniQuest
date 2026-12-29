package com.omniquest.app.phonecast

import org.junit.Assert.*
import org.junit.Test

class PhoneEditorTest {
    private val sample = """
        focus=abc display=17
        mInputShown=true
        target=abc pkg=app.chat display=17
        type=0x20001 options=0x80000004
    """.trimIndent()

    @Test fun onlyCurrentVirtualDisplayAndPackage() {
        assertEquals(PhoneEditor(0x20001, 0x80000004.toInt()), PhoneEditor.parse(sample, 17, "app.chat"))
        assertNull(PhoneEditor.parse(sample, 18, "app.chat"))
        assertNull(PhoneEditor.parse(sample, 17, "app.chat.other"))
        assertNull(PhoneEditor.parse(sample.replace("17", "0"), 0, "app.chat"))
        for (invalid in listOf(sample.replace("true", "false"), sample.replace("focus=abc", "focus=xyz"),
            sample.replace("0x20001", "0x0"), sample + "\ntarget=abc pkg=app.chat display=17")) {
            assertNull(PhoneEditor.parse(invalid, 17, "app.chat"))
        }
    }

    @Test fun hiddenKeyboardRequiresActiveClientAndWindowOnSameDisplay() {
        val hidden = sample.replace("true", "false")
        assertNotNull(PhoneEditor.parse("client=17\n$hidden", 17, "app.chat"))
        assertNull(PhoneEditor.parse("client=0\n$hidden", 17, "app.chat"))
        assertNull(PhoneEditor.parse("client=17\n" + hidden.substringAfter('\n'), 17, "app.chat"))
    }

    @Test fun composingAndCommitDoNotDuplicateText() {
        val sent = mutableListOf<String>()
        val input = PhoneComposition { sent += it }
        input.compose("ni")
        input.compose("nihao")
        assertTrue(sent.isEmpty())
        input.commit("你好")
        input.finish()
        input.compose("ok🙂")
        assertTrue(input.backspace())
        input.finish()
        assertFalse(input.backspace())
        input.compose("unfinished")
        input.cancel()
        input.finish()
        assertEquals(listOf("你好", "ok"), sent)
    }

    @Test fun passwordTypes() {
        for (type in listOf(0x81, 0x91, 0xe1, 0x12, 0x80081)) assertTrue(PhoneEditor(type, 0).password)
        assertFalse(PhoneEditor(1, 0).password)
    }
}
