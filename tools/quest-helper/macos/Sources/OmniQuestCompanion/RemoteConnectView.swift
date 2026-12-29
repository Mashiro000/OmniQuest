import AppKit
import SwiftUI
import WebKit

private struct EmbeddedWebCastView: NSViewRepresentable {
    let url: URL

    func makeNSView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.mediaTypesRequiringUserActionForPlayback = []
        let webView = WKWebView(frame: .zero, configuration: config)
        webView.load(URLRequest(url: url))
        return webView
    }

    func updateNSView(_ nsView: WKWebView, context: Context) {
        if nsView.url != url {
            nsView.load(URLRequest(url: url))
        }
    }
}

struct RemoteConnectView: View {
    @ObservedObject var store: CompanionStore
    @ObservedObject var host: RemoteHostService

    enum CastMode: String, CaseIterable {
        case watchQuest = "看头显画面"
        case connectMac = "电脑连头显"
    }

    @State private var mode: CastMode = .watchQuest
    @State private var castStatus = WebCastLiveStatus(running: false, port: nil, accessCode: nil, baseUrl: nil)
    @State private var startingCast = false
    @State private var usbTunnel: UsbWebCastTunnel?
    @State private var embeddedViewerURL: URL?
    @State private var pollTask: Task<Void, Never>?

    @State private var clipboardAuthorized: Bool = UserDefaults.standard.bool(forKey: "oq.interconnect.clipboardAuth")
    @State private var textToSend = ""
    @State private var urlToOpen = ""

    private var activeWirelessURL: URL? {
        guard castStatus.running, let port = castStatus.port else { return nil }
        if let raw = castStatus.baseUrl, let u = URL(string: raw) { return u }
        guard let ip = store.device?.wifiIp, !ip.isEmpty else { return nil }
        return URL(string: "http://\(ip):\(port)/")
    }

    var body: some View {
        Group {
            if mode == .watchQuest {
                watchQuestForm
            } else {
                connectMacForm
            }
        }
        .formStyle(.grouped)
        .navigationTitle("投屏与互联")
        .toolbar {
            ToolbarItem(placement: .principal) {
                Picker("模式", selection: $mode) {
                    ForEach(CastMode.allCases, id: \.self) { Text($0.rawValue).tag($0) }
                }
                .pickerStyle(.segmented)
                .labelsHidden()
                .frame(width: 220)
            }

            ToolbarItem(placement: .primaryAction) {
                Button {
                    host.refreshPermissions()
                    Task { await refreshCastStatus() }
                } label: {
                    Label("刷新状态", systemImage: "arrow.clockwise")
                }
                .help("刷新投屏状态与本机网络权限")
            }
        }
        .onAppear {
            host.refreshPermissions()
            startStatusPolling()
        }
        .onDisappear {
            pollTask?.cancel()
            pollTask = nil
        }
        .onChange(of: store.device?.serial) { _ in
            if let tunnel = usbTunnel, tunnel.serial != store.device?.serial {
                Task {
                    await store.adb.stopUsbWebCastTunnel(tunnel)
                    usbTunnel = nil
                }
            }
            Task { await refreshCastStatus() }
        }
        .sheet(isPresented: Binding(get: { embeddedViewerURL != nil }, set: { if !$0 { embeddedViewerURL = nil } })) {
            if let url = embeddedViewerURL {
                VStack(spacing: 0) {
                    HStack {
                        Label("观看头显画面（关闭窗口不会停止头显投屏）", systemImage: "play.rectangle")
                            .font(.headline)
                        Spacer()
                        Button("在浏览器打开") { NSWorkspace.shared.open(url) }
                        Button("关闭窗口") { embeddedViewerURL = nil }
                            .keyboardShortcut(.defaultAction)
                    }
                    .padding(12)
                    Divider()
                    EmbeddedWebCastView(url: url)
                }
                .frame(minWidth: 920, minHeight: 580)
            }
        }
    }

    // MARK: - Tab 1: Watch Quest Screen (Simple & Direct)
    private var watchQuestForm: some View {
        Form {
            Section {
                HStack(spacing: 12) {
                    Image(systemName: castStatus.running ? "dot.radiowaves.left.and.right" : "tv.slash")
                        .font(.system(size: 22))
                        .foregroundStyle(castStatus.running ? .green : .secondary)
                        .frame(width: 32)

                    VStack(alignment: .leading, spacing: 3) {
                        Text(castStatus.running ? "头显投屏运行中" : "头显投屏未开启")
                            .font(.headline)
                        if castStatus.running, let port = castStatus.port {
                            Text("端口 \(port)\(castStatus.accessCode.map { " · 邀请码 \($0)" } ?? "")")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        } else if store.device == nil {
                            Text("请先连接 Meta Quest 头显")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        } else {
                            Text("先开启头显投屏，再点观看；未开启时直接打开页面将看不到画面。")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }

                    Spacer()

                    if startingCast {
                        ProgressView().controlSize(.small)
                    } else if castStatus.running {
                        Button("停止投屏") {
                            Task { await stopCast() }
                        }
                        .disabled(store.device == nil || store.busy)
                    } else {
                        Button("一键开启投屏") {
                            Task { await quickStartCast() }
                        }
                        .buttonStyle(.borderedProminent)
                        .disabled(store.device == nil || store.busy)
                    }
                }
                .padding(.vertical, 4)
            } header: {
                Text("头显投屏状态")
            }

            Section {
                HStack(spacing: 10) {
                    Button {
                        if let url = activeWirelessURL { NSWorkspace.shared.open(url) }
                    } label: {
                        Label("在浏览器观看（无线）", systemImage: "safari")
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(activeWirelessURL == nil)

                    Button {
                        Task { await watchViaUsb(inApp: false) }
                    } label: {
                        Label("USB 有线观看", systemImage: "cable.connector")
                    }
                    .disabled(!castStatus.running || store.device == nil || store.device?.isWireless == true)

                    Button {
                        if let url = activeWirelessURL { embeddedViewerURL = url }
                    } label: {
                        Label("窗口内观看", systemImage: "macwindow")
                    }
                    .disabled(activeWirelessURL == nil)

                    Button {
                        if let url = activeWirelessURL {
                            NSPasteboard.general.clearContents()
                            NSPasteboard.general.setString(url.absoluteString, forType: .string)
                            store.feedback = AppFeedback(kind: .success, title: "已复制地址", message: url.absoluteString)
                        }
                    } label: {
                        Label("复制地址", systemImage: "doc.on.doc")
                    }
                    .disabled(activeWirelessURL == nil)
                }

                if let url = activeWirelessURL {
                    LabeledContent("无线地址") {
                        Text(url.absoluteString)
                            .font(.system(.body, design: .monospaced))
                            .foregroundStyle(.secondary)
                            .textSelection(.enabled)
                    }
                }

                if let tunnel = usbTunnel {
                    HStack {
                        LabeledContent("USB 本地通道") {
                            Text(tunnel.localURL.absoluteString)
                                .font(.system(.body, design: .monospaced))
                                .foregroundStyle(.green)
                                .textSelection(.enabled)
                        }
                        Button("打开") { NSWorkspace.shared.open(tunnel.localURL) }
                            .controlSize(.small)
                        Button("关闭通道", role: .destructive) {
                            Task {
                                await store.adb.stopUsbWebCastTunnel(tunnel)
                                usbTunnel = nil
                            }
                        }
                        .controlSize(.small)
                    }
                }
            } header: {
                Text("观看画面")
            } footer: {
                Text("浏览器可直接独立观看，关闭小帮手不影响头显投屏。USB 有线观看仅绑定本机 127.0.0.1，断开 Wi-Fi 也可使用。Android 手机直连 Quest 无需电脑。")
            }
        }
    }

    // MARK: - Tab 2: Connect Mac to Quest & Quick Send
    private var connectMacForm: some View {
        Form {
            Section {
                Toggle(isOn: Binding(
                    get: { host.isBroadcasting },
                    set: { enabled in if enabled { host.start() } else { host.stop() } }
                )) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("允许局域网内的 Quest 发现这台 Mac")
                        Text(host.statusText)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }

                LabeledContent("局域网地址") {
                    Text("\(host.localIP):\(host.port)")
                        .font(.system(.body, design: .monospaced))
                        .foregroundStyle(.secondary)
                        .textSelection(.enabled)
                }

                LabeledContent("连接配对码") {
                    HStack(spacing: 8) {
                        Text(host.pairingCode)
                            .font(.system(.body, design: .monospaced).weight(.semibold))
                            .textSelection(.enabled)
                        Button("重新生成") { host.regenerateCode() }
                            .controlSize(.small)
                        Button("撤销已信任设备", role: .destructive) {
                            host.revokeAllTrustedDevices()
                            store.feedback = AppFeedback(kind: .info, title: "已撤销信任", message: "已断开全部远控连接并清除已保存的信任令牌。")
                        }
                        .controlSize(.small)
                    }
                }

                permissionRow(
                    title: "屏幕录制权限",
                    subtitle: "用于将 Mac 桌面传输到头显",
                    granted: host.screenRecordingGranted,
                    action: { host.requestScreenRecording() }
                )

                permissionRow(
                    title: "辅助功能权限",
                    subtitle: "用于在头显中控制 Mac 鼠标与键盘",
                    granted: host.accessibilityGranted,
                    action: { host.requestAccessibility() }
                )
            } header: {
                Text("Mac 桌面串流到头显")
            }

            Section("发送文字、网址与文件到头显") {
                Toggle("允许手动同步剪贴板（默认关闭，仅点击时触发）", isOn: Binding(
                    get: { clipboardAuthorized },
                    set: { val in
                        clipboardAuthorized = val
                        UserDefaults.standard.set(val, forKey: "oq.interconnect.clipboardAuth")
                    }
                ))

                HStack(spacing: 8) {
                    Button("发送本机剪贴板 → 头显") { Task { await store.pushClipboardToQuest() } }
                        .disabled(!clipboardAuthorized || store.device == nil || store.busy)
                    Button("读取头显剪贴板 → 本机") { Task { await pullClipboard() } }
                        .disabled(!clipboardAuthorized || store.device == nil || store.busy)
                }

                HStack(spacing: 8) {
                    TextField("输入文字发送到头显…", text: $textToSend)
                        .textFieldStyle(.roundedBorder)
                    Button("发送") {
                        let msg = textToSend
                        Task {
                            guard let dev = store.device, !msg.isEmpty else { return }
                            do {
                                let res = try await store.adb.pushClipboardText(serial: dev.serial, text: msg)
                                store.feedback = AppFeedback(kind: .success, title: "已发送文字", message: res)
                                textToSend = ""
                            } catch {
                                store.feedback = AppFeedback(kind: .error, title: "发送失败", message: error.localizedDescription)
                            }
                        }
                    }
                    .disabled(store.device == nil || textToSend.trimmingCharacters(in: .whitespaces).isEmpty || store.busy)
                }

                HStack(spacing: 8) {
                    TextField("输入网址在头显打开（https://…）", text: $urlToOpen)
                        .textFieldStyle(.roundedBorder)
                    Button("在头显打开") {
                        let target = urlToOpen
                        Task {
                            guard let dev = store.device else { return }
                            do {
                                let res = try await store.adb.openUrlOnQuest(device: dev, urlString: target)
                                store.feedback = AppFeedback(kind: .success, title: "已打开网址", message: res)
                            } catch {
                                store.feedback = AppFeedback(kind: .error, title: "打开失败", message: error.localizedDescription)
                            }
                        }
                    }
                    .disabled(store.device == nil || urlToOpen.trimmingCharacters(in: .whitespaces).isEmpty || store.busy)
                }

                HStack {
                    Text("发送本地文件到头显 Download")
                    Spacer()
                    Button("选择文件…") {
                        guard let dev = store.device else { return }
                        let panel = NSOpenPanel()
                        panel.allowsMultipleSelection = true
                        if panel.runModal() == .OK, !panel.urls.isEmpty {
                            store.transferQueue.enqueueUpload(localURLs: panel.urls, remoteDir: "/sdcard/Download", device: dev)
                            store.feedback = AppFeedback(kind: .info, title: "已加入传输队列", message: "正在发送 \(panel.urls.count) 个文件。")
                        }
                    }
                    .disabled(store.device == nil || store.busy)
                }
            }
        }
    }

    private func startStatusPolling() {
        pollTask?.cancel()
        pollTask = Task {
            while !Task.isCancelled {
                await refreshCastStatus()
                try? await Task.sleep(nanoseconds: 2_000_000_000)
            }
        }
    }

    private func refreshCastStatus() async {
        guard let dev = store.device else {
            castStatus = WebCastLiveStatus(running: false, port: nil, accessCode: nil, baseUrl: nil)
            return
        }
        castStatus = await store.adb.queryWebCastStatus(serial: dev.serial)
    }

    private func quickStartCast() async {
        guard let dev = store.device else { return }
        startingCast = true
        defer { startingCast = false }
        do {
            let result = try await store.adb.startQuestWebCast(device: dev)
            castStatus = result.status
            store.feedback = AppFeedback(kind: result.started ? .success : .info, title: result.started ? "投屏已开启" : "请在头显确认", message: result.message)
        } catch {
            store.feedback = AppFeedback(kind: .error, title: "无法开启投屏", message: error.localizedDescription)
        }
    }

    private func stopCast() async {
        guard let dev = store.device else { return }
        do {
            let msg = try await store.adb.stopQuestWebCast(device: dev)
            if let tunnel = usbTunnel {
                await store.adb.stopUsbWebCastTunnel(tunnel)
                usbTunnel = nil
            }
            await refreshCastStatus()
            store.feedback = AppFeedback(kind: .info, title: "已停止投屏", message: msg)
        } catch {
            store.feedback = AppFeedback(kind: .error, title: "停止失败", message: error.localizedDescription)
        }
    }

    private func watchViaUsb(inApp: Bool) async {
        guard let dev = store.device, let port = castStatus.port else { return }
        do {
            let tunnel: UsbWebCastTunnel
            if let existing = usbTunnel, existing.serial == dev.serial, existing.remotePort == port {
                tunnel = existing
            } else {
                tunnel = try await store.adb.startUsbWebCastTunnel(device: dev, remotePort: port)
                usbTunnel = tunnel
            }
            if inApp { embeddedViewerURL = tunnel.localURL }
            else { NSWorkspace.shared.open(tunnel.localURL) }
        } catch {
            store.feedback = AppFeedback(kind: .error, title: "USB 有线观看失败", message: error.localizedDescription)
        }
    }

    private func pullClipboard() async {
        guard let dev = store.device else { return }
        do {
            let text = try await store.adb.pullClipboardFromQuest(device: dev)
            NSPasteboard.general.clearContents()
            NSPasteboard.general.setString(text, forType: .string)
            store.feedback = AppFeedback(kind: .success, title: "已读取头显剪贴板", message: "已复制到本机剪贴板。")
        } catch {
            store.feedback = AppFeedback(kind: .error, title: "读取失败", message: error.localizedDescription)
        }
    }

    private func permissionRow(title: String, subtitle: String, granted: Bool, action: @escaping () -> Void) -> some View {
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                Text(subtitle).font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            if granted {
                Label("已授权", systemImage: "checkmark.circle.fill")
                    .font(.subheadline)
                    .foregroundStyle(.green)
            } else {
                Button("请求授权…", action: action).controlSize(.small)
            }
        }
    }
}
