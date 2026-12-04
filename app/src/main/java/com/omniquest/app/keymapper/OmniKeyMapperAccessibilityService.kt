package com.omniquest.app.keymapper

import android.accessibilityservice.AccessibilityService
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.omniquest.app.OmniQuestApplication

/**
 * OmniQuest 内置按键映射无障碍服务。
 *
 * - 通过 `flagRequestFilterKeyEvents` 全局监听硬件按键（Quest 音量键、蓝牙手柄、外接键盘等）。
 * - 通过 `TYPE_WINDOW_STATE_CHANGED` 实时追踪前台应用包名，实现按应用生效/排除。
 * - 当内置 Shizuku 就绪时，可由 [KeyMapperController] 直接写入 `enabled_accessibility_services` 自动授权启用。
 */
class OmniKeyMapperAccessibilityService : AccessibilityService() {

    private fun controllerOrNull(): KeyMapperController? =
        (application as? OmniQuestApplication)?.container?.keyMapper

    override fun onServiceConnected() {
        super.onServiceConnected()
        controllerOrNull()?.onAccessibilityServiceConnected(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString().orEmpty()
            if (pkg.isNotBlank() && pkg != "android") {
                val container = (application as? OmniQuestApplication)?.container
                container?.keyMapper?.onForegroundPackageChanged(pkg)
                container?.qgo?.onForegroundPackageChanged(pkg)
            }
        }
    }

    override fun onInterrupt() {
        controllerOrNull()?.onAccessibilityServiceInterrupted()
    }

    override fun onDestroy() {
        controllerOrNull()?.onAccessibilityServiceDisconnected(this)
        super.onDestroy()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val controller = controllerOrNull() ?: return false
        return controller.handleAccessibilityKeyEvent(event)
    }
}
