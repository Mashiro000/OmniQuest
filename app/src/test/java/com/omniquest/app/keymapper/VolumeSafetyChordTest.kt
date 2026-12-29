package com.omniquest.app.keymapper

import android.view.KeyEvent.*
import org.junit.Assert.*
import org.junit.Test

class VolumeSafetyChordTest {
    @Test fun requiresContinuousOverlapOnOneDevice() {
        val chord = VolumeSafetyChord()
        chord.update("a", KEYCODE_VOLUME_UP, ACTION_DOWN, 0)
        chord.update("b", KEYCODE_VOLUME_DOWN, ACTION_DOWN, 100)
        assertNull(chord.nextDeadline())
        chord.update("a", KEYCODE_VOLUME_DOWN, ACTION_DOWN, 200)
        chord.update("a", KEYCODE_VOLUME_DOWN, ACTION_DOWN, 400)
        assertEquals(5200L, chord.nextDeadline())
        chord.update("a", KEYCODE_VOLUME_UP, ACTION_UP, 5199)
        assertNull(chord.nextDeadline())
        chord.update("a", KEYCODE_VOLUME_UP, ACTION_DOWN, 6000)
        assertEquals(11000L, chord.nextDeadline())
        chord.reset()
        assertNull(chord.nextDeadline())
    }

    @Test fun physicalVolumeKeysReachSafetyMonitor() {
        val parser = GeteventGamepadParser()
        assertEquals(KEYCODE_VOLUME_UP, parser.parseLine("/dev/input/event1: EV_KEY KEY_VOLUMEUP DOWN").single().keyCode)
        assertEquals(ACTION_UP, parser.parseLine("/dev/input/event1: EV_KEY KEY_VOLUMEUP UP").single().action)
    }
}
