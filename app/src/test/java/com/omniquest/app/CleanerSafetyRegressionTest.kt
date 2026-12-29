package com.omniquest.app

import com.omniquest.app.cleaner.*
import com.omniquest.app.ui.cleaner.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class CleanerSafetyRegressionTest {
    private val root = "/storage/emulated/0"
    private val path = "$root/Download/archive.tmp"
    private fun level(category: UnifiedJunkCategory, active: Set<String> = emptySet(), trim: Boolean = false) =
        CleanerSafetyEngine.evaluateSafety(path, "com.example",category,SafetyLevel.SAFE_GREEN,
            1000, 999999999, setOf("com.example"),emptyList(),active,isSystemTrimAction=trim,sdcardRoot=root)

    @Test fun trimAndAmbiguousFilesNeverDefaultToSelected() {
        assertFalse(level(UnifiedJunkCategory.SYSTEM_JUNK,trim=true).defaultSelected)
        assertFalse(level(UnifiedJunkCategory.TEMP_FILES).defaultSelected)
        assertFalse(level(UnifiedJunkCategory.EMPTY_ITEMS).defaultSelected)
        assertFalse(level(UnifiedJunkCategory.UNKNOWN_FILES).canClean)
    }

    @Test fun activeDirectoriesAndOutsideRootsAreProtected() {
        assertFalse(level(UnifiedJunkCategory.INSTALLER_JUNK,setOf("$root/Download")).canClean)
        assertTrue(CleanerSafetyEngine.isMandatoryProtectedPath("$root/../../etc/example",root))
        assertTrue(CleanerSafetyEngine.isMandatoryProtectedPath("${root}1/Download/archive.tmp",root))
    }

    @Test fun restrictedOperationsRequireACacheLeaf() {
        val base = "$root/Android/data/com.example"
        assertTrue(cachePath("$base/cache/images/a b.jpg",root))
        assertTrue(cachePath("$base/code_cache/item",root))
        listOf("cache","cache/../files/important","files/save","cache2/x","cache/a\nb",
            "cache/.nomedia","cache/").forEach { assertFalse(cachePath("$base/$it",root)) }
        assertFalse(cachePath("$root/Android/obb/com.example/game.obb",root))
    }

    @Test fun snapshotRejectsReplacementAndLinks() {
        val dir = Files.createTempDirectory("cleaner-identity").toRealPath()
        try {
            val file = dir.resolve("old")
            Files.write(file,"fixture".toByteArray())
            val id = localIdentity(file.toFile())
            assertNotNull(id)
            val link = Files.createSymbolicLink(dir.resolve("alias"),file)
            assertNull(localIdentity(link.toFile()))
            Files.move(file,dir.resolve("saved"))
            Files.write(file,"fixture".toByteArray())
            assertNotEquals(id,localIdentity(file.toFile()))
        } finally { dir.toFile().deleteRecursively() }
    }

    @Test fun transferRuleNeedsEvidenceAndRespectsAgeAndExclusions() {
        val relative = "Download/OmniLink/ImportedApps/app.apk"
        val item = CleanerUiItem("1",UnifiedJunkCategory.TRANSFER_RESIDUE,"App","com.example","app.apk",
            "$root/$relative",100,modifiedText="昨天",subTypeTag="APK",safety=SafetyLevel.REVIEW_YELLOW,reason="",impact="")
        val rule = CleanerRuleDefinition("transfer","transfer",category="TRANSFER_RESIDUE",root="OMNILINK_IMPORTED_APPS",
            match=CleanerRuleMatch(extensions=listOf("apk"),minAgeHours=24),
            requires=listOf("TRANSFER_COMPLETED","NO_ACTIVE_REFERENCE"))
        assertFalse(rule.matches(item,relative,86400000,null))
        assertFalse(rule.matches(item,relative,86400000,null,true,false))
        assertFalse(rule.matches(item,relative,86399999,null,true,true))
        assertTrue(rule.matches(item,relative,86400000,null,true,true))
        assertFalse(rule.copy(excludes=listOf("app.apk")).matches(item,relative,86400000,null,true,true))
        assertFalse(rule.copy(enabled=false).matches(item,relative,86400000,null,true,true))
    }

    @Test fun manifestIdentifiersCannotEscapeStagingDirectory() {
        assertTrue(CleanerRuleRepository.validPackId("quest_common"))
        listOf("../test","a/b","..","/sdcard","a\\b","").forEach {
            assertFalse(CleanerRuleRepository.validPackId(it))
        }
    }
}
