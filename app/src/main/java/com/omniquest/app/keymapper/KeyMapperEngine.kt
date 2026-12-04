package com.omniquest.app.keymapper

import android.view.KeyEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar

/** 运行时环境快照，供规则生效条件判断使用。 */
internal data class KeyEnvironmentSnapshot(
    val foregroundPackage: String = "",
    val deviceId: String = "",
    val deviceName: String = "",
    val screenOn: Boolean = true,
    val isLocked: Boolean = false,
    val isLandscape: Boolean = true,
    val isCharging: Boolean = false,
    val hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
)

/**
 * 增强型按键映射引擎：
 * - 支持单按 / 双击 / 多击 / 长按 / 按住重复 / 松开 / 组合键 / 按键序列
 * - 支持场景合并策略（叠加全局 / 覆盖冲突全局 / 仅本场景）
 * - 支持规则优先级、命中后是否继续传播、按下与松开双动作
 * - 支持干跑 / 试运行链路追踪，以及静态冲突检查
 */
internal class KeyMapperEngine(
    private val scope: CoroutineScope,
    private val configProvider: () -> KeyMapperConfig,
    private val envProvider: (deviceId: String, deviceName: String) -> KeyEnvironmentSnapshot,
    private val dryRunStateProvider: () -> Triple<Boolean, Boolean, String?>, // (enabled, executeActions, targetRuleId)
    private val onExecuteRule: (rule: KeyMappingRule, triggerKey: Int, isRelease: Boolean, env: KeyEnvironmentSnapshot, sceneName: String) -> Unit,
    private val onReplayOriginalKey: (Int) -> Unit,
    private val onDryRunTrace: (DryRunTrace) -> Unit = {},
    private val onLogEvent: (keyCode: Int, detail: String, rule: KeyMappingRule?, env: KeyEnvironmentSnapshot, sceneName: String) -> Unit = { _, _, _, _, _ -> },
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {
    private val lock = Any()
    private val pressedKeys = LinkedHashSet<Int>()
    private val consumedDuringPress = HashSet<Int>()
    private val heldForDecision = HashSet<Int>()
    private val releaseBoundRules = HashMap<Int, List<Pair<KeyMappingRule, String>>>()
    private val longPressJobs = HashMap<Int, Job>()
    private val repeatJobs = HashMap<Int, Job>()
    private val tapCountMap = HashMap<Int, Int>()
    private val tapWindowJobs = HashMap<Int, Job>()
    private val recentSequence = ArrayDeque<Pair<Int, Long>>()
    private val replayBypassUntilMs = HashMap<Int, Long>()

    fun markReplayBypass(keyCode: Int, windowMs: Long = 350L) {
        synchronized(lock) {
            replayBypassUntilMs[keyCode] = nowMs() + windowMs
        }
    }

    fun reset() {
        synchronized(lock) {
            pressedKeys.clear()
            consumedDuringPress.clear()
            heldForDecision.clear()
            releaseBoundRules.clear()
            tapCountMap.clear()
            recentSequence.clear()
            longPressJobs.values.forEach { it.cancel() }
            longPressJobs.clear()
            repeatJobs.values.forEach { it.cancel() }
            repeatJobs.clear()
            tapWindowJobs.values.forEach { it.cancel() }
            tapWindowJobs.clear()
            replayBypassUntilMs.clear()
        }
    }

    fun onKeyEvent(keyCode: Int, action: Int, repeatCount: Int, deviceId: String = "", deviceName: String = ""): Boolean {
        if (keyCode <= 0) return false
        val config = configProvider()
        val (dryRunEnabled, dryRunExec, dryRunRuleId) = dryRunStateProvider()
        if (!dryRunEnabled && (!config.masterEnabled || config.paused)) return false

        val env = envProvider(deviceId, deviceName)
        if (!dryRunEnabled && env.foregroundPackage.isNotBlank() && env.foregroundPackage in config.globalExcludedPackages) {
            return false
        }

        synchronized(lock) {
            val bypassUntil = replayBypassUntilMs[keyCode]
            if (bypassUntil != null) {
                if (nowMs() <= bypassUntil) {
                    if (action == KeyEvent.ACTION_UP) replayBypassUntilMs.remove(keyCode)
                    return false
                } else {
                    replayBypassUntilMs.remove(keyCode)
                }
            }

            val activeScene = config.scenes.firstOrNull { it.id == config.activeSceneId }
                ?: config.scenes.firstOrNull { it.id == KeyMappingRule.SCENE_GLOBAL_ID }
            val sceneName = activeScene?.name ?: "全局"

            val candidateRules = resolveActiveRules(config, activeScene, env, dryRunRuleId)
            val relatedRules = candidateRules.filter { keyCode in it.triggerKeyCodes }

            if (relatedRules.isEmpty()) {
                if (dryRunEnabled && action == KeyEvent.ACTION_DOWN && repeatCount == 0) {
                    onDryRunTrace(
                        DryRunTrace(
                            receivedKey = "${KeyCodeCatalog.displayName(keyCode)} (#$keyCode)",
                            recognizedGesture = "按下",
                            matchedScene = sceneName,
                            matchedRuleTitle = null,
                            executionResult = "未命中任何启用规则或条件不满足",
                            dryRunOnly = !dryRunExec,
                            success = true
                        )
                    )
                }
                if (action == KeyEvent.ACTION_UP) {
                    pressedKeys.remove(keyCode)
                    consumedDuringPress.remove(keyCode)
                    heldForDecision.remove(keyCode)
                }
                return false
            }

            return if (action == KeyEvent.ACTION_DOWN) {
                if (repeatCount > 0) {
                    keyCode in consumedDuringPress || keyCode in heldForDecision
                } else {
                    handleKeyDownLocked(keyCode, config, relatedRules, env, sceneName, dryRunEnabled, dryRunExec)
                }
            } else if (action == KeyEvent.ACTION_UP) {
                handleKeyUpLocked(keyCode, config, relatedRules, env, sceneName, dryRunEnabled, dryRunExec)
            } else {
                false
            }
        }
    }

    private fun fireMatches(
        matchedRules: List<KeyMappingRule>,
        keyCode: Int,
        gestureLabel: String,
        env: KeyEnvironmentSnapshot,
        sceneName: String,
        isRelease: Boolean,
        dryRunEnabled: Boolean,
        dryRunExec: Boolean
    ) {
        for (rule in matchedRules) {
            if (dryRunEnabled) {
                onDryRunTrace(
                    DryRunTrace(
                        receivedKey = "${KeyCodeCatalog.displayName(keyCode)} (#$keyCode)",
                        recognizedGesture = gestureLabel,
                        matchedScene = sceneName,
                        matchedRuleTitle = rule.displayTitle(),
                        executionResult = if (dryRunExec) "试运行：已执行 ${rule.primaryActionSummary()}" else "干跑命中：${rule.primaryActionSummary()}",
                        dryRunOnly = !dryRunExec,
                        success = true
                    )
                )
            }
            if (!dryRunEnabled || dryRunExec) {
                onLogEvent(keyCode, "触发$gestureLabel", rule, env, sceneName)
                onExecuteRule(rule, keyCode, isRelease, env, sceneName)
            }
            if (rule.stopPropagation) break
        }
    }

    private fun handleKeyDownLocked(
        keyCode: Int,
        config: KeyMapperConfig,
        relatedRules: List<KeyMappingRule>,
        env: KeyEnvironmentSnapshot,
        sceneName: String,
        dryRunEnabled: Boolean,
        dryRunExec: Boolean
    ): Boolean {
        pressedKeys.add(keyCode)
        consumedDuringPress.remove(keyCode)
        heldForDecision.remove(keyCode)

        // 记录按键序列窗口（1.2 秒内）
        val now = nowMs()
        recentSequence.addLast(keyCode to now)
        while (recentSequence.isNotEmpty() && now - recentSequence.first().second > 1200L) {
            recentSequence.removeFirst()
        }

        // 1. 优先匹配组合键
        val comboMatches = relatedRules
            .filter { it.triggerType == KeyTriggerType.COMBO && it.triggerKeyCodes.size >= 2 }
            .filter { rule -> rule.triggerKeyCodes.all { it in pressedKeys } }
            .sortedWith(compareByDescending<KeyMappingRule> { it.triggerKeyCodes.size }.thenByDescending { it.priority })

        if (comboMatches.isNotEmpty()) {
            val primary = comboMatches.first()
            for (k in primary.triggerKeyCodes) {
                longPressJobs.remove(k)?.cancel()
                repeatJobs.remove(k)?.cancel()
                tapWindowJobs.remove(k)?.cancel()
                tapCountMap.remove(k)
                consumedDuringPress.add(k)
                heldForDecision.remove(k)
            }
            fireMatches(comboMatches, keyCode, "组合键", env, sceneName, false, dryRunEnabled, dryRunExec)
            return primary.keyBehavior != KeyBehaviorMode.KEEP_ORIGINAL
        }

        // 2. 匹配按键序列（例如 音量+ → 音量-）
        val seqMatches = relatedRules
            .filter { it.triggerType == KeyTriggerType.SEQUENCE && it.triggerKeyCodes.size >= 2 }
            .filter { rule ->
                val seq = recentSequence.map { it.first }
                seq.size >= rule.triggerKeyCodes.size &&
                    seq.takeLast(rule.triggerKeyCodes.size) == rule.triggerKeyCodes
            }
            .sortedByDescending { it.priority }

        if (seqMatches.isNotEmpty()) {
            recentSequence.clear()
            consumedDuringPress.add(keyCode)
            fireMatches(seqMatches, keyCode, "按键序列", env, sceneName, false, dryRunEnabled, dryRunExec)
            return seqMatches.first().keyBehavior != KeyBehaviorMode.KEEP_ORIGINAL
        }

        val singleRules = relatedRules.filter { it.triggerKeyCodes.size == 1 && it.triggerKeyCodes.first() == keyCode }
        val shortRules = singleRules.filter { it.triggerType == KeyTriggerType.SHORT_PRESS }
        val longRules = singleRules.filter { it.triggerType == KeyTriggerType.LONG_PRESS }
        val repeatRules = singleRules.filter { it.triggerType == KeyTriggerType.HOLD_REPEAT }
        val doubleRules = singleRules.filter { it.triggerType == KeyTriggerType.DOUBLE_PRESS }
        val multiRules = singleRules.filter { it.triggerType == KeyTriggerType.MULTI_PRESS }
        val keyUpRules = singleRules.filter { it.triggerType == KeyTriggerType.KEY_UP }
        val hasComboOrSeq = relatedRules.any {
            (it.triggerType == KeyTriggerType.COMBO || it.triggerType == KeyTriggerType.SEQUENCE) && it.triggerKeyCodes.size >= 2
        }

        // 记录带有 releaseActions 的规则，松开时触发
        val rulesWithRelease = singleRules.filter { it.releaseActions.isNotEmpty() }
        if (rulesWithRelease.isNotEmpty()) {
            releaseBoundRules[keyCode] = rulesWithRelease.map { it to sceneName }
        }

        // 3. 零延迟快速路径：仅有单按规则（无长按/连发/双击/多击/组合/松开）
        if (shortRules.isNotEmpty() && longRules.isEmpty() && repeatRules.isEmpty() &&
            doubleRules.isEmpty() && multiRules.isEmpty() && keyUpRules.isEmpty() && !hasComboOrSeq
        ) {
            val intercept = shortRules.any { it.keyBehavior != KeyBehaviorMode.KEEP_ORIGINAL }
            if (intercept) consumedDuringPress.add(keyCode)
            fireMatches(shortRules, keyCode, "单按", env, sceneName, false, dryRunEnabled, dryRunExec)
            return intercept
        }

        // 4. 安排长按定时器
        if (longRules.isNotEmpty()) {
            longPressJobs.remove(keyCode)?.cancel()
            val delayMs = (longRules.first().customLongPressMs ?: config.longPressDelayMs).coerceIn(150L, 3000L)
            longPressJobs[keyCode] = scope.launch {
                delay(delayMs)
                var shouldFire = false
                synchronized(lock) {
                    if (keyCode in pressedKeys && keyCode !in consumedDuringPress) {
                        consumedDuringPress.add(keyCode)
                        heldForDecision.remove(keyCode)
                        longPressJobs.remove(keyCode)
                        shouldFire = true
                    }
                }
                if (shouldFire) {
                    fireMatches(longRules, keyCode, "长按 (${delayMs}ms)", env, sceneName, false, dryRunEnabled, dryRunExec)
                }
            }
        }

        // 5. 安排按住重复定时器
        if (repeatRules.isNotEmpty()) {
            repeatJobs.remove(keyCode)?.cancel()
            val primaryRepeat = repeatRules.first()
            val initialDelay = (primaryRepeat.customLongPressMs ?: config.longPressDelayMs).coerceIn(150L, 2000L)
            val interval = primaryRepeat.repeatIntervalMs.coerceIn(60L, 1500L)
            repeatJobs[keyCode] = scope.launch {
                delay(initialDelay)
                while (isActive) {
                    val stillDown = synchronized(lock) {
                        if (keyCode in pressedKeys) {
                            consumedDuringPress.add(keyCode)
                            heldForDecision.remove(keyCode)
                            true
                        } else false
                    }
                    if (!stillDown) break
                    fireMatches(repeatRules, keyCode, "按住重复", env, sceneName, false, dryRunEnabled, dryRunExec)
                    delay(interval)
                }
            }
        }

        val shouldHoldDown = relatedRules.any { it.keyBehavior != KeyBehaviorMode.KEEP_ORIGINAL }
        if (shouldHoldDown) heldForDecision.add(keyCode)
        return shouldHoldDown
    }

    private fun handleKeyUpLocked(
        keyCode: Int,
        config: KeyMapperConfig,
        relatedRules: List<KeyMappingRule>,
        env: KeyEnvironmentSnapshot,
        sceneName: String,
        dryRunEnabled: Boolean,
        dryRunExec: Boolean
    ): Boolean {
        pressedKeys.remove(keyCode)
        longPressJobs.remove(keyCode)?.cancel()
        repeatJobs.remove(keyCode)?.cancel()

        // 松开动作（按下/松开双阶段）
        releaseBoundRules.remove(keyCode)?.forEach { (rule, sc) ->
            if (!dryRunEnabled || dryRunExec) {
                onExecuteRule(rule, keyCode, true, env, sc)
            }
        }

        if (consumedDuringPress.remove(keyCode)) {
            heldForDecision.remove(keyCode)
            return true
        }

        val wasHeld = heldForDecision.remove(keyCode)
        val singleRules = relatedRules.filter { it.triggerKeyCodes.size == 1 && it.triggerKeyCodes.first() == keyCode }
        val shortRules = singleRules.filter { it.triggerType == KeyTriggerType.SHORT_PRESS }
        val doubleRules = singleRules.filter { it.triggerType == KeyTriggerType.DOUBLE_PRESS }
        val multiRules = singleRules.filter { it.triggerType == KeyTriggerType.MULTI_PRESS }
        val keyUpRules = singleRules.filter { it.triggerType == KeyTriggerType.KEY_UP }

        // 松开触发类型
        if (keyUpRules.isNotEmpty() && doubleRules.isEmpty() && multiRules.isEmpty()) {
            fireMatches(keyUpRules, keyCode, "松开", env, sceneName, false, dryRunEnabled, dryRunExec)
            return wasHeld || keyUpRules.any { it.keyBehavior != KeyBehaviorMode.KEEP_ORIGINAL }
        }

        // 双击 / 多击计数窗口
        if (doubleRules.isNotEmpty() || multiRules.isNotEmpty()) {
            val nextCount = (tapCountMap[keyCode] ?: 0) + 1
            tapCountMap[keyCode] = nextCount
            tapWindowJobs.remove(keyCode)?.cancel()

            val maxTarget = maxOf(
                if (doubleRules.isNotEmpty()) 2 else 0,
                multiRules.maxOfOrNull { it.multiPressCount.coerceIn(2, 6) } ?: 0
            )
            if (nextCount >= maxTarget) {
                tapCountMap.remove(keyCode)
                val exactMulti = multiRules.filter { it.multiPressCount == nextCount }
                if (exactMulti.isNotEmpty()) {
                    fireMatches(exactMulti, keyCode, "${nextCount}连击", env, sceneName, false, dryRunEnabled, dryRunExec)
                } else if (nextCount == 2 && doubleRules.isNotEmpty()) {
                    fireMatches(doubleRules, keyCode, "双击", env, sceneName, false, dryRunEnabled, dryRunExec)
                }
                return true
            }

            val windowMs = (doubleRules.firstOrNull()?.customDoublePressMs ?: config.doublePressDelayMs).coerceIn(140L, 800L)
            tapWindowJobs[keyCode] = scope.launch {
                delay(windowMs)
                val count = synchronized(lock) {
                    tapWindowJobs.remove(keyCode)
                    tapCountMap.remove(keyCode) ?: 0
                }
                if (count == 2 && doubleRules.isNotEmpty()) {
                    fireMatches(doubleRules, keyCode, "双击", env, sceneName, false, dryRunEnabled, dryRunExec)
                } else if (count >= 2 && multiRules.any { it.multiPressCount == count }) {
                    val m = multiRules.filter { it.multiPressCount == count }
                    fireMatches(m, keyCode, "${count}连击", env, sceneName, false, dryRunEnabled, dryRunExec)
                } else if (count == 1 && shortRules.isNotEmpty()) {
                    fireMatches(shortRules, keyCode, "单按（连击超时）", env, sceneName, false, dryRunEnabled, dryRunExec)
                } else if (wasHeld) {
                    val allowReplay = relatedRules.none { it.keyBehavior == KeyBehaviorMode.INTERCEPT_ALWAYS }
                    if (allowReplay && !dryRunEnabled) {
                        onLogEvent(keyCode, "未触发连击，回放原按键", null, env, sceneName)
                        onReplayOriginalKey(keyCode)
                    }
                }
            }
            return true
        }

        if (shortRules.isNotEmpty()) {
            fireMatches(shortRules, keyCode, "单按", env, sceneName, false, dryRunEnabled, dryRunExec)
            return wasHeld || shortRules.any { it.keyBehavior != KeyBehaviorMode.KEEP_ORIGINAL }
        }

        if (wasHeld) {
            val interceptAlways = relatedRules.any { it.keyBehavior == KeyBehaviorMode.INTERCEPT_ALWAYS }
            if (!interceptAlways && !dryRunEnabled) {
                onLogEvent(keyCode, "短按未命中长按/组合，回放原按键", null, env, sceneName)
                onReplayOriginalKey(keyCode)
            }
            return true
        }
        return false
    }

    companion object {
        /** 按当前激活场景 + 合并策略 + 条件过滤 + 优先级排序，得出有效规则列表。 */
        fun resolveActiveRules(
            config: KeyMapperConfig,
            activeScene: KeyScene?,
            env: KeyEnvironmentSnapshot,
            onlyRuleId: String? = null
        ): List<KeyMappingRule> {
            val enabledRules = config.rules.filter { rule ->
                rule.enabled &&
                    rule.triggerKeyCodes.isNotEmpty() &&
                    (onlyRuleId == null || rule.id == onlyRuleId) &&
                    matchesConditions(rule.conditions, env)
            }
            if (onlyRuleId != null) return enabledRules.sortedByDescending { it.priority }

            val sceneId = activeScene?.id ?: KeyMappingRule.SCENE_GLOBAL_ID
            val globalRules = enabledRules.filter { it.sceneId == KeyMappingRule.SCENE_GLOBAL_ID }
            if (sceneId == KeyMappingRule.SCENE_GLOBAL_ID) {
                return globalRules.sortedByDescending { it.priority }
            }

            val sceneRules = enabledRules.filter { it.sceneId == sceneId }
            val merged = when (activeScene?.mergeMode ?: SceneMergeMode.OVERRIDE_CONFLICTS) {
                SceneMergeMode.EXCLUSIVE -> sceneRules
                SceneMergeMode.OVERLAY_GLOBAL -> sceneRules + globalRules
                SceneMergeMode.OVERRIDE_CONFLICTS -> {
                    val sceneKeySignatures = sceneRules.map { it.triggerKeyCodes.toSet() to it.triggerType }.toSet()
                    val nonConflictingGlobal = globalRules.filterNot {
                        (it.triggerKeyCodes.toSet() to it.triggerType) in sceneKeySignatures
                    }
                    sceneRules + nonConflictingGlobal
                }
            }
            return merged.sortedWith(
                compareByDescending<KeyMappingRule> { if (it.sceneId == sceneId) 1 else 0 }
                    .thenByDescending { it.priority }
            )
        }

        fun matchesConditions(c: RuleConditions, env: KeyEnvironmentSnapshot): Boolean {
            val checks = mutableListOf<Boolean>()

            when (c.scopeMode) {
                KeyScopeMode.GLOBAL -> Unit
                KeyScopeMode.ONLY_APPS -> checks += (env.foregroundPackage.isNotBlank() && env.foregroundPackage in c.scopePackages)
                KeyScopeMode.EXCLUDE_APPS -> checks += (env.foregroundPackage.isBlank() || env.foregroundPackage !in c.scopePackages)
            }
            if (c.inputDeviceIds.isNotEmpty()) {
                checks += (env.deviceId.isNotBlank() && env.deviceId in c.inputDeviceIds)
            }
            when (c.screenState) {
                ScreenCondition.ANY -> Unit
                ScreenCondition.SCREEN_ON -> checks += env.screenOn
                ScreenCondition.SCREEN_OFF -> checks += !env.screenOn
            }
            when (c.lockState) {
                LockCondition.ANY -> Unit
                LockCondition.UNLOCKED -> checks += !env.isLocked
                LockCondition.LOCKED -> checks += env.isLocked
            }
            when (c.orientation) {
                OrientationCondition.ANY -> Unit
                OrientationCondition.LANDSCAPE -> checks += env.isLandscape
                OrientationCondition.PORTRAIT -> checks += !env.isLandscape
            }
            when (c.chargingState) {
                ChargingCondition.ANY -> Unit
                ChargingCondition.CHARGING -> checks += env.isCharging
                ChargingCondition.NOT_CHARGING -> checks += !env.isCharging
            }
            if (c.timeWindowEnabled) {
                val h = env.hourOfDay
                val inRange = if (c.timeStartHour <= c.timeEndHour) {
                    h in c.timeStartHour..c.timeEndHour
                } else {
                    h >= c.timeStartHour || h <= c.timeEndHour
                }
                checks += inRange
            }

            if (checks.isEmpty()) return true
            return when (c.matchMode) {
                ConditionMatchMode.ALL -> checks.all { it }
                ConditionMatchMode.ANY -> checks.any { it }
            }
        }

        /** 5.3 冲突检查：扫描重叠触发、优先级覆盖、同键单按与双击/多击延迟竞争。 */
        fun analyzeConflicts(config: KeyMapperConfig): List<KeyConflictItem> {
            val conflicts = mutableListOf<KeyConflictItem>()
            val sceneMap = config.scenes.associateBy { it.id }
            val enabled = config.rules.filter { it.enabled && it.triggerKeyCodes.isNotEmpty() }

            // 1. 同场景 + 同按键 + 同触发方式重叠
            val bySignature = enabled.groupBy { Triple(it.sceneId, it.triggerKeyCodes.sorted(), it.triggerType) }
            for ((sig, group) in bySignature) {
                if (group.size >= 2) {
                    val sorted = group.sortedByDescending { it.priority }
                    val winner = sorted.first()
                    val sceneName = sceneMap[sig.first]?.name ?: "全局"
                    conflicts += KeyConflictItem(
                        id = "dup_${sig.first}_${sig.second}_${sig.third}",
                        severity = "高",
                        title = "同场景触发重叠：${KeyCodeCatalog.formatTriggerKeys(sig.second)} (${sig.third.label})",
                        detail = "共有 ${group.size} 条规则竞争同一触发。当前优先级最高（P${winner.priority}）的「${winner.displayTitle()}」会优先生效" +
                            if (winner.stopPropagation) "，其余规则会被阻断。" else "，随后会继续触发后续规则。",
                        sceneName = sceneName,
                        ruleIds = sorted.map { it.id },
                        winningRuleId = winner.id
                    )
                }
            }

            // 2. 同键单按与双击/多击竞争（引入延迟提示）
            val singleByKey = enabled
                .filter { it.triggerKeyCodes.size == 1 }
                .groupBy { it.sceneId to it.triggerKeyCodes.first() }
            for ((pair, group) in singleByKey) {
                val hasShort = group.any { it.triggerType == KeyTriggerType.SHORT_PRESS }
                val hasDoubleOrMulti = group.any { it.triggerType == KeyTriggerType.DOUBLE_PRESS || it.triggerType == KeyTriggerType.MULTI_PRESS }
                if (hasShort && hasDoubleOrMulti) {
                    val sceneName = sceneMap[pair.first]?.name ?: "全局"
                    val winner = group.sortedByDescending { it.priority }.first()
                    conflicts += KeyConflictItem(
                        id = "tap_race_${pair.first}_${pair.second}",
                        severity = "中",
                        title = "单按与双击/多击延迟竞争：${KeyCodeCatalog.displayName(pair.second)}",
                        detail = "该按键同时绑定了单按与双击/多击，单按将等待 ${config.doublePressDelayMs}ms 连击窗口超时后才执行。",
                        sceneName = sceneName,
                        ruleIds = group.map { it.id },
                        winningRuleId = winner.id
                    )
                }
            }

            return conflicts
        }
    }
}
