package com.omniquest.app.qgo

import com.omniquest.core.model.FfrLevel
import com.omniquest.core.model.InstalledAppInfo
import com.omniquest.core.model.QuestModel

/**
 * QGO 预设模板库：
 * - 6 套通用档位生成器（按机型原生分辨率与刷新率上限自动适配）
 * - 内置热门 Meta Quest 游戏推荐配置（支持 Quest 2 / Pro / 3 / 3S）
 * - 5 套常用视频录制增强预设
 */
object QgoPresetCatalog {

    private data class Recommendation(val pkg: String, val title: String, val tier: QgoTier)

    private val recommendations = listOf(
        Recommendation("com.beatgames.beatsaber", "Beat Saber", QgoTier.PERFORMANCE),
        Recommendation("com.Sanzaru.Wrath2", "Asgard's Wrath 2", QgoTier.HD),
        Recommendation("com.MightyCoconut.WalkaboutMiniGolf", "Walkabout Mini Golf", QgoTier.HD_PLUS),
        Recommendation("com.vrchat.oculus.quest", "VRChat", QgoTier.BALANCED),
        Recommendation("com.Armature.VR4", "Resident Evil 4 VR", QgoTier.BALANCED),
        Recommendation("com.ForFunLabs.ElevenTableTennis", "Eleven Table Tennis", QgoTier.PERFORMANCE),
        Recommendation("com.VerticalRobot.RedMatter2", "Red Matter 2", QgoTier.HD_PLUS),
        Recommendation("com.VertigoGames.MetroAwakening", "Metro Awakening", QgoTier.PERFORMANCE),
        Recommendation("com.camouflaj.BatmanArkhamShadow", "Batman Arkham Shadow", QgoTier.HD),
        Recommendation("com.Incuvo.BulletstormVR", "Bulletstorm VR", QgoTier.PERFORMANCE),
        Recommendation("com.MirageSoft.RealVrFishing", "Real VR Fishing", QgoTier.HD_PLUS),
        Recommendation("com.CloudheadGames.PistolWhip", "Pistol Whip", QgoTier.PERFORMANCE),
        Recommendation("com.SUPERHOT_Team.SUPERHOT_VR", "SUPERHOT VR", QgoTier.PERFORMANCE),
        Recommendation("com.Warpfrog.BladeAndSorcery", "Blade & Sorcery Nomad", QgoTier.BALANCED),
        Recommendation("com.StressLevelZero.BONELAB", "BONELAB", QgoTier.PERFORMANCE),
        Recommendation("com.Othergate.DungeonsOfEternity", "Dungeons of Eternity", QgoTier.BALANCED)
    )

    // Alternate package ids observed on Quest 3. Profiles always use the actual installed id.
    private val aliases = mapOf(
        "com.vertigogames.ImpactDevelopment" to "com.VertigoGames.MetroAwakening",
        "com.Miragesoft.RealVrFishingQ" to "com.MirageSoft.RealVrFishing",
        "unity.SUPERHOT_Team.SUPERHOT_VR_QA" to "com.SUPERHOT_Team.SUPERHOT_VR"
    )

    private fun normalized(label: String) = label.lowercase().filter { it.isLetterOrDigit() }
    private fun match(pkg: String, title: String?) = recommendations.firstOrNull { it.pkg.equals(aliases[pkg] ?: pkg, true) }
        ?: title?.let { label -> recommendations.firstOrNull { normalized(it.title) == normalized(label) } }

    fun recommendedTier(pkg: String, title: String? = null): QgoTier? = match(pkg, title)?.tier

    fun recommendation(pkg: String, title: String?, device: QuestModel): QgoGameProfile? {
        val game = match(pkg, title) ?: return null
        return builtInGameCatalog(device).first { it.packageName == game.pkg }
            .tiers.getValue(game.tier).copy(packageName = pkg)
    }

    fun forInstalledApps(device: QuestModel, apps: List<InstalledAppInfo>): List<QgoCatalogEntry> {
        val byTitle = apps.filterNot { it.isSystemApp }.associateBy { normalized(it.label) }
        val packages = apps.mapTo(hashSetOf()) { it.packageName }
        return builtInGameCatalog(device).map { entry ->
            val pkg = packages.firstOrNull { aliases[it] == entry.packageName } ?: byTitle[normalized(entry.gameTitle)]?.packageName
            if (entry.packageName in packages || pkg == null) entry else entry.copy(
                packageName = pkg, tiers = entry.tiers.mapValues { it.value.copy(packageName = pkg) })
        }
    }

    fun buildTierProfile(
        packageName: String,
        tier: QgoTier,
        device: QuestModel
    ): QgoGameProfile {
        val maxHz = device.supportedRefreshRates.maxOrNull() ?: 90
        val maxCpu = device.maxCpuLevel
        val maxGpu = device.maxGpuLevel
        return when (tier) {
            QgoTier.ORIGINAL -> QgoGameProfile(
                packageName = packageName,
                tier = QgoTier.ORIGINAL,
                resolutionPercent = 100
            )
            QgoTier.BATTERY -> QgoGameProfile(
                packageName = packageName,
                tier = QgoTier.BATTERY,
                resolutionPercent = 85,
                refreshRateHz = 72,
                cpuLevel = 2,
                gpuLevel = 2,
                ffrLevel = FfrLevel.HIGH,
                dynamicFfr = true
            )
            QgoTier.BALANCED -> QgoGameProfile(
                packageName = packageName,
                tier = QgoTier.BALANCED,
                resolutionPercent = 115,
                refreshRateHz = 90.coerceAtMost(maxHz),
                cpuLevel = 3.coerceAtMost(maxCpu),
                gpuLevel = 4.coerceAtMost(maxGpu),
                ffrLevel = FfrLevel.MEDIUM,
                dynamicFfr = true,
                sharpeningMode = QgoSharpeningMode.CAS
            )
            QgoTier.HD -> QgoGameProfile(
                packageName = packageName,
                tier = QgoTier.HD,
                resolutionPercent = 130,
                refreshRateHz = 80.coerceAtMost(maxHz),
                cpuLevel = 3.coerceAtMost(maxCpu),
                gpuLevel = maxGpu,
                adrenoBoost = true,
                ffrLevel = FfrLevel.MEDIUM,
                dynamicFfr = true,
                sharpeningMode = QgoSharpeningMode.SUPER_RES,
                disableDrs = true
            )
            QgoTier.HD_PLUS -> QgoGameProfile(
                packageName = packageName,
                tier = QgoTier.HD_PLUS,
                resolutionPercent = if (device == QuestModel.QUEST_3) 150 else 135,
                refreshRateHz = 72,
                cpuLevel = 4.coerceAtMost(maxCpu),
                gpuLevel = maxGpu,
                adrenoBoost = true,
                ffrLevel = FfrLevel.HIGH,
                dynamicFfr = true,
                sharpeningMode = QgoSharpeningMode.SUPER_RES,
                disableDrs = true
            )
            QgoTier.PERFORMANCE -> QgoGameProfile(
                packageName = packageName,
                tier = QgoTier.PERFORMANCE,
                resolutionPercent = 90,
                refreshRateHz = maxHz,
                cpuLevel = maxCpu,
                gpuLevel = maxGpu,
                adrenoBoost = true,
                ffrLevel = FfrLevel.LOW,
                dynamicFfr = true,
                sharpeningMode = QgoSharpeningMode.SUPER_RES,
                disableDrs = true,
                disableAppSw = true
            )
            QgoTier.CUSTOM -> QgoGameProfile(
                packageName = packageName,
                tier = QgoTier.CUSTOM,
                resolutionPercent = 120,
                refreshRateHz = 90.coerceAtMost(maxHz),
                cpuLevel = 3.coerceAtMost(maxCpu),
                gpuLevel = 4.coerceAtMost(maxGpu),
                ffrLevel = FfrLevel.MEDIUM,
                dynamicFfr = true
            )
        }
    }

    /** 内置热门游戏推荐配置（可直接一键应用到已安装对应游戏）。 */
    fun builtInGameCatalog(device: QuestModel): List<QgoCatalogEntry> = listOf(
        QgoCatalogEntry(
            packageName = "com.beatgames.beatsaber",
            gameTitle = "Beat Saber",
            notes = "音游优先高刷新率，建议根据实测帧率微调",
            tiers = mapOf(
                QgoTier.HD_PLUS to QgoGameProfile("com.beatgames.beatsaber", QgoTier.HD_PLUS, 145, refreshRateHz = 90, cpuLevel = 4, gpuLevel = device.maxGpuLevel, adrenoBoost = true, ffrLevel = FfrLevel.LOW, source = "BUILTIN"),
                QgoTier.PERFORMANCE to QgoGameProfile("com.beatgames.beatsaber", QgoTier.PERFORMANCE, 115, refreshRateHz = 120.coerceAtMost(device.supportedRefreshRates.maxOrNull() ?: 90), cpuLevel = device.maxCpuLevel, gpuLevel = device.maxGpuLevel, adrenoBoost = true, ffrLevel = FfrLevel.MEDIUM, source = "BUILTIN")
            )
        ),
        QgoCatalogEntry(
            packageName = "com.Armature.VR4",
            gameTitle = "Resident Evil 4 VR",
            notes = "显著消除远景锯齿，建议开启中档动态 FFR",
            tiers = mapOf(
                QgoTier.HD_PLUS to QgoGameProfile("com.Armature.VR4", QgoTier.HD_PLUS, 145, refreshRateHz = 72, cpuLevel = 4, gpuLevel = device.maxGpuLevel, adrenoBoost = true, ffrLevel = FfrLevel.MEDIUM, dynamicFfr = true, source = "BUILTIN"),
                QgoTier.BALANCED to QgoGameProfile("com.Armature.VR4", QgoTier.BALANCED, 125, refreshRateHz = 90, cpuLevel = 4, gpuLevel = device.maxGpuLevel, ffrLevel = FfrLevel.MEDIUM, dynamicFfr = true, source = "BUILTIN")
            )
        ),
        QgoCatalogEntry(
            packageName = "com.Sanzaru.Wrath2",
            gameTitle = "Asgard's Wrath 2",
            notes = "大型开放世界 RPG，建议锁 72Hz 或 80Hz 配高 GPU 档位",
            tiers = mapOf(
                QgoTier.HD to QgoGameProfile("com.Sanzaru.Wrath2", QgoTier.HD, 130, refreshRateHz = 72, cpuLevel = 4, gpuLevel = device.maxGpuLevel, adrenoBoost = true, ffrLevel = FfrLevel.HIGH, dynamicFfr = true, source = "BUILTIN"),
                QgoTier.BATTERY to QgoGameProfile("com.Sanzaru.Wrath2", QgoTier.BATTERY, 100, refreshRateHz = 72, cpuLevel = 3, gpuLevel = 4.coerceAtMost(device.maxGpuLevel), ffrLevel = FfrLevel.HIGH, dynamicFfr = true, source = "BUILTIN")
            )
        ),
        QgoCatalogEntry(
            packageName = "com.MightyCoconut.WalkaboutMiniGolf",
            gameTitle = "Walkabout Mini Golf",
            notes = "优先远景清晰度，留意温度和低帧表现",
            tiers = mapOf(
                QgoTier.HD_PLUS to QgoGameProfile("com.MightyCoconut.WalkaboutMiniGolf", QgoTier.HD_PLUS, 160, refreshRateHz = 90, cpuLevel = 3, gpuLevel = device.maxGpuLevel, ffrLevel = FfrLevel.OFF, source = "BUILTIN")
            )
        ),
        QgoCatalogEntry(
            packageName = "com.ForFunLabs.ElevenTableTennis",
            gameTitle = "Eleven Table Tennis",
            notes = "竞技乒乓首选 120Hz 极低延迟",
            tiers = mapOf(
                QgoTier.PERFORMANCE to QgoGameProfile("com.ForFunLabs.ElevenTableTennis", QgoTier.PERFORMANCE, 120, refreshRateHz = 120.coerceAtMost(device.supportedRefreshRates.maxOrNull() ?: 90), cpuLevel = device.maxCpuLevel, gpuLevel = device.maxGpuLevel, adrenoBoost = true, ffrLevel = FfrLevel.LOW, source = "BUILTIN")
            )
        ),
        QgoCatalogEntry(
            packageName = "com.vrchat.oculus.quest",
            gameTitle = "VRChat",
            notes = "高并发社交场景优先保证 CPU 性能与中等 FFR",
            tiers = mapOf(
                QgoTier.BALANCED to QgoGameProfile("com.vrchat.oculus.quest", QgoTier.BALANCED, 115, refreshRateHz = 72, cpuLevel = device.maxCpuLevel, gpuLevel = device.maxGpuLevel, adrenoBoost = true, ffrLevel = FfrLevel.HIGH, dynamicFfr = true, source = "BUILTIN")
            )
        ),
        QgoCatalogEntry(
            packageName = "xyz.skybox.player",
            gameTitle = "SKYBOX VR Player",
            notes = "观影推荐 140% 清晰度 + 关闭 FFR 避免边缘字幕发虚",
            tiers = mapOf(
                QgoTier.HD_PLUS to QgoGameProfile("xyz.skybox.player", QgoTier.HD_PLUS, 140, refreshRateHz = 72, cpuLevel = 3, gpuLevel = 4.coerceAtMost(device.maxGpuLevel), ffrLevel = FfrLevel.OFF, source = "BUILTIN")
            )
        ),
        QgoCatalogEntry(
            packageName = "com.GuyGodin.VirtualDesktop",
            gameTitle = "Virtual Desktop",
            notes = "串流客户端建议保持默认分辨率由 VD 内部控制，仅提升 CPU 响应",
            tiers = mapOf(
                QgoTier.PERFORMANCE to QgoGameProfile("com.GuyGodin.VirtualDesktop", QgoTier.PERFORMANCE, 100, cpuLevel = 4, gpuLevel = 4.coerceAtMost(device.maxGpuLevel), ffrLevel = FfrLevel.OFF, source = "BUILTIN")
            )
        )
    ) + recommendations.drop(6).map { game ->
        QgoCatalogEntry(game.pkg, game.title, targetDevice = device.name,
            tiers = mapOf(game.tier to buildTierProfile(game.pkg, game.tier, device).copy(source = "BUILTIN")),
            notes = "建议从${game.tier.label}开始，根据单局复盘再调整")
    }

    /** 常用录屏增强预设（模块 5）。 */
    fun recordingPresets(): List<QgoCaptureSettings> = listOf(
        QgoCaptureSettings("1080p 横屏 (16:9 · 60fps)", 1920, 1080, 15, true, QgoCaptureEye.LEFT, true),
        QgoCaptureSettings("1080p 竖屏 (9:16 · 短视频)", 1080, 1920, 15, true, QgoCaptureEye.LEFT, true),
        QgoCaptureSettings("2K 超清宽屏 (2560×1440)", 2560, 1440, 25, true, QgoCaptureEye.LEFT, true),
        QgoCaptureSettings("4K 横屏 (3840×2160)", 3840, 2160, 60, true, QgoCaptureEye.LEFT, true),
        QgoCaptureSettings("3K 极致画质 (3200×1800)", 3200, 1800, 35, true, QgoCaptureEye.LEFT, true),
        QgoCaptureSettings("双眼 3D SBS 立体录制", 3840, 1920, 30, true, QgoCaptureEye.BOTH_3D_SBS, true)
    )
}
