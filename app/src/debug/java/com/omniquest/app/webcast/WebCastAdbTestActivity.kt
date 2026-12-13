package com.omniquest.app.webcast

import android.app.Activity
import android.os.Bundle
import com.omniquest.app.webcast.QuestWebCast
import com.omniquest.app.webcast.WebCastResolution
import com.omniquest.app.webcast.WebCastSource
import com.omniquest.app.webcast.WebCastTarget

/**
 * ADB 投屏的自动化测试入口。
 *
 * ADB 模式走 Shizuku 的 screenrecord，不需要 MediaProjection 授权，因此可以由 adb 直接启动，
 * 用于无人值守的分辨率/帧率矩阵测试。普通录屏需要用户在头显里确认系统授权，不走这里。
 *
 * 用法（adb）：
 * ```
 * adb shell am start -n <pkg>/com.omniquest.app.webcast.WebCastAdbTestActivity \
 *   --es res 2160p --ei fps 60 --ei bitrate 24 --ei refresh 120 --es crop auto
 * ```
 * 再次启动同一 Activity 且带 `--ez stop true` 时停止投屏。
 */
class WebCastAdbTestActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        QuestWebCast.ensureLoaded(this)

        if (intent.getBooleanExtra("stop", false)) {
            QuestWebCast.stop(this)
            finish()
            return
        }

        val resolution = WebCastResolution.entries
            .firstOrNull { it.id == intent.getStringExtra("res") }
            ?: WebCastResolution.HD_720
        val fps = intent.getIntExtra("fps", 60)
        val bitrate = intent.getIntExtra("bitrate", resolution.suggestedMbps)
        val refresh = intent.getIntExtra("refresh", 0)
        // 画幅必须可由测试入口指定：ADB 模式下 AUTO 会落到「单眼 16:9」，
        // 若沿用上次手动选过的画幅，分辨率矩阵的结果就没有可比性。
        val crop = intent.getStringExtra("crop")?.let { id ->
            WebCastCropMode.entries.firstOrNull { it.id == id }
        }

        QuestWebCast.updateConfig(this) {
            it.copy(
                source = WebCastSource.ADB,
                target = WebCastTarget.DISPLAY,
                resolution = resolution,
                fps = fps,
                bitrateMbps = bitrate,
                adbRefreshRate = refresh,
                defaultCrop = crop ?: WebCastCropMode.AUTO
            )
        }
        QuestWebCast.startAdb(this)
        finish()
    }
}
