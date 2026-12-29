package com.omniquest.app.keymapper

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import kotlin.math.max

/**
 * 将手柄模拟轴（十字键 Hat 轴 & 模拟扳机 LT/RT）转换为标准按键按下/松开事件。
 * 保持纯状态机逻辑，便于在 JVM 单元测试中直接验证。
 */
internal class GamepadMotionMapper(
    private val hatThreshold: Float = 0.5f,
    private val triggerThreshold: Float = 0.5f
) {
    private val pressedByDevice = HashMap<String, MutableSet<Int>>()

    data class KeyTransition(val keyCode: Int, val action: Int)

    fun reset() {
        synchronized(pressedByDevice) {
            pressedByDevice.clear()
        }
    }

    fun processAxes(
        deviceId: String,
        hatX: Float,
        hatY: Float,
        lTrigger: Float,
        rTrigger: Float
    ): List<KeyTransition> {
        val desired = LinkedHashSet<Int>()
        if (hatX < -hatThreshold) desired += KeyEvent.KEYCODE_DPAD_LEFT
        else if (hatX > hatThreshold) desired += KeyEvent.KEYCODE_DPAD_RIGHT

        if (hatY < -hatThreshold) desired += KeyEvent.KEYCODE_DPAD_UP
        else if (hatY > hatThreshold) desired += KeyEvent.KEYCODE_DPAD_DOWN

        if (lTrigger > triggerThreshold) desired += KeyEvent.KEYCODE_BUTTON_L2
        if (rTrigger > triggerThreshold) desired += KeyEvent.KEYCODE_BUTTON_R2

        val transitions = mutableListOf<KeyTransition>()
        synchronized(pressedByDevice) {
            val active = pressedByDevice.getOrPut(deviceId) { LinkedHashSet() }
            // 先释放不再按下的键
            val toRelease = active.filter { it !in desired }
            for (code in toRelease) {
                active.remove(code)
                transitions += KeyTransition(code, KeyEvent.ACTION_UP)
            }
            // 再触发新按下的键
            for (code in desired) {
                if (active.add(code)) {
                    transitions += KeyTransition(code, KeyEvent.ACTION_DOWN)
                }
            }
            if (active.isEmpty()) pressedByDevice.remove(deviceId)
        }
        return transitions
    }

    fun processMotionEvent(event: MotionEvent, deviceId: String): List<KeyTransition> {
        if (event.actionMasked != MotionEvent.ACTION_MOVE) return emptyList()
        if (!isGamepadMotionSource(event.source)) return emptyList()
        val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        val lTrigger = max(
            event.getAxisValue(MotionEvent.AXIS_LTRIGGER),
            event.getAxisValue(MotionEvent.AXIS_BRAKE)
        )
        val rTrigger = max(
            event.getAxisValue(MotionEvent.AXIS_RTRIGGER),
            event.getAxisValue(MotionEvent.AXIS_GAS)
        )
        return processAxes(deviceId, hatX, hatY, lTrigger, rTrigger)
    }

    companion object {
        fun isGamepadMotionSource(source: Int): Boolean {
            return (source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
                (source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (source and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD
        }

        fun isGamepadKeyEvent(event: KeyEvent): Boolean {
            val source = event.source
            val fromPadSource = (source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
                (source and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD
            return fromPadSource || KeyEvent.isGamepadButton(event.keyCode) || isDpadKey(event.keyCode)
        }

        private fun isDpadKey(keyCode: Int): Boolean = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER -> true
            else -> false
        }
    }
}

/**
 * 解析 `getevent -l` 输出行，将 Linux evdev 手柄按键与模拟轴（Hat / 扳机）转为 Android KeyCode。
 * 用作 Horizon OS 无障碍服务在后台漏掉手柄输入或 EV_ABS 扳机时的 Shizuku 特权兜底。
 */
internal class GeteventGamepadParser {
    private val motionMapper = GamepadMotionMapper()
    private val deviceAxisState = HashMap<String, FloatArray>() // [hatX, hatY, lTrigger, rTrigger]
    private val triggerMaxByDevice = HashMap<String, Float>()
    private val pressedKeyByDevice = HashMap<String, MutableSet<Int>>()
    private val hasEvKeyTriggerByDevice = HashMap<String, MutableSet<Int>>()

    data class ParsedEvent(
        val devicePath: String,
        val keyCode: Int,
        val action: Int,
        val scanCode: Int
    )

    fun reset() {
        motionMapper.reset()
        deviceAxisState.clear()
        triggerMaxByDevice.clear()
        pressedKeyByDevice.clear()
        hasEvKeyTriggerByDevice.clear()
    }

    fun registerTriggerMax(devicePath: String, maxVal: Int) {
        if (maxVal > 0) triggerMaxByDevice[devicePath] = maxVal.toFloat()
    }

    fun parseLine(line: String): List<ParsedEvent> {
        val trimmed = line.trim()
        if (!trimmed.startsWith("/dev/input/event")) return emptyList()
        val colonIdx = trimmed.indexOf(':')
        if (colonIdx <= 0) return emptyList()
        val devPath = trimmed.substring(0, colonIdx).trim()
        val parts = trimmed.substring(colonIdx + 1).trim().split(whitespaceRegex)
        if (parts.size < 3) return emptyList()

        val type = parts[0]
        val codeName = parts[1]
        val valueStr = parts[2]

        return when (type) {
            "EV_KEY" -> {
                val keyCode = evKeyToAndroidKeyCode(codeName) ?: return emptyList()
                val action = when (valueStr) {
                    "DOWN", "00000001" -> KeyEvent.ACTION_DOWN
                    "UP", "00000000" -> KeyEvent.ACTION_UP
                    else -> return emptyList()
                }
                if (keyCode == KeyEvent.KEYCODE_BUTTON_L2 || keyCode == KeyEvent.KEYCODE_BUTTON_R2) {
                    hasEvKeyTriggerByDevice.getOrPut(devPath) { HashSet() }.add(keyCode)
                }
                val pressed = pressedKeyByDevice.getOrPut(devPath) { HashSet() }
                if (action == KeyEvent.ACTION_DOWN && !pressed.add(keyCode)) return emptyList()
                if (action == KeyEvent.ACTION_UP && !pressed.remove(keyCode)) return emptyList()
                listOf(ParsedEvent(devPath, keyCode, action, evKeyToScanCode(codeName)))
            }
            "EV_ABS" -> {
                val raw = valueStr.toLongOrNull(16)?.toInt() ?: return emptyList()
                val axes = deviceAxisState.getOrPut(devPath) { FloatArray(4) }
                val triggerMax = triggerMaxByDevice[devPath] ?: 1023f
                when (codeName) {
                    "ABS_HAT0X" -> axes[0] = raw.toFloat().coerceIn(-1f, 1f)
                    "ABS_HAT0Y" -> axes[1] = raw.toFloat().coerceIn(-1f, 1f)
                    "ABS_Z", "ABS_BRAKE" -> axes[2] = (raw.toFloat() / triggerMax).coerceIn(0f, 1f)
                    "ABS_RZ", "ABS_GAS" -> axes[3] = (raw.toFloat() / triggerMax).coerceIn(0f, 1f)
                    else -> return emptyList()
                }
                val evKeyTriggers = hasEvKeyTriggerByDevice[devPath].orEmpty()
                val pressed = pressedKeyByDevice.getOrPut(devPath) { HashSet() }
                motionMapper.processAxes(devPath, axes[0], axes[1], axes[2], axes[3]).mapNotNull { tr ->
                    // 若该设备已通过 EV_KEY 上报数字 L2/R2，则忽略 EV_ABS 重复合成，避免同一次按键发两遍 DOWN/UP
                    if (tr.keyCode in evKeyTriggers) return@mapNotNull null
                    if (tr.action == KeyEvent.ACTION_DOWN && !pressed.add(tr.keyCode)) return@mapNotNull null
                    if (tr.action == KeyEvent.ACTION_UP && !pressed.remove(tr.keyCode)) return@mapNotNull null
                    ParsedEvent(devPath, tr.keyCode, tr.action, 0)
                }
            }
            else -> emptyList()
        }
    }

    companion object {
        private val whitespaceRegex = Regex("\\s+")

        fun evKeyToAndroidKeyCode(name: String): Int? = when (name) {
            "KEY_VOLUMEUP" -> KeyEvent.KEYCODE_VOLUME_UP
            "KEY_VOLUMEDOWN" -> KeyEvent.KEYCODE_VOLUME_DOWN
            "BTN_SOUTH", "BTN_A" -> KeyEvent.KEYCODE_BUTTON_A
            "BTN_EAST", "BTN_B" -> KeyEvent.KEYCODE_BUTTON_B
            "BTN_C" -> KeyEvent.KEYCODE_BUTTON_C
            "BTN_NORTH", "BTN_X" -> KeyEvent.KEYCODE_BUTTON_X
            "BTN_WEST", "BTN_Y" -> KeyEvent.KEYCODE_BUTTON_Y
            "BTN_Z" -> KeyEvent.KEYCODE_BUTTON_Z
            "BTN_TL" -> KeyEvent.KEYCODE_BUTTON_L1
            "BTN_TR" -> KeyEvent.KEYCODE_BUTTON_R1
            "BTN_TL2" -> KeyEvent.KEYCODE_BUTTON_L2
            "BTN_TR2" -> KeyEvent.KEYCODE_BUTTON_R2
            "BTN_SELECT" -> KeyEvent.KEYCODE_BUTTON_SELECT
            "BTN_START" -> KeyEvent.KEYCODE_BUTTON_START
            "BTN_MODE" -> KeyEvent.KEYCODE_BUTTON_MODE
            "BTN_THUMBL" -> KeyEvent.KEYCODE_BUTTON_THUMBL
            "BTN_THUMBR" -> KeyEvent.KEYCODE_BUTTON_THUMBR
            "BTN_DPAD_UP", "KEY_UP" -> KeyEvent.KEYCODE_DPAD_UP
            "BTN_DPAD_DOWN", "KEY_DOWN" -> KeyEvent.KEYCODE_DPAD_DOWN
            "BTN_DPAD_LEFT", "KEY_LEFT" -> KeyEvent.KEYCODE_DPAD_LEFT
            "BTN_DPAD_RIGHT", "KEY_RIGHT" -> KeyEvent.KEYCODE_DPAD_RIGHT
            "KEY_BACK" -> KeyEvent.KEYCODE_BACK
            else -> null
        }

        private fun evKeyToScanCode(name: String): Int = when (name) {
            "BTN_SOUTH", "BTN_A" -> 304
            "BTN_EAST", "BTN_B" -> 305
            "BTN_NORTH", "BTN_X" -> 307
            "BTN_WEST", "BTN_Y" -> 308
            "BTN_TL" -> 310
            "BTN_TR" -> 311
            "BTN_TL2" -> 312
            "BTN_TR2" -> 313
            "BTN_SELECT" -> 314
            "BTN_START" -> 315
            "BTN_MODE" -> 316
            "BTN_THUMBL" -> 317
            "BTN_THUMBR" -> 318
            else -> 0
        }
    }
}
