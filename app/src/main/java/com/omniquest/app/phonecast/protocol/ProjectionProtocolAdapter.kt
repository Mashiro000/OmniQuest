package com.omniquest.app.phonecast.protocol

import android.view.MotionEvent
import android.view.Surface
import kotlinx.coroutines.flow.StateFlow

/**
 * 统一多协议投屏适配器接口。
 * 每个协议（CarPlay / Android Auto / HiCar / CarLink / CarLife）独立实现本接口并注册到 [ProtocolHubManager]。
 */
interface ProjectionProtocolAdapter {
    val protocol: ProjectionProtocol
    val state: StateFlow<ProtocolRuntimeState>

    /** 启动该协议的发现与接收服务（单活，由 Hub 保证启动前已停止其他协议）。 */
    suspend fun start(config: ProtocolHubConfig)

    /** 彻底停止并释放端口、mDNS、BLE、Wi-Fi Direct 与音视频资源。 */
    suspend fun stop()

    /** 绑定主投屏画面 Surface。 */
    fun attachSurface(surface: Surface, widthPx: Int, heightPx: Int)

    /** 解绑主投屏画面 Surface。 */
    fun detachSurface()

    /** 空间窗口尺寸变化并防抖后回调：执行 ViewArea 热切换或物理尺寸/DPI 动态重协商。 */
    fun onWindowCalibrated(calibration: DynamicWindowCalibrationEngine.WindowCalibrationResult)

    /** 注入触摸/手柄射线事件。 */
    fun onTouchEvent(event: MotionEvent, viewWidth: Int, viewHeight: Int)

    /** 发送协议快捷控制（主页 / 返回 / 语音助手 / 日夜模式 / 静音等）。 */
    fun onControlAction(action: ProtocolControlAction)

    /** 音量调节（0f..1f）。 */
    fun setVolume(volume: Float, muted: Boolean)

    /** 可选：绑定 CarPlay 副屏缩略地图 / HUD Surface（仅支持副屏流的协议实现）。 */
    fun attachClusterSurface(surface: Surface, widthPx: Int, heightPx: Int) = Unit

    /** 可选：解绑副屏 Surface。 */
    fun detachClusterSurface() = Unit
}
