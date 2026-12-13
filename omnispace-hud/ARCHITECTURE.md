# OmniSpace HUD

Quest 3 原型交付包含 MR 架构、可接入 Meta Spatial SDK 的跟随系统、框选路由伪代码。Quest 3 演示采用室内受控步行，并通过 OmniLink 录制或模拟数据演练室外导航。Meta 手部交互指南要求 Quest 头显避免在室外使用。[Meta 手部追踪指南](https://developers.meta.com/vr/design/hands-best-practices/)

## 整体架构

```mermaid
flowchart LR
    pose["头显 6DoF"] --> follow["LazyFollowHudSystem"]
    follow --> hud["hudAnchor：导航、手机、电话与音乐、AI 球"]
    hands["OpenXR 手部追踪 / Spatial 输入适配"] --> selection["平面投影与矩形框选"]
    hud -->|"面板姿态与 UV"| selection
    selection --> capture["按来源裁剪"]
    camera["RGB Camera2 + 同步姿态"] --> capture
    capture --> router["本地 QR → OCR → 问 AI"]
    router -->|"二维码操作"| bridge["Quest OmniLink 适配器"]
    router -->|"文本位置与操作状态"| hud
    voice["离线 Hey Omni → ASR"] -->|"唤醒事件"| sweep["单次地面扫光 Shader"]
    depth["Environment Depth / 地面估计"] --> sweep
    voice -->|"语音文本"| ai["多模态 AI"]
    router -->|"确认后的 Bitmap"| ai
    ai -->|"回复"| hud
    phone["手机 OmniLink：推流、导航、Intent"] <-->|"已配对会话"| bridge
    bridge -->|"视频纹理"| hud
    hud -->|"反向触控 UV"| bridge
    bridge -->|"帧 ID、源视频与裁剪变换"| capture
    bridge -->|"路线版本、转弯点、GPS 与真北航向"| nav["地理配准与路线状态"]
    pose --> nav
    nav -->|"导航状态"| hud
    nav --> world["世界锁定内容：箭头、沙盘、便签"]
    depth -->|"地面高度"| world
    voice -->|"查看地图"| world
    world <-->|"本地 Anchor ID / 地理坐标"| anchors["持久化记录"]
```

| 模块 | 空间与数据约定 |
| --- | --- |
| HUD | 沉浸式 Spatial Activity 启用系统透视。根实体 `hudAnchor` 仅挂 Transform，三块 Spatial SDK `Panel` 实体与 AI 球作为子实体。原型可从半径 1.6 m、方位 −28° / 0° / +28°、面板中心低于眼高 0.25 m 起调。各面板朝弧心，正面轴按素材调整。独立 2D Activity 根布局铺满，系统负责玻璃与外窗裁切。告警和操作表所有按钮内圆角为 12 dp，覆盖所有交互状态。 |
| 框选 | 捏合停顿或双手比框后冻结选择坐标系，并独占该手势直到释放或取消。首条有效射线选择来源。命中手机屏时记录面板局部坐标系及视频 frameId，用逆贴图变换处理旋转、镜像、留边，再对 UV 极值裁剪源帧。现实路径在世界空间冻结投影平面，可用有效深度定平面距离。轨迹在平面上取 min/max，四角用捕获时刻相机外参、内参和畸变模型投影，检查视野和面积，再裁切或透视校正。平面距离估计会影响近物体的裁剪精度。 |
| OmniLink | 输入和识别使用同一套视频 UV 变换。手势取消需要释放手机触点。位姿、手部、深度、相机帧通过单调时钟对齐，跨设备时间保留时钟偏移估计。视频使用最新帧策略，框选时持有指定帧；Intent 请求使用 requestId、ACK 和手机端幂等去重。推流、反向触控和 Intent 的签名由已有服务提供。 |
| 语音与扫光 | 离线唤醒事件同时驱动 AI 球状态、ASR 与一次扫光。唤醒时锁存头显地面投影中心及地面平面，半径一次从 0 扩张到 5 m，末段淡出释放。逐眼采样 SDK depth，使用采集视图变换与投影反算有效深度点的世界位置。以 XZ 距离计算环带权重，地面高度带裁剪；邻域重建法线加强角点，对无效深度与不连续采样做拒绝。材质与宿主渲染层需验证加法混合，支持时用发光 RGB、alpha 0 及 ONE / ONE 颜色混合，保持目标 alpha；通过透视合成实测判断效果，能力不足时用地面网格扫光。 |
| 导航与地图 | 每次配准以同一时刻的手机 WGS84 原点、真北航向与 Quest 世界位姿求 ENU→Quest 刚体变换。GPS 与罗盘仅支持粗定位，低置信度显示面板指令，高置信度才生成地面箭头。依据路线版本在世界根节点创建箭头，同一路线中保留已走过的箭头。收到更新版本的 onReroute 时淡出旧箭头并创建新箭头，过时事件丢弃。地图口令在脚前 1–2 m 取稳定地面命中，加载 3D Tiles 或低模建筑并绘制半透明线框。便签和模型抓放后，室内保存 Meta Spatial Anchor ID 与局部位姿，室外数据模式保存经纬度、朝向与定位精度。始终将世界内容和 HUD 使用独立根节点。 |

现实捕获读取 Passthrough Camera API 的 Camera2 RGB 帧。面板和现实分别持有各自的裁剪到空间逆映射。扫光按锁定的 SDK 版本使用环境深度和 GLSL shader 模板中的绑定（如 `depth`），用户需求里的 `_PreprocessedEnvironmentDepthTexture` 需要在对应渲染框架中验证。深度丢失、相机权限拒绝或世界参考系变更都需要触发明确的 UI 状态。参考系变更时取消进行中的框选、扫光，并重设 HUD 与地理配准。[Passthrough Camera API](https://developers.meta.com/vr/documentation/android-apps/spatial-sdk/spatial-sdk-pca-overview/) · [Spatial SDK Scene API](https://developers.meta.com/vr/reference/spatial-sdk/v0.15.0/com_meta_spatial_runtime_scene/) · [自定义 Shader](https://developers.meta.com/vr/documentation/android-apps/spatial-sdk/spatial-sdk-custom-shaders/)

## 延迟跟随

将 [LazyFollowHudSystem.kt](src/main/java/com/omniquest/omnispace/LazyFollowHudSystem.kt) 和 [SpatialHudAdapter.kt](src/main/java/com/omniquest/omnispace/SpatialHudAdapter.kt) 放入 Spatial Activity 所在模块，使用 Meta Spatial SDK 0.15.0。创建世界根 `hudAnchor` 并绑定子实体后，通过 `systemManager.registerEarlySystem` 注册 `SpatialHudAdapter`。面板与球初始隐藏，等 Activity 恢复且 OpenXR 会话可见后才采样。收到摘下头显、退出可见会话或重定位事件时隐藏 HUD 并重置跟随。原点和单位四元数可以是合法样本，适配器检查会话、佩戴事件、有限坐标与四元数长度。SDK 的 `getViewerPose()` 仅返回位姿。[Meta 自定义 ECS 系统](https://developers.meta.com/vr/documentation/android-apps/spatial-sdk/spatial-sdk-writing-new-system/)

- Yaw 从头部局部 +Z 旋转后的水平前向量求 `atan2(fx, fz)`。竖直凝视时保留上一次方向。将差值归一化到 [−π, π)，超过 30° 开始追赶。进入 3° 以内即停并保留当前角度，避免停下时跳变。纯 Yaw 沿最短圆弧插值，与只绕 Y 轴的四元数 SLERP 等价。
- X/Z 使用 `1 − exp(−dt / τ)` 加权，Y 使用保留速度的临界阻尼弹簧，连续模型为 `y'' + 2ωy' + ω²(y − targetY) = 0`。代码使用逐帧目标恒定时的解析解。默认 ω 为 2.5 s⁻¹，对 2 Hz 高度波动的理论增益约为 3.8%。持续改变高度时会平滑收敛。参数为原型初值。
- 帧间隔超过 250 ms 时维持上一姿态并清除 Y 速度。追踪不可用时隐藏 HUD。暂停、摘下头显、退出可见会话和重定位会清除整套状态，以恢复后的首个可用样本初始化。

## 万能框选路由

```kotlin
// 伪代码。所有 UI 状态发布在同一个调度器，由 selectionId 管理任务所有权。
suspend fun onSelectionReleased(selection: FrozenSelection) = latestSelection.run(selection.id) {
    publish(Capturing(selection.source))
    val crop = capture.crop(selection) ?: return@run publish(Error("无法获取选区"))
    // crop 同时携带 Bitmap 和像素坐标到 3D 平面或面板 UV 的逆映射。

    publish(ScanningQr)
    val codes = localQr.scan(crop.bitmap)
    if (codes.isNotEmpty()) {
        // 多码先让用户选中一个。解析 URI 后按 host 和服务商协议判断。
        // 聚合码交给 OmniLink 手机端的受支持服务商验证。
        publish(QrPreview(codes.map(paymentPolicy::classify), crop))
        return@run
    }

    publish(RecognizingText)
    val blocks = localOcr.recognize(crop.bitmap)
    if (blocks.isEmpty()) {
        publish(AskAiOffer(crop))
        return@run
    }

    publish(TextResult(blocks, crop.mapping, actions = listOf(Copy, Search, Translate, AskAi)))
    // 请求翻译时按 OCR 多边形覆盖原文，用内部毛玻璃表面绘制译文。
    // 面板结果跟随该面板的 UV，现实结果仍使用冻结的世界平面。
}

suspend fun onQrApproved(selectionId: Long, code: VerifiedQr, crop: Crop) {
    // 活动选区校验、同一请求只允许提交一次、其余候选需要用户另行选择。
    dispatchCurrentOnce(selectionId) { requestId ->
        val action = when (code) {
            is AlipayQr -> OpenVerifiedAlipay(code.canonicalLink)
            is SupportedAggregateQr -> ResolveAndOpenOnPhone(code.provider, code.canonicalLink)
            is WeChatQr -> SaveToPhoneGalleryThenOpenScanner(crop.bitmap)
            is OtherQr -> return@dispatchCurrentOnce publish(GenericQrPreview(code))
        }

        publish(WaitingForPhone(requestId))
        when (val ack = omniLink.dispatch(requestId, action)) {
            is Opened -> publish(OpenedOnPhone)
            is UserActionNeeded -> publish(ShowPhoneFallback(ack.steps))
            is Rejected -> publish(Error(ack.reason))
            Timeout -> publish(PhoneStatusUnknown(requestId))
        }
    }
}

suspend fun onAskAi(selectionId: Long, crop: Crop, transcript: String) {
    runIfCurrent(selectionId) {
        publish(AskingAi)
        publish(AiResult(multimodal.ask(crop.bitmap, transcript)))
    }
}
```

用新的框选取消旧的裁剪、识别与 AI 查询；已发往手机的命令由 requestId 查询结果。二维码检测成功即显示候选，只有用户确认后才向手机发起 Intent。手机按包名和白名单验证服务商，付款确认留在支付应用。微信扫码入口不可达时，手机仍可保存截图并提示从微信扫一扫的相册入口选择。检测错误进入可重试状态，空结果才按顺序回退。语音唤醒可以并行准备截图候选和转写，在用户发出问 AI 指令后提交图像及语音文本。

## 接入状态

`:omnispace-hud` 以独立沉浸式 Activity 运行。唯一主动返回 2D 工具页的 HUD 操作是 Dock 的「退出 MR」。主屏复用 OmniQuest 已有的启动器内容，由签名权限保护的 Activity 面板承载。主屏内关闭 2D 合成视差。应用点击交给 MR 选择回调，启动失败显示在相应空间窗口的控制栏。

| 布局 | 初始眼部相对坐标（米，+Z 向前） |
| --- | --- |
| Dock | `(0, -0.275, 0.475)`，向上倾斜 18° |
| 主屏 | `(0, -0.05, 0.65)`，宽 0.70 m |
| 左右应用 | `(±0.50, -0.065, 0.52)`，相对主屏各内扣 18°，从主屏位置展开 |
| 应用控制栏 | 位于各应用面板前方 0.07 m，悬停再向前约 12 mm |

面板开合使用临界阻尼弹簧，执行前移、缩放及合成层淡入。真实场景实体承载 Dock 图标、应用窗口和浮动控制栏的悬停位移及倾斜。可抓取面板交给 Interaction SDK 跟随，动画父节点与抓取实体独立。

`OmniLinkPanelEntity` 把 Spatial SDK 视频面板的原生 Surface 交给宿主的 OmniLink Scrcpy 会话解码，反向触控按视频像素尺寸换算。侧屏关闭时释放该面板的会话。 `QuestAppPanelEntity` 把原生 Surface 绑定到独立 VirtualDisplay，宿主通过 Shizuku 或本机 ADB 定向启动 Quest 2D 应用和注入输入。纯 OpenXR 入口和会复用默认显示任务的启动模式会被拒绝。关闭时销毁虚拟显示及其任务。OCR 与扫光材质仍未接入。
