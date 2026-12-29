package com.omniquest.app.keymapper

import android.accessibilityservice.AccessibilityService
import android.util.Log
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

    internal fun setKeyFiltering(enabled: Boolean) {
        val info = serviceInfo ?: return
        val mask = android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        val flags = if (enabled) info.flags or mask else info.flags and mask.inv()
        if (flags != info.flags) {
            info.flags = flags
            serviceInfo = info
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "AccessibilityService connected")
        controllerOrNull()?.onAccessibilityServiceConnected(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val rawPkg = event.packageName?.toString().orEmpty().trim()
            controllerOrNull()?.setAuthorizationWindow(
                isAuthorizationWindow(rawPkg, event.className?.toString().orEmpty())
            )
            val resolvedPkg = when {
                rawPkg.isNotBlank() && rawPkg != "android" -> rawPkg
                else -> runCatching { rootInActiveWindow?.packageName?.toString().orEmpty().trim() }
                    .getOrDefault("")
                    .takeIf { it.isNotBlank() && it != "android" }
                    ?: KeyMapperEngine.SYSTEM_HOME_FALLBACK_PACKAGE
            }
            Log.d(
                TAG,
                "foregroundPackage=$resolvedPkg (raw=$rawPkg, isSystemHome=${KeyMapperEngine.isSystemHomePackage(resolvedPkg)})"
            )
            val container = (application as? OmniQuestApplication)?.container
            container?.publishForegroundPackage(resolvedPkg, fromAccessibility = true)
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "AccessibilityService interrupted")
        controllerOrNull()?.onAccessibilityServiceInterrupted()
    }

    override fun onDestroy() {
        Log.i(TAG, "AccessibilityService destroyed")
        controllerOrNull()?.onAccessibilityServiceDisconnected(this)
        super.onDestroy()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val controller = controllerOrNull() ?: return false
        val consumed = controller.handleAccessibilityKeyEvent(event)
        if (event.repeatCount == 0) {
            Log.d(
                TAG,
                "onKeyEvent key=${KeyEvent.keyCodeToString(event.keyCode)}(${event.keyCode}) " +
                    "action=${event.action} devId=${event.deviceId} dev=${event.device?.name} " +
                    "virtual=${event.device?.isVirtual} source=0x${event.source.toString(16)} " +
                    "scan=${event.scanCode} consumed=$consumed"
            )
        }
        return consumed
    }

    companion object {
        private const val TAG = "OmniKeyA11y"
    }
}
