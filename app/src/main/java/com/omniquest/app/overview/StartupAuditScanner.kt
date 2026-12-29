package com.omniquest.app.overview

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.omniquest.app.OmniContainer
import com.omniquest.app.omniguard.OmniGuardSafetyGuard
import com.omniquest.app.ui.StartupAppItem
import kotlinx.coroutines.*

enum class StartupAdvice(val label: String) {
    DISABLE("建议禁止自启"), KEEP("建议保持开启"), CORE("系统与核心自启")
}

internal data class StartupAuditReport(val items: List<StartupAppItem>, val available: Boolean) {
    val recommended get() = items.filter { !it.system && !it.receiverMode && it.appEnabled && it.advice == StartupAdvice.DISABLE && !it.isProtected && it.bootAllowed }
}

internal data class StartupDecision(val advice: StartupAdvice, val reason: String, val locked: Boolean = false)

internal data class StartupBatch(val changed: Int, val skipped: Int, val failed: Int) {
    val summary get() = "已核实 $changed 项，跳过 $skipped 项，未确认 $failed 项"
}

internal class StartupAuditScanner(private val context: Context, private val container: OmniContainer) {
    companion object {
        private val communication = Regex("wechat|tencent[.](mm|mobileqq)|messag|telegram|whatsapp|chat|discord|signal|push|微信|通知|通讯|聊天")
        private val sync = Regex("sync|cloud|dropbox|onedrive|cast|streamer|screenstream|airlink|virtualdesktop|remote|同步|云盘|投屏|串流")
        private val tools = Regex("player|video|music|media|filemanager|explorer|download|播放器|影音|音乐|文件|下载")
        private val vpn = Regex("vpn|proxy|clash|v2ray|代理")
        fun classify(
            pkg: String, label: String, self: String, system: Boolean = false,
            protectedReason: String? = null, game: Boolean = false, player: Boolean = false,
            infrequentSideload: Boolean = false, social: Boolean = false
        ): StartupDecision {
            val name = "$pkg $label".lowercase()
            return when {
                system || pkg.startsWith("com.android.") || !OmniGuardSafetyGuard.isValidPackageName(pkg) ||
                    OmniGuardSafetyGuard.isHardProtectedSystemPackage(pkg, self) ->
                    StartupDecision(StartupAdvice.CORE, if (pkg == self) "OmniQuest 自身" else "系统核心", true)
                !protectedReason.isNullOrBlank() -> StartupDecision(StartupAdvice.KEEP, protectedReason, true)
                vpn.containsMatchIn(name) -> StartupDecision(StartupAdvice.KEEP, "VPN / 代理服务", true)
                social || communication.containsMatchIn(name) -> StartupDecision(StartupAdvice.KEEP, "消息与推送可能依赖开机启动")
                sync.containsMatchIn(name) -> StartupDecision(StartupAdvice.KEEP, "同步、投屏或串流服务")
                player || tools.containsMatchIn(name) || pkg == "com.google.android.youtube" -> StartupDecision(StartupAdvice.DISABLE, "影音或文件工具，可按需打开")
                game -> StartupDecision(StartupAdvice.DISABLE, "游戏可在游玩时手动启动")
                infrequentSideload -> StartupDecision(StartupAdvice.DISABLE, "侧载应用，超过 30 天未使用")
                else -> StartupDecision(StartupAdvice.KEEP, "用途未确认，保留现有设置")
            }
        }

        fun deniedPackages(output: String?): Set<String>? {
            val lines = output?.lineSequence()?.map { it.trim() }?.filter { it.isNotEmpty() }?.toList() ?: return null
            if (lines.isEmpty()) return null
            if (lines == listOf("No operations.")) return emptySet()
            return lines.takeIf { it.all { pkg -> pkg == "android" || ('.' in pkg && OmniGuardSafetyGuard.isValidPackageName(pkg)) } }?.toSet()
        }

        suspend fun applyBatch(
            requested: Set<String>, allowed: Set<String>, writeAndVerify: suspend (String) -> Boolean
        ): StartupBatch {
            val targets = requested.intersect(allowed)
            val changed = targets.count { pkg ->
                currentCoroutineContext().ensureActive()
                try { writeAndVerify(pkg) } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
            }
            return StartupBatch(changed, requested.size - targets.size, targets.size - changed)
        }
    }

    private val user get() = android.os.Process.myUserHandle().hashCode()
    private suspend fun shell(command: String): String? = when {
        container.shizuku.status.value.connected -> container.shizuku.runShell(command)
        container.commandGateway.isConnected -> container.commandGateway.runShell(command, source = "STARTUP", localOnly = true)
        else -> null
    }?.getOrNull()

    private val receivers = BootReceivers(context, ::shell)

    private val isPrivileged: Boolean
        get() = container.shizuku.status.value.connected ||
            container.commandGateway.isConnected ||
            container.omniGuard.isPrivilegedConnected

    private suspend fun queryDenied(): Set<String>? {
        if (!isPrivileged || user < 0) return null
        // Quest 3 (Android 14) does not expose the BOOT_COMPLETED AppOp; return null to use BootReceivers cleanly.
        val out = shell("appops query-op --user $user BOOT_COMPLETED ignore") ?: return null
        if (out.contains("Unknown operation", ignoreCase = true)) return null
        return deniedPackages(out)
    }

    suspend fun scan(refreshGuard: Boolean = true): StartupAuditReport = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val guard = container.omniGuard
        val refreshed = !refreshGuard || (guard.isPrivilegedConnected && sample("保护名单") { guard.refreshAndAwait() }.issue == null)
        val ready = refreshed && guard.isPrivilegedConnected && guard.dynamicSnapshot.value.probeSucceeded && guard.refreshIssue.value == null
        val entries = guard.apps.value.associateBy { it.packageName }
        val activeImes = OmniGuardSafetyGuard.detectActiveImePackages(context)
        val enabledA11y = OmniGuardSafetyGuard.detectEnabledA11yPackages(context)
        val vpnPkgs = OmniGuardSafetyGuard.detectStaticVpnPackages(context)
        val denied = queryDenied()
        val declared = receivers.query(true).mapTo(hashSetOf()) { it.packageName }
        val enabled = receivers.query(false).mapTo(hashSetOf()) { it.packageName }
        val vr = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory("com.oculus.intent.category.VR"), 0)
            .mapNotNullTo(mutableSetOf()) { it.activityInfo?.packageName }
        val now = System.currentTimeMillis()
        val history = runCatching {
            context.getSystemService(UsageStatsManager::class.java)?.queryAndAggregateUsageStats(now - 365 * 86400000L, now)
        }.getOrNull().orEmpty()
        val items = pm.getInstalledPackages(PackageManager.GET_PERMISSIONS).mapNotNull { pi ->
            currentCoroutineContext().ensureActive()
            val ai = pi.applicationInfo ?: return@mapNotNull null
            if (pi.requestedPermissions?.contains(android.Manifest.permission.RECEIVE_BOOT_COMPLETED) != true) return@mapNotNull null
            val pkg = pi.packageName
            if (pkg == context.packageName || pkg !in declared) return@mapNotNull null
            val label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(pkg)
            val entry = entries[pkg]
            val protected = when {
                pkg in activeImes -> "当前输入法"
                pkg in enabledA11y -> "已启用无障碍"
                pkg in vpnPkgs -> "VPN / 代理服务"
                entry?.isProtected == true -> entry.protectionReason.label
                entry?.isFrozen == true -> "应用已冻结"
                entry == null && ready -> "保护状态未知"
                else -> null
            }
            val game = pkg in vr || ai.category == ApplicationInfo.CATEGORY_GAME || ai.flags and ApplicationInfo.FLAG_IS_GAME != 0
            val last = history[pkg]?.lastTimeUsed ?: 0L
            val sideload = !game && last in 1L..(now - 30 * 86400000L) &&
                runCatching { pm.getInstallerPackageName(pkg) in setOf(null, "com.android.shell", "com.android.packageinstaller") }.getOrDefault(false)
            val decision = classify(pkg, label, context.packageName,
                ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0,
                protected, game, ai.category == ApplicationInfo.CATEGORY_AUDIO || ai.category == ApplicationInfo.CATEGORY_VIDEO,
                sideload, ai.category == ApplicationInfo.CATEGORY_SOCIAL)
            val system = ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            val manual = if (!system && decision.advice == StartupAdvice.CORE &&
                !OmniGuardSafetyGuard.guardCore(pkg, context.packageName))
                StartupDecision(StartupAdvice.KEEP, protected ?: "第三方应用", protected != null) else decision
            StartupAppItem(pkg, label, pkg in enabled && pkg !in denied.orEmpty(),
                manual.locked, manual.reason, manual.advice, receiverMode = denied == null,
                appEnabled = ai.enabled && ai.flags and ApplicationInfo.FLAG_SUSPENDED == 0,
                system = system)
        }.sortedWith(compareBy<StartupAppItem> { it.advice }.thenBy { it.label.lowercase() })
        StartupAuditReport(items, isPrivileged)
    }

    private suspend fun change(packages: Set<String>, mode: String, recommendationsOnly: Boolean): StartupBatch =
        withContext(Dispatchers.IO) {
            val safe = container.omniGuard.safeThirdPartyApps().mapTo(mutableSetOf()) { it.packageName }
            val before = scan(refreshGuard = false)
            check(before.available) { "自启状态不可核验，未执行" }
            val source = if (recommendationsOnly) before.recommended else before.items
            val candidates = source.filter { !it.system && !it.receiverMode && it.appEnabled && !it.isProtected && it.bootAllowed == (mode == "ignore") }
                .map { it.packageName }.intersect(safe)
            applyBatch(packages, candidates) { pkg ->
                val guard = container.omniGuard
                if (!guard.safeNow(pkg)) return@applyBatch false
                val result = shell("appops set --user $user $pkg BOOT_COMPLETED $mode")
                if (result == null || result.isNotBlank()) return@applyBatch false
                val read = shell("appops get --user $user $pkg BOOT_COMPLETED")?.trim()
                val matched = read != null && (Regex("(?m)^\\s*BOOT_COMPLETED:\\s*$mode(?:;|\\s|$)").containsMatchIn(read) ||
                    (mode == "default" && read == "No operations."))
                matched && queryDenied()?.let { (pkg in it) == (mode == "ignore") } == true
            }
        }

    suspend fun disableRecommended(packages: Set<String>) = change(packages, "ignore", true)
    suspend fun restoreDefaults(packages: Set<String>) = change(packages, "default", false).changed == packages.size
    suspend fun setAllowed(item: StartupAppItem, allow: Boolean, systemPage: Boolean = false): Boolean =
        withContext(Dispatchers.IO) {
            if (!isPrivileged || item.packageName == context.packageName) return@withContext false
            val fresh = scan(false).items.firstOrNull { it.packageName == item.packageName } ?: return@withContext false
            if (!fresh.appEnabled || fresh.bootAllowed == allow ||
                fresh.system != item.system || (fresh.system && !systemPage)) return@withContext false
            val pkg = fresh.packageName
            if (fresh.receiverMode) {
                return@withContext receivers.change(pkg, allow, allowSharedFallback = true)
            }
            if (!OmniGuardSafetyGuard.isValidPackageName(pkg)) return@withContext false
            val mode = if (allow) "allow" else "ignore"
            val out = shell("appops set --user $user $pkg BOOT_COMPLETED $mode")
            if (out == null || out.contains("Unknown operation", ignoreCase = true)) {
                return@withContext receivers.change(pkg, allow, allowSharedFallback = true)
            }
            if (out.isNotBlank()) return@withContext false
            queryDenied()?.let { (pkg !in it) == allow } == true &&
                scan(false).items.any { it.packageName == pkg && it.bootAllowed == allow }
        }
}
