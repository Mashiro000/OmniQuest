package com.omniquest.app.keymapper

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

enum class DiscoveredActionKind(val sectionTitle: String, val badge: String) {
    LAUNCH("快速启动", "打开"),
    SHORTCUT("应用快捷方式", "快捷方式"),
    ACTIVITY("应用内页面", "页面"),
    DEEP_LINK("公开链接入口", "链接"),
    CONTROL("应用管理", "控制")
}

data class DiscoveredAppAction(
    val id: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val subtitle: String,
    val kind: DiscoveredActionKind,
    val requiresPrivilegedShell: Boolean = false,
    val spec: KeyActionSpec
)

/**
 * 参考 Xposed Edge 的应用动作自动发现引擎：
 * 结合 PackageManager、LauncherApps 与 Shizuku / 本地 ADB，
 * 自动发现任意已安装应用的启动入口、静态/动态 Shortcuts、公开 Activity、Deep Link 与关闭操作。
 */
internal class AppActionDiscovery(
    private val context: Context,
    private val runPrivileged: suspend (String) -> Result<String>
) {
    private val cache = ConcurrentHashMap<String, List<DiscoveredAppAction>>()
    private val pm: PackageManager = context.packageManager
    private val launcherApps: LauncherApps? = context.getSystemService(LauncherApps::class.java)

    fun invalidate(packageName: String? = null) {
        if (packageName == null) cache.clear() else cache.remove(packageName)
    }

    suspend fun discoverForApp(
        packageName: String,
        appLabel: String,
        privilegedAvailable: Boolean,
        forceRefresh: Boolean = false
    ): List<DiscoveredAppAction> = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            cache[packageName]?.let { return@withContext it }
        }
        val results = mutableListOf<DiscoveredAppAction>()
        val seenKeys = HashSet<String>()

        // 1. 启动应用主入口
        val launchIntent = runCatching { pm.getLaunchIntentForPackage(packageName) }.getOrNull()
        val mainActivityName = launchIntent?.component?.className
        results += DiscoveredAppAction(
            id = "launch:$packageName",
            packageName = packageName,
            appLabel = appLabel,
            title = "打开 $appLabel",
            subtitle = "启动应用主界面",
            kind = DiscoveredActionKind.LAUNCH,
            spec = KeyActionSpec(
                actionType = KeyActionType.LAUNCH_APP,
                targetPackage = packageName,
                targetAppLabel = appLabel
            )
        )
        mainActivityName?.let { seenKeys += "act:$it" }

        // 2. 应用快捷方式（优先 LauncherApps，若无宿主权限则通过 Shizuku / ADB dumpsys shortcut 发现）
        val shortcuts = discoverShortcuts(packageName, appLabel, privilegedAvailable)
        shortcuts.forEach { item ->
            if (seenKeys.add("sc:${item.id}")) results += item
        }

        // 3. 公开 Activity（PackageManager GET_ACTIVITIES，过滤出 exported 且已启用的页面）
        val exportedActivities = discoverExportedActivities(packageName, appLabel, mainActivityName)
        exportedActivities.forEach { item ->
            if (seenKeys.add("act:${item.id}")) results += item
        }

        // 4. 公开 Deep Link / ACTION_VIEW 入口
        val deepLinks = discoverDeepLinks(packageName, appLabel, privilegedAvailable)
        deepLinks.forEach { item ->
            if (seenKeys.add("dl:${item.id}")) results += item
        }

        // 5. 应用控制操作（关闭应用 / 应用详情）
        results += DiscoveredAppAction(
            id = "stop:$packageName",
            packageName = packageName,
            appLabel = appLabel,
            title = "关闭 $appLabel",
            subtitle = "强制停止该应用进程",
            kind = DiscoveredActionKind.CONTROL,
            requiresPrivilegedShell = true,
            spec = KeyActionSpec(
                actionType = KeyActionType.STOP_APP,
                targetPackage = packageName,
                targetAppLabel = appLabel
            )
        )
        results += DiscoveredAppAction(
            id = "details:$packageName",
            packageName = packageName,
            appLabel = appLabel,
            title = "$appLabel 应用信息",
            subtitle = "打开系统应用详情与权限页",
            kind = DiscoveredActionKind.CONTROL,
            spec = KeyActionSpec(
                actionType = KeyActionType.ACTIVITY_INTENT,
                targetPackage = "com.android.settings",
                targetAppLabel = "$appLabel 应用信息",
                intentAction = Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                textOrUrl = "package:$packageName"
            )
        )

        cache[packageName] = results
        results
    }

    private suspend fun discoverShortcuts(
        packageName: String,
        appLabel: String,
        privilegedAvailable: Boolean
    ): List<DiscoveredAppAction> {
        val out = mutableListOf<DiscoveredAppAction>()
        val hasHost = runCatching { launcherApps?.hasShortcutHostPermission() == true }.getOrDefault(false)
        if (hasHost) {
            val query = LauncherApps.ShortcutQuery()
                .setPackage(packageName)
                .setQueryFlags(
                    LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED
                )
            val list = runCatching { launcherApps?.getShortcuts(query, Process.myUserHandle()).orEmpty() }.getOrDefault(emptyList())
            list.filter { it.isEnabled }.forEach { info ->
                val label = info.shortLabel?.toString()?.takeIf { it.isNotBlank() }
                    ?: info.longLabel?.toString()?.takeIf { it.isNotBlank() }
                    ?: info.id
                val intent = info.intent
                out += DiscoveredAppAction(
                    id = info.id,
                    packageName = packageName,
                    appLabel = appLabel,
                    title = label,
                    subtitle = if (info.isDynamic) "动态快捷方式" else "静态快捷方式",
                    kind = DiscoveredActionKind.SHORTCUT,
                    spec = KeyActionSpec(
                        actionType = KeyActionType.APP_SHORTCUT,
                        targetPackage = packageName,
                        targetAppLabel = "$appLabel · $label",
                        shortcutId = info.id,
                        intentAction = intent?.action.orEmpty(),
                        textOrUrl = intent?.dataString.orEmpty()
                    )
                )
            }
            if (out.isNotEmpty()) return out
        }

        // Quest 上默认桌面为 vrshell，普通应用无 ShortcutHostPermission；
        // 利用 Shizuku / 本地 ADB 解析 dumpsys shortcut 获取真实静态与动态快捷方式。
        if (!privilegedAvailable) return out
        val dump = runPrivileged("dumpsys shortcut --packages $packageName").getOrNull() ?: return out
        return parseDumpsysShortcuts(dump, packageName, appLabel)
    }

    private fun discoverExportedActivities(
        packageName: String,
        appLabel: String,
        mainActivityName: String?
    ): List<DiscoveredAppAction> {
        val pkgInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_ACTIVITIES.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, PackageManager.GET_ACTIVITIES)
            }
        }.getOrNull() ?: return emptyList()

        val activities = pkgInfo.activities ?: return emptyList()
        val seen = HashSet<String>()
        return activities.mapNotNull { info ->
            if (!info.exported || !info.enabled) return@mapNotNull null
            if (info.name == mainActivityName) return@mapNotNull null
            if (!seen.add(info.name)) return@mapNotNull null
            val rawLabel = runCatching { info.loadLabel(pm)?.toString()?.trim() }.getOrNull().orEmpty()
            val simpleName = info.name.substringAfterLast('.').removeSuffix("Activity")
            val title = if (rawLabel.isNotBlank() && rawLabel != appLabel) rawLabel else simpleName.ifBlank { info.name.substringAfterLast('.') }
            val needsShell = !info.permission.isNullOrBlank()
            DiscoveredAppAction(
                id = info.name,
                packageName = packageName,
                appLabel = appLabel,
                title = title,
                subtitle = info.name.substringAfterLast('.'),
                kind = DiscoveredActionKind.ACTIVITY,
                requiresPrivilegedShell = needsShell,
                spec = KeyActionSpec(
                    actionType = KeyActionType.LAUNCH_ACTIVITY,
                    targetPackage = packageName,
                    targetAppLabel = "$appLabel · $title",
                    textOrUrl = info.name
                )
            )
        }.take(40)
    }

    private suspend fun discoverDeepLinks(
        packageName: String,
        appLabel: String,
        privilegedAvailable: Boolean
    ): List<DiscoveredAppAction> {
        if (!privilegedAvailable) return emptyList()
        val dump = runPrivileged("dumpsys package $packageName").getOrNull() ?: return emptyList()
        val schemes = parseSchemesFromDumpsysPackage(dump, packageName)
        return schemes.take(12).map { uriStr ->
            DiscoveredAppAction(
                id = uriStr,
                packageName = packageName,
                appLabel = appLabel,
                title = "打开 $uriStr",
                subtitle = "公开 Deep Link 入口",
                kind = DiscoveredActionKind.DEEP_LINK,
                spec = KeyActionSpec(
                    actionType = KeyActionType.ACTIVITY_INTENT,
                    targetPackage = packageName,
                    targetAppLabel = "$appLabel · $uriStr",
                    intentAction = Intent.ACTION_VIEW,
                    textOrUrl = uriStr
                )
            )
        }
    }

    companion object {
        private val shortcutStartRegex = Regex("""ShortcutInfo\s*\{id=([^,\s]+)""")
        private val shortLabelRegex = Regex("""shortLabel=([^,\}]+)""")
        private val longLabelRegex = Regex("""longLabel=([^,\}]+)""")
        private val intentActRegex = Regex("""act=([^\s\}]+)""")
        private val intentDatRegex = Regex("""dat=([^\s\}]+)""")
        private val intentCmpRegex = Regex("""cmp=([^\s\}]+)""")
        private val schemeRegex = Regex("""Scheme:\s*"([^"]+)"""")
        private val authorityRegex = Regex("""Authority:\s*"([^"]+)"""")

        internal fun parseDumpsysShortcuts(
            dump: String,
            packageName: String,
            appLabel: String
        ): List<DiscoveredAppAction> {
            val out = mutableListOf<DiscoveredAppAction>()
            val seen = HashSet<String>()
            val lines = dump.lineSequence().toList()
            var i = 0
            while (i < lines.size) {
                val line = lines[i]
                val idMatch = shortcutStartRegex.find(line)
                if (idMatch != null) {
                    val sb = StringBuilder(line)
                    var j = i + 1
                    while (j < lines.size && !lines[j].contains("ShortcutInfo {") && j - i < 12) {
                        sb.append(' ').append(lines[j].trim())
                        j++
                    }
                    val block = sb.toString()
                    val id = idMatch.groupValues[1].trim()
                    if (id.isNotBlank() && seen.add(id) && !block.contains("disabledReason=") || block.contains("disabledReason=0")) {
                        val shortLabel = shortLabelRegex.find(block)?.groupValues?.get(1)?.trim()
                            ?.takeIf { it != "null" && it.isNotBlank() }
                        val longLabel = longLabelRegex.find(block)?.groupValues?.get(1)?.trim()
                            ?.takeIf { it != "null" && it.isNotBlank() }
                        val label = shortLabel ?: longLabel ?: id
                        val act = intentActRegex.find(block)?.groupValues?.get(1)?.trim().orEmpty()
                        val dat = intentDatRegex.find(block)?.groupValues?.get(1)?.trim().orEmpty()
                        val cmp = intentCmpRegex.find(block)?.groupValues?.get(1)?.trim().orEmpty()
                        val isDynamic = block.contains("Dyn") || block.contains("Dynamic")
                        val spec = when {
                            cmp.contains('/') -> {
                                val cls = cmp.substringAfter('/')
                                val fullCls = if (cls.startsWith(".")) "$packageName$cls" else cls
                                KeyActionSpec(
                                    actionType = KeyActionType.LAUNCH_ACTIVITY,
                                    targetPackage = packageName,
                                    targetAppLabel = "$appLabel · $label",
                                    textOrUrl = fullCls,
                                    intentAction = act,
                                    shortcutId = id
                                )
                            }
                            dat.isNotBlank() && runCatching { java.net.URI(dat).scheme != null }.getOrDefault(false) -> {
                                KeyActionSpec(
                                    actionType = KeyActionType.ACTIVITY_INTENT,
                                    targetPackage = packageName,
                                    targetAppLabel = "$appLabel · $label",
                                    intentAction = act.ifBlank { Intent.ACTION_VIEW },
                                    textOrUrl = dat,
                                    shortcutId = id
                                )
                            }
                            else -> {
                                KeyActionSpec(
                                    actionType = KeyActionType.APP_SHORTCUT,
                                    targetPackage = packageName,
                                    targetAppLabel = "$appLabel · $label",
                                    shortcutId = id,
                                    intentAction = act,
                                    textOrUrl = dat
                                )
                            }
                        }
                        out += DiscoveredAppAction(
                            id = id,
                            packageName = packageName,
                            appLabel = appLabel,
                            title = label,
                            subtitle = if (isDynamic) "动态快捷方式" else "静态快捷方式",
                            kind = DiscoveredActionKind.SHORTCUT,
                            requiresPrivilegedShell = spec.actionType == KeyActionType.APP_SHORTCUT,
                            spec = spec
                        )
                    }
                    i = j
                } else {
                    i++
                }
            }
            return out
        }

        internal fun parseSchemesFromDumpsysPackage(dump: String, packageName: String): List<String> {
            val out = LinkedHashSet<String>()
            var inSchemes = false
            var currentScheme: String? = null
            for (raw in dump.lineSequence()) {
                val line = raw.trim()
                if (line.startsWith("Schemes:")) {
                    inSchemes = true
                    continue
                }
                if (inSchemes && (line.startsWith("Non-Data Actions:") || line.startsWith("Receiver Resolver") || line.startsWith("Service Resolver"))) {
                    break
                }
                if (!inSchemes) continue
                val sm = schemeRegex.find(line)
                if (sm != null) {
                    val s = sm.groupValues[1]
                    if (s !in setOf("http", "https", "content", "file", "package", "android-app")) {
                        currentScheme = s
                        out += "$s://"
                    } else {
                        currentScheme = null
                    }
                    continue
                }
                val am = authorityRegex.find(line)
                if (am != null && currentScheme != null) {
                    val host = am.groupValues[1].substringBefore(':')
                    if (host.isNotBlank() && !host.contains("*")) {
                        out.remove("$currentScheme://")
                        out += "$currentScheme://$host"
                    }
                }
            }
            return out.toList()
        }
    }
}
