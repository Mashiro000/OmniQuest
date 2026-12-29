package com.omniquest.app.cleaner

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.Dispatchers
import android.content.ContextWrapper
import android.os.Bundle
import android.util.Log
import com.omniquest.app.OmniContainer
import com.omniquest.app.ui.cleaner.CleanerSettingsUi
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.File
import java.nio.file.Files

/** Debug-only read-only device inventory and an isolated temporary clean plan. No intent paths. */
class CleanerCheckActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCleanerCheck(application, intent)
        finish()
    }
}

class CleanerCheckReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        runCleanerCheck(context.applicationContext as android.app.Application, intent)
            .invokeOnCompletion { pending.finish() }
    }
}

private fun runCleanerCheck(app: android.app.Application, intent: Intent): kotlinx.coroutines.Job {
    val stress = intent.getBooleanExtra("stress", false)
    val watch = intent.getBooleanExtra("watch", false)
    val container = OmniContainer.get(app)
    return container.appScope.launch(Dispatchers.IO) {
        runCatching {
            if (intent.getBooleanExtra("smartCare", false)) {
                val start = android.os.SystemClock.elapsedRealtime()
                val phases = launch {
                    container.cleaner.state.map { it.scanProgress.phase to it.scanning }.distinctUntilChanged()
                        .collect { Log.i("CleanerCheck", "phase=$it elapsedMs=${android.os.SystemClock.elapsedRealtime() - start}") }
                }
                val report = try { com.omniquest.app.overview.OverviewScanOrchestrator(app, container).scan(
                    files = container.cleaner::scanForOverview,
                    telemetry = {
                        val sample = container.refreshTelemetryOnce(forceFresh = true)
                        if (sample.storageTotalBytes > 0) emptyList() else listOf("存储未知")
                    },
                    background = { container.omniGuard.refreshAndAwait(); emptyList() },
                    onStage = {}
                ) } finally { phases.cancel() }
                val elapsed = android.os.SystemClock.elapsedRealtime() - start
                val safe = com.omniquest.app.overview.SmartCareExecutor.recommended(report.files)
                check(safe.none { it.matchedRuleId in enhancedRules || it.isSystemTrimAction })
                Log.i("CleanerCheck", "SmartCare durationMs=$elapsed filesAvailable=${report.filesAvailable} " +
                    "files=${report.files.scannedFilesCount} safe=${safe.size} gaps=${report.unavailable.size} " +
                    "startup=${report.startup?.available} usage=${report.apps?.usageAvailable} vr=${report.vr != null}")
                return@runCatching
            }
            if (watch) {
                val latest = container.cleaner.state.value
                Log.i("CleanerCheck", "snapshot enhanced=${latest.scanResult.shizukuConnected} scanning=${latest.scanning} files=${latest.scanResult.scannedFilesCount}")
                return@runCatching
            }
            if (stress) {
                check(container.shizuku.probeStorage())
                repeat(150) {
                    check(container.shizuku.runShell("printf ok").getOrThrow() == "ok")
                }
                Log.i("CleanerCheck","PASS 150 shell sessions")
                return@runCatching
            }
            val scanner = CleanerScanEngine(app, container.shizuku, container.cleaner.ruleRepository,
                { emptySet() }, { emptySet() })
            val settings = CleanerSettingsUi()
            val checks = runOverviewChecks(
                files = container.cleaner::scanForOverview,
                telemetry = { check(container.refreshTelemetryOnce().storageTotalBytes > 0L); emptyList() },
                background = { container.omniGuard.refreshAndAwait(); emptyList() },
                onStage = {}
            )
            check(checks.unavailable == checks.files.inaccessibleAreas.distinct())
            val inventory = checks.files
            val packages = appCacheStats(app,container.shizuku,inventory)
            Log.i("CleanerCheck","apps=${packages.rows.size} snapshots=${packages.rows.count { it.snapshot }} stats=${packages.authorized} cacheOnly=${packages.cacheOnly}")
            check(container.omniGuard.memory.value.totalKb > 0)
            Log.i("CleanerCheck","overview memory=ok recommended=${inventory.items.count { it.safety.defaultSelected }}")
            val tree = readTree(android.os.Environment.getExternalStorageDirectory(), container.shizuku)
            Log.i("CleanerCheck","lens dirs=${tree.children.count { it.isDirectory && !it.name.startsWith('.') }} entries=${tree.children.size} partial=${tree.children.count { it.partial }} warning=${tree.warning} bytes=${tree.children.sumOf { it.sizeBytes }}")
            check(inventory.items.none { it.isSystemTrimAction && it.safety.defaultSelected })
            check(inventory.items.distinctBy { it.path }.size == inventory.items.size)
            Log.i("CleanerCheck","read-only files=${inventory.scannedFilesCount} candidates=${inventory.items.size} enhanced=${inventory.shizukuConnected} gaps=${inventory.inaccessibleAreas.size}")
            val sandbox = Files.createTempDirectory(app.cacheDir.toPath(),"clean-test-").toFile().canonicalFile
            try {
                val isolated = object : ContextWrapper(app) {
                    override fun getFilesDir() = File(sandbox,"state")
                }
                val store = CleanerHistoryStore(isolated)
                val root = File(sandbox,"shared")
                val download = File(root,"Scratch").apply { mkdirs() }
                val files = listOf("a.tmp","b.log","c.tmp").map {
                    File(download,it).apply {
                        writeText("test")
                        check(setLastModified(System.currentTimeMillis()-30L*86400000L))
                    }
                }
                val deep = File(root,"Deep/a/b/c/d/e/f/g/h").apply { mkdirs() }
                File(deep,"keep.txt").writeText("123456")
                check(readTree(root,null).children.single { it.name=="Deep" }.sizeBytes == 6L)
                val stamp = files.first()
                Log.i("CleanerCheck", "test timestamp precision deltaMs=${stamp.lastModified() - Files.getLastModifiedTime(stamp.toPath()).toMillis()}")
                val snapshot = scanner.scanAll(settings,emptyList(),root)
                check(snapshot.items.size == 3 && snapshot.items.all { File(it.path) in files })
                files.last().appendText("changed")
                val engine = CleanerExecutionEngine(isolated,container.shizuku,store,{ emptySet() },
                    CleanerStorageAnalyzer(app,container.shizuku))
                val cacheDir = checkNotNull(app.externalCacheDir)
                val local = File.createTempFile("self-cache-", ".tmp", sandbox)
                val cache = File.createTempFile("omni-check-", ".tmp", cacheDir)
                try {
                    local.writeText("private")
                    check(local.setLastModified(System.currentTimeMillis() - 3L * 86400000L))
                    cache.writeText("isolated cache")
                    check(cache.setLastModified(System.currentTimeMillis() - 3L * 86400000L))
                    val positive = scanner.scanAll(settings,emptyList())
                    val own = positive.items.single { it.path == local.path }
                    check(own.safety.defaultSelected && own.matchedRuleId == "omniquest_self_cache")
                    val localResult = engine.executeCleanPlan(listOf(own), positive.itemMetadata, emptyList(), true, 14)
                    check(own.id in localResult.processedIds && !local.exists())
                    store.restoreFromTrash(store.loadTrashEntries().single().id).getOrThrow()
                    check(local.readText() == "private")
                    Log.i("CleanerCheck","PASS isolated private cache restored")
                    val match = positive.items.single { it.path == cache.path }
                    check(match.sizeBytes == cache.length() && match.safety.canClean)
                    Log.i("CleanerCheck","PASS expired cache discovered enhanced=${positive.itemMetadata[match.id]?.requiresShizuku}")
                    check(cache.parentFile == cacheDir && match.path == cache.absolutePath)
                    val preview = CleanupPlanner(engine).plan(listOf(match),positive.itemMetadata,emptyList(),false,14,dryRun=true)
                    check(match.id in preview.processedIds && cache.exists()) { preview.failedSummary.orEmpty() }
                    val removed = engine.executeCleanPlan(listOf(match), positive.itemMetadata, emptyList(),false,14)
                    check(match.id in removed.processedIds && !cache.exists()) { removed.failedSummary.orEmpty() }
                    check(scanner.scanAll(settings,emptyList()).items.none { it.path == cache.path })
                    Log.i("CleanerCheck","PASS isolated external cache removed and rescanned")
                } finally { if (cache.exists()) check(cache.delete()) }
                val stopped = engine.executeCleanPlan(snapshot.items,snapshot.itemMetadata,emptyList(),true,14,root) { true }
                check(stopped.cancelled && stopped.processedIds.isEmpty() && files.all { it.exists() })
                val result = engine.executeCleanPlan(snapshot.items,snapshot.itemMetadata,emptyList(),true,14,root)
                check(result.processedIds.size == 2 && result.freedBytes == 0L && result.skippedCount == 1) {
                    "processed=${result.processedIds.size} skipped=${result.skippedCount} failed=${result.failedCount} reason=${result.failedSummary}"
                }
                check(files.last().readText()=="testchanged")
                val entries = store.loadTrashEntries()
                check(entries.size==2)
                val original = File(entries.first().originalPath)
                original.writeText("replacement")
                check(store.restoreFromTrash(entries.first().id,root).isFailure)
                check(original.readText()=="replacement")
                store.restoreFromTrash(entries.last().id,root).getOrThrow()
                check(File(entries.last().originalPath).readText()=="test")
                check(scanner.scanAll(settings,emptyList(),root).items.isEmpty())
                val expired = File(download,"expired.tmp").apply {
                    writeText("expired")
                    check(setLastModified(System.currentTimeMillis()-30L*86400000L))
                }
                val verify = scanner.scanAll(settings,emptyList(),root)
                check(verify.items.size == 1)
                val permanent = engine.executeCleanPlan(verify.items,verify.itemMetadata,emptyList(),false,14,root)
                check(permanent.processedIds.size == 1 && !expired.exists())
                check(scanner.scanAll(settings,emptyList(),root).items.isEmpty())
                check(File(deep,"keep.txt").readText()=="123456")
                val trace = File(download, "日志 4天.trace").apply {
                    writeText("trace")
                    check(setLastModified(System.currentTimeMillis()-4L*86400000L))
                }
                val active = File(download, "live.partial").apply {
                    writeText("protected")
                    check(setLastModified(System.currentTimeMillis()-30L*86400000L))
                }
                val retained = scanner.scanAll(settings,emptyList(),root).items.single()
                check(retained.path == trace.path && !retained.safety.defaultSelected)
                val short = scanner.scanAll(settings.copy(logRetentionIndex=0),emptyList(),root)
                check(short.items.single().path == trace.path)
                check(active.readText()=="protected")
                val copies = (1..3).map { index ->
                    File(download,"copy-$index.zip").apply {
                        writeBytes(ByteArray(16384).also { if (index == 3) it[8192] = 1 })
                    }
                }
                val groups = CleanerStorageAnalyzer(app,container.shizuku).findDuplicates(copies)
                check(groups.single().copies.map { it.path }.toSet() == copies.take(2).map { it.path }.toSet())
                Log.i("CleanerCheck", "PASS log retention, partial download protection, duplicate content and cancellation")
                store.emptyTrash()
                check(store.loadTrashEntries().isEmpty())
                Log.i("CleanerCheck","PASS isolated multi-category clean, changed-file skip, restore conflict and recovery")
            } finally { sandbox.deleteRecursively() }
        }.onFailure { Log.e("CleanerCheck","FAIL",it) }
    }
}
