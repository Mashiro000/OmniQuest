package com.omniquest.app.homescreen

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.util.Log
import androidx.annotation.MainThread
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Shared by all Home windows in this app process. */
internal object HomeAppCatalog {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshes = Channel<Unit>(Channel.CONFLATED)
    private val snapshot = MutableStateFlow<List<LaunchableApp>?>(null)
    val apps = snapshot.asStateFlow()
    private val toolSnapshot = MutableStateFlow<List<LaunchableApp>>(emptyList())
    val tools = toolSnapshot.asStateFlow()
    @Volatile private var fullCatalogRequested = false
    private var started = false

    @MainThread
    fun start(context: Context, toolsOnly: Boolean = false) {
        if (!toolsOnly && !fullCatalogRequested) {
            fullCatalogRequested = true
            if (started) refresh()
        }
        if (started) return
        started = true
        val app = context.applicationContext
        val changes = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_PACKAGE_REMOVED &&
                    intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                refresh()
            }
        }
        val packageChanges = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(app, changes, packageChanges, ContextCompat.RECEIVER_NOT_EXPORTED)
        ContextCompat.registerReceiver(app, changes, IntentFilter(Intent.ACTION_LOCALE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED)

        scope.launch {
            for (request in refreshes) {
                val startTime = SystemClock.elapsedRealtime()
                // A partial result must never satisfy a launcher or spatial catalog request.
                val full = fullCatalogRequested
                try {
                    val entries = loadInstalledAppsFast(app, toolsOnly = !full)
                    if (full) snapshot.value = entries
                    toolSnapshot.value = entries.filter { it.isExternalTool }
                    Log.d("QuestHomeCatalog", "Loaded ${entries.size} apps in ${SystemClock.elapsedRealtime() - startTime} ms")
                } catch (error: RuntimeException) {
                    Log.w("QuestHomeCatalog", "Unable to refresh application list", error)
                    if (full && snapshot.value == null) snapshot.value = emptyList()
                }
            }
        }
        refresh()
    }

    fun refresh() {
        refreshes.trySend(Unit)
    }
}
