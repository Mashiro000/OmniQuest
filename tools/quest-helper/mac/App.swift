import SwiftUI
import Combine

final class Controller: ObservableObject {
    @Published var device: Device?
    @Published var hint = "正在寻找 Quest…"
    @Published var status = "首次连接请戴上头显，允许 USB 调试。"
    @Published var busy = false
    private let queue = DispatchQueue(label: "OmniQuest.usb")
    private var scanning = false
    private var bridge: Bridge?

    func refresh() {
        guard !busy && !scanning else { return }
        scanning = true
        queue.async {
            do {
                if self.bridge == nil { self.bridge = try Bridge() }
                guard let usb = self.bridge else { throw Issue("无法初始化助手") }
                try usb.prepare()
                let found = try usb.detect()
                DispatchQueue.main.async {
                    self.device = found
                    self.hint = found.installed ? "已安装 OmniQuest 正式版" : "未安装 OmniQuest 正式版"
                    self.scanning = false
                }
            } catch {
                DispatchQueue.main.async {
                    self.device = nil
                    self.hint = error.localizedDescription
                    self.scanning = false
                }
            }
        }
    }

    func act(_ action: String, _ target: Device) {
        guard !busy else { return }
        busy = true
        status = action == "install" ? "正在查询 GitHub 最新正式版…" : "正在处理，请保持连接…"
        queue.async {
            var message: String
            do {
                guard let usb = self.bridge else { throw Issue("请重新连接设备。") }
                let file = action == "install" ? try usb.latest { text in
                    DispatchQueue.main.async { self.status = text }
                } : nil
                if file != nil { DispatchQueue.main.async { self.status = "正在安装，请保持连接…" } }
                message = try usb.perform(action, device: target, apk: file)
            } catch { message = error.localizedDescription }
            let result = message
            DispatchQueue.main.async {
                self.busy = false
                self.status = result
                self.device = nil
                self.refresh()
            }
        }
    }
}

struct Panel: View {
    @StateObject var vm = Controller()
    @State var removing: Device?
    let timer = Timer.publish(every: 2, on: .main, in: .common).autoconnect()
    let cyan = Color(red: 0.40, green: 0.91, blue: 0.97)
    func action(_ title: String, _ symbol: String, _ color: Color, _ enabled: Bool, _ click: @escaping () -> Void) -> some View {
        Button(action: click) {
            Label(title, systemImage: symbol).font(.system(size: 15, weight: .semibold))
                .frame(maxWidth: .infinity).frame(height: 46)
                .background(color).foregroundColor(color == cyan ? .black : .white).cornerRadius(12)
                .contentShape(Rectangle())
        }.buttonStyle(.plain).disabled(!enabled || vm.busy).opacity(enabled && !vm.busy ? 1 : 0.48)
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            HStack {
                Image(nsImage: NSApp.applicationIconImage).resizable().frame(width: 54, height: 54)
                VStack(alignment: .leading, spacing: 4) {
                    Text("OmniQuest 安装卸载助手").font(.system(size: 23, weight: .bold))
                    Text("META QUEST   /   USB").font(.system(size: 11, weight: .bold)).tracking(1.3).foregroundColor(cyan)
                }
            }
            HStack(spacing: 14) {
                Circle().fill(vm.device == nil ? Color.orange : .mint).frame(width: 10, height: 10)
                VStack(alignment: .leading, spacing: 5) {
                    Text(vm.device.map { $0.model + "  ·  USB 已连接" } ?? "等待连接").font(.headline)
                    Text(vm.hint).foregroundColor(.secondary).lineLimit(3)
                }
                Spacer()
            }.padding(16).frame(height: 92).background(.white.opacity(0.07)).cornerRadius(15)
            action("安装 / 更新至最新版", "arrow.down.circle", cyan, vm.device != nil) {
                if let target = vm.device { vm.act("install", target) }
            }
            HStack(spacing: 12) {
                action("强制停止", "stop.circle", .white.opacity(0.15), vm.device?.installed == true) {
                    if let target = vm.device { vm.act("stop", target) }
                }
                action("卸载 OmniQuest", "trash", Color(red: 0.65, green: 0.18, blue: 0.23), vm.device?.installed == true) {
                    removing = vm.device
                }
            }
            Text("点击失灵时可先强制停止，保留数据。卸载会清除正式版应用数据。")
                .font(.system(size: 12)).foregroundColor(.secondary)
            Divider()
            HStack {
                if vm.busy { ProgressView().controlSize(.small) }
                Text(vm.status).font(.system(size: 13)).lineLimit(3).textSelection(.enabled)
                Spacer()
            }.frame(height: 50)
        }.padding(26).frame(width: 510).background(Color(red: 0.055, green: 0.09, blue: 0.155))
        .preferredColorScheme(.dark)
        .onAppear { vm.refresh() }.onReceive(timer) { _ in vm.refresh() }
        .alert("卸载 OmniQuest 正式版？", isPresented: Binding(get: { removing != nil }, set: { if !$0 { removing = nil } }), presenting: removing) { target in
            Button("取消", role: .cancel) {}
            Button("确认卸载", role: .destructive) { vm.act("remove", target) }
        } message: { target in Text("将从 \(target.model) 移除正式版并清除它的应用数据。") }
    }
}

final class Delegate: NSObject, NSApplicationDelegate {
    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool { true }
}
@main struct Helper: App {
    @NSApplicationDelegateAdaptor(Delegate.self) var delegate
    var body: some Scene {
        WindowGroup("OmniQuest 安装卸载助手") { Panel().fixedSize() }
            .windowResizability(.contentSize).commands { CommandGroup(replacing: .newItem) {} }
    }
}
