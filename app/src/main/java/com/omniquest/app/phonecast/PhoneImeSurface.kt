package com.omniquest.app.phonecast

import android.content.Context
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One local IME endpoint per virtual display. Never forwards input via global ADB key events. */
internal class PhoneImeSurface(
    context: Context,
    private val session: ScrcpySession,
    private val scope: CoroutineScope,
    private val notice: (String) -> Unit
) : SurfaceView(context) {
    private val imm get() = context.getSystemService(InputMethodManager::class.java)
    private var editor: PhoneEditor? = null
    private var displayIdAtFocus: Int? = null
    private var probe: Job? = null
    private var connection: Bridge? = null
    private var manual = false
    private var clipboardHintShown = false

    private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var tap = false

    fun observeTouch(event: android.view.MotionEvent) {
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                tap = true
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                if (kotlin.math.abs(event.x - downX) > slop || kotlin.math.abs(event.y - downY) > slop) tap = false
            }
            android.view.MotionEvent.ACTION_UP -> if (tap) afterTap()
            else -> tap = false
        }
    }

    private fun afterTap() {
        probe?.cancel()
        // Do not send stale commits from the previous field while resolving the new one.
        connection = null
        val display = session.inputDisplay ?: return
        probe = scope.launch {
            for (wait in listOf(135L, 320L, 450L)) {
                delay(wait)
                if (!isAttachedToWindow || !hasWindowFocus() || session.inputDisplay != display) return@launch
                val target = session.focusedEditor(display) ?: continue
                if (!hasWindowFocus() || !isAttachedToWindow) return@launch
                activate(target, display, false)
                // Stop probing as soon as this window loses focus or the editor closes.
                var misses = 0
                while (editor != null && !manual && session.inputDisplay == display) {
                    delay(1200)
                    val current = session.focusedEditor(display)
                    if (manual || editor == null || !hasWindowFocus()) break
                    if (current == null) {
                        if (++misses >= 2) break
                    } else {
                        misses = 0
                        if (current != editor) activate(current, display, false)
                    }
                }
                if (!manual) dismiss()
                return@launch
            }
            if (!manual) dismiss()
            else if (hasWindowFocus()) activate(PhoneEditor(1, 0), display, true)
        }
    }

    fun toggle() {
        if (dismiss()) return
        val display = session.inputDisplay ?: return notice("等待单应用窗口连接")
        if (hasWindowFocus()) activate(PhoneEditor(1, 0), display, true)
        else {
            requestFocusFromTouch()
            postDelayed({ if (hasWindowFocus()) activate(PhoneEditor(1, 0), display, true) }, 180)
        }
    }

    private fun activate(target: PhoneEditor, display: Int, forced: Boolean) {
        if (!isAttachedToWindow || session.inputDisplay != display) return
        val changed = connection == null || editor != target || displayIdAtFocus != display
        editor = target
        displayIdAtFocus = display
        manual = forced
        isFocusableInTouchMode = true
        requestFocus()
        if (changed) {
            connection = null
            imm.restartInput(this)
        }
        post {
            if (editor == target && isFocused && hasWindowFocus()) imm.showSoftInput(this, 0)
        }
        if (!clipboardHintShown && !target.password) {
            clipboardHintShown = true
            notice("头显键盘已连接 · 中文和表情会经手机剪贴板粘贴")
        }
    }

    fun dismiss(): Boolean {
        probe?.cancel()
        probe = null
        if (editor == null) return false
        editor = null
        manual = false
        connection = null
        displayIdAtFocus = null
        if (isFocused) {
            imm.hideSoftInputFromWindow(windowToken, 0)
            clearFocus()
        }
        isFocusableInTouchMode = false
        isFocusable = false
        return true
    }

    override fun onDetachedFromWindow() {
        dismiss()
        super.onDetachedFromWindow()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) dismiss()
    }

    override fun onCheckIsTextEditor() = editor != null

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val target = editor ?: return null
        outAttrs.inputType = target.inputType
        outAttrs.imeOptions = (target.options and EditorInfo.IME_MASK_ACTION) or
            EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        outAttrs.initialSelStart = 0
        outAttrs.initialSelEnd = 0
        return Bridge(target).also { connection = it }
    }

    override fun dispatchKeyEventPreIme(event: KeyEvent): Boolean {
        if (editor != null && event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) dismiss()
            return true
        }
        return super.dispatchKeyEventPreIme(event)
    }

    private inner class Bridge(private val target: PhoneEditor) : BaseInputConnection(this@PhoneImeSurface, true) {
        private fun current() = connection === this && isFocused && hasWindowFocus() &&
            editor == target && displayIdAtFocus != null && session.inputDisplay == displayIdAtFocus

        private val composition = PhoneComposition { text ->
            if (current()) {
                val needsClipboard = text.any { it.code !in 32..126 }
                when {
                    text == "\n" || text == "\r\n" -> session.sendKeyPress(KeyEvent.KEYCODE_ENTER)
                    target.password && needsClipboard -> notice("密码框不使用剪贴板，请在手机上输入特殊字符")
                    text.length > 16000 -> notice("单次输入过长，请分段发送")
                    !needsClipboard -> text.chunked(200).forEach(session::sendTextOrClipboardPaste)
                    else -> session.sendTextOrClipboardPaste(text)
                }
            }
        }

        override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
            if (!current()) return false
            composition.compose(text?.toString().orEmpty())
            return true
        }

        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
            if (!current()) return false
            composition.commit(text?.toString().orEmpty())
            return true
        }

        override fun finishComposingText(): Boolean {
            if (!current()) return false
            composition.finish()
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            if (!current() || beforeLength !in 0..256 || afterLength !in 0..256) return false
            repeat(beforeLength) { if (!composition.backspace()) session.sendKeyPress(KeyEvent.KEYCODE_DEL) }
            repeat(afterLength) { session.sendKeyPress(KeyEvent.KEYCODE_FORWARD_DEL) }
            return true
        }

        override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int) =
            deleteSurroundingText(beforeLength, afterLength)

        override fun performEditorAction(actionCode: Int): Boolean {
            if (!current()) return false
            composition.finish()
            when (actionCode) {
                EditorInfo.IME_ACTION_NEXT -> session.sendKeyPress(KeyEvent.KEYCODE_TAB)
                EditorInfo.IME_ACTION_PREVIOUS -> session.sendKeyPress(KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON)
                else -> session.sendKeyPress(KeyEvent.KEYCODE_ENTER)
            }
            return true
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (!current()) return false
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DEL -> return deleteSurroundingText(1, 0)
                    KeyEvent.KEYCODE_ENTER -> return performEditorAction(EditorInfo.IME_ACTION_NONE)
                    KeyEvent.KEYCODE_BACK -> dismiss()
                    else -> session.sendKeyPress(event.keyCode, event.metaState)
                }
            }
            return true
        }

        override fun closeConnection() {
            composition.cancel()
            if (connection === this) connection = null
            super.closeConnection()
        }
    }
}
