package com.omniquest.app.overview

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import org.xmlpull.v1.XmlPullParser
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Handles both phases of boot. Never issue a package-wide enable/disable command. */
internal class BootReceivers(context: Context, private val shell: suspend (String) -> String?) {
    private val pm = context.packageManager
    private val originals = context.getSharedPreferences("startup_receivers", Context.MODE_PRIVATE)
    private val user = android.os.Process.myUserHandle().hashCode()

    companion object {
        private val bootActions = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_LOCKED_BOOT_COMPLETED)
        fun bootOnly(actions: Set<String>) = actions.isNotEmpty() && bootActions.containsAll(actions)

        private val mutex = Mutex()
        private val component = Regex("""[a-zA-Z0-9_.]+/[a-zA-Z0-9_.$]+""")
        fun <T> targets(all: List<T>, active: Set<T>, saved: List<T>, allow: Boolean, restore: Boolean): List<T> =
            when {
                restore || allow && saved.isNotEmpty() -> saved
                allow -> all
                else -> all.filter { it in active }
            }

        fun command(user: Int, name: String, state: Int): String {
            require(user >= 0 && component.matches(name))
            val verb = when (state) {
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> "default-state"
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> "enable"
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED -> "disable"
                else -> error("不支持的组件状态")
            }
            return "pm $verb --user $user '$name'"
        }
    }

    fun query(includeDisabled: Boolean, pkg: String? = null): Set<ComponentName> {
        val flags = PackageManager.MATCH_DIRECT_BOOT_AWARE or PackageManager.MATCH_DIRECT_BOOT_UNAWARE or
            (if (includeDisabled) PackageManager.MATCH_DISABLED_COMPONENTS else 0)
        return bootActions.flatMap { action ->
            pm.queryBroadcastReceivers(Intent(action).setPackage(pkg), flags).mapNotNull { result ->
                result.activityInfo?.let { ComponentName(it.packageName, it.name) }
            }
        }.toSet()
    }

    // PackageManager changes the whole receiver, including its other intent filters.
    private fun dedicatedReceivers(pkg: String): Set<ComponentName> {
        val actions = mutableMapOf<ComponentName, MutableSet<String>>()
        val ns = "http://schemas.android.com/apk/res/android"
        pm.getResourcesForApplication(pkg).assets.openXmlResourceParser("AndroidManifest.xml").use { xml ->
            var current: MutableSet<String>? = null
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                when (xml.eventType) {
                    XmlPullParser.START_TAG -> when (xml.name) {
                        "receiver" -> {
                            val raw = xml.getAttributeValue(ns, "name") ?: return emptySet()
                            val name = when {
                                raw.startsWith(".") -> pkg + raw
                                '.' !in raw -> "$pkg.$raw"
                                else -> raw
                            }
                            current = actions.getOrPut(ComponentName(pkg, name)) { mutableSetOf() }
                        }
                        "action" -> current?.add(xml.getAttributeValue(ns, "name").orEmpty())
                    }
                    XmlPullParser.END_TAG -> if (xml.name == "receiver") current = null
                }
            }
        }
        return actions.filterValues(::bootOnly).keys
    }

    private suspend fun write(name: ComponentName, state: Int): Boolean {
        val result = shell(command(user, name.flattenToString(), state)) ?: return false
        return result.contains("new state:") && pm.getComponentEnabledSetting(name) == state
    }

    suspend fun change(
        pkg: String,
        allow: Boolean,
        restore: Boolean = false,
        allowSharedFallback: Boolean = false,
    ): Boolean = mutex.withLock {
        val all = query(true, pkg).filter { it.packageName == pkg }
        val active = query(false, pkg)
        if (all.isEmpty() || (!restore && active.isNotEmpty() == allow)) return@withLock false
        val installed = pm.getPackageInfo(pkg, 0).firstInstallTime
        fun key(name: ComponentName) = "$installed:${name.flattenToString()}"
        val saved = all.filter { originals.contains(key(it)) }
        val targets = targets(all, active, saved, allow, restore)
        if (targets.isEmpty()) return@withLock false
        if (!allowSharedFallback && !dedicatedReceivers(pkg).containsAll(targets)) return@withLock false
        val before = targets.associateWith { pm.getComponentEnabledSetting(it) }
        val changes = before.mapValues { (name, _) ->
            if (allow) originals.getInt(key(name), PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
            else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        withContext(NonCancellable) {
            val touched = mutableListOf<ComponentName>()
            var success = false
            try {
                for ((name, state) in changes) {
                    if (before[name] == state) continue
                    touched += name
                    if (!write(name, state)) return@withContext false
                }
                if (query(false, pkg).isNotEmpty() != allow) return@withContext false
                val editor = originals.edit()
                for ((name, state) in before) {
                    if (allow) editor.remove(key(name)) else editor.putInt(key(name), state)
                }
                success = editor.commit()
                success
            } finally {
                if (!success) touched.asReversed().forEach { name ->
                    runCatching {
                        if (pm.getComponentEnabledSetting(name) == changes[name]) write(name, before.getValue(name))
                    }
                }
            }
        }
    }
}
