import SwiftUI

struct SidebarView: View {
    @ObservedObject var store: CompanionStore
    @ObservedObject var host: RemoteHostService

    var body: some View {
        VStack(spacing: 0) {
            List(selection: $store.selectedTab) {
                Section("设备") {
                    Label(store.device.map { store.displayName(for: $0) } ?? "设备概览", systemImage: "visionpro")
                        .badge(store.devices.count > 1 ? "\(store.devices.count) 台" : "")
                        .tag(CompanionTab.overview)
                        .help(deviceSubtitle)
                    Label(CompanionTab.apps.title, systemImage: CompanionTab.apps.systemImage)
                        .tag(CompanionTab.apps)
                    Label(CompanionTab.files.title, systemImage: CompanionTab.files.systemImage)
                        .badge("未完成")
                        .tag(CompanionTab.files)
                    Label(CompanionTab.storage.title, systemImage: CompanionTab.storage.systemImage)
                        .badge("未完成")
                        .tag(CompanionTab.storage)
                }
                Section("互联与工具") {
                    Label(CompanionTab.remote.title, systemImage: CompanionTab.remote.systemImage)
                        .badge(Text(host.isBroadcasting ? "广播中" : "未完成"))
                        .tag(CompanionTab.remote)
                    Label(CompanionTab.backup.title, systemImage: CompanionTab.backup.systemImage)
                        .badge("未完成")
                        .tag(CompanionTab.backup)
                    Label(CompanionTab.boost.title, systemImage: CompanionTab.boost.systemImage)
                        .badge("测试中")
                        .tag(CompanionTab.boost)
                    Label(CompanionTab.diagnostics.title, systemImage: CompanionTab.diagnostics.systemImage)
                        .tag(CompanionTab.diagnostics)
                }
            }
            .listStyle(.sidebar)

            Divider()

            VStack(alignment: .leading, spacing: 4) {
                if store.devices.count > 1, let current = store.device {
                    Picker("切换设备", selection: Binding(
                        get: { store.selectedHardwareID ?? current.id },
                        set: { store.selectDevice(hardwareID: $0) }
                    )) {
                        ForEach(store.devices) { d in
                            Text(store.displayName(for: d)).tag(d.id)
                        }
                    }
                    .labelsHidden()
                    .controlSize(.small)
                }
                Text(deviceSubtitle)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
        }
    }

    private var deviceSubtitle: String {
        if let dev = store.device {
            let connection = dev.isWireless ? "无线 ADB" : "USB 已连接"
            let batt = dev.batteryLevel.map { " · \($0)%" } ?? ""
            let temp = dev.batteryTempC.map { String(format: " · %.0f°C", $0) } ?? ""
            return connection + batt + temp
        }
        if store.detectError?.title == "电脑尚未授权" { return "请在头显内允许调试" }
        return store.scanning ? "正在检测…" : "连接数据线以开始"
    }
}
