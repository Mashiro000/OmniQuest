package com.omniquest.app.cleaner

import com.omniquest.app.ui.cleaner.UnifiedJunkCategory

/**
 * 清理引擎 v2 的统一判定模型。
 *
 * 扫描完整顺序：FileFact（事实） → 归属 → 规则匹配 → Verdict（判定） → 聚合。
 * 任何被访问到的文件都必须落到一个 Verdict，不允许像 v1 那样在分类前直接 `return`。
 */
enum class Verdict(val label: String) {
    RECOMMEND("推荐清理"),
    REVIEW("需要确认"),
    ANALYZE_ONLY("仅分析"),
    PROTECTED("已保护"),
    IGNORED_BY_USER("用户忽略"),
    NO_RULE("无匹配规则"),
    UNREADABLE("无法读取");

    /** 适合展示为可勾选清理项（RECOMMEND / REVIEW）。 */
    val isActionable: Boolean get() = this == RECOMMEND || this == REVIEW
}

enum class FactSource { LOCAL_FS, SHIZUKU, STORAGE_STATS }

enum class OwnerConfidence { HIGH, MEDIUM, LOW, NONE }

enum class FileKind {
    APP_CACHE, THUMBNAIL, LOG, TEMP, INSTALLER, RESIDUE,
    USER_MEDIA, APP_DATA, SYSTEM_JUNK, EMPTY, UNKNOWN
}

/** 判定原因。UI 的“已保护与扫描范围”和零结果说明都从这里聚合生成。 */
enum class ReasonCode(val label: String) {
    RECOMMENDED("符合清理规则"),
    RECENT_WRITE_GUARD("10 分钟内修改，写入保护"),
    ACTIVE_TASK("被活跃任务引用"),
    WITHIN_RETENTION("仍在保留期内"),
    MANDATORY_PROTECTED("系统 / 个人目录强制保护"),
    USER_IGNORED("用户在忽略名单中排除"),
    APP_RUNNING("应用正在运行"),
    HARDLINK("存在硬链接，不能当作孤儿删除"),
    POSSIBLE_BACKUP_OR_INCOMPLETE_DOWNLOAD("疑似备份或未完成下载"),
    DB_FILE("数据库文件"),
    NO_SPECIFIC_RULE("没有匹配的专项规则"),
    UNKNOWN_OWNER("无法确认归属应用"),
    UNREADABLE("读取或身份核验失败"),
    LARGE_FILE("单个文件超过 500 MB"),
    SHADER_CACHE("着色器缓存，删除后首次启动可能卡顿"),
    GAME_CACHE("游戏缓存"),
    UNINSTALLED_OWNER("应用已卸载"),
    INSTALLED_OWNER("已安装应用的数据"),
    OBB_PROTECTED("OBB 数据仅分析"),
    USER_MEDIA("用户媒体 / 文档"),
    SAVE_OR_MOD("存档或 Mod 数据"),
    SYMLINK("符号链接"),
    EMPTY_DIRECTORY("空目录"),
    SYSTEM_SNAPSHOT("系统统计快照"),
    THUMBNAIL("缩略图缓存"),
    INSTALLER("安装包"),
    RESIDUE_CACHE("卸载残留缓存"),
    RESIDUE_OTHER("卸载残留的其他数据"),
    SYSTEM_JUNK("系统垃圾文件"),
    DEFAULT_RECOMMEND("已过期且无活跃任务");
}

enum class AgeBucket(val label: String) {
    UNDER_10M("< 10 分钟"),
    M10_60M("10 分钟–1 小时"),
    H1_6H("1–6 小时"),
    H6_24H("6–24 小时"),
    D1_3("1–3 天"),
    D3_7("3–7 天"),
    OVER_7D("> 7 天");

    companion object {
        fun of(ageMs: Long): AgeBucket {
            val age = ageMs.coerceAtLeast(0L)
            return when {
                age < 10L * 60_000L -> UNDER_10M
                age < 60L * 60_000L -> M10_60M
                age < 6L * 3600_000L -> H1_6H
                age < 24L * 3600_000L -> H6_24H
                age < 3L * 24L * 3600_000L -> D1_3
                age < 7L * 24L * 3600_000L -> D3_7
                else -> OVER_7D
            }
        }
    }
}

/** 扫描时一次性记录的事实，不依赖 UI 文案，可被复用于安全再校验。 */
data class FileFact(
    val path: String,
    val volume: String,
    val size: Long,
    val mtimeMs: Long,
    val identity: String? = null,
    val nlink: Int = 1,
    val isDir: Boolean = false,
    val isSymlink: Boolean = false,
    val hidden: Boolean = false,
    val source: FactSource = FactSource.LOCAL_FS
) {
    fun ageBucket(nowMs: Long): AgeBucket = AgeBucket.of(nowMs - mtimeMs)
}

data class Classification(
    val fact: FileFact,
    val ownerPackage: String? = null,
    val ownerConfidence: OwnerConfidence = OwnerConfidence.NONE,
    val kind: FileKind = FileKind.UNKNOWN,
    val category: UnifiedJunkCategory = UnifiedJunkCategory.UNKNOWN_FILES,
    val ruleId: String? = null,
    val verdict: Verdict = Verdict.NO_RULE,
    val reasonCode: ReasonCode = ReasonCode.NO_SPECIFIC_RULE,
    val ageBucket: AgeBucket = AgeBucket.UNDER_10M
) {
    val isActionable: Boolean get() = verdict.isActionable
}

/**
 * 聚合桶：不再为 PROTECTED / NO_RULE / UNREADABLE 之类的文件保存完整对象，
 * 只记录 (kind, verdict, reasonCode, ownerPackage, ageBucket) 的计数、字节数与至多 20 条样本路径。
 */
data class ClassificationBucket(
    val kind: FileKind,
    val verdict: Verdict,
    val reasonCode: ReasonCode,
    val ownerPackage: String?,
    val ageBucket: AgeBucket,
    val count: Int,
    val bytes: Long,
    val samplePaths: List<String> = emptyList(),
    val standardExternalCache: Boolean = false
)

data class ClassificationAggregate(
    val buckets: List<ClassificationBucket> = emptyList()
) {
    val totalFiles: Int get() = buckets.sumOf { it.count }
    val totalBytes: Long get() = buckets.sumOf { it.bytes }

    fun countOf(verdict: Verdict): Int = buckets.sumOf { if (it.verdict == verdict) it.count else 0 }
    fun bytesOf(verdict: Verdict): Long = buckets.sumOf { if (it.verdict == verdict) it.bytes else 0L }
    fun countOf(vararg verdicts: Verdict): Int = verdicts.sumOf { countOf(it) }
    fun bytesOf(vararg verdicts: Verdict): Long = verdicts.sumOf { bytesOf(it) }

    fun bucketsFor(verdict: Verdict): List<ClassificationBucket> = buckets.filter { it.verdict == verdict }

    /** 将同一原因码合并为一行，用于“已保护与扫描范围”和零结果说明。 */
    fun reasonSummaries(verdicts: Set<Verdict> = Verdict.entries.toSet()): List<AggregateReason> =
        buckets.asSequence().filter { it.verdict in verdicts }
            .groupBy { it.reasonCode }
            .map { (code, list) -> AggregateReason(code, list.sumOf { it.count }, list.sumOf { it.bytes }) }
            .sortedWith(compareByDescending<AggregateReason> { it.bytes }.thenByDescending { it.count })
}

data class AggregateReason(
    val code: ReasonCode,
    val count: Int,
    val bytes: Long
)

class ClassificationAggregator {
    private class MutableBucket(var count: Int, var bytes: Long) {
        val samples = ArrayList<String>(MAX_SAMPLES)
    }

    private val map = LinkedHashMap<String, MutableBucket>()

    fun add(classification: Classification) {
        val owner = classification.ownerPackage
        val path = classification.fact.path
        val external = owner != null && !classification.fact.isDir && !classification.fact.isSymlink &&
            !classification.fact.path.contains("/../") &&
            (path.startsWith("/storage/emulated/") || path.startsWith("/sdcard/")) &&
            (path.substringAfter("/Android/data/$owner/", "").substringBefore('/') in setOf("cache", "code_cache")) &&
            path.substringBefore("/Android/data/").let { it == "/sdcard" || it.removePrefix("/storage/emulated/").toIntOrNull() != null }
        val key = buildString {
            append(classification.kind.name).append('|')
            append(classification.verdict.name).append('|')
            append(classification.reasonCode.name).append('|')
            append(classification.ownerPackage ?: "-").append('|')
            append(classification.ageBucket.name).append('|').append(external)
        }
        val bucket = map.getOrPut(key) { MutableBucket(0, 0L) }
        bucket.count++
        bucket.bytes += classification.fact.size.coerceAtLeast(0L)
        if (bucket.samples.size < MAX_SAMPLES && classification.fact.path !in bucket.samples) {
            bucket.samples += classification.fact.path
        }
    }

    val totalCount: Int get() = map.values.sumOf { it.count }
    val totalBytes: Long get() = map.values.sumOf { it.bytes }

    fun snapshot(): ClassificationAggregate = ClassificationAggregate(
        buckets = map.map { (key, bucket) ->
            val parts = key.split('|')
            ClassificationBucket(
                kind = FileKind.valueOf(parts[0]),
                verdict = Verdict.valueOf(parts[1]),
                reasonCode = ReasonCode.valueOf(parts[2]),
                ownerPackage = parts[3].takeIf { it != "-" },
                ageBucket = AgeBucket.valueOf(parts[4]),
                count = bucket.count,
                bytes = bucket.bytes,
                samplePaths = bucket.samples.toList(),
                standardExternalCache = parts[5].toBoolean()
            )
        }
    )

    private companion object {
        const val MAX_SAMPLES = 20
    }
}

/**
 * 从聚合结果生成一段零结果说明。所有数字都直接来自聚合桶，不取任何硬编码常量。
 */
fun ClassificationAggregate.zeroResultExplanation(): String {
    if (totalFiles == 0) return "本次扫描没有访问到任何文件，请确认存储权限后重试。"
    val actionable = bytesOf(Verdict.RECOMMEND, Verdict.REVIEW)
    if (actionable > 0L) return ""

    val cacheBytes = buckets.filter { it.kind == FileKind.APP_CACHE }.sumOf { it.bytes }
    val guardedCache = buckets.filter { it.kind == FileKind.APP_CACHE && it.reasonCode == ReasonCode.RECENT_WRITE_GUARD }
        .sumOf { it.bytes }
    val within = buckets.filter { it.reasonCode == ReasonCode.WITHIN_RETENTION }.sumOf { it.bytes }
    val protectedBytes = bytesOf(Verdict.PROTECTED, Verdict.IGNORED_BY_USER)
    val parts = ArrayList<String>()
    if (cacheBytes > 0L) {
        parts += "发现 ${formatScanBytes(cacheBytes)} 缓存，其中 ${formatScanBytes(guardedCache)} 在 10 分钟写入保护内" +
            (if (within > 0L) "，${formatScanBytes(within)} 仍在保留期内" else "")
    }
    if (protectedBytes > 0L) parts += "${formatScanBytes(protectedBytes)} 位于强制保护、存档或不完整下载范围"
    val unreadable = countOf(Verdict.UNREADABLE)
    if (unreadable > 0) parts += "$unreadable 项无法读取或核验身份"
    val noRule = countOf(Verdict.NO_RULE)
    if (noRule > 0) parts += "$noRule 项没有匹配到专项规则"
    return if (parts.isEmpty()) "本次未发现可清理内容。"
    else "本次没有推荐清理项：" + parts.joinToString("；") + "。"
}

internal fun formatScanBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1f GB".format(bytes.toDouble() / (1L shl 30))
    bytes >= 1L shl 20 -> "%.1f MB".format(bytes.toDouble() / (1L shl 20))
    bytes >= 1L shl 10 -> "%.1f KB".format(bytes.toDouble() / (1L shl 10))
    else -> "$bytes B"
}
