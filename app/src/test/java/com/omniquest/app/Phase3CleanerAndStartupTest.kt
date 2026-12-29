package com.omniquest.app

import com.omniquest.app.nav.TopLevelCategory
import com.omniquest.app.ui.OmniCleanerSafetyRules
import com.omniquest.app.ui.OrganicMeshPalettes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase3CleanerAndStartupTest {

    @Test
    fun cleanerSafety_blocksPersonalAndInstalledAppData_allowsCacheAndOldTemp() {
        val installed = setOf("com.beatgames.beatsaber", "com.example.game")

        // 红灯：个人目录绝不碰
        assertTrue(OmniCleanerSafetyRules.isProtectedPersonalPath("/sdcard/DCIM/Camera/a.jpg"))
        assertTrue(OmniCleanerSafetyRules.isProtectedPersonalPath("/sdcard/Oculus/VideoShots/rec.mp4"))
        assertTrue(OmniCleanerSafetyRules.isProtectedPersonalPath("/sdcard/Pictures/shot.png"))
        assertFalse(OmniCleanerSafetyRules.isProtectedPersonalPath("/sdcard/Download/test.apk"))

        // 红灯：已安装应用的 files 与 obb 绝不碰；但 cache/code_cache 允许
        assertTrue(OmniCleanerSafetyRules.isProtectedInstalledAppData("/sdcard/Android/obb/com.beatgames.beatsaber/main.obb", installed))
        assertTrue(OmniCleanerSafetyRules.isProtectedInstalledAppData("/sdcard/Android/data/com.beatgames.beatsaber/files/CustomLevels", installed))
        assertFalse(OmniCleanerSafetyRules.isProtectedInstalledAppData("/sdcard/Android/data/com.beatgames.beatsaber/cache/http", installed))
        assertFalse(OmniCleanerSafetyRules.isProtectedInstalledAppData("/sdcard/Android/data/com.beatgames.beatsaber/code_cache/a", installed))
        assertFalse(OmniCleanerSafetyRules.isProtectedInstalledAppData("/sdcard/Android/obb/com.uninstalled.app", installed))

        // 近 10 分钟写入的文件保护，超 1 小时的 tmp 允许
        val now = 1_000_000_000L
        assertFalse(OmniCleanerSafetyRules.isSafeTempFile("dl.part", now - 2 * 60_000L, now))
        assertTrue(OmniCleanerSafetyRules.isSafeTempFile("old.tmp", now - 2 * 3600_000L, now))
        assertTrue(OmniCleanerSafetyRules.isApkFile("app-release.apks"))
        assertFalse(OmniCleanerSafetyRules.isApkFile("movie.mp4"))
    }

    @Test
    fun organicMeshPalettes_returnsDistinctJewelPalettesPerPage() {
        val overview = OrganicMeshPalettes.forRoute(TopLevelCategory.Overview, "device")
        val cleaner = OrganicMeshPalettes.forRoute(TopLevelCategory.Overview, "cleaner")
        val startup = OrganicMeshPalettes.forRoute(TopLevelCategory.Overview, "startup")
        assertNotEquals(overview.shadowBase, cleaner.shadowBase)
        assertNotEquals(overview.shadowBase, startup.shadowBase)
        assertNotEquals(cleaner.keyLight, startup.keyLight)
    }
}
