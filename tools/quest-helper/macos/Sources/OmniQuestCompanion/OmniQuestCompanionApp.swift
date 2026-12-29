import SwiftUI

@main
struct OmniQuestCompanionApp: App {
    @StateObject private var store = CompanionStore()

    var body: some Scene {
        WindowGroup("OmniQuest 小帮手") {
            ContentView(store: store)
                .frame(minWidth: 780, minHeight: 520)
        }
        .windowToolbarStyle(.unified)
        .defaultSize(width: 1024, height: 680)
        .commands {
            CommandGroup(after: .toolbar) {
                Button("刷新头显状态") {
                    Task { await store.scanDevice() }
                }
                .keyboardShortcut("r", modifiers: .command)
                .disabled(store.scanning || store.busy)

                Divider()

                ForEach(Array(CompanionTab.allCases.enumerated()), id: \.element.id) { index, tab in
                    Button(tab.title) {
                        store.selectedTab = tab
                    }
                    .keyboardShortcut(KeyEquivalent(Character("\(index + 1)")), modifiers: .command)
                }
            }
        }

        Window("文件与媒体", id: "files-window") {
            FilesView(store: store, queue: store.transferQueue, isStandaloneWindow: true)
                .frame(minWidth: 720, minHeight: 480)
        }
        .windowToolbarStyle(.unified)
        .defaultSize(width: 920, height: 600)

        MenuBarExtra("OmniQuest 小帮手", systemImage: "visionpro") {
            Text(store.device?.friendlyModel ?? "未连接 Meta Quest")
            if let dev = store.device {
                Text(dev.isWireless ? "无线 ADB 已连接" : "USB 已连接")
                    .foregroundStyle(.secondary)
            }
            Divider()
            Button("激活 ADB 权限与服务") {
                Task { await store.activateApp() }
            }
            .disabled(store.device?.installed != true || store.busy)

            Button("发送剪贴板到头显") {
                Task { await store.pushClipboardToQuest() }
            }
            .disabled(store.device == nil || store.busy)

            Button(store.remoteHost.isBroadcasting ? "停止局域网广播" : "开启局域网广播") {
                store.remoteHost.toggle()
            }
            Divider()
            Button("显示主窗口") {
                NSApp.activate(ignoringOtherApps: true)
            }
            Button("退出 OmniQuest 小帮手") {
                NSApp.terminate(nil)
            }
            .keyboardShortcut("q", modifiers: .command)
        }
    }
}
