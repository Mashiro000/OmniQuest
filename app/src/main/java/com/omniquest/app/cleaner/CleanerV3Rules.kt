package com.omniquest.app.cleaner

// These signatures are also the local upper bound on what a downloaded rule may target.
internal val v3Packs by lazy {
    fun pack(id: String, title: String, rules: List<CleanerRuleDefinition>) =
        CleanerRulePackFile(id, title, "v3.0.0", "2026-12-20", "新增路径仅供手动复核", rules = rules)
    fun cache(id: String, title: String, glob: String, pkg: String? = null, log: Boolean = false) =
        CleanerRuleDefinition(id, title, version = 3, category = if (log) "LOG_JUNK" else "APP_CACHE",
            root = "APP_DATA", risk = "REVIEW", defaultSelected = false, verified = false,
            match = CleanerRuleMatch(pathGlob = "Android/data/*/$glob/**", ownership = "INSTALLED",
                packageNames = listOfNotNull(pkg), minAgeHours = if (log) 168 else 24,
                extensions = if (log) listOf("log","dmp","trace","txt") else emptyList()),
            impact = if (log) "可能影响故障排查" else "应用可能需重新下载或生成资源")
    fun special(id: String, title: String, glob: String, impact: String) =
        CleanerRuleDefinition(id, title, version = 3, category = if (id == "sideload_tmp") "SYSTEM_JUNK" else "UNINSTALL_RESIDUE",
            root = if (id == "orphan_obb") "ANDROID_DATA_OBB" else "SHARED",
            requires = listOf("ENHANCED_SNAPSHOT"), match = CleanerRuleMatch(pathGlob = glob, minAgeHours = 24),
            risk = "REVIEW", defaultSelected = false, verified = false, recoverable = false, impact = impact)
    listOf(
        pack("vr_apps_pack", "VR 应用缓存", listOf(
            cache("vrchat_worlds", "VRChat 世界缓存", "files/UnityCache/Shared", "com.vrchat.oculus.quest"),
            cache("skybox_preview", "Skybox 预览缓存", "cache", "xyz.skybox.player.ovr"),
            cache("moon_preview", "Moon VR 预览缓存", "cache", "com.rockvr.moonplayer"),
            cache("bigscreen_cache", "Bigscreen 缓存", "cache", "com.bigscreenvr.bigscreen"),
            cache("sidequest_cache", "SideQuest 缓存", "cache", "sidequestvr.vrapp")
        )),
        pack("game_engines_pack", "游戏引擎缓存", listOf(
            cache("unity_shared", "Unity 共享资源缓存", "files/UnityCache/Shared"),
            cache("unity_project", "Unity 项目缓存", "files/Unity/*/Cache"),
            cache("unreal_web", "Unreal 内嵌网页缓存", "files/**/Saved/WebCache"),
            cache("vulkan_pipeline", "Vulkan 管线缓存", "files/**/vulkan_pipeline_cache"),
            cache("shader_files", "图形着色器缓存", "files/**/shadercache")
        )),
        pack("android_frameworks_pack", "Android 框架与诊断", buildList {
            for (name in listOf("cache",".cache","image_cache","http_cache","exoplayer","glide","coil","fresco",
                "UnityAdsCache","adcache","pangle","applovin","vungle")) {
                add(cache("framework_" + name.replace('.', '_').lowercase(), "$name 缓存", "files/$name"))
            }
            for (name in listOf("Crashlytics","Bugly","Sentry","Analytics","logs","crashes")) {
                add(cache("diagnostic_" + name.lowercase(), "$name 日志", "files/**/$name", log = true))
            }
            add(cache("webview_storage", "WebView 离线缓存", "files/**/WebView/**/Service Worker/CacheStorage"))
            add(cache("chromium_cache", "Chromium 缓存", "files/**/app_webview/**/Cache"))
            add(cache("chromium_gpu", "Chromium GPU 缓存", "files/**/app_webview/**/GPUCache"))
            add(cache("gecko_cache", "GeckoView 缓存", "files/**/mozilla/*/cache2"))
        }),
        pack("sideload_and_tmp_pack", "侧载临时文件与卸载残留", listOf(
            special("sideload_tmp", "侧载临时文件", "data/local/tmp/*", "永久删除，重新安装可能需重新传输"),
            special("orphan_obb", "已卸载游戏 OBB", "Android/obb/*/**", "永久删除，重装游戏需重新下载资源"),
            special("orphan_mod", "已卸载游戏 ModData 缓存或日志", "ModData/*/**", "永久删除，请确认不再需要这些文件"),
            special("orphan_shared", "已卸载应用共享缓存", "**/cache/**", "永久删除，请先确认归属")
        ))
    )
}

internal val v3AppRules by lazy {
    v3Packs.flatMap { it.rules }.filter { it.root == "APP_DATA" }.associateBy { it.id }
}
