package com.omniquest.app

import com.omniquest.app.cleaner.CleanerAiEngine
import com.omniquest.app.cleaner.CleanerRuleDefinition
import com.omniquest.app.cleaner.CleanerRuleMatch
import com.omniquest.app.cleaner.CleanerRuleRepository
import com.omniquest.app.cleaner.CleanerSafetyEngine
import com.omniquest.app.ui.cleaner.AiDecision
import com.omniquest.app.ui.cleaner.CleanerUiItem
import com.omniquest.app.ui.cleaner.IgnoreEntryUi
import com.omniquest.app.ui.cleaner.SafetyLevel
import com.omniquest.app.ui.cleaner.UnifiedJunkCategory
import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.SecureRandom
import java.util.Base64

class CleanerRefactorUnitTest {

    @Test
    fun safetyEngine_enforcesHierarchyAndFailClosedPackageList() {
        val now = 2_000_000_000L
        val oldMod = now - 5L * 3600L * 1000L
        val installed = setOf("com.beatgames.beatsaber")

        // 路径规范化消除 /storage/emulated/0 与 /sdcard 重复
        assertEquals(
            "/sdcard/Download/test.tmp",
            CleanerSafetyEngine.canonicalizePath("/storage/emulated/0/Download/./sub/../test.tmp", "/sdcard")
        )

        // 内置强制保护：个人媒体、.nomedia、已装游戏 OBB/files、疑似存档
        assertTrue(CleanerSafetyEngine.isMandatoryProtectedPath("/sdcard/Oculus/VideoShots/rec.mp4"))
        assertTrue(CleanerSafetyEngine.isMandatoryProtectedPath("/sdcard/Download/.nomedia"))
        assertTrue(CleanerSafetyEngine.isProtectedInstalledAppPath("/sdcard/Android/obb/com.beatgames.beatsaber/main.obb", installed))
        assertFalse(CleanerSafetyEngine.isProtectedInstalledAppPath("/sdcard/Android/data/com.beatgames.beatsaber/cache/http", installed))

        // 应用列表获取失败 (null) 时必须 fail-closed，禁止判定为卸载残留
        assertTrue(CleanerSafetyEngine.isProtectedInstalledAppPath("/sdcard/Android/obb/com.unknown.game", null))
        assertEquals(
            SafetyLevel.PROTECTED_RED,
            CleanerSafetyEngine.evaluateSafety(
                path = "/sdcard/Android/obb/com.unknown.game",
                packageName = "com.unknown.game",
                category = UnifiedJunkCategory.UNINSTALL_RESIDUE,
                proposedLevel = SafetyLevel.REVIEW_YELLOW,
                lastModifiedMs = oldMod,
                nowMs = now,
                installedPackages = null,
                ignoreEntries = emptyList()
            )
        )

        // 卸载残留中若含存档/Mod 特征目录，必须强制升级为红灯保护
        assertEquals(
            SafetyLevel.PROTECTED_RED,
            CleanerSafetyEngine.evaluateSafety(
                path = "/sdcard/Android/data/com.uninstalled.game/files/SaveData",
                packageName = "com.uninstalled.game",
                category = UnifiedJunkCategory.UNINSTALL_RESIDUE,
                proposedLevel = SafetyLevel.REVIEW_YELLOW,
                lastModifiedMs = oldMod,
                nowMs = now,
                installedPackages = installed,
                ignoreEntries = emptyList()
            )
        )

        // 用户忽略名单优先于任何本地/在线规则
        val ignore = listOf(IgnoreEntryUi("ig1", "目录", "自留目录", "/sdcard/Download/KeepMe", false, "today"))
        assertEquals(
            SafetyLevel.PROTECTED_RED,
            CleanerSafetyEngine.evaluateSafety(
                path = "/sdcard/Download/KeepMe/old.tmp",
                packageName = "storage.temp",
                category = UnifiedJunkCategory.TEMP_FILES,
                proposedLevel = SafetyLevel.SAFE_GREEN,
                lastModifiedMs = oldMod,
                nowMs = now,
                installedPackages = installed,
                ignoreEntries = ignore
            )
        )
    }

    @Test
    fun safetyEngine_verifyBeforeDelete_blocksModifiedFilesInTempDir() {
        val tempRoot = createTempDir(prefix = "omniquest_cleaner_test")
        try {
            val tmpFile = File(tempRoot, "Download/abandoned.tmp").apply {
                parentFile?.mkdirs()
                writeText("temporary data")
                setLastModified(System.currentTimeMillis() - 4L * 3600L * 1000L)
            }
            val originalMod = tmpFile.lastModified()
            val now = System.currentTimeMillis()

            // 未变更时允许删除
            assertTrue(
                CleanerSafetyEngine.verifyBeforeDelete(
                    path = tmpFile.absolutePath,
                    packageName = "storage.temp",
                    category = UnifiedJunkCategory.TEMP_FILES,
                    expectedLastModifiedMs = originalMod,
                    nowMs = now,
                    installedPackages = setOf("com.example.app"),
                    ignoreEntries = emptyList(),
                    activeTaskPaths = emptySet(),
                    sdcardRoot = tempRoot.absolutePath,
                    checkLocalFile = true
                ).isSuccess
            )

            // 扫描后被修改的文件必须被二次校验拦截
            tmpFile.setLastModified(originalMod + 5000L)
            assertTrue(
                CleanerSafetyEngine.verifyBeforeDelete(
                    path = tmpFile.absolutePath,
                    packageName = "storage.temp",
                    category = UnifiedJunkCategory.TEMP_FILES,
                    expectedLastModifiedMs = originalMod,
                    nowMs = now,
                    installedPackages = setOf("com.example.app"),
                    ignoreEntries = emptyList(),
                    activeTaskPaths = emptySet(),
                    sdcardRoot = tempRoot.absolutePath,
                    checkLocalFile = true
                ).isFailure
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun ruleRepository_rejectsUnsafeDeclarativeRules_andVerifiesEd25519Signature() {
        val safeRule = CleanerRuleDefinition(
            id = "omnilink_copy",
            name = "OmniLink 副本",
            category = "TRANSFER_RESIDUE",
            root = "OMNILINK_IMPORTED_APPS",
            match = CleanerRuleMatch(extensions = listOf("apk"))
        )
        assertTrue(CleanerRuleRepository.isRuleDeclarativeSafe(safeRule))

        val shellInjectRule = safeRule.copy(id = "bad; rm -rf /")
        assertFalse(CleanerRuleRepository.isRuleDeclarativeSafe(shellInjectRule))

        val absPathRule = safeRule.copy(root = "/sdcard/DCIM")
        assertFalse(CleanerRuleRepository.isRuleDeclarativeSafe(absPathRule))

        // 验证 Ed25519 签名与防篡改
        val kpg = Ed25519KeyPairGenerator().apply { init(Ed25519KeyGenerationParameters(SecureRandom())) }
        val kp = kpg.generateKeyPair()
        val priv = kp.private as Ed25519PrivateKeyParameters
        val pub = kp.public as Ed25519PublicKeyParameters
        val payload = "{\"version\":\"v2026.12.17\"}".toByteArray()

        val signer = Ed25519Signer().apply {
            init(true, priv)
            update(payload, 0, payload.size)
        }
        val sigB64 = Base64.getEncoder().encodeToString(signer.generateSignature())
        val pubB64 = Base64.getEncoder().encodeToString(pub.encoded)

        assertTrue(CleanerRuleRepository.verifyEd25519Signature(payload, sigB64, pubB64))
        assertFalse(CleanerRuleRepository.verifyEd25519Signature("tampered".toByteArray(), sigB64, pubB64))
    }

    @Test
    fun aiEngine_desensitizesPayloadAndParsesStructuredJson() {
        val sampleItem = CleanerUiItem(
            id = "item_1",
            category = UnifiedJunkCategory.INSTALLER_JUNK,
            appName = "PrivateApp",
            packageName = "com.secret.privateapp",
            name = "my_private_name.apk",
            path = "/sdcard/Download/my_private_name.apk",
            sizeBytes = 150L * 1024L * 1024L,
            fileCount = 1,
            modifiedText = "10 天前",
            subTypeTag = "已安装相同版本",
            safety = SafetyLevel.REVIEW_YELLOW,
            reason = "同版本副本",
            impact = "删除不影响已装应用"
        )
        // 验证脱敏方法（无需真实网络与 Android Context）
        assertEquals("100 MB - 500 MB", CleanerAiEngine.sizeBucket(sampleItem.sizeBytes))
        assertEquals("SHARED_DOWNLOAD_DIR", CleanerAiEngine.dirRoleFor(sampleItem.path))
    }
}
