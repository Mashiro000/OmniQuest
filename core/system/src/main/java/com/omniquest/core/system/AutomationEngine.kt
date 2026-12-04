package com.omniquest.core.system

import android.content.Context
import android.media.AudioManager
import com.omniquest.core.adb.QuestCommandGateway
import com.omniquest.core.database.OmniDatabase
import com.omniquest.core.database.toModel
import com.omniquest.core.model.AutomationActionStep
import com.omniquest.core.model.AutomationActionType
import com.omniquest.core.model.AutomationRule
import com.omniquest.core.model.AutomationTriggerType
import com.omniquest.core.model.QuestModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.Json
import java.io.File

class AutomationEngine(
    private val context: Context,
    private val gateway: QuestCommandGateway,
    private val db: OmniDatabase,
    private val appService: AppInventoryAndInstallerService,
    private val questModelProvider: () -> QuestModel
) {
    private val runningRules = ConcurrentHashMap.newKeySet<String>()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun runRule(rule: AutomationRule): String {
        if (!runningRules.add(rule.id)) return "任务正在执行"
        try {
            val logBuilder = StringBuilder()
            for ((idx, step) in rule.actions.withIndex()) {
                val res = try {
                    executeAction(step)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    "失败: ${e.message}"
                }
                logBuilder.append("#${idx + 1} ${step.type.label}: $res\n")
            }
            val summary = logBuilder.toString().trim().ifBlank { "无动作步骤" }
            val existing = db.automationRuleDao().getEnabled().firstOrNull { it.id == rule.id }
            if (existing != null) {
                db.automationRuleDao().upsert(
                    existing.copy(lastRunMs = System.currentTimeMillis(), lastRunResult = summary.take(400))
                )
            }
            return summary
        } finally {
            runningRules.remove(rule.id)
        }
    }

    suspend fun evaluateTrigger(trigger: AutomationTriggerType, payload: String = "") {
        val enabledEntities = db.automationRuleDao().getEnabled()
        for (entity in enabledEntities) {
            if (entity.triggerType != trigger.name) continue
            val match = when (trigger) {
                AutomationTriggerType.APP_LAUNCH,
                AutomationTriggerType.APP_EXIT,
                AutomationTriggerType.WIFI_CONNECTED -> entity.triggerParam.isBlank() || entity.triggerParam.equals(payload, true)
                AutomationTriggerType.BATTERY_BELOW -> {
                    val threshold = entity.triggerParam.toIntOrNull() ?: 20
                    (payload.toIntOrNull() ?: 100) <= threshold
                }
                AutomationTriggerType.TEMP_ABOVE -> {
                    val threshold = entity.triggerParam.toFloatOrNull() ?: 42f
                    (payload.toFloatOrNull() ?: 0f) >= threshold
                }
                else -> true
            }
            if (match) {
                val actions = runCatching { json.decodeFromString<List<AutomationActionStep>>(entity.actionsJson) }.getOrDefault(emptyList())
                if (actions.any { it.type in setOf(AutomationActionType.RUN_ADB_COMMAND, AutomationActionType.CLEAN_PATH) }) continue
                if (entity.lastRunMs?.let { System.currentTimeMillis() - it < 60_000 } == true) continue
                val rule = AutomationRule(
                    id = entity.id,
                    name = entity.name,
                    enabled = entity.enabled,
                    triggerType = trigger,
                    triggerParam = entity.triggerParam,
                    conditionExpr = entity.conditionExpr,
                    actions = actions
                )
                runRule(rule)
            }
        }
    }

    private suspend fun executeAction(step: AutomationActionStep): String = when (step.type) {
        AutomationActionType.LAUNCH_APP -> {
            appService.launchApp(step.param1).fold({ "已启动 ${step.param1}" }, { "启动失败: ${it.message}" })
        }
        AutomationActionType.STOP_APP -> {
            gateway.forceStopPackage(step.param1).fold({ "已停止 ${step.param1}" }, { "失败: ${it.message}" })
        }
        AutomationActionType.APPLY_PROFILE -> {
            val profile = db.optimizationProfileDao().findById(step.param1)?.toModel()
                ?: return "找不到配置 ${step.param1}"
            val res = gateway.applyOptimizationProfile(profile, questModelProvider())
            if (res.success) "已应用 ${profile.name}" else "失败: ${res.error}"
        }
        AutomationActionType.RESTORE_DEFAULT_PROFILE -> {
            gateway.resetOptimizationProps().fold({ "已恢复默认参数" }, { "失败: ${it.message}" })
        }
        AutomationActionType.SET_REFRESH_RATE -> {
            val hz = step.param1.toIntOrNull() ?: 90
            gateway.setProp("debug.oculus.refreshRate", hz.toString(), "AUTOMATION")
                .fold({ "已设置刷新率 ${hz}Hz" }, { "失败: ${it.message}" })
        }
        AutomationActionType.SET_VOLUME -> {
            val pct = (step.param1.toIntOrNull() ?: 50).coerceIn(0, 100)
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, (max * pct / 100), 0)
            "媒体音量已设为 $pct%"
        }
        AutomationActionType.RUN_ADB_COMMAND -> {
            gateway.runShell(step.param1, "AUTOMATION").fold({ it.take(120).ifBlank { "执行成功" } }, { "失败: ${it.message}" })
        }
        AutomationActionType.CLEAN_PATH -> {
            val cache = context.cacheDir.canonicalFile.toPath()
            val target = File(step.param1).canonicalFile
            when {
                target.toPath() == cache || !target.toPath().startsWith(cache) -> "路径超出应用缓存范围"
                !target.isFile -> "仅支持清理指定缓存文件"
                target.delete() -> "已清理 ${target.name}"
                else -> "清理失败"
            }
        }
        AutomationActionType.BACKUP_APP -> "备份动作尚未接入自动化"
        AutomationActionType.SEND_NOTIFICATION -> "通知动作尚未接入自动化"
        AutomationActionType.DELAY -> {
            val ms = (step.param1.toLongOrNull() ?: 1000L).coerceIn(100L, 60_000L)
            delay(ms)
            "已等待 ${ms}ms"
        }
    }
}
