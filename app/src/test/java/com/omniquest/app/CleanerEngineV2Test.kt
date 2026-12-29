package com.omniquest.app

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import com.omniquest.app.cleaner.CleanerExecutionEngine
import com.omniquest.app.cleaner.CleanerHistoryStore
import com.omniquest.app.cleaner.CleanerRuleRepository
import com.omniquest.app.cleaner.CleanerSafetyEngine
import com.omniquest.app.cleaner.CleanerScanEngine
import com.omniquest.app.cleaner.CleanerStorageAnalyzer
import com.omniquest.app.cleaner.CleanupPlanner
import com.omniquest.app.cleaner.FileKind
import com.omniquest.app.cleaner.CleanerUnifiedScanResult
import com.omniquest.app.cleaner.ReasonCode
import com.omniquest.app.cleaner.Verdict
import com.omniquest.app.cleaner.formatScanBytes
import com.omniquest.app.cleaner.initialSelection
import com.omniquest.app.cleaner.matchesFile
import com.omniquest.app.cleaner.parseShizukuStatRecord
import com.omniquest.app.cleaner.parseShizukuStatStream
import com.omniquest.app.shizuku.ShizukuController
import com.omniquest.app.cleaner.zeroResultExplanation
import com.omniquest.app.ui.cleaner.CleanerSettingsUi
import com.omniquest.app.ui.cleaner.SafetyLevel
import com.omniquest.app.ui.cleaner.UnifiedJunkCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.io.File
import java.io.StringReader
import java.nio.file.Files

/**
 * v2 清理引擎验收测试：所有场景都在临时 sdcard 根目录里用真实文件 + mtime 复现。
 * 不依赖设备，不依赖 Shizuku（Shizuku 只测 NUL stat 解析器）。
 */
class CleanerEngineV2Test {
    private lateinit var root: File
    private lateinit var filesDir: File
    private lateinit var context: Context

    @Before
    fun setUp() {
        root = Files.createTempDirectory("cleanerv2-root").toFile().canonicalFile
        filesDir = Files.createTempDirectory("cleanerv2-files").toFile().canonicalFile
        context = fakeContext()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
        filesDir.deleteRecursively()
    }

    // ---------- helpers ----------

    private fun put(relative: String, size: Int = 100, ageMs: Long = 3 * 86_400_000L): File {
        val file = File(root, relative)
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(size))
        file.setLastModified(System.currentTimeMillis() - ageMs)
        return file
    }

    private fun scanner(): CleanerScanEngine = CleanerScanEngine(
        context = context,
        shizuku = null,
        ruleRepository = CleanerRuleRepository(context, OkHttpClient()),
        activePaths = { emptySet() },
        completedTransfers = { emptySet() }
    )

    private fun scan(
        settings: CleanerSettingsUi = CleanerSettingsUi(),
        rootDir: File = root
    ): CleanerUnifiedScanResult = runBlocking {
        scanner().scanAll(settings, emptyList(), rootDir)
    }

    private fun bucket(result: CleanerUnifiedScanResult, suffix: String) =
        result.classificationAggregate.buckets.firstOrNull { b ->
            b.samplePaths.any { it.endsWith(suffix) }
        }

    // ---------- 1. cache age + retention policy ----------

    @Test
    fun v2_standardCacheUsesTenMinuteGuardAndDefaultRetentionIsZero() {
        put("Android/data/com.installed.app/cache/fresh.bin", 4096, 5 * 60_000L)
        put("Android/data/com.installed.app/cache/two_hours.bin", 4096, 2 * 3_600_000L)
        put("Android/data/com.installed.app/cache/three_days.bin", 4096, 3 * 86_400_000L)

        val result = scan()
        assertNull(result.items.firstOrNull { it.path.endsWith("fresh.bin") })
        assertEquals(Verdict.PROTECTED, bucket(result, "fresh.bin")?.verdict)
        assertEquals(ReasonCode.RECENT_WRITE_GUARD, bucket(result, "fresh.bin")?.reasonCode)

        val twoHours = result.items.firstOrNull { it.path.endsWith("two_hours.bin") }
        assertNotNull(twoHours)
        assertEquals(SafetyLevel.SAFE_GREEN, twoHours?.safety)
        assertEquals("app_ext_cache", twoHours?.matchedRuleId)
        assertEquals(Verdict.RECOMMEND, bucket(result, "two_hours.bin")?.verdict)
        assertEquals(Verdict.RECOMMEND, bucket(result, "three_days.bin")?.verdict)

        val conservative = scan(CleanerSettingsUi(cacheRetentionHours = 24))
        val retained = conservative.items.firstOrNull { it.path.endsWith("two_hours.bin") }
        assertNotNull(retained)
        assertEquals(SafetyLevel.REVIEW_YELLOW, retained?.safety)
        assertEquals(Verdict.REVIEW, bucket(conservative, "two_hours.bin")?.verdict)
        assertEquals(ReasonCode.WITHIN_RETENTION, bucket(conservative, "two_hours.bin")?.reasonCode)
        assertEquals(
            SafetyLevel.SAFE_GREEN,
            conservative.items.firstOrNull { it.path.endsWith("three_days.bin") }?.safety
        )
    }

    // ---------- 2. thumbnail rule ----------

    @Test
    fun v2_thumbnailRuleOnlyHitsThumbnailDirectory() {
        put("DCIM/.thumbnails/123456.jpg", 800, 3 * 86_400_000L)
        put("DCIM/.thumbnails/.thumbdata4--1234567890", 900, 3 * 86_400_000L)
        put("DCIM/.thumbnails/notnumeric.jpg", 700, 3 * 86_400_000L)
        put("DCIM/Camera/IMG_0001.jpg", 700, 3 * 86_400_000L)
        put("DCIM/photo_original.jpg", 700, 3 * 86_400_000L)

        val result = scan()
        val thumbs = result.items.filter { it.matchedRuleId == "thumb_media_store" }
        assertEquals(2, thumbs.size)
        assertTrue(thumbs.all { it.safety == SafetyLevel.REVIEW_YELLOW })
        assertNull(result.items.firstOrNull { it.path.endsWith("IMG_0001.jpg") })
        assertNull(result.items.firstOrNull { it.path.endsWith("notnumeric.jpg") })
        assertEquals(Verdict.PROTECTED, bucket(result, "IMG_0001.jpg")?.verdict)
        assertEquals(Verdict.PROTECTED, bucket(result, "photo_original.jpg")?.verdict)
        assertEquals(Verdict.PROTECTED, bucket(result, "notnumeric.jpg")?.verdict)
    }

    // ---------- 3. OS junk size limit ----------

    @Test
    fun v2_osJunkHonorsSizeLimit() {
        put(".DS_Store", 100, 2 * 3_600_000L)
        put("._foo", 4096, 2 * 3_600_000L)
        put("._foo2", 2 * 1024 * 1024, 2 * 3_600_000L)

        val result = scan()
        val ds = result.items.firstOrNull { it.path.endsWith(".DS_Store") }
        assertNotNull(ds)
        assertEquals(SafetyLevel.SAFE_GREEN, ds?.safety)
        assertEquals("sys_os_junk", ds?.matchedRuleId)

        val foo = result.items.firstOrNull { it.path.endsWith("/._foo") }
        assertNotNull(foo)
        assertEquals("sys_os_junk", foo?.matchedRuleId)

        val big = result.items.firstOrNull { it.path.endsWith("._foo2") }
        // Oversized AppleDouble lookalikes must never enter a cleanup selection.
        assertNull(big)
        assertTrue(result.classificationAggregate.buckets.any {
            it.verdict == Verdict.ANALYZE_ONLY && it.reasonCode == ReasonCode.NO_SPECIFIC_RULE &&
                it.bytes == 2L * 1024 * 1024
        })
    }

    // ---------- 4. Unreal Saved logs vs SaveGames ----------

    @Test
    fun v2_unrealLogsAreRecommendedButSaveGamesStayProtected() {
        val logPath = "Android/data/com.installed.app/files/UE4Game/MyGame/Content/Saved/Logs/x.log"
        put(logPath, 1000, 8 * 86_400_000L)
        put("Android/data/com.installed.app/files/UE4Game/MyGame/Content/Saved/SaveGames/x.sav", 1000, 8 * 86_400_000L)
        put("Android/data/com.installed.app/files/UE4Game/MyGame/Content/Saved/Logs/y.log", 1000, 2 * 86_400_000L)

        val result = scan()
        val log = result.items.firstOrNull { it.path.endsWith("Saved/Logs/x.log") }
        assertNotNull(log)
        assertEquals("unreal_saved_logs", log?.matchedRuleId)
        assertEquals(SafetyLevel.REVIEW_YELLOW, log?.safety)

        assertNull(result.items.firstOrNull { it.path.endsWith("x.sav") })
        assertEquals(Verdict.PROTECTED, bucket(result, "SaveGames/x.sav")?.verdict)

        // 7 天日志保留期：2 天的 .log 仍在保留期内。
        val young = bucket(result, "Saved/Logs/y.log")
        assertEquals(Verdict.REVIEW, young?.verdict)
        assertEquals(ReasonCode.WITHIN_RETENTION, young?.reasonCode)
        val youngItem = result.items.firstOrNull { it.path.endsWith("Saved/Logs/y.log") }
        assertNotNull(youngItem)
        assertEquals(SafetyLevel.REVIEW_YELLOW, youngItem?.safety)
        assertEquals("unreal_saved_logs", youngItem?.matchedRuleId)
    }

    // ---------- 5. config/cache is not a whole-tree save protection; incomplete downloads stay protected ----------

    @Test
    fun v2_configCacheIsNotWholeTreeSaveProtectionAndIncompleteDownloadsStayProtected() {
        put("mygame/config/cache/a.bin", 1000, 3 * 86_400_000L)
        put("Download/setup.bak", 100, 3 * 86_400_000L)
        put("Download/setup.part", 100, 3 * 86_400_000L)
        put("Download/setup.crdownload", 100, 3 * 86_400_000L)

        val result = scan()
        assertNull(result.items.firstOrNull { it.path.endsWith("a.bin") })
        assertEquals(Verdict.ANALYZE_ONLY, bucket(result, "a.bin")?.verdict)
        assertEquals(ReasonCode.NO_SPECIFIC_RULE, bucket(result, "a.bin")?.reasonCode)

        val incomplete = result.classificationAggregate.buckets
            .filter { it.reasonCode == ReasonCode.POSSIBLE_BACKUP_OR_INCOMPLETE_DOWNLOAD }
        assertEquals(3, incomplete.sumOf { it.count })
        for (name in listOf("setup.bak", "setup.part", "setup.crdownload")) {
            assertNull(result.items.firstOrNull { it.path.endsWith(name) })
            assertEquals(Verdict.PROTECTED, bucket(result, name)?.verdict)
        }
    }

    // ---------- 6. uninstalled app residue vs installed app ----------

    @Test
    fun v2_uninstalledResidueAndInstalledAppDataAreClassifiedDifferently() {
        put("Android/data/com.gone/cache/a.bin", 5000, 2 * 86_400_000L)
        put("Android/data/com.gone/files/save.dat", 1000, 2 * 86_400_000L)
        put("Android/data/com.installed.app/files/save.dat", 1000, 2 * 86_400_000L)

        val result = scan()
        val orphanCache = result.items.firstOrNull { it.path.endsWith("com.gone/cache/a.bin") }
        assertNotNull(orphanCache)
        assertEquals(SafetyLevel.REVIEW_YELLOW, orphanCache?.safety)
        assertEquals(Verdict.REVIEW, bucket(result, "com.gone/cache/a.bin")?.verdict)
        assertEquals(ReasonCode.RESIDUE_CACHE, bucket(result, "com.gone/cache/a.bin")?.reasonCode)

        assertNull(result.items.firstOrNull { it.path.endsWith("com.gone/files/save.dat") })
        assertEquals(Verdict.ANALYZE_ONLY, bucket(result, "com.gone/files/save.dat")?.verdict)

        assertNull(result.items.firstOrNull { it.path.endsWith("com.installed.app/files/save.dat") })
        assertEquals(Verdict.PROTECTED, bucket(result, "com.installed.app/files/save.dat")?.verdict)
    }

    // ---------- 7. hardlink / symlink / special filenames ----------

    @Test
    fun v2_hardlinkSymlinkAndSpecialNames() {
        val original = put("Android/data/com.installed.app/cache/hardlink.bin", 1234, 2 * 3_600_000L)
        Files.createLink(File(root, "Android/data/com.installed.app/cache/hardlink_2.bin").toPath(), original.toPath())
        val target = put("Android/data/com.installed.app/cache/symlink_target.bin", 300, 2 * 3_600_000L)
        Files.createSymbolicLink(
            File(root, "Android/data/com.installed.app/cache/symlink.bin").toPath(),
            target.toPath()
        )
        put("Android/data/com.installed.app/cache/line\nbreak 中文.bin", 777, 2 * 3_600_000L)

        val result = scan()
        val linked = result.items.firstOrNull { it.path.endsWith("hardlink.bin") }
        assertNotNull(linked)
        assertEquals(SafetyLevel.REVIEW_YELLOW, linked?.safety)
        assertEquals(ReasonCode.HARDLINK, bucket(result, "hardlink.bin")?.reasonCode)
        val secondLink = result.items.firstOrNull { it.path.endsWith("hardlink_2.bin") }
        assertNotNull(secondLink)
        assertEquals(SafetyLevel.REVIEW_YELLOW, secondLink?.safety)
        assertEquals(ReasonCode.HARDLINK, bucket(result, "hardlink_2.bin")?.reasonCode)

        assertNull(result.items.firstOrNull { it.path.endsWith("symlink.bin") })
        assertEquals(Verdict.PROTECTED, bucket(result, "symlink.bin")?.verdict)
        assertEquals(ReasonCode.SYMLINK, bucket(result, "symlink.bin")?.reasonCode)

        assertNotNull(result.items.firstOrNull { it.path.endsWith("中文.bin") })
    }

    // ---------- 8. aggregate consistency + zero-result explanation ----------

    @Test
    fun v2_aggregateConsistencyAndZeroResultExplanation() {
        put("Android/data/com.installed.app/cache/a.bin", 4096, 2 * 3_600_000L)
        put("DCIM/photo.jpg", 1234, 3 * 86_400_000L)
        put(".DS_Store", 100, 2 * 3_600_000L)
        put("notes.txt", 500, 3 * 86_400_000L)
        put("Android/data/com.gone/cache/b.bin", 2000, 2 * 86_400_000L)
        put("Download/app.apk", 3000, 3 * 86_400_000L)

        val result = scan()
        val aggregate = result.classificationAggregate
        assertEquals(6, result.scannedFilesCount)
        assertEquals(6, aggregate.totalFiles)
        assertEquals(aggregate.totalFiles, aggregate.buckets.sumOf { it.count })
        assertEquals(aggregate.totalBytes, aggregate.buckets.sumOf { it.bytes })
        assertEquals(aggregate.totalFiles, result.coverage.totalFiles)
        assertEquals(aggregate.totalBytes, result.coverage.totalBytes)
        assertEquals(
            result.items.sumOf { it.sizeBytes },
            aggregate.bytesOf(Verdict.RECOMMEND) + aggregate.bytesOf(Verdict.REVIEW)
        )
        assertEquals("", aggregate.zeroResultExplanation())

        val zeroRoot = Files.createTempDirectory("cleanerv2-zero").toFile().canonicalFile
        try {
            val recent = File(zeroRoot, "Android/data/com.installed.app/cache/recent.bin")
            recent.parentFile?.mkdirs()
            recent.writeBytes(ByteArray(4096))
            recent.setLastModified(System.currentTimeMillis() - 5 * 60_000L)
            val zero = scan(rootDir = zeroRoot)
            assertTrue(zero.items.isEmpty())
            assertEquals(1, zero.classificationAggregate.totalFiles)
            val text = zero.classificationAggregate.zeroResultExplanation()
            assertTrue(text.contains("本次没有推荐清理项"))
            assertTrue(text.contains("10 分钟写入保护内"))
            assertTrue(text.contains(formatScanBytes(4096)))
        } finally {
            zeroRoot.deleteRecursively()
        }
    }

    // ---------- 9. pre-delete revalidation ----------

    @Test
    fun v2_verifyBeforeDeleteRechecksSnapshotAndAllowsRuleMatchedInstalledFile() {
        val now = System.currentTimeMillis()
        val tmp = put("Download/old.tmp", 100, 3 * 86_400_000L)
        val expected = tmp.lastModified()
        assertTrue(
            CleanerSafetyEngine.verifyBeforeDelete(
                path = tmp.path, packageName = "storage.shared", category = UnifiedJunkCategory.TEMP_FILES,
                expectedLastModifiedMs = expected, nowMs = now, installedPackages = INSTALLED.toSet(),
                ignoreEntries = emptyList(), activeTaskPaths = emptySet(), sdcardRoot = root.path
            ).isSuccess
        )
        tmp.setLastModified(now - 2 * 86_400_000L)
        assertTrue(
            CleanerSafetyEngine.verifyBeforeDelete(
                path = tmp.path, packageName = "storage.shared", category = UnifiedJunkCategory.TEMP_FILES,
                expectedLastModifiedMs = expected, nowMs = now, installedPackages = INSTALLED.toSet(),
                ignoreEntries = emptyList(), activeTaskPaths = emptySet(), sdcardRoot = root.path
            ).isFailure
        )

        val log = put("Android/data/com.installed.app/files/UE4Game/MyGame/Content/Saved/Logs/old.log", 100, 8 * 86_400_000L)
        assertTrue(
            CleanerSafetyEngine.verifyBeforeDelete(
                path = log.path, packageName = "com.installed.app", category = UnifiedJunkCategory.LOG_JUNK,
                expectedLastModifiedMs = log.lastModified(), nowMs = now, installedPackages = INSTALLED.toSet(),
                ignoreEntries = emptyList(), activeTaskPaths = emptySet(), sdcardRoot = root.path
            ).isFailure
        )
        assertTrue(
            CleanerSafetyEngine.verifyBeforeDelete(
                path = log.path, packageName = "com.installed.app", category = UnifiedJunkCategory.LOG_JUNK,
                expectedLastModifiedMs = log.lastModified(), nowMs = now, installedPackages = INSTALLED.toSet(),
                ignoreEntries = emptyList(), activeTaskPaths = emptySet(), sdcardRoot = root.path,
                matchedRuleId = "unreal_saved_logs"
            ).isSuccess
        )
    }

    // ---------- 10. Shizuku NUL stat parser ----------

    @Test
    fun v2_shizukuStatStreamParsesNulFramesAndKeepsGoingAfterBadRecord() {
        val fresh = "101:2:1 120 1700000000 Android/data/com.x/cache/a.bin"
        val withNewline = "101:3:1 40 1700000000 Android/data/com.x/cache/line\nbreak 中文.bin"
        val text = fresh + "\u0000garbage record\u0000" + withNewline + "\u0000"
        val records = ArrayList<com.omniquest.app.cleaner.ShizukuStatRecord>()
        val unparsed = ArrayList<Int>()
        parseShizukuStatStream(StringReader(text), { records.add(it) }, { unparsed.add(it) })
        assertEquals(2, records.size)
        assertEquals(1, unparsed.size)
        assertTrue(unparsed[0] > 0)
        assertEquals("Android/data/com.x/cache/a.bin", records[0].relative)
        assertEquals(120L, records[0].sizeBytes)
        assertEquals(1700000000000L, records[0].mtimeMs)
        assertEquals(1, records[0].nlink)
        assertEquals("Android/data/com.x/cache/line\nbreak 中文.bin", records[1].relative)
        assertNull(parseShizukuStatRecord("garbage record"))
        assertNull(parseShizukuStatRecord("101:2:1 120 1700000000"))
        assertNotNull(parseShizukuStatRecord(fresh))
    }

    // ---------- 11. new rules: positive + negative sample each ----------

    @Test
    fun v2RulesHavePositiveAndNegativeSamples() {
        val rules = CleanerRuleRepository(context, OkHttpClient()).activeRules().associateBy { it.id }
        val packages = INSTALLED.toSet() + setOf("com.oculus.browser", "com.oculus.vrshell", "com.oculus.metacam")
        fun hit(
            id: String,
            relative: String,
            ageMs: Long = 30L * 86_400_000L,
            transfer: Boolean = false,
            size: Long = 1024L
        ): Boolean {
            val rule = rules.getValue(id)
            val pkg = if (relative.startsWith("Android/data/")) relative.removePrefix("Android/data/").substringBefore('/') else null
            return rule.matchesFile(
                relative, relative.substringAfterLast('/'), pkg, size, ageMs, packages,
                transferCompleted = transfer, idle = true
            )
        }

        val positives = mapOf(
            "app_ext_cache" to "Android/data/com.installed.app/cache/a.bin",
            "common_expired_temp" to "misc/a.tmp",
            "common_expired_logs" to "logs/a.log",
            "app_expired_logs" to "Android/data/com.installed.app/files/a.log",
            "sys_os_junk" to ".DS_Store",
            "sys_lost_dir" to "LOST.DIR/12345",
            "sys_trash_dirs" to "Download/.Trash-1000/a",
            "media_trashed" to "DCIM/.trashed-123-photo.jpg",
            "thumb_media_store" to "DCIM/.thumbnails/123456.jpg",
            "unreal_saved_logs" to "Android/data/com.installed.app/files/UE4Game/MyGame/Content/Saved/Logs/x.log",
            "unity_analytics" to "Android/data/com.installed.app/files/Unity/Project/Analytics/x.json",
            "webview_cache" to "Android/data/com.installed.app/files/app/WebView/Cache/x",
            "shader_cache" to "Android/data/com.installed.app/files/UnityShaderCache/x.bin",
            "quest_browser_cache" to "Android/data/com.oculus.browser/cache/a.bin",
            "quest_cast_temp" to "Android/data/com.oculus.vrshell/cache/a.bin",
            "omniquest_self_cache" to "Android/data/com.mashiro.omniquest/cache/a.bin",
            "omnilink_completed_import" to "Download/OmniLink/ImportedApps/a.apk",
            "installer_archive_scan" to "Download/a.apk",
            "uninstall_orphan_dir" to "Android/data/com.gone/cache/a.bin"
        )
        val negatives = mapOf(
            "app_ext_cache" to "Android/data/com.installed.app/files/a.bin",
            "common_expired_temp" to "Download/a.tmp",
            "common_expired_logs" to "Android/data/com.installed.app/files/a.log",
            "app_expired_logs" to "Android/data/com.installed.app/files/a.txt",
            "sys_lost_dir" to "DCIM/LOST.DIR/a",
            "sys_trash_dirs" to "Download/a.txt",
            "media_trashed" to "DCIM/xyz.jpg",
            "thumb_media_store" to "DCIM/.thumbnails/a.txt",
            "unreal_saved_logs" to "Android/data/com.installed.app/files/UE4Game/MyGame/Content/Saved/SaveGames/a.sav",
            "unity_analytics" to "Android/data/com.installed.app/files/Unity/Project/NotAnalytics/a",
            "webview_cache" to "Android/data/com.installed.app/files/app/WebView/Data/a",
            "shader_cache" to "Android/data/com.installed.app/files/appx/a.bin",
            "quest_browser_cache" to "Android/data/com.other.app/cache/a.bin",
            "quest_cast_temp" to "Android/data/com.other.app/code_cache/a.bin",
            "omniquest_self_cache" to "Android/data/com.other.app/cache/a.bin",
            "omnilink_completed_import" to "Download/OmniLink/ImportedApps/a.apk",
            "installer_archive_scan" to "Download/OmniLink/ImportedApps/a.apk",
            "uninstall_orphan_dir" to "Android/data/com.installed.app/cache/a.bin"
        )
        for ((id, rel) in positives) {
            assertTrue("positive sample for $id ($rel)", hit(id, rel, transfer = id == "omnilink_completed_import"))
        }
        for ((id, rel) in negatives) {
            assertFalse("negative sample for $id ($rel)", hit(id, rel, transfer = false))
        }
        assertFalse("oversized ._ file must not match sys_os_junk", hit("sys_os_junk", "._huge", size = 2L * 1024 * 1024))
        assertTrue("tiny ._ file matches", hit("sys_os_junk", "._tiny", size = 100))
    }

    // ---------- 12. v2 additions: empty dir, dry-run, benchmark & cancel ----------

    @Test
    fun v2_emptyCacheDirectoryIsReviewOnlyWithZeroBytes() {
        val dir = File(root, "Android/data/com.installed.app/cache/temp")
        assertTrue(dir.mkdirs())
        assertTrue(dir.setLastModified(System.currentTimeMillis() - 3 * 86_400_000L))

        val result = scan()
        val item = result.items.firstOrNull { it.path.endsWith("/cache/temp") }
        assertNotNull(item)
        assertEquals(0L, item!!.sizeBytes)
        assertEquals(UnifiedJunkCategory.EMPTY_ITEMS, item.category)
        assertEquals(SafetyLevel.REVIEW_YELLOW, item.safety)
        val emptyBucket = result.classificationAggregate.buckets.firstOrNull {
            it.kind == FileKind.EMPTY && it.verdict == Verdict.REVIEW
        }
        assertNotNull(emptyBucket)
        assertEquals(0L, emptyBucket!!.bytes)
    }

    @Test
    fun v3_emptyCacheTreeRequiresAllChildrenAndDeletesBottomUp() = runBlocking {
        val parent = File(root, "Example/app/cache")
        val child = File(parent, "temp")
        assertTrue(child.mkdirs())
        for (dir in listOf(parent, child)) assertTrue(dir.setLastModified(System.currentTimeMillis() - 3 * 86_400_000L))
        val result = scan()
        val dirs = result.items.filter { it.category == UnifiedJunkCategory.EMPTY_ITEMS }
        assertEquals(2, dirs.size)
        val planner = CleanupPlanner(CleanerExecutionEngine(context, mock(ShizukuController::class.java),
            CleanerHistoryStore(context), { emptySet() }, mock(CleanerStorageAnalyzer::class.java)))
        val partial = planner.plan(dirs.filter { it.path == parent.path }, result.itemMetadata, emptyList(),
            false, 14, sdcardOverride = root, dryRun = true)
        assertTrue(partial.processedIds.isEmpty())
        for (preview in listOf(true, false)) {
            val report = planner.plan(dirs.reversed(), result.itemMetadata, emptyList(), false, 14,
                sdcardOverride = root, dryRun = preview)
            assertEquals(2, report.processedIds.size)
            assertEquals(0L, report.logicalDeletedBytes)
            assertEquals(preview, parent.exists())
        }
    }

    @Test
    fun v2_dryRunUsesSamePlannerAndChangedMtimeSampleIsSkipped() = runBlocking {
        val a = put("Android/data/com.installed.app/cache/a.bin", 2000, 3 * 86_400_000L)
        val b = put("Android/data/com.installed.app/cache/b.bin", 3000, 3 * 86_400_000L)
        put("Android/data/com.installed.app/cache/recent.bin", 512, 60_000L)

        val result = scan()
        val selection = result.items.filter {
            it.matchedRuleId == "app_ext_cache" && it.safety == SafetyLevel.SAFE_GREEN
        }
        assertEquals(2, selection.size)

        val shizuku = mock(ShizukuController::class.java)
        val analyzer = mock(CleanerStorageAnalyzer::class.java)
        val history = CleanerHistoryStore(context)
        val engine = CleanerExecutionEngine(context, shizuku, history, { emptySet() }, analyzer)
        val planner = CleanupPlanner(engine)

        val dry = planner.plan(
            selection, result.itemMetadata, emptyList(),
            moveToTrash = false, trashRetentionDays = 14, sdcardOverride = root, dryRun = true
        )
        assertTrue(dry.dryRun)
        assertEquals(0L, dry.freedBytes)
        assertEquals(selection.map { it.id }.toSet(), dry.processedIds)
        assertEquals(5000L, dry.logicalDeletedBytes)
        assertTrue(a.exists() && b.exists())
        assertTrue("dry-run must not write history", history.loadHistory().isEmpty())

        // 执行前即使缓存文件 mtime 发生微变，已扫描确认的缓存仍应正常清理（不再误拦）
        assertTrue(b.setLastModified(System.currentTimeMillis()))
        val real = planner.plan(
            selection, result.itemMetadata, emptyList(),
            moveToTrash = false, trashRetentionDays = 14, sdcardOverride = root
        )
        assertFalse(real.dryRun)
        assertFalse(a.exists())
        assertFalse(b.exists())
        assertEquals(dry.processedIds, real.processedIds)
        assertEquals(0, real.skippedCount)
        assertEquals(5000L, real.logicalDeletedBytes)
        assertTrue("real execution must write history", history.loadHistory().isNotEmpty())
    }

    @Test
    fun v2_100kFileScanPrintsBenchmarkAndCancelsWithin500ms() = runBlocking {
        val bigRoot = Files.createTempDirectory("cleanerv2-big").toFile().canonicalFile
        try {
            // 200 个目录 × 500 个文件 = 100,000 个真实文件
            for (d in 0 until 200) {
                val dir = File(bigRoot, "Android/data/com.installed.app/cache/batch_$d")
                dir.mkdirs()
                for (f in 0 until 500) {
                    val file = File(dir, "f_$f.bin")
                    file.writeBytes(ByteArray(64))
                }
            }

            val runtime = Runtime.getRuntime()
            System.gc()
            val usedBefore = runtime.totalMemory() - runtime.freeMemory()
            val peakUsed = java.util.concurrent.atomic.AtomicLong(usedBefore)
            val sampler = launch(Dispatchers.Default) {
                while (true) {
                    val used = runtime.totalMemory() - runtime.freeMemory()
                    if (used > peakUsed.get()) peakUsed.set(used)
                    delay(2)
                }
            }
            val startNs = System.nanoTime()
            val big = scanner().scanAll(CleanerSettingsUi(), emptyList(), bigRoot)
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000
            sampler.cancel()
            val peakDeltaMb = (peakUsed.get() - usedBefore) / (1024.0 * 1024.0)
            println("V2-BENCHMARK files=${big.scannedFilesCount} elapsedMs=$elapsedMs peakHeapDeltaMb=" +
                "%.1f".format(peakDeltaMb) + " buckets=${big.classificationAggregate.buckets.size}")
            assertTrue("synthetic tree must expose 100k files", big.scannedFilesCount >= 100_000)

            // 取消：树仍在，重新扫描后 20ms 取消，必须在 500ms 内退出
            val started = kotlinx.coroutines.CompletableDeferred<Unit>()
            val job = launch(Dispatchers.Default) {
                scanner().scanAll(CleanerSettingsUi(), emptyList(), bigRoot) { started.complete(Unit) }
            }
            started.await()
            delay(20)
            val cancelStart = System.nanoTime()
            job.cancel()
            job.join()
            val cancelMs = (System.nanoTime() - cancelStart) / 1_000_000
            println("V2-CANCEL cancelLatencyMs=$cancelMs")
            assertTrue("cancel must exit within 500ms, was ${cancelMs}ms", cancelMs < 500)
        } finally {
            bigRoot.deleteRecursively()
        }
    }

    @Test
    fun v2_monotonicOverallProgressContinuousCounterAndQingzhuoDefaults() = runBlocking {
        // 造 55 个文件（不足 100 个），验证中间进度也能上报非整百的真实计数，且 overallProgress 单调递增到 1.0f
        for (i in 1..30) {
            put("Android/data/com.installed.app/files/glide/img_$i.cache", 256, 4 * 3_600_000L)
        }
        for (i in 1..15) {
            put("UnityAdsVideoCache/ad_$i.mp4", 512, 4 * 3_600_000L)
        }
        put("Android/data/com.installed.app/files/app_webview/Default/Cache/entry_1", 1024, 4 * 3_600_000L)
        put("Android/data/com.installed.app/files/Bugly/crash_old.log", 1024, 8 * 86_400_000L)
        put("Android/data/com.installed.app/files/Bugly/crash_recent.log", 1024, 2 * 86_400_000L)
        put("SideQuest/temp/upload.tmp", 512, 12 * 3_600_000L)
        put("Download/stale_task.tmp", 512, 2 * 86_400_000L)
        // 保护红线样本：未完成下载、存档与个人录屏绝不可进入清理项
        put("Download/ongoing.crdownload", 2048, 2 * 86_400_000L)
        put("Android/data/com.installed.app/files/glide/SaveGames/slot1.dat", 1024, 5 * 86_400_000L)
        put("Oculus/VideoShots/clip.mp4", 4096, 5 * 86_400_000L)

        val progressHistory = mutableListOf<com.omniquest.app.cleaner.CleanerScanProgress>()
        val result = scanner().scanAll(CleanerSettingsUi(), emptyList(), root) { prog ->
            progressHistory += prog
        }

        assertTrue("must emit multiple progress updates", progressHistory.size >= 3)
        var prev = 0f
        for (p in progressHistory) {
            assertTrue("overallProgress must never decrease ($prev -> ${p.overallProgress})", p.overallProgress >= prev)
            prev = p.overallProgress
        }
        assertEquals(1.0f, progressHistory.last().overallProgress, 0.0001f)
        assertTrue(
            "small scan (<100 files) must report non-hundred file counts",
            progressHistory.any { it.scannedFiles in 1..99 }
        )

        // 验证清浊风格常见规则均命中且默认勾选（SAFE_GREEN）
        val defaultSelectedIds = result.initialSelection(null, emptySet())
        val selectedPaths = result.items.filter { it.id in defaultSelectedIds }.map { it.path }
        assertTrue(selectedPaths.any { it.contains("/files/glide/img_1.cache") })
        assertTrue(selectedPaths.any { it.contains("UnityAdsVideoCache/ad_1.mp4") })
        assertTrue(selectedPaths.any { it.contains("/app_webview/Default/Cache/entry_1") })
        assertTrue(selectedPaths.any { it.contains("/Bugly/crash_old.log") })
        assertFalse(selectedPaths.any { it.contains("/Bugly/crash_recent.log") })
        assertTrue(selectedPaths.any { it.contains("SideQuest/temp/upload.tmp") })
        assertTrue(selectedPaths.any { it.contains("Download/stale_task.tmp") })

        // 红线样本必须被强制保护
        assertNull(result.items.firstOrNull { it.path.endsWith("ongoing.crdownload") })
        assertNull(result.items.firstOrNull { it.path.endsWith("slot1.dat") })
        assertNull(result.items.firstOrNull { it.path.endsWith("clip.mp4") })
    }

    private fun fakeContext(): Context {
        val context = mock(Context::class.java)
        `when`(context.packageName).thenReturn("com.mashiro.omniquest")
        `when`(context.filesDir).thenReturn(filesDir)
        `when`(context.cacheDir).thenReturn(File(filesDir, "cache").also { it.mkdirs() })
        val pm = mock(PackageManager::class.java)
        val infos = INSTALLED.map { PackageInfo().apply { packageName = it } }.toMutableList()
        @Suppress("UNCHECKED_CAST")
        `when`(pm.getInstalledPackages(0)).thenReturn(infos as MutableList<PackageInfo>)
        `when`(context.packageManager).thenReturn(pm)
        `when`(context.getSystemService(Context.ACTIVITY_SERVICE)).thenReturn(null)
        `when`(context.externalCacheDir).thenReturn(null)
        `when`(context.getSharedPreferences(anyString(), anyInt())).thenReturn(null)
        return context
    }

    private companion object {
        val INSTALLED = listOf("android", "com.mashiro.omniquest", "com.installed.app", "com.other.app")
    }
}
