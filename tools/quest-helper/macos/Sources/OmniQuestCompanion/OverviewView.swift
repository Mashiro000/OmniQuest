import SwiftUI

struct OverviewView: View {
    @ObservedObject var store: CompanionStore
    @State private var aliasSheetOpen = false
    @State private var aliasInput = ""

    var body: some View {
        Group {
            if let dev = store.device {
                Form {
                    if store.devices.count > 1 || dev.transports.count > 1 {
                        multiDeviceSection(dev)
                    }
                    connectedDeviceSection(dev)
                    hardwareAndStatusSection(dev)
                    activationAndInstallSection(dev)
                    if dev.installed { omniQuickRecoverySection }
                }
                .formStyle(.grouped)
            } else {
                disconnectedSection
            }
        }
        .navigationTitle("设备概览")
        .navigationSubtitle(store.device.map { store.displayName(for: $0) } ?? "未连接头显")
        .toolbar {
            ToolbarItemGroup(placement: .primaryAction) {
                if let dev = store.device {
                    Button {
                        aliasInput = store.alias(for: dev) ?? ""
                        aliasSheetOpen = true
                    } label: {
                        Label("设置别名", systemImage: "pencil")
                    }
                    .help("为当前头显设置易识别的自定义别名")
                }

                Button {
                    Task {
                        await store.scanDevice()
                        await store.loadReleases()
                    }
                } label: {
                    Label("刷新", systemImage: "arrow.clockwise")
                }
                .help("重新检测连接的 Quest 头显")
                .disabled(store.scanning || store.busy)
            }
        }
        .alert("设置设备别名", isPresented: $aliasSheetOpen) {
            TextField("例如：客厅 Quest 3", text: $aliasInput)
            Button("保存") {
                if let dev = store.device {
                    store.setAlias(aliasInput, for: dev)
                }
            }
            Button("清除别名", role: .destructive) {
                if let dev = store.device {
                    store.setAlias("", for: dev)
                }
            }
            Button("取消", role: .cancel) {}
        } message: {
            Text("别名仅保存在本机，用于多台头显切换时快速区分。")
        }
    }

    @ViewBuilder
    private func multiDeviceSection(_ dev: DeviceInfo) -> some View {
        Section("多设备与连接通道（已按硬件序列号去重）") {
            if store.devices.count > 1 {
                Picker("当前操作头显", selection: Binding(
                    get: { store.selectedHardwareID ?? dev.id },
                    set: { store.selectDevice(hardwareID: $0) }
                )) {
                    ForEach(store.devices) { item in
                        Text("\(store.displayName(for: item)) · \(item.isWireless ? "无线" : "USB")")
                            .tag(item.id)
                    }
                }
            }
            if dev.transports.count > 1 {
                HStack {
                    Text("可用传输通道")
                    Spacer()
                    ForEach(dev.transports) { transport in
                        Button(transport.isWireless ? "无线 ADB" : "USB") {
                            Task { await store.switchTransport(serial: transport.serial) }
                        }
                        .buttonStyle(.bordered)
                        .disabled(transport.serial == dev.serial || store.busy)
                    }
                }
            }
            Text("所有写操作均绑定当前已选序列号（\(dev.serial)）、硬件标识（\(dev.appScope.hardware)）和 Android 用户（User \(dev.appScope.user)）。")
                .font(.caption)
                .foregroundStyle(.secondary)
        }
    }

    @ViewBuilder
    private func connectedDeviceSection(_ dev: DeviceInfo) -> some View {
        Section("头显信息") {
            HStack(spacing: 12) {
                Image(systemName: "visionpro")
                    .font(.system(size: 24, weight: .medium))
                    .foregroundStyle(Color.accentColor)
                    .frame(width: 36, height: 36)

                VStack(alignment: .leading, spacing: 2) {
                    Text(store.displayName(for: dev))
                        .font(.headline)
                    Text("\(dev.friendlyModel) · Android \(dev.androidVersion)\(dev.sdkInt.map { " (API \($0))" } ?? "") · \(dev.isWireless ? "无线 ADB" : "USB 数据线")")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }

                Spacer()

                statusLabel(for: dev)
            }
            .padding(.vertical, 4)

            LabeledContent("ADB 授权与用户") {
                Label("已授权 · Android 用户 \(dev.appScope.user)", systemImage: "checkmark.shield.fill")
                    .foregroundStyle(.green)
            }

            LabeledContent("序列号 / 硬件 ID") {
                Text(dev.serial == dev.appScope.hardware ? dev.serial : "\(dev.serial) (\(dev.appScope.hardware))")
                    .font(.system(.body, design: .monospaced))
                    .foregroundStyle(.secondary)
                    .textSelection(.enabled)
            }

            if let ip = dev.wifiIp, !ip.isEmpty {
                LabeledContent("局域网网络") {
                    Text(dev.wifiSsid.map { "\($0) · \(ip)" } ?? ip)
                        .font(.system(.body, design: .monospaced))
                        .foregroundStyle(.secondary)
                        .textSelection(.enabled)
                }
            }

            LabeledContent("电池与温度") {
                HStack(spacing: 10) {
                    if let batt = dev.batteryLevel {
                        Label(
                            "\(batt)%\(dev.batteryCharging ? "（充电中）" : "")",
                            systemImage: dev.batteryCharging ? "battery.100percent.bolt" : "battery.75percent"
                        )
                        .foregroundStyle(.secondary)
                    } else {
                        Text("电量未知").foregroundStyle(.secondary)
                    }
                    if let temp = dev.batteryTempC {
                        Text(String(format: "· %.1f °C", temp))
                            .foregroundStyle(temp >= 45 ? .orange : .secondary)
                    }
                }
            }

            LabeledContent("OmniQuest 版本") {
                if dev.installed {
                    HStack(spacing: 6) {
                        Text("v\(dev.installedVersion ?? "未知")")
                        if store.hasUpdate, let latest = store.latestRelease {
                            Text("可更新至 \(latest.tagName)")
                                .font(.caption)
                                .foregroundStyle(.orange)
                        }
                    }
                } else {
                    Text("未安装（基础 ADB 管理仍可正常使用）")
                        .foregroundStyle(.secondary)
                }
            }

            if let total = dev.storageTotalBytes, let used = dev.storageUsedBytes, let free = dev.storageFreeBytes {
                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        Text("存储空间")
                        Spacer()
                        Text("已用 \(formatBytes(used)) / 共 \(formatBytes(total))（可用 \(formatBytes(free))）")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    ProgressView(value: dev.storageFraction)
                        .progressViewStyle(.linear)
                }
                .padding(.vertical, 2)
            }
        }
    }

    @ViewBuilder
    private func hardwareAndStatusSection(_ dev: DeviceInfo) -> some View {
        Section("运行状态与可读硬件") {
            LabeledContent("已运行时间", value: dev.uptimeText ?? "未知")
            LabeledContent("已安装用户应用", value: dev.installedAppCount.map { "\($0) 个" } ?? "未知")
            if let totalRam = dev.totalRamBytes, let availRam = dev.availRamBytes {
                LabeledContent("运行内存 (RAM)", value: "可用 \(formatBytes(availRam)) / 共 \(formatBytes(totalRam))")
            }
            LabeledContent("CPU 架构", value: dev.cpuAbi ?? "未知")
            LabeledContent("刷新率覆写", value: dev.refreshRateHz.map { "\(Int($0)) Hz" } ?? "系统默认")
        }
    }

    private var disconnectedSection: some View {
        ScrollView {
            VStack(spacing: 18) {
                VStack(spacing: 8) {
                    Image(systemName: store.detectError?.title == "电脑尚未授权" ? "lock.shield" : "cable.connector")
                        .font(.system(size: 38, weight: .regular))
                        .foregroundStyle(.secondary)
                    Text(store.detectError?.title ?? "连接 Meta Quest")
                        .font(.title3.weight(.semibold))
                    Text(store.detectError?.message ?? "连接后会自动检测设备、应用版本和 ADB 服务状态。未安装头显端 OmniQuest 时，基础 ADB 管理仍可独立使用。")
                        .font(.callout)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .frame(maxWidth: 460)
                }

                Grid(alignment: .leading, verticalSpacing: 8) {
                    GridRow {
                        Image(systemName: "1.circle")
                        Text("在手机 Meta Horizon App 中开启头显的开发者模式")
                    }
                    GridRow {
                        Image(systemName: "2.circle")
                        Text("使用 USB 数据线将头显连接到这台 Mac，或在「工具与诊断」使用无线配对")
                    }
                    GridRow {
                        Image(systemName: "3.circle")
                        Text("戴上头显，在 USB 调试弹窗中勾选「一律允许」并确认")
                    }
                }
                .foregroundStyle(.secondary)

                Toggle("连接后自动激活 ADB 权限和内置服务", isOn: $store.autoActivate)
                    .disabled(store.busy)

                HStack(spacing: 10) {
                    Button("立即激活 ADB") {
                        Task { await store.activateApp() }
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(store.device?.installed != true || store.busy)
                    Button("重新检测设备") { Task { await store.scanDevice() } }
                        .disabled(store.scanning || store.busy)
                }
            }
            .frame(maxWidth: .infinity)
            .padding(.horizontal, 28)
            .padding(.vertical, 56)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func activationAndInstallSection(_ dev: DeviceInfo?) -> some View {
        let copy = actionCopy(dev)
        let actionDisabled = dev == nil || store.busy || (dev?.installed == false && store.selectedRelease == nil)

        return Section("ADB 激活与快捷准备") {
            HStack(alignment: .center, spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(copy.title)
                    Text(copy.desc)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Button("复制网盘链接") {
                    store.copyPanMirrorLink()
                }
                .help("GitHub 下载较慢时，复制小飞机网盘链接到剪贴板并粘贴至浏览器下载")
                Button(copy.button) {
                    Task { await store.performPrimaryAction() }
                }
                .buttonStyle(.borderedProminent)
                .disabled(actionDisabled)
            }
            .padding(.vertical, 2)

            HStack(alignment: .center, spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("手动激活 ADB 权限与内置服务")
                    Text("随时一键授予 DUMP / WRITE_SECURE_SETTINGS 权限并启动内置 Shizuku 服务")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Button("立即激活 ADB") {
                    Task { await store.activateApp() }
                }
                .buttonStyle(.bordered)
                .disabled(dev?.installed != true || store.busy)
            }
            .padding(.vertical, 2)

            Toggle(isOn: $store.autoActivate) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("检测到 ADB 自动激活")
                    Text("连接已安装 OmniQuest 的头显或安装完成后，自动授予权限并启动内置 Shizuku 服务")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            .disabled(store.busy)
        }
    }

    private var omniQuickRecoverySection: some View {
        Section("快捷维护") {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("强制停止 OmniQuest")
                    Text("头显界面卡住或无法点击时使用，会完整保留全部应用数据")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Button("强制停止") {
                    Task { await store.forceStop() }
                }
                .disabled(store.busy)
            }

            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("暂停全部按键映射")
                    Text("出现按键误触时紧急暂停映射，已保存的规则与场景不会丢失")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Button("关闭映射") {
                    Task { await store.pauseKeyMappings() }
                }
                .disabled(store.busy)
            }
        }
    }

    @ViewBuilder
    private func statusLabel(for dev: DeviceInfo) -> some View {
        if !dev.installed {
            Label("未安装 OmniQuest", systemImage: "arrow.down.circle")
                .font(.subheadline)
                .foregroundStyle(.secondary)
        } else if dev.serviceActive == true {
            Label("ADB 服务已激活", systemImage: "checkmark.circle.fill")
                .font(.subheadline)
                .foregroundStyle(.green)
        } else {
            Label("待激活", systemImage: "bolt.circle.fill")
                .font(.subheadline)
                .foregroundStyle(.orange)
        }
    }

    private func actionCopy(_ dev: DeviceInfo?) -> (title: String, desc: String, button: String) {
        guard let dev else {
            return ("等待连接头显", "连接后自动识别是否需要激活 ADB 服务或安装更新。", "等待连接")
        }
        if !dev.installed {
            return (
                "安装 OmniQuest 正式版",
                store.autoActivate ? "安装完成后自动授予权限并激活内置 Shizuku 服务。" : "将下载并校验官方正式版后安装到头显。",
                store.selectedRelease.map { "\(store.autoActivate ? "安装并激活" : "安装") \($0.tagName)" } ?? (store.loadingVersions ? "读取版本中…" : "暂无可用版本")
            )
        }
        if dev.serviceActive != true {
            return (
                "激活 ADB 权限与内置服务",
                "一键授予 DUMP / WRITE_SECURE_SETTINGS 权限并启动内置 Shizuku，无需在头显内手输配对码。",
                "立即激活"
            )
        }
        if store.hasUpdate, let latest = store.latestRelease {
            return (
                "发现新版本 \(latest.tagName)",
                "当前已安装 v\(dev.installedVersion ?? "")，覆盖更新会保留全部配置与数据。",
                "\(store.autoActivate ? "更新并激活" : "更新至") \(latest.tagName)"
            )
        }
        return (
            "权限与服务已就绪",
            "当前可拔掉数据线直接使用；头显重启后重新连接即可再次激活。",
            "重新激活"
        )
    }
}
