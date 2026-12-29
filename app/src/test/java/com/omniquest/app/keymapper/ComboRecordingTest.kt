package com.omniquest.app.keymapper

import android.view.KeyEvent
import org.junit.Assert.*
import org.junit.Test

class ComboRecordingTest {
    @Test fun repeatedShoulderIsNotASecondKey() {
        val first = emptyList<Int>().recordComboKey(KeyEvent.KEYCODE_BUTTON_R1)
        val duplicate = first.recordComboKey(KeyEvent.KEYCODE_BUTTON_R1)
        assertFalse(duplicate.hasCompleteCombo())
        val combo = duplicate.recordComboKey(KeyEvent.KEYCODE_BUTTON_R2)
        assertTrue(combo.hasCompleteCombo())
        assertEquals(listOf(KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_R2), combo)
        assertEquals(combo, combo.recordComboKey(KeyEvent.KEYCODE_BUTTON_A))
    }
}
