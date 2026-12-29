package com.omniquest.app.keymapper

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.os.Process
import android.net.Uri
import android.provider.Settings
import androidx.annotation.StringRes
import com.omniquest.app.MainActivity
import com.omniquest.app.R
import com.omniquest.app.service.ScreenCastService
import com.omniquest.app.service.SpatialOverlayService
import com.omniquest.app.ui.openToolWindow
import com.omniquest.app.webcast.QuestWebCast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

internal enum class ShortcutGroup(@StringRes val label: Int) {
    PAGE(R.string.omnikey_pages),
    FEATURE(R.string.omnikey_features),
    APP(R.string.omnikey_apps),
    LINK(R.string.omnikey_shortcuts),
    ADVANCED(R.string.omnikey_advanced)
}

internal enum class ShortcutParameter { NONE, TOOL, SETTINGS, PROFILE, INTENT, APP_SHORTCUT }

internal data class ShortcutResult(
    val status: Status,
    val message: String,
    val permission: String? = null
) {
    enum class Status { SUCCESS, NEEDS_PERMISSION, UNAVAILABLE, FAILED }
}

internal class KeyShortcutRegistry(
    private val context: Context,
    private val config: () -> KeyMapperConfig,
    private val switchProfile: (String) -> Unit
) {
    private fun unavailable(message: String) = ShortcutResult(ShortcutResult.Status.UNAVAILABLE, message)

    data class Entry(
        val type: KeyActionType,
        @StringRes val label: Int,
        val group: ShortcutGroup,
        val parameter: ShortcutParameter = ShortcutParameter.NONE,
        val permission: String? = null,
        val icon: Int = android.R.drawable.ic_menu_view,
        val run: (KeyActionSpec) -> ShortcutResult
    )

    private val launcherApps = context.getSystemService(LauncherApps::class.java)

    val entries = listOf(
        Entry(KeyActionType.OPEN_HOME, R.string.omnikey_open_home, ShortcutGroup.PAGE) { openTool("homescreen") },
        Entry(KeyActionType.OPEN_LINK, R.string.omnikey_open_link, ShortcutGroup.PAGE) { openTool("phonecast") },
        Entry(KeyActionType.OPEN_BOOST, R.string.omnikey_open_boost, ShortcutGroup.PAGE) { openTool("qgo") },
        Entry(KeyActionType.OPEN_GUARD, R.string.omnikey_open_guard, ShortcutGroup.PAGE) { openTool("omniguard") },
        Entry(KeyActionType.OPEN_CLEANER, R.string.omnikey_open_cleaner, ShortcutGroup.PAGE) {
            context.startActivity(Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_SCREEN, "cleaner")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            done("已请求打开空间清理")
        },
        Entry(KeyActionType.OPEN_SPACE_LENS, R.string.omnikey_open_space_lens, ShortcutGroup.PAGE) {
            context.startActivity(Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_SCREEN, "spacelens")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            done("已请求打开空间透镜")
        },
        Entry(KeyActionType.OPEN_TOOL, R.string.omnikey_open_tool, ShortcutGroup.PAGE, ShortcutParameter.TOOL) {
            if (it.textOrUrl in tools) openTool(it.textOrUrl) else unavailable("请选择受支持的工具")
        },
        Entry(KeyActionType.OPEN_SETTINGS, R.string.omnikey_open_settings, ShortcutGroup.PAGE, ShortcutParameter.SETTINGS) {
            context.startActivity(Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_SCREEN, "settings")
                .putExtra(MainActivity.EXTRA_SETTINGS_CATEGORY, it.textOrUrl.takeIf(String::isNotBlank))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            done("已请求打开设置")
        },
        Entry(KeyActionType.STOP_CAST, R.string.omnikey_stop_cast, ShortcutGroup.FEATURE) {
            val web = QuestWebCast.state.value
            if (web.running || web.starting) QuestWebCast.stop(context).getOrThrow()
            val stoppedLegacy = context.stopService(Intent(context, ScreenCastService::class.java))
            done(if (web.running || web.starting || stoppedLegacy) "已请求停止投屏" else "当前没有运行中的头显投屏")
        },
        Entry(KeyActionType.START_MONITOR, R.string.omnikey_start_monitor, ShortcutGroup.FEATURE) {
            if (!com.omniquest.app.nav.QuestNavState.isXrHeadset() && !Settings.canDrawOverlays(context)) {
                ShortcutResult(ShortcutResult.Status.NEEDS_PERMISSION, "请授予悬浮窗权限", "overlay")
            } else {
                SpatialOverlayService.request(context, SpatialOverlayService.ACTION_SHOW_HUD)
                done("已请求开启性能监控 HUD")
            }
        },
        Entry(KeyActionType.STOP_MONITOR, R.string.omnikey_stop_monitor, ShortcutGroup.FEATURE) {
            SpatialOverlayService.request(context, SpatialOverlayService.ACTION_HIDE_HUD)
            done("已请求关闭性能监控 HUD")
        },
        Entry(KeyActionType.SWITCH_SCENE, R.string.omnikey_switch_scene, ShortcutGroup.FEATURE, ShortcutParameter.PROFILE) {
            if (config().scenes.none { scene -> scene.id == it.sceneTargetId && scene.enabled }) {
                unavailable("配置不可用，请重新选择配置")
            } else {
                switchProfile(it.sceneTargetId)
                done("已切换配置")
            }
        },
        Entry(KeyActionType.APP_SHORTCUT, R.string.omnikey_app_shortcut, ShortcutGroup.LINK, ShortcutParameter.APP_SHORTCUT,
            permission = "shortcut_host") {
            val launcher = launcherApps
            if (launcher?.hasShortcutHostPermission() != true) {
                ShortcutResult(ShortcutResult.Status.NEEDS_PERMISSION, "本机未向 OmniQuest 提供快捷方式宿主权限", "shortcut_host")
            } else if (!packagePattern.matches(it.targetPackage) || it.shortcutId.isBlank()) {
                unavailable("请选择应用与快捷方式")
            } else {
                launcher.startShortcut(it.targetPackage, it.shortcutId, null, null, Process.myUserHandle())
                done("已请求启动应用快捷方式")
            }
        },
        Entry(KeyActionType.ACTIVITY_INTENT, R.string.omnikey_activity_intent, ShortcutGroup.ADVANCED, ShortcutParameter.INTENT) {
            val intent = buildIntent(it)
            val target = resolve(intent)
            when {
                target == null -> unavailable("目标不可用，请检查应用、Action 和 URI")
                target.permission != null && context.checkSelfPermission(target.permission) != PackageManager.PERMISSION_GRANTED ->
                    ShortcutResult(ShortcutResult.Status.NEEDS_PERMISSION, "需要权限 ${target.permission}", target.permission)
                else -> {
                    context.startActivity(intent.setClassName(target.packageName, target.name))
                    done("已请求打开 ${target.packageName}/${target.name}")
                }
            }
        }
    ).associateBy(Entry::type)

    fun hasShortcutHostPermission(): Boolean =
        runCatching { launcherApps?.hasShortcutHostPermission() == true }.getOrDefault(false)

    fun appShortcuts(packageName: String): Map<String, String> {
        if (!packagePattern.matches(packageName) || !hasShortcutHostPermission()) return emptyMap()
        val query = LauncherApps.ShortcutQuery().setPackage(packageName).setQueryFlags(
            LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED
        )
        return runCatching {
            launcherApps?.getShortcuts(query, Process.myUserHandle()).orEmpty()
                .filter { it.isEnabled }.associate { it.id to (it.shortLabel?.toString() ?: it.id) }
        }.getOrDefault(emptyMap())
    }

    suspend fun execute(spec: KeyActionSpec): ShortcutResult? {
        val entry = entries[spec.actionType] ?: return null
        return withContext(Dispatchers.Main.immediate) {
            try {
                entry.run(spec)
            } catch (e: SecurityException) {
                ShortcutResult(ShortcutResult.Status.NEEDS_PERMISSION, e.message ?: "权限不足", "security")
            } catch (e: android.content.ActivityNotFoundException) {
                unavailable("目标不可用，请重新配置")
            } catch (e: IllegalArgumentException) {
                ShortcutResult(ShortcutResult.Status.FAILED, e.message ?: "参数无效")
            } catch (e: IllegalStateException) {
                ShortcutResult(ShortcutResult.Status.FAILED, e.message ?: "执行失败")
            }
        }
    }

    fun preview(spec: KeyActionSpec): Result<String> = runCatching {
        when (entries[spec.actionType]?.parameter) {
            ShortcutParameter.TOOL -> require(spec.textOrUrl in tools) { "请选择工具" }
            ShortcutParameter.PROFILE -> require(config().scenes.any { it.id == spec.sceneTargetId && it.enabled }) { "请选择启用的配置" }
            ShortcutParameter.INTENT -> {
                val target = requireNotNull(resolve(buildIntent(spec))) { "目标不可用，请检查应用、Action 和 URI" }
                return@runCatching "${target.packageName}/${target.name}" + (target.permission?.let { " · $it" } ?: "")
            }
            else -> Unit
        }
        ""
    }

    private fun resolve(intent: Intent) =
        context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
            ?.takeIf { it.exported || it.packageName == context.packageName }

    private fun buildIntent(spec: KeyActionSpec): Intent {
        val action = spec.intentAction.trim()
        require(action.isNotEmpty()) { "请输入 Intent Action" }
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (spec.targetPackage.isNotBlank()) {
            val pkg = spec.targetPackage.trim()
            require(packagePattern.matches(pkg)) { "包名无效" }
            intent.setPackage(pkg)
        }
        if (spec.textOrUrl.isNotBlank()) {
            val uri = runCatching { java.net.URI(spec.textOrUrl.trim()) }.getOrNull()
            requireNotNull(uri) { "URI 格式无效" }
            require(uri.isAbsolute && uri.scheme != "intent" && uri.scheme != "file") { "请输入公开的绝对 URI" }
            intent.data = Uri.parse(uri.toString())
        }
        if (spec.intentExtras.isNotBlank()) {
            Json.parseToJsonElement(spec.intentExtras).jsonObject.forEach { (key, element) ->
                val value = element.jsonPrimitive
                require(key.isNotBlank() && value.contentOrNull != null) { "仅支持字符串、布尔和数字参数" }
                when {
                    value.isString -> intent.putExtra(key, value.content)
                    value.booleanOrNull != null -> intent.putExtra(key, value.booleanOrNull!!)
                    value.intOrNull != null -> intent.putExtra(key, value.intOrNull!!)
                    value.longOrNull != null -> intent.putExtra(key, value.longOrNull!!)
                    value.doubleOrNull?.isFinite() == true -> intent.putExtra(key, value.doubleOrNull!!)
                    else -> throw IllegalArgumentException("参数 $key 类型无效")
                }
            }
        }
        return intent
    }

    private fun openTool(id: String): ShortcutResult {
        openToolWindow(context, id)
        return done("已请求打开工具")
    }

    private fun done(message: String) = ShortcutResult(ShortcutResult.Status.SUCCESS, message)

    companion object {
        val tools = listOf("controlcenter", "homescreen", "phonecast", "qgo", "keymapper", "appvolume", "omnifiles", "omniguard", "accessibility", "shizuku", "installerx", "appops", "licenses")
        val packagePattern = Regex("[a-zA-Z_][a-zA-Z0-9_]*(\\.[a-zA-Z_][a-zA-Z0-9_]*)+")
    }
}
