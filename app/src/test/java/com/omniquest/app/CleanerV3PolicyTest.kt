package com.omniquest.app

import com.omniquest.app.cleaner.*
import com.omniquest.app.ui.cleaner.UnifiedJunkCategory
import org.junit.Assert.*
import org.junit.Test

class CleanerV3PolicyTest {
    private val pkg = "com.example.game"
    private val known = setOf("android", "com.example.other")
    private val day = 86_400_000L

    @Test fun initialServiceConnectionDoesNotRepeatAnEnhancedScan() {
        fun retry(start: Boolean, changes: Long, connected: Boolean = true) =
            com.omniquest.app.cleaner.shouldRetryEnhancedScan(start, true, connected, changes, true)
        check(!retry(false, 1))
        check(!retry(true, 0))
        check(retry(false, 3))
        check(retry(true, 2))
        check(!retry(true, 1, false))
    }

    @Test fun requireAllUsersAndRetainedInventories() {
        val relative = "Android/obb/$pkg/main.obb"
        assertNull(verifiedInventory(null, known))
        assertNull(verifiedInventory(known, null))
        assertNull(verifiedInventory(known + pkg, known))
        assertNull(orphanRule(relative, pkg, null))
        assertNull(orphanRule(relative, pkg, verifiedInventory(known, known + pkg)))
        assertEquals("orphan_obb", orphanRule(relative, pkg, verifiedInventory(known, known)))
        for (system in listOf("com.oculus.store", "com.meta.home", "com.android.settings"))
            assertNull(orphanRule("Android/obb/$system/main.obb", system, known))
        assertNull(orphanRule("Android/obb/$pkg/SaveGames/main.obb", pkg, known))
    }

    @Test fun installedModsAndPersonalFilesStayProtected() {
        val prefix = "ModData/$pkg"
        assertNull(orphanRule("$prefix/cache/x.tmp", pkg, known + pkg))
        assertNull(orphanRule("$prefix/cache/x.tmp", pkg, null))
        assertNull(orphanRule("$prefix/cache/mods/x.tmp", pkg, known))
        assertNull(orphanRule("$prefix/cache/personal.mp4", pkg, known))
        assertNull(orphanRule("$prefix/cache/../x.tmp", pkg, known))
        assertEquals("orphan_mod", orphanRule("$prefix/cache/x.tmp", pkg, known))
        assertNull(enhancedCandidate(FileFact("/sdcard/Oculus/VideoShots/user.mp4","sdcard",42,1),
            "/sdcard", known, 2*day, 0))
    }

    @Test fun onlyOldNonExecutableSideloadFiles() {
        for (name in listOf("shizuku.apk","RISH.log","omniquest.tmp","a.obb","a.sh","folder/x.apk","../x.apk"))
            assertFalse(sideloadAllowed(SIDELOAD_ROOT + name, 0x81a4, day))
        for (ext in listOf("apk","apks","xapk","tmp","log")) {
            val path = SIDELOAD_ROOT + "build.$ext"
            assertTrue(sideloadAllowed(path, 0x81a4, day))
            assertFalse(sideloadAllowed(path, 0x81ed, day))
            assertFalse(sideloadAllowed(path, 0x81a4, 599999))
            assertFalse(sideloadAllowed(path, 0xa1a4, day))
        }
        val rows = mutableListOf<ShizukuStatRecord>()
        parseShizukuStatStream("B 1 81a4 1:2:1 40 123\u0000/data/local/tmp/build.apk\u0000".reader(),
            { rows.add(it) }, { fail() })
        assertEquals(0x81a4, rows.single().mode)
    }

    @Test fun shaderProtectionRequiresEvidenceOfInactivity() {
        val now = 100*day
        assertEquals(Verdict.ANALYZE_ONLY, shaderVerdict(now - day, now, false))
        assertEquals(Verdict.ANALYZE_ONLY, shaderVerdict(null, now, false))
        assertEquals(Verdict.REVIEW, shaderVerdict(now - 31*day, now, false))
        assertEquals(Verdict.REVIEW, shaderVerdict(null, now, true))
    }

    @Test fun frameworkRulesAreBoundedAndNeverAutoSelected() {
        val rules = v3Packs.flatMap { it.rules }
        assertEquals(rules.size, rules.distinctBy { it.id }.size)
        for (rule in rules) {
            assertTrue(rule.id, CleanerRuleRepository.isRuleDeclarativeSafe(rule))
            assertFalse(rule.defaultSelected)
        }
        fun allow(sub: String) = CleanerSafetyEngine.allowsAppFile("Android/data/$pkg/files/$sub",
            pkg, "framework_glide", UnifiedJunkCategory.APP_CACHE)
        assertTrue(allow("glide/resource"))
        assertFalse(allow("glide/SaveGames/slot"))
        assertFalse(allow("other/resource"))
    }
}
