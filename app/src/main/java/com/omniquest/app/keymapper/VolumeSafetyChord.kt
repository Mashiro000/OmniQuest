package com.omniquest.app.keymapper

import android.view.KeyEvent

internal class VolumeSafetyChord {
    private val held = mutableMapOf<String, MutableSet<Int>>()
    private val deadlines = mutableMapOf<String, Long>()

    fun update(device: String, key: Int, action: Int, now: Long) {
        if (key != KeyEvent.KEYCODE_VOLUME_UP && key != KeyEvent.KEYCODE_VOLUME_DOWN) return
        if (action == KeyEvent.ACTION_DOWN) {
            val keys = held.getOrPut(device) { mutableSetOf() }
            if (keys.add(key) && keys.size == 2) deadlines[device] = now + 5_000L
        } else if (action == KeyEvent.ACTION_UP) {
            held[device]?.remove(key)
            deadlines.remove(device)
        }
    }

    fun nextDeadline(): Long? = deadlines.values.minOrNull()

    fun reset() {
        held.clear()
        deadlines.clear()
    }
}
