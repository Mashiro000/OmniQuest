package com.omniquest.core.system

import com.omniquest.core.model.cpuUsageLabel
import com.omniquest.core.adb.QuestCommandGateway
import com.omniquest.core.model.AiChatMessage
import com.omniquest.core.model.AiPendingConfirmation
import com.omniquest.core.model.DeviceTelemetry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * OpenAI-compatible AI Assistant with structured Tool Calling and mandatory user confirmation
 * before any destructive or high-risk action (uninstall, delete, clear data, risky ADB).
 */
class AiAssistantService(
    private val httpClient: OkHttpClient,
    private val gateway: QuestCommandGateway,
    private val telemetryProvider: () -> DeviceTelemetry,
    private val appLauncher: (String) -> Result<Unit>
) {
    private val highRiskTools = setOf("uninstall_app", "clear_app_data", "run_adb_command")

    suspend fun sendPrompt(
        userMessage: String,
        history: List<AiChatMessage>,
        baseUrl: String,
        model: String,
        apiKey: String
    ): AiChatMessage = withContext(Dispatchers.IO) {
        val telemetry = telemetryProvider()

        // Local intelligent diagnostic fallback when user has not configured an API key yet
        if (apiKey.isBlank()) {
            return@withContext handleOfflineDiagnostic(userMessage, telemetry)
        }

        try {
            val messages = JSONArray().apply {
                put(JSONObject().put("role", "system").put(
                    "content",
                    "你是 OmniQuest 头显系统智能助手。当前设备实时状态：电量 ${telemetry.batteryPercent}%，温度 ${"%.1f".format(telemetry.batteryTempC)}°C，CPU ${telemetry.cpuUsageLabel} (${telemetry.cpuFreqMhz}MHz)，GPU ${telemetry.gpuUsagePercent?.let { "${it.toInt()}%" } ?: "暂不可用"}，刷新率 ${telemetry.currentRefreshRateHz.toInt()}Hz，前台应用 ${telemetry.foregroundAppLabel}，ADB状态 ${telemetry.adbState}。需要执行设备操作时请调用工具；回答简洁专业，使用中文。"
                ))
                history.takeLast(8).forEach { msg ->
                    if (msg.role == "user" || msg.role == "assistant") {
                        put(JSONObject().put("role", msg.role).put("content", msg.content))
                    }
                }
                put(JSONObject().put("role", "user").put("content", userMessage))
            }

            val tools = JSONArray().apply {
                put(toolSchema("launch_app", "启动指定包名的应用", mapOf("packageName" to "应用包名")))
                put(toolSchema("set_refresh_rate", "设置 Quest 刷新率（60/72/80/90/120）", mapOf("hz" to "刷新率整数")))
                put(toolSchema("run_adb_command", "执行 ADB Shell 命令（高风险，需要用户确认）", mapOf("command" to "ADB shell 命令")))
                put(toolSchema("uninstall_app", "卸载指定包名应用（高风险，需要用户确认）", mapOf("packageName" to "应用包名")))
                put(toolSchema("clear_app_data", "清除应用数据（高风险，需要用户确认）", mapOf("packageName" to "应用包名")))
            }

            val payload = JSONObject()
                .put("model", model.ifBlank { "gpt-4o-mini" })
                .put("messages", messages)
                .put("tools", tools)
                .put("temperature", 0.3)

            val endpoint = "${baseUrl.trimEnd('/')}/chat/completions"
            require(endpoint.startsWith("https://", ignoreCase = true)) { "AI 接口必须使用 HTTPS" }
            val req = Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer $apiKey")
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val bodyStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext AiChatMessage(
                        id = UUID.randomUUID().toString(),
                        role = "assistant",
                        content = "AI 接口返回错误 (HTTP ${resp.code})："
                    )
                }
                val root = JSONObject(bodyStr)
                val choiceMsg = root.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
                val toolCalls = choiceMsg.optJSONArray("tool_calls")
                if (toolCalls != null && toolCalls.length() > 0) {
                    val call = toolCalls.getJSONObject(0)
                    val fn = call.getJSONObject("function")
                    val toolName = fn.getString("name")
                    val argsJson = fn.optString("arguments", "{}")
                    if (toolName in highRiskTools) {
                        val confirm = AiPendingConfirmation(
                            id = UUID.randomUUID().toString(),
                            toolName = toolName,
                            description = "AI 请求执行高风险操作：$toolName($argsJson)",
                            argumentsJson = argsJson
                        )
                        return@withContext AiChatMessage(
                            id = UUID.randomUUID().toString(),
                            role = "assistant",
                            content = "我准备执行高风险操作 `$toolName`，请您确认后继续。",
                            pendingConfirmation = confirm
                        )
                    } else {
                        val execResult = executeApprovedTool(toolName, argsJson)
                        return@withContext AiChatMessage(
                            id = UUID.randomUUID().toString(),
                            role = "assistant",
                            content = "已自动执行 `$toolName`：\n$execResult"
                        )
                    }
                }
                val content = choiceMsg.optString("content", "已完成分析。")
                AiChatMessage(id = UUID.randomUUID().toString(), role = "assistant", content = content)
            }
        } catch (e: Exception) {
            AiChatMessage(
                id = UUID.randomUUID().toString(),
                role = "assistant",
                content = "请求 AI 服务失败：${e.message}\n请检查网络与软件设置中的自定义 AI API 配置。"
            )
        }
    }

    suspend fun executeApprovedTool(toolName: String, argumentsJson: String): String {
        val args = runCatching { JSONObject(argumentsJson) }.getOrDefault(JSONObject())
        return when (toolName) {
            "launch_app" -> {
                val pkg = args.optString("packageName")
                appLauncher(pkg).fold({ "已启动 $pkg" }, { "启动失败: ${it.message}" })
            }
            "set_refresh_rate" -> {
                val hz = args.optInt("hz", 90)
                gateway.setProp("debug.oculus.refreshRate", hz.toString(), "AI")
                    .fold({ "已将刷新率设为 ${hz}Hz" }, { "设置失败: ${it.message}" })
            }
            "run_adb_command" -> {
                val cmd = args.optString("command")
                gateway.runShell(cmd, "AI").fold({ it.take(500).ifBlank { "执行完成" } }, { "执行失败: ${it.message}" })
            }
            "uninstall_app" -> {
                val pkg = args.optString("packageName")
                gateway.uninstallPackage(pkg).fold({ "已卸载 $pkg: $it" }, { "卸载失败: ${it.message}" })
            }
            "clear_app_data" -> {
                val pkg = args.optString("packageName")
                gateway.clearPackageData(pkg).fold({ "已清除 $pkg 数据" }, { "清除失败: ${it.message}" })
            }
            else -> "未知工具: $toolName"
        }
    }

    private fun handleOfflineDiagnostic(prompt: String, t: DeviceTelemetry): AiChatMessage {
        val lower = prompt.lowercase()
        val reply = when {
            lower.contains("卡顿") || lower.contains("掉帧") || lower.contains("优化") -> {
                buildString {
                    appendLine("【本地实时性能诊断】")
                    appendLine("- 当前温度：${"%.1f".format(t.batteryTempC)}°C（温控状态：${t.thermalStatusLabel}）")
                    appendLine("- 当前 CPU：${t.cpuUsageLabel} @ ${t.cpuFreqMhz}MHz | GPU：${t.gpuUsagePercent?.let { "${it.toInt()}%" } ?: "暂不可用"}")
                    appendLine("- 当前刷新率：${t.currentRefreshRateHz.toInt()}Hz | 内存已用：${t.ramUsedBytes / (1024 * 1024)} MB")
                    if (t.thermalStatusCode >= 2) {
                        appendLine("建议：设备处于发热状态，建议切回 72Hz 并开启中/高档动态 FFR。")
                    } else {
                        appendLine("建议：散热余量充足，可在“游戏画质优化”中尝试均衡模式 (1.15x / 90Hz) 或高清模式 (1.35x / 72Hz)。")
                    }
                    appendLine("\n提示：前往「软件设置 → AI API」填入您的 OpenAI 兼容 API Key 即可解锁完整自然语言控制与工具调用。")
                }
            }
            lower.contains("adb") || lower.contains("命令") -> {
                "常用 Quest ADB 命令参考：\n• 查看当前画质覆写：`getprop | grep debug.oculus`\n• 设置 90Hz：`setprop debug.oculus.refreshRate 90`\n• 恢复默认：`setprop debug.oculus.textureWidth \"\"`\n（配置自定义 AI API Key 后可直接自然语言生成并确认执行）"
            }
            else -> {
                "当前处于离线诊断模式（未配置自定义 AI API Key）。\n实时设备状态：电量 ${t.batteryPercent}% · 温度 ${"%.1f".format(t.batteryTempC)}°C · 刷新率 ${t.currentRefreshRateHz.toInt()}Hz · ADB ${t.adbState}。\n您可以询问“为什么游戏卡顿”或前往「软件设置」配置您的 OpenAI / Ollama 兼容 API。"
            }
        }
        return AiChatMessage(id = UUID.randomUUID().toString(), role = "assistant", content = reply)
    }

    private fun toolSchema(name: String, description: String, props: Map<String, String>): JSONObject {
        val properties = JSONObject()
        val required = JSONArray()
        props.forEach { (k, desc) ->
            properties.put(k, JSONObject().put("type", "string").put("description", desc))
            required.put(k)
        }
        return JSONObject()
            .put("type", "function")
            .put("function", JSONObject()
                .put("name", name)
                .put("description", description)
                .put("parameters", JSONObject()
                    .put("type", "object")
                    .put("properties", properties)
                    .put("required", required)
                )
            )
    }
}
