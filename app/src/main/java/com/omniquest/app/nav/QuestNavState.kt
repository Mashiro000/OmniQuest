package com.omniquest.app.nav

import android.content.Context
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 主窗口与外部悬浮导航栏（独立 Activity 窗口）之间共享的导航状态。
 *
 * 外部导航栏不能持有 ViewModel（不同 Activity 的 ViewModelStore 彼此隔离），
 * 因此用它做一层极薄的进程内状态桥：导航栏写，主窗口读。
 */
object QuestNavState {
    /** 当前选中的一级分类（冷启动默认进入设备智能总览，可在设置中自定义）。 */
    var category: TopLevelCategory by mutableStateOf(TopLevelCategory.Overview)
        private set

    /** 当前选中的二级分类（分类内的小节 id）。 */
    var subSection: String by mutableStateOf("device")
        private set

    /** 「后台与服务」页内当前选中的子 Tab：0=后台守护，1=自启动管理，2=无障碍管理。 */
    var backgroundServiceTab: Int by mutableStateOf(0)

    private var startupLandingApplied: Boolean = false

    private val lastSections = mutableMapOf<TopLevelCategory, String>()

    /** 导航栏是否展开（悬停驱动）。 */
    var navExpanded: Boolean by mutableStateOf(false)

    /** 主窗口收到指针事件时递增，用于立即收起可能丢失 HOVER_EXIT 的空间导航栏。 */
    var navHoverClearToken: Long by mutableStateOf(0L)
        private set

    fun clearNavHover() {
        if (navExpanded) {
            navHoverClearToken++
        }
    }

    /** 外部导航窗口是否已经挂载。 */
    var navWindowMounted: Boolean by mutableStateOf(false)

    /**
     * 调试用：导航窗口相对主窗口的横向偏移微调（dp，正值 = 更靠左）。
     *
     * 空间锚点在真实设备上要结合 panel 的实际宽度与设备透视来调，静态常量很难一次
     * 对准，所以留一个运行时可改的量：`adb shell am start ... --ei nav_dx <dp>`
     * 直接调，不用重装。默认 0 表示按规则计算出的标准间距。
     */
    var navOffsetDx: Int by mutableStateOf(0)

    /**
     * 主窗口当前的材质参数快照。
     *
     * 外部导航栏跑在另一个 Activity 里，拿不到主窗口的 ViewModel，
     * 但规则要求「主窗口/子窗口/弹窗/外部导航材质视觉统一」，
     * 所以主窗口把主题参数写进来，导航窗口照着建同一套 tokens。
     */
    var themeMode: String by mutableStateOf("DARK")
    var glassOpacity: Float by mutableStateOf(0.50f)
    var blurStrength: Float by mutableStateOf(1.0f)
    var lowOverheadMode: Boolean by mutableStateOf(false)
    var liteGlassIcons: Boolean by mutableStateOf(false)
    var animationsEnabled: Boolean by mutableStateOf(true)
    var glassSpecularHighlight: Boolean by mutableStateOf(false)
    var ambientColor: androidx.compose.ui.graphics.Color? by mutableStateOf(null)

    fun syncTheme(
        themeMode: String,
        glassOpacity: Float,
        blurStrength: Float,
        lowOverheadMode: Boolean,
        liteGlassIcons: Boolean,
        animationsEnabled: Boolean,
        glassSpecularHighlight: Boolean,
        ambientColor: androidx.compose.ui.graphics.Color? = null
    ) {
        this.themeMode = themeMode
        this.glassOpacity = glassOpacity
        this.blurStrength = blurStrength
        this.lowOverheadMode = lowOverheadMode
        this.liteGlassIcons = liteGlassIcons
        this.animationsEnabled = animationsEnabled
        this.glassSpecularHighlight = glassSpecularHighlight
        this.ambientColor = ambientColor
    }

    private val _deepLink = MutableStateFlow<String?>(null)

    /** 供 `am start --es screen xxx` 这类深链跳转使用。 */
    val deepLink: StateFlow<String?> = _deepLink.asStateFlow()

    fun resolveStartupLanding(settings: com.omniquest.core.model.AppSettingsState): Pair<TopLevelCategory, String> {
        return when (settings.effectiveStartupLandingPage()) {
            com.omniquest.core.model.StartupLandingPage.OVERVIEW_DEVICE -> TopLevelCategory.Overview to "device"
            com.omniquest.core.model.StartupLandingPage.TOOLS_HOME -> TopLevelCategory.Tools to "home"
            com.omniquest.core.model.StartupLandingPage.CLEANER -> TopLevelCategory.Overview to "cleaner"
            com.omniquest.core.model.StartupLandingPage.GUARD -> TopLevelCategory.Overview to "omniguard_hub"
            com.omniquest.core.model.StartupLandingPage.GAME_TUNING -> TopLevelCategory.Overview to "qgo_hub"
            com.omniquest.core.model.StartupLandingPage.REMEMBER_LAST -> {
                val cat = TopLevelCategory.entries.firstOrNull { it.id == settings.lastVisitedCategory }
                    ?: TopLevelCategory.Overview
                val sec = settings.lastVisitedSubSection.takeIf { id -> cat.subNav.any { it.id == id } || (cat == TopLevelCategory.Overview && id == "monitor") }
                    ?: cat.subNav.first().id
                cat to sec
            }
        }
    }

    fun applyStartupLandingIfNeeded(settings: com.omniquest.core.model.AppSettingsState) {
        if (startupLandingApplied) return
        startupLandingApplied = true
        val (cat, sec) = resolveStartupLanding(settings)
        navigate(cat, sec)
    }

    fun markExplicitNavigation() {
        startupLandingApplied = true
    }

    fun select(categoryId: String) {
        startupLandingApplied = true
        when (categoryId) {
            "connect" -> navigate(TopLevelCategory.Tools, "phonecast")
            "system" -> navigate(TopLevelCategory.Tools, "home")
            "keymapper" -> navigate(TopLevelCategory.Tools, "keymapper")
            "appvolume" -> navigate(TopLevelCategory.Tools, "appvolume")
            "qgo", "qgo_hub", "optimizer" -> navigate(TopLevelCategory.Overview, "qgo_hub")
            "omniguard", "omniguard_hub" -> {
                backgroundServiceTab = 0
                navigate(TopLevelCategory.Overview, "omniguard_hub")
            }
            "startup" -> {
                navigate(TopLevelCategory.Overview, "apps")
            }
            "accessibility" -> {
                navigate(TopLevelCategory.Overview, "accessibility")
            }
            "cleaner" -> navigate(TopLevelCategory.Overview, "cleaner")
            "spacelens" -> navigate(TopLevelCategory.Overview, "spacelens")
            "phonecast" -> navigate(TopLevelCategory.Tools, "phonecast")
            "install", "installerx", "shizuku", "files" -> navigate(TopLevelCategory.Tools, "home")
            "apps", "launcher" -> navigate(TopLevelCategory.Overview, "apps")
            "status" -> navigate(TopLevelCategory.Overview, "status")
            "usage" -> navigate(TopLevelCategory.Overview, "usage")
            "performance", "monitor" -> navigate(TopLevelCategory.Overview, "monitor")
            "benchmark" -> navigate(TopLevelCategory.Overview, "benchmark")
            "report" -> navigate(TopLevelCategory.Overview, "report")
            else -> select(TopLevelCategory.byId(categoryId))
        }
    }

    fun select(category: TopLevelCategory) {
        val section = if (category == TopLevelCategory.Tools) "home" else lastSections[category] ?: category.subNav.first().id
        navigate(category, section)
    }

    fun navigate(category: TopLevelCategory, sectionId: String) {
        require(category.subNav.any { it.id == sectionId })
        this.category = category
        selectSub(sectionId)
    }

    fun selectSub(sectionId: String) {
        if (category.subNav.none { it.id == sectionId }) return
        subSection = sectionId
        lastSections[category] = sectionId
    }

    fun pushDeepLink(screen: String) {
        _deepLink.value = screen
    }

    fun consumeDeepLink(): String? {
        val v = _deepLink.value
        if (v != null) _deepLink.value = null
        return v
    }

    /**
     * 是否运行在 XR 头显上。
     *
     * 不能只查 system feature：Quest 3 上 `pm list features` 只有
     * `oculus.software.handtracking`，`android.hardware.vr.headtracking` 与
     * `com.oculus.feature.VIRTUAL_REALITY` 都查不到，只查 feature 会把头显误判成
     * 普通 Android 设备，导致外部导航窗口永远不启动。这里沿用 Animeko
     * `isXrHeadsetDevice` 的判定：厂商名 + 机型名 + feature 三重兜底。
     */
    fun isXrHeadset(): Boolean {
        val manufacturer = Build.MANUFACTURER.lowercase()
        val model = Build.MODEL.lowercase()
        val product = Build.PRODUCT.lowercase()
        if (manufacturer in XR_MANUFACTURERS) return true
        if ("quest" in model || "pico" in model || "xr" in model || "xr" in product) return true
        val pm = appContext?.packageManager ?: return false
        return pm.hasSystemFeature("android.software.xr.api.spatial") ||
            pm.hasSystemFeature("android.software.xr.api.openxr") ||
            pm.hasSystemFeature("android.hardware.vr.headtracking") ||
            pm.hasSystemFeature("oculus.software.handtracking")
    }

    /** 由 Application 在启动时注入，供上面那些不持有 Context 的判定使用。 */
    @Volatile
    var appContext: Context? = null

    private val XR_MANUFACTURERS = setOf("oculus", "meta", "pico", "bytedance")
}
