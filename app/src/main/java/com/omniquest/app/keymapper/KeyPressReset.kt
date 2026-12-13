package com.omniquest.app.keymapper

import android.view.KeyEvent

/** Preserves the original DOWN disposition through a reset without recognizing old gestures. */
internal class KeyPressReset {
    data class Press(val deviceId: String, val keyCode: Int)

    private val held = mutableMapOf<Press, Boolean>()
    private val invalidated = mutableMapOf<Press, Boolean>()

    fun before(press: Press, action: Int, repeats: Int): Boolean? = when {
        action == KeyEvent.ACTION_UP -> {
            held.remove(press)
            invalidated.remove(press)
        }
        action == KeyEvent.ACTION_DOWN && repeats == 0 -> {
            invalidated.remove(press)
            null
        }
        else -> invalidated[press]
    }

    fun after(press: Press, action: Int, repeats: Int, intercepted: Boolean) {
        if (action == KeyEvent.ACTION_DOWN && repeats == 0) held[press] = intercepted
    }

    fun invalidateHeld() {
        invalidated.putAll(held)
        held.clear()
    }
}
