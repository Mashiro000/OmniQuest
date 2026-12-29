package com.omniquest.app.accessibility

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * 无障碍管理器配置持久化（SharedPreferences）。
 */
internal class AccessibilityStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): AccessibilityManagerConfig {
        val rulesJson = prefs.getString(KEY_LOCAL_DISABLE_RULES, "{}").orEmpty()
        val appRules = parseAppRules(rulesJson)
        return AccessibilityManagerConfig(
            lockedServices = ComponentIdHelper.parseColonList(prefs.getString(KEY_LOCKED, "")),
            pinnedServices = ComponentIdHelper.parseColonList(prefs.getString(KEY_PINNED, "")),
            favoriteServices = ComponentIdHelper.parseColonList(prefs.getString(KEY_FAVORITES, "")),
            userAppsOnly = prefs.getBoolean(KEY_USER_ONLY, false),
            compactList = prefs.getBoolean(KEY_COMPACT_LIST, false),
            bootAutoStart = prefs.getBoolean(KEY_BOOT_AUTO_START, true),
            showToast = prefs.getBoolean(KEY_SHOW_TOAST, true),
            delayKeepAlive = prefs.getBoolean(KEY_DELAY_KEEP_ALIVE, false),
            manualCloseKeepAlive = prefs.getBoolean(KEY_MANUAL_CLOSE_KEEP_ALIVE, false),
            crashCheckEnabled = prefs.getBoolean(KEY_CRASH_CHECK, false),
            unlockCrashCheck = prefs.getBoolean(KEY_UNLOCK_CRASH_CHECK, false),
            periodicCheckEnabled = prefs.getBoolean(KEY_PERIODIC_CHECK, false),
            periodicIntervalMinutes = prefs.getInt(KEY_PERIODIC_INTERVAL, 10).coerceIn(1, 240),
            periodicWakeIdle = prefs.getBoolean(KEY_PERIODIC_WAKE_IDLE, true),
            ignoreSystemCrashTrigger = prefs.getBoolean(KEY_IGNORE_SYSTEM_CRASH, true),
            forceStopOnFix = prefs.getBoolean(KEY_FORCE_STOP_FIX, false),
            forceStopExcludedServices = ComponentIdHelper.parseColonList(prefs.getString(KEY_FORCE_STOP_EXCLUDED, "")),
            localDisableGlobalEnabled = prefs.getBoolean(KEY_LOCAL_DISABLE_GLOBAL, false),
            localDisableServices = ComponentIdHelper.parseColonList(prefs.getString(KEY_LOCAL_DISABLE_SERVICES, "")),
            localDisableAppRules = appRules,
            notifyTitle = prefs.getString(KEY_NOTIFY_TITLE, "OmniQuest 无障碍守护").orEmpty()
                .ifBlank { "OmniQuest 无障碍守护" },
            notifyText = prefs.getString(KEY_NOTIFY_TEXT, "正在守护已锁定的无障碍服务").orEmpty()
                .ifBlank { "正在守护已锁定的无障碍服务" },
            windowCompatibility = prefs.getBoolean("window_compatibility", false),
            gestureSnapshot = ComponentIdHelper.parseColonList(prefs.getString("gesture_snapshot", "")),
            oneKeyPaused = prefs.getBoolean(KEY_ONE_KEY_PAUSED, false),
            oneKeySnapshot = ComponentIdHelper.parseColonList(prefs.getString(KEY_ONE_KEY_SNAPSHOT, "")).toList()
        )
    }

    fun save(config: AccessibilityManagerConfig) {
        prefs.edit()
            .putString(KEY_LOCKED, ComponentIdHelper.joinColonList(config.lockedServices))
            .putString(KEY_PINNED, ComponentIdHelper.joinColonList(config.pinnedServices))
            .putString(KEY_FAVORITES, ComponentIdHelper.joinColonList(config.favoriteServices))
            .putBoolean(KEY_USER_ONLY, config.userAppsOnly)
            .putBoolean(KEY_COMPACT_LIST, config.compactList)
            .putBoolean(KEY_BOOT_AUTO_START, config.bootAutoStart)
            .putBoolean(KEY_SHOW_TOAST, config.showToast)
            .putBoolean(KEY_DELAY_KEEP_ALIVE, config.delayKeepAlive)
            .putBoolean(KEY_MANUAL_CLOSE_KEEP_ALIVE, config.manualCloseKeepAlive)
            .putBoolean(KEY_CRASH_CHECK, config.crashCheckEnabled)
            .putBoolean(KEY_UNLOCK_CRASH_CHECK, config.unlockCrashCheck)
            .putBoolean(KEY_PERIODIC_CHECK, config.periodicCheckEnabled)
            .putInt(KEY_PERIODIC_INTERVAL, config.periodicIntervalMinutes.coerceIn(1, 240))
            .putBoolean(KEY_PERIODIC_WAKE_IDLE, config.periodicWakeIdle)
            .putBoolean(KEY_IGNORE_SYSTEM_CRASH, config.ignoreSystemCrashTrigger)
            .putBoolean(KEY_FORCE_STOP_FIX, config.forceStopOnFix)
            .putString(KEY_FORCE_STOP_EXCLUDED, ComponentIdHelper.joinColonList(config.forceStopExcludedServices))
            .putBoolean(KEY_LOCAL_DISABLE_GLOBAL, config.localDisableGlobalEnabled)
            .putString(KEY_LOCAL_DISABLE_SERVICES, ComponentIdHelper.joinColonList(config.localDisableServices))
            .putString(KEY_LOCAL_DISABLE_RULES, encodeAppRules(config.localDisableAppRules))
            .putString(KEY_NOTIFY_TITLE, config.notifyTitle)
            .putString(KEY_NOTIFY_TEXT, config.notifyText)
            .putBoolean("window_compatibility", config.windowCompatibility)
            .putString("gesture_snapshot", ComponentIdHelper.joinColonList(config.gestureSnapshot))
            .putBoolean(KEY_ONE_KEY_PAUSED, config.oneKeyPaused)
            .putString(KEY_ONE_KEY_SNAPSHOT, ComponentIdHelper.joinColonList(config.oneKeySnapshot))
            .apply()
    }

    private fun parseAppRules(raw: String): Map<String, Set<String>> {
        val result = LinkedHashMap<String, Set<String>>()
        runCatching {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val serviceId = ComponentIdHelper.normalize(keys.next())
                if (serviceId.isBlank()) continue
                val arr = obj.optJSONArray(serviceId) ?: continue
                val pkgs = LinkedHashSet<String>()
                for (i in 0 until arr.length()) {
                    val pkg = arr.optString(i).trim()
                    if (pkg.isNotBlank()) pkgs.add(pkg)
                }
                if (pkgs.isNotEmpty()) {
                    result[serviceId] = pkgs
                }
            }
        }
        return result
    }

    private fun encodeAppRules(rules: Map<String, Set<String>>): String {
        val obj = JSONObject()
        rules.forEach { (serviceId, pkgs) ->
            val norm = ComponentIdHelper.normalize(serviceId)
            if (norm.isNotBlank() && pkgs.isNotEmpty()) {
                val arr = JSONArray()
                pkgs.filter { it.isNotBlank() }.distinct().sorted().forEach { arr.put(it) }
                obj.put(norm, arr)
            }
        }
        return obj.toString()
    }

    companion object {
        const val PREFS_NAME = "omniquest_accessibility_manager"
        const val KEY_GESTURE_BAR_WARNING_ACK = "gesture_bar_warning_acknowledged"
        private const val KEY_LOCKED = "locked_services"
        private const val KEY_PINNED = "pinned_services"
        private const val KEY_FAVORITES = "favorite_services"
        private const val KEY_USER_ONLY = "user_apps_only"
        private const val KEY_COMPACT_LIST = "compact_list"
        private const val KEY_BOOT_AUTO_START = "boot_auto_start"
        private const val KEY_SHOW_TOAST = "show_toast"
        private const val KEY_DELAY_KEEP_ALIVE = "delay_keep_alive"
        private const val KEY_MANUAL_CLOSE_KEEP_ALIVE = "manual_close_keep_alive"
        private const val KEY_CRASH_CHECK = "crash_check_enabled"
        private const val KEY_UNLOCK_CRASH_CHECK = "unlock_crash_check"
        private const val KEY_PERIODIC_CHECK = "periodic_check_enabled"
        private const val KEY_PERIODIC_INTERVAL = "periodic_interval_minutes"
        private const val KEY_PERIODIC_WAKE_IDLE = "periodic_wake_idle"
        private const val KEY_IGNORE_SYSTEM_CRASH = "ignore_system_crash_trigger"
        private const val KEY_FORCE_STOP_FIX = "force_stop_on_fix"
        private const val KEY_FORCE_STOP_EXCLUDED = "force_stop_excluded"
        private const val KEY_LOCAL_DISABLE_GLOBAL = "local_disable_global"
        private const val KEY_LOCAL_DISABLE_SERVICES = "local_disable_services"
        private const val KEY_LOCAL_DISABLE_RULES = "local_disable_rules_json"
        private const val KEY_NOTIFY_TITLE = "notify_title"
        private const val KEY_NOTIFY_TEXT = "notify_text"
        private const val KEY_ONE_KEY_PAUSED = "one_key_paused"
        private const val KEY_ONE_KEY_SNAPSHOT = "one_key_snapshot"
    }
}
