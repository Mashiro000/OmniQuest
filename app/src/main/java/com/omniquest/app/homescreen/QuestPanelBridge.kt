package com.omniquest.app.homescreen

import android.app.ActivityManager.RunningTaskInfo
import android.content.ComponentName
import android.os.IBinder
import android.os.SystemClock
import androidx.compose.ui.graphics.asImageBitmap
import com.omniquest.app.shizuku.ShizukuController
import org.json.JSONObject
import rikka.shizuku.ShizukuBinderWrapper

/** One connection per control center. Reads and closes can run independently. */
internal class QuestPanelBridge(private val shizuku: ShizukuController, private val self: Int) {
    private val api by lazy { Class.forName("android.app.IActivityTaskManager") }
    private val service by lazy {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java).invoke(null, "activity_task") as IBinder
        Class.forName("android.app.IActivityTaskManager\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, ShizukuBinderWrapper(binder))
    }
    private val getTasks by lazy {
        api.getMethod("getTasks", Integer.TYPE, java.lang.Boolean.TYPE, java.lang.Boolean.TYPE, Integer.TYPE)
    }
    private val removeTask by lazy { api.getMethod("removeTask", Integer.TYPE) }
    private var hosts = emptySet<String>()
    private var signature = emptySet<String>()
    private var nextCheck = 0L

    private fun tasks(): List<RunningTaskInfo> =
        (getTasks.invoke(service, 128, false, false, -1) as List<*>)
            .filterIsInstance<RunningTaskInfo>().filter { it.taskId != self && it.baseActivity != null }

    private fun RunningTaskInfo.key() = "$taskId:${baseActivity!!.flattenToString()}"

    fun close(key: String): Boolean {
        val task = tasks().firstOrNull { it.key() == key } ?: return true
        return removeTask.invoke(service, task.taskId) == true
    }

    // Task order changes with focus. Only re-read Horizon's host map on membership changes
    // or periodic reconciliation, including delayed panel creation after an activity starts.
    suspend fun windows(force: Boolean): List<Pair<String, ComponentName>> {
        val tasks = tasks()
        val current = tasks.mapTo(mutableSetOf()) { it.key() }
        val now = SystemClock.elapsedRealtime()
        if (force || current != signature || now >= nextCheck) {
            val dump = shizuku.runShell(
                """dumpsys activity service com.oculus.vrshell/.ShellService | grep '"controlBars":'"""
            ).getOrThrow()
            val bars = JSONObject(dump.trim()).getJSONArray("controlBars")
            hosts = (0 until bars.length()).mapTo(mutableSetOf()) {
                bars.getJSONObject(it).optString("hostComponentName")
            }
            nextCheck = now + if (current != signature) 900 else 5000
            signature = current
        }
        return tasks.mapNotNull {
            val base = it.baseActivity ?: return@mapNotNull null
            if (base.flattenToString() !in hosts || base.packageName == "com.oculus.vrshell" ||
                base.packageName == "com.oculus.systemux") null else it.key() to base
        }
    }

    fun preview(key: String) =
        PanelShell.snapshot(api, service, key.substringBefore(':').toInt())?.asImageBitmap()
}
