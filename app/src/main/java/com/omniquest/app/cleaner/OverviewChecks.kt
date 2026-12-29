package com.omniquest.app.cleaner

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

internal data class OverviewChecks(
    val files: CleanerUnifiedScanResult,
    val unavailable: List<String>
)

/** File inventory is required. Unavailable telemetry must not hide a successful inventory. */
internal suspend fun runOverviewChecks(
    files: suspend () -> CleanerUnifiedScanResult,
    telemetry: suspend () -> List<String>,
    background: suspend () -> List<String>,
    onStage: (String) -> Unit
): OverviewChecks = coroutineScope {
    suspend fun sample(label: String, read: suspend () -> List<String>): List<String> = try {
        withTimeoutOrNull(30_000) { read() } ?: listOf("$label 超时")
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        listOf("$label 不可用")
    }
    onStage("正在检查缓存、临时文件、存储与后台任务…")
    val hardware = async { sample("设备状态", telemetry) }
    val guard = async { sample("后台采样", background) }
    val inventory = files()
    if (!hardware.isCompleted || !guard.isCompleted) onStage("正在等待本轮设备状态和后台任务采样…")
    val gaps = hardware.await() + guard.await() + inventory.inaccessibleAreas
    OverviewChecks(inventory, gaps.distinct())
}
