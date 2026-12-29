package com.omniquest.app.cleaner

import android.content.Context
import com.omniquest.app.ui.cleaner.RuleItemUi
import com.omniquest.app.ui.cleaner.RulePackUi
import com.omniquest.app.ui.cleaner.SafetyLevel
import com.omniquest.app.ui.cleaner.UnifiedJunkCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.io.File
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest
import java.util.Base64

/**
 * 声明式清理规则协议（仅允许描述匹配条件、分类、风险与影响，严禁包含 Shell/ADB/脚本/任意绝对路径）。
 */
@Serializable
data class CleanerRuleDefinition(
    val id: String,
    val name: String,
    val version: Int = 1,
    val author: String = "OmniQuest",
    val category: String,
    val root: String, // 逻辑根目录代号，如 APP_DATA_CACHE / SHARED_DOWNLOAD / OMNILINK_IMPORTED_APPS / ANDROID_OBB
    val match: CleanerRuleMatch = CleanerRuleMatch(),
    val requires: List<String> = emptyList(),
    val excludes: List<String> = emptyList(),
    val risk: String = "SAFE",
    val description: String = "",
    val impact: String = "",
    val enabled: Boolean = true,
    /** v2：规则命中时是否默认勾选；REVIEW 级别规则始终不默认勾选。 */
    val defaultSelected: Boolean = true,
    /** v2：删除后是否可以重新生成（不可再生的缓存/存档需特别提示）。 */
    val recoverable: Boolean = true,
    /** v2：是否已在真机确认过（未确认的规则最高只能 REVIEW，报告必须列出）。 */
    val verified: Boolean = true
)

@Serializable
data class CleanerRuleMatch(
    val packageNames: List<String> = emptyList(),
    val pathContains: List<String> = emptyList(),
    val extensions: List<String> = emptyList(),
    val namePatterns: List<String> = emptyList(),
    val minSizeBytes: Long = 0L,
    val minAgeHours: Int = 0,
    /** v2：任一祖先目录名匹配即可。 */
    val underDirNames: List<String> = emptyList(),
    /** v2：相对逻辑根的全路径 glob，只允许 * 与 **；`|` 分隔多个备选。 */
    val pathGlob: String = "",
    val excludeGlobs: List<String> = emptyList(),
    val maxSizeBytes: Long = 0L,
    /** INSTALLED / UNINSTALLED / ANY */
    val ownership: String = "ANY"
)

@Serializable
data class CleanerRulePackFile(
    val id: String,
    val name: String,
    val version: String,
    val updatedAt: String,
    val changelog: String = "",
    val minSchemaVersion: Int = 1,
    val rules: List<CleanerRuleDefinition> = emptyList()
)

@Serializable
data class CleanerRuleManifest(
    val version: String,
    val updatedAt: String,
    val schemaVersion: Int = 1,
    val revokedRuleIds: List<String> = emptyList(),
    val packs: List<CleanerRuleManifestPack> = emptyList()
)

@Serializable
data class CleanerRuleManifestPack(
    val id: String,
    val fileName: String,
    val name: String,
    val version: String,
    val sha256: String,
    val updatedAt: String = "",
    val changelog: String = ""
)

/**
 * 规则引擎与在线规则仓库：
 * - 内置基础规则 + 本地缓存已下载规则 + HTTPS 在线更新
 * - 支持 Ed25519 数字签名校验、SHA-256 完整性验证、声明式安全校验、原子更新、上一版本回退、撤销列表与离线模式
 */
class CleanerRuleRepository(
    private val context: Context,
    private val httpClient: OkHttpClient
) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
    private val rulesRootDir = File(context.filesDir, "cleaner_rules_verified")
    private val activeDir = File(rulesRootDir, "active")
    private val backupDir = File(rulesRootDir, "backup")
    private val stagingDir = File(rulesRootDir, "staging")
    private val updateMutex = kotlinx.coroutines.sync.Mutex()
    private val stateFile = File(rulesRootDir, "rule_state.json")

    @Serializable
    private data class LocalRuleState(
        val repoManifestUrl: String = DEFAULT_MANIFEST_URL,
        val disabledPackIds: Set<String> = emptySet(),
        val disabledRuleIds: Set<String> = emptySet(),
        val revokedRuleIds: Set<String> = emptySet(),
        val manifestVersion: String = "v2026.12.16-builtin"
    )

    companion object {
        const val DEFAULT_MANIFEST_URL =
            "https://raw.githubusercontent.com/omniquest/cleaner-rules/main/manifest.json"
        private val signingKey get() = com.omniquest.app.BuildConfig.CLEANER_RULE_KEY

        fun validPackId(id: String) = id.matches(Regex("[A-Za-z0-9_][A-Za-z0-9_.-]{0,95}")) && ".." !in id

        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it) }
        }

        fun verifyEd25519Signature(payload: ByteArray, signatureBase64: String, publicKeyBase64: String): Boolean {
            if (publicKeyBase64.isBlank()) return false
            return runCatching {
                val pubBytes = Base64.getDecoder().decode(publicKeyBase64.trim())
                val sigBytes = Base64.getDecoder().decode(signatureBase64.trim())
                require(pubBytes.size == 32 && sigBytes.size == 64)
                val verifier = Ed25519Signer()
                verifier.init(false, Ed25519PublicKeyParameters(pubBytes, 0))
                verifier.update(payload, 0, payload.size)
                verifier.verifySignature(sigBytes)
            }.getOrDefault(false)
        }

        /** 校验规则是否严格为声明式（禁止任何 Shell/ADB/越界路径/命令注入）。 */
        fun isRuleDeclarativeSafe(rule: CleanerRuleDefinition): Boolean {
            val forbiddenTokens = listOf("rm ", "sh ", "adb ", "su ", ";", "&&", "||", "`", "$(", "..")
            val fields = listOf(rule.id, rule.root, rule.match.pathGlob) + rule.match.pathContains +
                rule.match.namePatterns + rule.match.underDirNames + rule.match.excludeGlobs
            if (fields.any { f -> forbiddenTokens.any { f.contains(it, ignoreCase = true) } }) return false
            if (rule.root !in setOf("APP_DATA_CACHE","APP_DATA","SHARED_STORAGE","SHARED","SHARED_DOWNLOAD","OMNILINK_IMPORTED_APPS","ANDROID_DATA_OBB")) return false
            if (!validPackId(rule.id) || rule.match.minAgeHours < 0 || rule.match.minSizeBytes < 0 || rule.match.maxSizeBytes < 0) return false
            if (rule.match.ownership.uppercase() !in setOf("INSTALLED","UNINSTALLED","ANY")) return false
            if (rule.match.pathGlob.isNotBlank() && (rule.match.pathGlob.startsWith("/") || rule.match.pathGlob.length > 512)) return false
            if (rule.match.excludeGlobs.any { it.startsWith("/") || it.length > 256 }) return false
            if (fields.any { it.startsWith("/") || it.length > 256 }) return false
            return rule.id.isNotBlank() && rule.name.isNotBlank()
        }
    }

    init {
        if (!activeDir.exists() && backupDir.exists()) backupDir.renameTo(activeDir)
        activeDir.mkdirs()
        backupDir.mkdirs()
    }

    fun getRepoUrl(): String = loadState().repoManifestUrl

    fun setRepoUrl(url: String) {
        val trimmed = url.trim()
        if (trimmed.startsWith("https://", ignoreCase = true)) {
            saveState(loadState().copy(repoManifestUrl = trimmed))
        }
    }

    fun getManifestVersion(): String = loadState().manifestVersion

    /** 加载所有生效规则包（内置基础规则 + 本地已下载覆盖包）。 */
    @Synchronized
    fun loadRulePacks(): List<CleanerRulePackFile> {
        val state = loadState()
        val builtIn = builtInRulePacks().associateBy { it.id }.toMutableMap()
        activeDir.listFiles { f -> f.extension == "json" }?.forEach { file ->
            runCatching {
                val parsed = json.decodeFromString<CleanerRulePackFile>(file.readText())
                val safeRules = parsed.rules
                    .filter { isRuleDeclarativeSafe(it) && it.id !in state.revokedRuleIds }
                builtIn[parsed.id] = parsed.copy(rules = safeRules)
            }
        }
        return builtIn.values.toList()
    }

    /** 转换为规则中心 UI 模型（支持试运行命中统计注入）。 */
    fun loadRulePacksUi(
        dryRunHitsByRuleId: Map<String, Int> = emptyMap(),
        remoteManifest: CleanerRuleManifest? = null
    ): List<RulePackUi> {
        val state = loadState()
        val remoteById = remoteManifest?.packs?.associateBy { it.id }.orEmpty()
        val local = loadRulePacks()
        val newPacks = remoteById.values.filter { r -> local.none { it.id == r.id } }.map {
            CleanerRulePackFile(it.id,it.name,"0",it.updatedAt,rules=emptyList())
        }
        return (local + newPacks).map { pack ->
            val remote = remoteById[pack.id]
            val hasUpdate = remote != null && compareVersions(remote.version, pack.version) > 0
            val packBytes = runCatching { json.encodeToString(pack).toByteArray() }.getOrDefault(ByteArray(0))
            val shaShort = sha256Hex(packBytes).let { if (it.length >= 8) "${it.take(4)}…${it.takeLast(4)}" else it }
            val isDownloaded = File(activeDir, "${pack.id}.json").exists()
            RulePackUi(
                id = pack.id,
                fileName = "rules/${pack.id}.json",
                name = pack.name,
                source = if (pack in newPacks) "可下载" else if (isDownloaded) "官方在线规则" else "APK 内置基础规则",
                version = pack.version,
                ruleCount = pack.rules.size,
                enabled = pack.id !in state.disabledPackIds,
                hasUpdate = hasUpdate,
                latestVersion = remote?.version ?: pack.version,
                sha256Short = shaShort,
                updatedAt = pack.updatedAt,
                changelog = remote?.changelog?.ifBlank { pack.changelog } ?: pack.changelog,
                rules = pack.rules.map { r ->
                    RuleItemUi(
                        id = r.id,
                        name = r.name,
                        category = mapCategory(r.category).title,
                        risk = mapRisk(r.risk),
                        matchSummary = buildMatchSummary(r),
                        impact = r.impact.ifBlank { r.description },
                        enabled = r.enabled && r.id !in state.disabledRuleIds,
                        dryRunHits = dryRunHitsByRuleId[r.id] ?: 0
                    )
                }
            )
        }
    }

    /** 返回所有已启用且未被撤销的有效规则。 */
    fun activeRules(): List<CleanerRuleDefinition> {
        val state = loadState()
        return loadRulePacks()
            .filter { it.id !in state.disabledPackIds }
            .flatMap { it.rules }
            .filter { it.enabled && it.id !in state.disabledRuleIds && it.id !in state.revokedRuleIds }
    }

    fun togglePack(packId: String) {
        val st = loadState()
        val next = if (packId in st.disabledPackIds) st.disabledPackIds - packId else st.disabledPackIds + packId
        saveState(st.copy(disabledPackIds = next))
    }

    fun toggleRule(ruleId: String) {
        val st = loadState()
        val next = if (ruleId in st.disabledRuleIds) st.disabledRuleIds - ruleId else st.disabledRuleIds + ruleId
        saveState(st.copy(disabledRuleIds = next))
    }

    fun deleteDownloadedPack(packId: String): Boolean {
        if (!validPackId(packId)) return false
        val file = File(activeDir, "$packId.json")
        return file.exists() && file.delete()
    }

    @Synchronized
    fun restoreDefaults() {
        activeDir.listFiles()?.forEach { it.delete() }
        saveState(LocalRuleState(repoManifestUrl = loadState().repoManifestUrl,revokedRuleIds=loadState().revokedRuleIds))
    }

    @Synchronized
    fun rollbackToBackup(): Boolean {
        val marker = File(backupDir,"version")
        if (!marker.isFile) return false
        val version = marker.readText()
        val discarded = File(rulesRootDir,"discarded")
        discarded.deleteRecursively()
        if (!activeDir.renameTo(discarded)) return false
        if (!backupDir.renameTo(activeDir)) {
            discarded.renameTo(activeDir)
            return false
        }
        marker.parentFile?.mkdirs()
        saveState(loadState().copy(manifestVersion=version))
        return true
    }

    @Synchronized
    private fun activate(manifest: CleanerRuleManifest) {
        val old = loadState()
        activeDir.listFiles { f -> f.extension=="json" }.orEmpty().forEach { file ->
            val target = File(stagingDir,file.name)
            if (!target.exists()) file.copyTo(target)
        }
        File(activeDir,"version").writeText(old.manifestVersion)
        check(backupDir.deleteRecursively() && activeDir.renameTo(backupDir))
        if (!stagingDir.renameTo(activeDir)) {
            check(backupDir.renameTo(activeDir))
            error("规则切换失败，已恢复原版本")
        }
        saveState(old.copy(manifestVersion=manifest.version,revokedRuleIds=old.revokedRuleIds+manifest.revokedRuleIds))
    }

    /** 检查在线规则清单（强制 HTTPS + 强制签名校验 + 失败降级离线）。 */
    suspend fun checkOnlineManifest(manifestUrl: String = getRepoUrl()): Result<CleanerRuleManifest> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(manifestUrl.startsWith("https://", ignoreCase = true)) { "规则源必须使用 HTTPS 协议" }
                check(signingKey.isNotBlank()) { "此构建未配置规则发布公钥，继续使用离线规则" }
                val manifestBytes = httpGetBytesWithRetry(manifestUrl)
                val sigUrl = manifestUrl.substringBeforeLast('/') + "/manifest.sig"
                val sigText = String(httpGetBytesWithRetry(sigUrl)).trim()
                check(verifyEd25519Signature(manifestBytes, sigText, signingKey)) { "规则签名无效" }
                val manifest = json.decodeFromString<CleanerRuleManifest>(String(manifestBytes))
                check(manifest.schemaVersion in 1..2) { "规则协议版本不受当前客户端支持" }
                check(manifest.packs.size <= 64 && manifest.packs.distinctBy { it.id }.size == manifest.packs.size)
                check(manifest.packs.all { validPackId(it.id) && it.fileName == "rules/${it.id}.json" &&
                    it.sha256.matches(Regex("[a-fA-F0-9]{64}")) }) { "清单路径或摘要无效" }
                manifest
            }
        }

    /** 原子下载并更新指定或全部规则包（SHA-256 校验 + 格式校验 + 备份旧版）。 */
    suspend fun downloadAndApplyPacks(
        manifest: CleanerRuleManifest,
        targetPackId: String? = null,
        manifestUrl: String = getRepoUrl()
    ): Result<Int> = withContext(Dispatchers.IO) {
        updateMutex.withLock { runCatching {
            check(checkOnlineManifest(manifestUrl).getOrThrow() == manifest) { "清单已变化，请重新检查" }
            val localVersions = loadRulePacks().associate { it.id to it.version }
            val baseUrl = manifestUrl.substringBeforeLast('/')
            val toDownload = if (targetPackId != null) {
                manifest.packs.filter { it.id == targetPackId }
            } else {
                manifest.packs
            }
            val upgrades = toDownload.filter { compareVersions(it.version,localVersions[it.id] ?: "0") > 0 }

            stagingDir.deleteRecursively()
            stagingDir.mkdirs()

            val verifiedFiles = mutableListOf<Pair<String, File>>()
            for (entry in upgrades) {
                val url = "$baseUrl/${entry.fileName.trimStart('/')}"
                val bytes = httpGetBytesWithRetry(url)
                if (entry.sha256.isNotBlank()) {
                    val actual = sha256Hex(bytes)
                    check(actual.equals(entry.sha256, ignoreCase = true)) {
                        "规则包 ${entry.id} SHA-256 校验失败"
                    }
                }
                val parsed = json.decodeFromString<CleanerRulePackFile>(String(bytes))
                check(parsed.id == entry.id && parsed.version == entry.version && parsed.minSchemaVersion <= 2 && parsed.rules.distinctBy { it.id }.size == parsed.rules.size && parsed.rules.size <= 512 && parsed.rules.all { isRuleDeclarativeSafe(it) }) {
                    "规则包 ${entry.id} 含有不安全的非声明式字段"
                }
                val staged = File(stagingDir, "${entry.id}.json")
                staged.writeBytes(bytes)
                verifiedFiles += entry.id to staged
            }

            if (verifiedFiles.isEmpty()) {
                val old = loadState()
                saveState(old.copy(revokedRuleIds = old.revokedRuleIds + manifest.revokedRuleIds))
                return@runCatching 0
            }
            activate(manifest)
            verifiedFiles.size
        } }
    }

    private fun httpGetBytesWithRetry(url: String, maxRetries: Int = 2): ByteArray {
        var lastError: Throwable? = null
        repeat(maxRetries + 1) {
            try {
                val req = Request.Builder().url(url).get().build()
                httpClient.newBuilder().followSslRedirects(false).build().newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val source = resp.body?.source() ?: error("空响应体")
                    check(!source.request(2L*1024*1024+1)) { "规则响应超过 2 MiB" }
                    return source.readByteArray()
                }
            } catch (e: Throwable) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("网络请求失败")
    }

    private fun loadState(): LocalRuleState = runCatching {
        if (!stateFile.exists()) LocalRuleState()
        else json.decodeFromString<LocalRuleState>(stateFile.readText())
    }.getOrDefault(LocalRuleState())

    @Synchronized
    private fun saveState(state: LocalRuleState) {
        runCatching {
            rulesRootDir.mkdirs()
            val pending = File(rulesRootDir,"new-state")
            pending.writeText(json.encodeToString(state))
            check(pending.renameTo(stateFile))
        }
    }

    private fun compareVersions(a: String, b: String): Int {
        val pa = a.removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        val pb = b.removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(pa.size, pb.size)
        for (i in 0 until maxLen) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    private fun buildMatchSummary(r: CleanerRuleDefinition): String = buildString {
        append(r.root)
        if (r.match.extensions.isNotEmpty()) append(" · ext:${r.match.extensions.joinToString(",")}")
        if (r.match.pathContains.isNotEmpty()) append(" · ${r.match.pathContains.first()}")
        if (r.match.minAgeHours > 0) append(" · >=${r.match.minAgeHours}h")
    }

    fun mapCategory(raw: String): UnifiedJunkCategory = when (raw.uppercase()) {
        "APP_CACHE" -> UnifiedJunkCategory.APP_CACHE
        "SYSTEM_JUNK" -> UnifiedJunkCategory.SYSTEM_JUNK
        "TEMP_FILES" -> UnifiedJunkCategory.TEMP_FILES
        "LOG_JUNK" -> UnifiedJunkCategory.LOG_JUNK
        "TRANSFER_RESIDUE" -> UnifiedJunkCategory.TRANSFER_RESIDUE
        "QUEST_JUNK" -> UnifiedJunkCategory.QUEST_JUNK
        "EMPTY_ITEMS" -> UnifiedJunkCategory.EMPTY_ITEMS
        "UNINSTALL_RESIDUE" -> UnifiedJunkCategory.UNINSTALL_RESIDUE
        "INSTALLER_JUNK" -> UnifiedJunkCategory.INSTALLER_JUNK
        "THUMBNAIL_CACHE" -> UnifiedJunkCategory.THUMBNAIL_CACHE
        else -> UnifiedJunkCategory.UNKNOWN_FILES
    }

    fun mapRisk(raw: String): SafetyLevel = when (raw.uppercase()) {
        "SAFE", "LOW", "GREEN" -> SafetyLevel.SAFE_GREEN
        "REVIEW", "MEDIUM", "YELLOW" -> SafetyLevel.REVIEW_YELLOW
        "ANALYZE", "ORANGE" -> SafetyLevel.ANALYZE_ORANGE
        else -> SafetyLevel.PROTECTED_RED
    }

    /** APK 内置基础规则包（离线模式完整可用）。v2：新增 pathGlob / ownership / verified 等字段。 */
    private fun builtInRulePacks(): List<CleanerRulePackFile> = listOf(
        CleanerRulePackFile(
            id = "quest_common",
            name = "Quest 平台通用规则",
            version = "v2.5.0",
            updatedAt = "2026-12-18",
            changelog = "v2：规则改用 APP_DATA + pathGlob + ownership；Quest 浏览器 / 投屏 / OmniQuest 自身缓存。",
            rules = listOf(
                CleanerRuleDefinition(
                    id = "quest_browser_cache",
                    name = "Quest 浏览器 WebView 缓存",
                    category = "APP_CACHE",
                    root = "APP_DATA",
                    match = CleanerRuleMatch(
                        packageNames = listOf("com.oculus.browser"),
                        pathGlob = "Android/data/com.oculus.browser/cache/**|Android/data/com.oculus.browser/code_cache/**",
                        ownership = "INSTALLED"
                    ),
                    risk = "SAFE",
                    description = "可重建的网页图片与脚本缓存",
                    impact = "下次打开网页重新加载静态资源，不影响书签与登录态"
                ),
                CleanerRuleDefinition(
                    id = "quest_cast_temp",
                    name = "Quest 投屏与录制临时缓存",
                    category = "QUEST_JUNK",
                    root = "APP_DATA",
                    match = CleanerRuleMatch(
                        packageNames = listOf("com.oculus.metacam", "com.oculus.vrshell"),
                        pathGlob = "Android/data/com.oculus.metacam/cache/**|Android/data/com.oculus.metacam/code_cache/**|" +
                            "Android/data/com.oculus.vrshell/cache/**|Android/data/com.oculus.vrshell/code_cache/**",
                        ownership = "INSTALLED"
                    ),
                    risk = "SAFE",
                    description = "已结束的投屏或录制过程临时缓冲",
                    impact = "不影响 Oculus/VideoShots 已保存的成品录屏与截图"
                ),
                CleanerRuleDefinition(
                    id = "omniquest_self_cache",
                    name = "OmniQuest 自身运行缓存",
                    category = "QUEST_JUNK",
                    root = "APP_DATA",
                    match = CleanerRuleMatch(
                        packageNames = listOf("com.mashiro.omniquest", "com.mashiro.omniquest.debug"),
                        pathGlob = "Android/data/com.mashiro.omniquest/cache/**|Android/data/com.mashiro.omniquest/code_cache/**|" +
                            "Android/data/com.mashiro.omniquest.debug/cache/**|Android/data/com.mashiro.omniquest.debug/code_cache/**",
                        ownership = "INSTALLED"
                    ),
                    risk = "SAFE",
                    description = "OmniQuest 临时图像与诊断缓存",
                    impact = "删除后按需重建，不影响应用配置"
                )
            )
        ),
        CleanerRulePackFile(
            id = "android_common",
            name = "Android 通用临时与日志规则",
            version = "v2.4.0",
            updatedAt = "2026-12-18",
            changelog = "v2：新增标准应用缓存、目录式日志、系统垃圾、缩略图、UE/Unity 日志、WebView 与 shader 缓存；.part/.bak 等继续强制保护。",
            rules = listOf(
                CleanerRuleDefinition(
                    id = "app_ext_cache",
                    name = "标准应用外部缓存",
                    category = "APP_CACHE",
                    root = "APP_DATA",
                    match = CleanerRuleMatch(
                        pathGlob = "Android/data/*/cache/**|Android/data/*/code_cache/**",
                        ownership = "INSTALLED"
                    ),
                    risk = "SAFE",
                    description = "标准应用外部缓存（Android/data/<包>/cache 与 code_cache），10 分钟写入保护之外可清理",
                    impact = "删除后应用会按需重新生成缓存，首次加载可能变慢"
                ),
                CleanerRuleDefinition(
                    id = "common_expired_temp",
                    name = "过期临时文件",
                    category = "TEMP_FILES",
                    root = "SHARED",
                    match = CleanerRuleMatch(
                        extensions = listOf("tmp", "temp"),
                        excludeGlobs = listOf("Download/**"),
                        minAgeHours = 24
                    ),
                    risk = "SAFE",
                    defaultSelected = true,
                    description = "超过 24 小时未修改且不在 Download 下的 .tmp/.temp 临时文件",
                    impact = "清理已中断任务残留，不影响正在下载的文件"
                ),
                CleanerRuleDefinition(
                    id = "common_expired_logs",
                    name = "过期运行与崩溃日志",
                    category = "LOG_JUNK",
                    root = "SHARED",
                    match = CleanerRuleMatch(
                        extensions = listOf("log", "dmp", "trace", "tombstone"),
                        excludeGlobs = listOf("**/*.db", "**/*.sqlite", "**/*.sqlite3")
                    ),
                    risk = "SAFE",
                    description = "共享存储中的历史运行与崩溃日志，是否过期由日志保留策略决定",
                    impact = "保留近期日志用于排障，仅清理历史归档日志"
                ),
                CleanerRuleDefinition(
                    id = "app_expired_logs",
                    name = "应用外部日志",
                    category = "LOG_JUNK",
                    root = "APP_DATA",
                    match = CleanerRuleMatch(
                        pathGlob = "Android/data/*/files/**",
                        extensions = listOf("log", "dmp", "trace", "tombstone"),
                        excludeGlobs = listOf("**/*.db", "**/*.sqlite", "**/*.sqlite3")
                    ),
                    risk = "SAFE",
                    description = "Android/data/<包>/files 下的历史运行与崩溃日志",
                    impact = "保留近期日志用于排障，仅清理历史归档日志"
                ),
                CleanerRuleDefinition(
                    id = "sys_os_junk",
                    name = "系统垃圾文件",
                    category = "SYSTEM_JUNK",
                    root = "SHARED",
                    match = CleanerRuleMatch(
                        namePatterns = listOf(".DS_Store", "Thumbs.db", "desktop.ini", "._*"),
                        maxSizeBytes = 8192,
                        minAgeHours = 1
                    ),
                    risk = "SAFE",
                    description = "系统生成的小体积元数据文件（.DS_Store / Thumbs.db / desktop.ini / AppleDouble）",
                    impact = "可安全重建的目录元数据，不影响个人文件内容"
                ),
                CleanerRuleDefinition(
                    id = "sys_lost_dir",
                    name = "LOST.DIR 崩溃残留",
                    category = "SYSTEM_JUNK",
                    root = "SHARED",
                    match = CleanerRuleMatch(pathGlob = "LOST.DIR/**"),
                    risk = "REVIEW",
                    description = "Android LOST.DIR 中的崩溃恢复碎片，请确认无需找回",
                    impact = "删除后无法从 LOST.DIR 恢复对应文件"
                ),
                CleanerRuleDefinition(
                    id = "sys_trash_dirs",
                    name = "废弃回收站目录",
                    category = "SYSTEM_JUNK",
                    root = "SHARED",
                    match = CleanerRuleMatch(pathGlob = "**/.Trash-*/**|**/.Trashes/**"),
                    risk = "REVIEW",
                    description = "文件管理器/外置盘留下的 .Trash 目录内容",
                    impact = "删除后这些已移入回收站的文件不可恢复"
                ),
                CleanerRuleDefinition(
                    id = "media_trashed",
                    name = "Android 已标记删除的媒体",
                    category = "TEMP_FILES",
                    root = "SHARED",
                    match = CleanerRuleMatch(pathGlob = "**/.trashed-*"),
                    risk = "REVIEW",
                    description = "Android 媒体库标记为待删除的 .trashed-* 文件",
                    impact = "请确认不是相册中仍可见的媒体文件"
                ),
                CleanerRuleDefinition(
                    id = "thumb_media_store",
                    name = "相册缩略图缓存",
                    category = "THUMBNAIL_CACHE",
                    root = "SHARED",
                    match = CleanerRuleMatch(
                        pathGlob = "DCIM/.thumbnails/**|Pictures/.thumbnails/**|Movies/.thumbnails/**",
                        extensions = listOf("jpg", "png", ""),
                        minAgeHours = 24
                    ),
                    risk = "REVIEW",
                    defaultSelected = false,
                    description = "DCIM/Pictures/Movies 的 .thumbnails 缩略图索引，不影响原始照片",
                    impact = "删除后相册/文件选择器会重新生成缩略图，首次浏览可能变慢"
                ),
                CleanerRuleDefinition(
                    id = "unreal_saved_logs",
                    name = "Unreal 引擎 Saved 日志与崩溃报告",
                    category = "LOG_JUNK",
                    root = "APP_DATA",
                    match = CleanerRuleMatch(
                        pathGlob = "Android/data/*/files/UE4Game/*/*/Saved/Logs/**|Android/data/*/files/UE4Game/*/*/Saved/Crashes/**|" +
                            "Android/data/*/files/UnrealGame/*/*/Saved/Logs/**|Android/data/*/files/UnrealGame/*/*/Saved/Crashes/**",
                        excludeGlobs = listOf("**/SaveGames/**", "**/Saved/SaveGames/**")
                    ),
                    risk = "SAFE",
                    verified = false,
                    description = "Unreal 引擎 Saved/Logs 与 Saved/Crashes 下的历史日志（真机路径待确认）",
                    impact = "移除历史日志与崩溃报告，不影响存档（SaveGames 已排除）"
                ),
                CleanerRuleDefinition(
                    id = "unity_analytics",
                    name = "Unity Analytics 记录",
                    category = "LOG_JUNK",
                    root = "APP_DATA",
                    match = CleanerRuleMatch(
                        pathGlob = "Android/data/*/files/Unity/*/Analytics/**"
                    ),
                    risk = "REVIEW",
                    verified = false,
                    description = "Unity 引擎 Analytics 本地记录（真机路径待确认）",
                    impact = "可能清理本地分析缓存，不影响游戏进度"
                ),
                CleanerRuleDefinition(
                    id = "webview_cache",
                    name = "WebView 缓存（Cache / GPUCache / Code Cache）",
                    category = "APP_CACHE",
                    root = "APP_DATA",
                    match = CleanerRuleMatch(
                        pathGlob = "Android/data/*/**/WebView/**/Cache/**|Android/data/*/**/WebView/**/GPUCache/**|" +
                            "Android/data/*/**/WebView/**/Code Cache/**|Android/data/*/**/webview/**/Cache/**|" +
                            "Android/data/*/**/webview/**/GPUCache/**|Android/data/*/**/webview/**/Code Cache/**"
                    ),
                    risk = "SAFE",
                    description = "WebView 的网页资源缓存（祖先目录含 WebView 且位于 Cache/GPUCache/Code Cache 下）",
                    impact = "下次加载网页重新下载资源，不影响登录数据"
                ),
                CleanerRuleDefinition(
                    id = "shader_cache",
                    name = "着色器与图形管线缓存",
                    category = "APP_CACHE",
                    root = "APP_DATA",
                    match = CleanerRuleMatch(
                        pathGlob = "**/shadercache/**|**/ShaderCache/**|**/UnityShaderCache/**|**/vulkan_pipeline_cache/**"
                    ),
                    risk = "REVIEW",
                    defaultSelected = false,
                    description = "游戏/引擎着色器缓存，删除后首次启动可能重新编译并卡顿",
                    impact = "首次启动可能变慢或短暂卡顿，随后可重新生成"
                )
            )
        ),
        CleanerRulePackFile(
            id = "omnilink",
            name = "OmniLink 传输与安装规则",
            version = "v1.3.0",
            updatedAt = "2026-12-18",
            changelog = "v2：保留已完成导入副本规则，继续要求传输完成与无活动引用证据。",
            rules = listOf(
                CleanerRuleDefinition(
                    id = "omnilink_completed_import",
                    name = "OmniLink 已完成导入副本",
                    category = "TRANSFER_RESIDUE",
                    root = "OMNILINK_IMPORTED_APPS",
                    match = CleanerRuleMatch(extensions = listOf("apk", "apks", "xapk", "apkm"), minAgeHours = 24),
                    requires = listOf("TRANSFER_COMPLETED", "NO_ACTIVE_REFERENCE"),
                    risk = "SAFE",
                    description = "已完成手机导入的历史安装包副本",
                    impact = "删除后如需再次安装可重新从手机端传输"
                )
            )
        ),
        CleanerRulePackFile(
            id = "uninstall_residue",
            name = "卸载残留与存档防误删规则",
            version = "v2.2.0",
            updatedAt = "2026-12-18",
            changelog = "v2：孤儿判定结合可信安装清单；缓存子树可复核，其余残留仅分析；OBB 一律仅分析。",
            rules = listOf(
                CleanerRuleDefinition(
                    id = "uninstall_orphan_dir",
                    name = "已卸载应用数据/OBB 残留",
                    category = "UNINSTALL_RESIDUE",
                    root = "ANDROID_DATA_OBB",
                    requires = listOf("TRUSTED_PACKAGE_LIST", "NOT_INSTALLED"),
                    risk = "REVIEW",
                    defaultSelected = false,
                    description = "已卸载应用遗留的目录，已自动排除疑似存档与配置",
                    impact = "若以后重装该应用需重新下载扩展资源"
                )
            )
        ),
        CleanerRulePackFile(
            id = "installer",
            name = "安装包状态识别规则",
            version = "v1.9.0",
            updatedAt = "2026-12-18",
            changelog = "v2：共享存储安装包一律需要确认；OmniLink 副本由专属规则处理。",
            rules = listOf(
                CleanerRuleDefinition(
                    id = "installer_archive_scan",
                    name = "APK / APKS / XAPK 安装包分析",
                    category = "INSTALLER_JUNK",
                    root = "SHARED",
                    match = CleanerRuleMatch(
                        extensions = listOf("apk", "apks", "apkm", "xapk"),
                        excludeGlobs = listOf("Download/OmniLink/**")
                    ),
                    risk = "REVIEW",
                    description = "按当前安装状态和版本关系细分安装包（已安装同版本/旧版本默认推荐清理）",
                    impact = "删除安装包不影响已安装应用，未安装与新版本安装包默认保留"
                )
            )
        ),
        CleanerRulePackFile(
            id = "qingzhuo_common",
            name = "常见框架、广告与工具缓存规则",
            version = "v1.0.0",
            updatedAt = "2026-12-24",
            changelog = "对标清浊常见规则：覆盖图片/网络/广告 SDK 缓存、内嵌浏览器缓存、VR 串流侧载工具临时日志与下载区过期临时文件。",
            rules = listOf(
                CleanerRuleDefinition(
                    id = "qz_ad_sdk_cache",
                    name = "广告联盟视频与素材缓存",
                    category = "APP_CACHE",
                    root = "SHARED",
                    match = CleanerRuleMatch(
                        pathGlob = "UnityAdsVideoCache/**|**/UnityAdsCache/**|**/pangle_ad/**|**/gdt_plugin/**|**/ksad/**|**/mintegral/**|**/vungle_cache/**|**/SupersonicAds/**",
                        minAgeHours = 1
                    ),
                    risk = "SAFE",
                    defaultSelected = true,
                    description = "第三方广告 SDK 留下的视频与图片素材缓存",
                    impact = "完全可安全清理，不影响任何应用正常功能"
                ),
                CleanerRuleDefinition(
                    id = "qz_app_ad_and_media_cache",
                    name = "应用图片、网络与广告框架缓存",
                    category = "APP_CACHE",
                    root = "APP_DATA",
                    match = CleanerRuleMatch(
                        pathGlob = "Android/data/*/files/glide/**|Android/data/*/files/coil/**|Android/data/*/files/fresco/**|" +
                            "Android/data/*/files/image_cache/**|Android/data/*/files/http_cache/**|Android/data/*/files/exoplayer/**|" +
                            "Android/data/*/files/UnityAdsCache/**|Android/data/*/files/adcache/**|Android/data/*/files/pangle/**|" +
                            "Android/data/*/files/applovin/**|Android/data/*/files/vungle/**",
                        ownership = "INSTALLED",
                        minAgeHours = 1
                    ),
                    risk = "SAFE",
                    defaultSelected = true,
                    description = "应用内部 Glide/Coil/ExoPlayer 图片媒体缓冲及内置广告缓存",
                    impact = "删除后按需自动重新加载，不影响账号与存档"
                ),
                CleanerRuleDefinition(
                    id = "qz_app_chromium_cache",
                    name = "应用内嵌 Chromium 网页缓存",
                    category = "APP_CACHE",
                    root = "APP_DATA",
                    match = CleanerRuleMatch(
                        pathGlob = "Android/data/*/files/**/app_webview/**/Cache/**|Android/data/*/files/**/app_webview/**/GPUCache/**|" +
                            "Android/data/*/files/**/app_webview/**/Code Cache/**",
                        ownership = "INSTALLED",
                        minAgeHours = 1
                    ),
                    risk = "SAFE",
                    defaultSelected = true,
                    description = "应用内嵌 Chromium 浏览器的静态网页与图形缓存",
                    impact = "下次浏览网页自动重建，不影响 Cookie 与登录态"
                ),
                CleanerRuleDefinition(
                    id = "qz_app_crash_diagnostics",
                    name = "应用崩溃上报与历史诊断日志",
                    category = "LOG_JUNK",
                    root = "APP_DATA",
                    match = CleanerRuleMatch(
                        pathGlob = "Android/data/*/files/**/Crashlytics/**|Android/data/*/files/**/Bugly/**|Android/data/*/files/**/Sentry/**",
                        excludeGlobs = listOf("**/UE4Game/**", "**/UnrealGame/**"),
                        extensions = listOf("log", "dmp", "trace", "txt"),
                        ownership = "INSTALLED",
                        minAgeHours = 72
                    ),
                    risk = "SAFE",
                    defaultSelected = true,
                    description = "超过 3 天的 Crashlytics / Bugly / Sentry 崩溃诊断记录",
                    impact = "仅清理历史诊断记录，不影响应用运行"
                ),
                CleanerRuleDefinition(
                    id = "qz_vr_tools_temp",
                    name = "VR 侧载与串流工具临时缓存",
                    category = "QUEST_JUNK",
                    root = "SHARED",
                    match = CleanerRuleMatch(
                        pathGlob = "SideQuest/temp/**|SideQuest/cache/**|QuestGamesOptimizer/temp/**|QuestGamesOptimizer/logs/**|ALVR/logs/**|VirtualDesktop/logs/**",
                        minAgeHours = 6
                    ),
                    risk = "SAFE",
                    defaultSelected = true,
                    description = "SideQuest、QGO、ALVR、VD 等工具产生的临时缓冲与旧日志",
                    impact = "不影响工具配置与已安装游戏"
                ),
                CleanerRuleDefinition(
                    id = "qz_download_expired_temp",
                    name = "下载目录过期临时与日志残留",
                    category = "TEMP_FILES",
                    root = "SHARED",
                    match = CleanerRuleMatch(
                        pathGlob = "Download/**/*.tmp|Download/**/*.temp|Download/**/*.log",
                        minAgeHours = 24
                    ),
                    risk = "SAFE",
                    defaultSelected = true,
                    description = "Download 目录中超过 24 小时未修改的 .tmp/.temp/.log 临时残留（.part/.crdownload 仍受保护）",
                    impact = "清理历史残留文件，正在下载的未完成文件不会受影响"
                )
            )
        )
    ) + v3Packs
}

// Compare the full effective rule set, including revisions and changed matching conditions.
internal fun List<CleanerRuleDefinition>.fingerprint(): String {
    val serialized = kotlinx.serialization.json.Json.encodeToString(
        kotlinx.serialization.builtins.ListSerializer(CleanerRuleDefinition.serializer()), this
    )
    return CleanerRuleRepository.sha256Hex(serialized.toByteArray())
}
