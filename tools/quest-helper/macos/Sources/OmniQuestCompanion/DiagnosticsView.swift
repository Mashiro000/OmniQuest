import AppKit
import SwiftUI

struct DiagnosticsView: View {
    @ObservedObject var store: CompanionStore
    @State private var wirelessEndpoint = ""
    @State private var pairEndpoint = ""
    @State private var pairCode = ""
    @State private var copied = false

    // Live Logcat
    @State private var logcatText = ""
    @State private var logTagFilter = ""
    @State private var logKeyword = ""
    @State private var logLevel = "I"
    @State private var loadingLogs = false

    // Scoped ADB Terminal
    @State private var terminalCommand = ""
    @State private var terminalOutput = ""
    @State private var runningTerminal = false

    // Reboot confirmation
    @State private var confirmRebootMode: String?
    @State private var showRebootAlert = false

    private var filteredLogLines: String {
        let kw = logKeyword.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !kw.isEmpty else { return logcatText }
        return logcatText.split(separator: "\n")
            .filter { $0.lowercased().contains(kw) }
            .joined(separator: "\n")
    }

    var body: some View {
        Form {
            wirelessSection
            logcatSection
            scopedTerminalSection
            diagnosticsSection
            serviceAndRebootSection
        }
        .formStyle(.grouped)
        .navigationTitle("工具与诊断")
        .navigationSubtitle(store.device.map { store.displayName(for: $0) } ?? "离线诊断可用")
        .toolbar {
            ToolbarItemGroup(placement: .primaryAction) {
                Button {
                    copyReport()
                } label: {
                    Label(copied ? "已复制" : "复制报告", systemImage: copied ? "checkmark" : "doc.on.doc")
                }
                .help("复制离线诊断报告到剪贴板")
                .disabled(store.diagnostics.isEmpty)

                Button {
                    Task { await store.refreshDiagnostics() }
                } label: {
                    Label("重新诊断", systemImage: "arrow.clockwise")
                }
                .help("重新运行离线连接诊断")
                .disabled(store.loadingDiagnostics)
            }
        }
        .onAppear {
            Task { await store.refreshDiagnostics() }
        }
        .alert(
            confirmRebootMode == nil ? "重启头显？" : "重启头显至 Recovery？",
            isPresented: $showRebootAlert
        ) {
            Button("确认重启", role: .destructive) {
                let mode = confirmRebootMode
                Task { await executeReboot(mode: mode) }
            }
            Button("取消", role: .cancel) {}
        } message: {
            Text("请先保存头显中未保存的游戏或文件，重启后需重新验证 ADB 激活状态。")
        }
    }

    private var wirelessSection: some View {
        Section {
            HStack(spacing: 8) {
                TextField("配对地址 IP:端口（如 192.168.1.25:37891）", text: $pairEndpoint)
                    .textFieldStyle(.roundedBorder)
                    .font(.system(.body, design: .monospaced))
                TextField("6 位配对码", text: $pairCode)
                    .textFieldStyle(.roundedBorder)
                    .frame(width: 110)
                    .font(.system(.body, design: .monospaced))
                Button("无线配对") {
                    Task { await pairWireless() }
                }
                .disabled(store.busy || pairEndpoint.isEmpty || pairCode.isEmpty)
            }

            HStack(spacing: 8) {
                TextField("连接地址 IP:端口（例如 192.168.1.25:5555）", text: $wirelessEndpoint)
                    .textFieldStyle(.roundedBorder)
                    .font(.system(.body, design: .monospaced))
                    .onSubmit { connectWirelessIfValid() }

                Button("无线连接") { connectWirelessIfValid() }
                    .buttonStyle(.borderedProminent)
                    .disabled(store.busy || wirelessEndpoint.trimmingCharacters(in: .whitespaces).isEmpty)
            }
        } header: {
            Text("无线 ADB 配对与断线重连")
        } footer: {
            Text("Android 11+ 无线调试需先使用「配对端口 + 6 位配对码」完成配对，再使用主页面显示的连接端口连接。")
        }
    }

    private var logcatSection: some View {
        Section("实时日志 (Logcat) 与脱敏导出") {
            HStack(spacing: 8) {
                Picker("级别", selection: $logLevel) {
                    Text("Verbose").tag("V")
                    Text("Debug").tag("D")
                    Text("Info").tag("I")
                    Text("Warn").tag("W")
                    Text("Error").tag("E")
                }
                .frame(width: 110)

                TextField("Tag 过滤（可选）", text: $logTagFilter)
                    .textFieldStyle(.roundedBorder)
                TextField("关键词筛选", text: $logKeyword)
                    .textFieldStyle(.roundedBorder)

                Button("拉取日志") { Task { await loadLogs() } }
                    .disabled(store.device == nil || loadingLogs)
                Button("脱敏导出…") { exportSanitizedLogs() }
                    .disabled(filteredLogLines.isEmpty)
            }

            if !filteredLogLines.isEmpty {
                ScrollView {
                    Text(filteredLogLines)
                        .font(.system(.caption, design: .monospaced))
                        .textSelection(.enabled)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(8)
                }
                .frame(height: 170)
                .background(Color.secondary.opacity(0.08))
                .cornerRadius(6)
            }
        }
    }

    private var scopedTerminalSection: some View {
        Section {
            HStack(spacing: 8) {
                TextField("输入仅作用于当前已授权设备的 shell 命令（如 getprop ro.product.model）", text: $terminalCommand)
                    .textFieldStyle(.roundedBorder)
                    .font(.system(.body, design: .monospaced))
                    .onSubmit { Task { await runTerminal() } }
                Button("执行") { Task { await runTerminal() } }
                    .disabled(store.device == nil || runningTerminal || terminalCommand.trimmingCharacters(in: .whitespaces).isEmpty)
            }
            if !terminalOutput.isEmpty {
                ScrollView {
                    Text(terminalOutput)
                        .font(.system(.caption, design: .monospaced))
                        .textSelection(.enabled)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(8)
                }
                .frame(height: 130)
                .background(Color.secondary.opacity(0.08))
                .cornerRadius(6)
            }
        } header: {
            Text("受限本地 ADB 终端")
        } footer: {
            Text("严格限定于本机当前已选且已授权的 Quest（\(store.device?.serial ?? "未连接")），绝不向网页或未授权局域网设备开放。")
        }
    }

    private var diagnosticsSection: some View {
        Section("离线连接诊断") {
            if store.loadingDiagnostics && store.diagnostics.isEmpty {
                HStack(spacing: 8) {
                    ProgressView().controlSize(.small)
                    Text("正在检查内置 ADB 与设备状态…").foregroundStyle(.secondary)
                }
            } else {
                ForEach(store.diagnostics) { item in
                    VStack(alignment: .leading, spacing: 3) {
                        HStack(spacing: 8) {
                            Image(systemName: statusIcon(item.status))
                                .foregroundStyle(statusColor(item.status))
                            Text(item.title)
                            Spacer()
                            Text(item.summary).foregroundStyle(.secondary)
                        }
                        if let detail = item.detail, !detail.isEmpty {
                            Text(detail)
                                .font(.system(.caption, design: .monospaced))
                                .foregroundStyle(.tertiary)
                                .padding(.leading, 24)
                                .textSelection(.enabled)
                        }
                    }
                    .padding(.vertical, 2)
                }
            }
        }
    }

    private var serviceAndRebootSection: some View {
        Section("服务恢复、重启与开源许可") {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("重启内置 ADB 服务")
                    Text("出现设备离线、端口占用或无法识别时可重置本地 ADB 守护进程")
                        .font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                Button("重启 ADB 服务") { Task { await store.restartAdb() } }
                    .disabled(store.busy)
            }

            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("服务恢复（重新激活权限与 Shizuku）")
                    Text("头显重启或服务异常后恢复 OmniQuest 所需的 Shell 权限")
                        .font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                Button("恢复服务") { Task { await store.activateApp() } }
                    .disabled(store.device?.installed != true || store.busy)
            }

            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("重启头显（需二次确认）")
                    Text("安全发送系统重启指令，不会清除任何数据")
                        .font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                Button("重启系统…") {
                    confirmRebootMode = nil
                    showRebootAlert = true
                }
                .disabled(store.device == nil || store.busy)
                Button("重启至 Recovery…") {
                    confirmRebootMode = "recovery"
                    showRebootAlert = true
                }
                .disabled(store.device == nil || store.busy)
            }

            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("第三方开源组件许可声明")
                    Text("查看内置 Android SDK Platform-Tools (ADB) 的官方 NOTICE 文件")
                        .font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                Button("查看 NOTICE…") { Task { await store.openNotice() } }
            }
        }
    }

    private func pairWireless() async {
        store.busy = true
        defer { store.busy = false }
        do {
            let msg = try await store.adb.pairWireless(endpoint: pairEndpoint, code: pairCode)
            store.feedback = AppFeedback(kind: .success, title: "无线配对成功", message: msg)
            pairCode = ""
        } catch {
            store.feedback = AppFeedback(kind: .error, title: "无线配对失败", message: error.localizedDescription)
        }
    }

    private func connectWirelessIfValid() {
        let trimmed = wirelessEndpoint.trimmingCharacters(in: .whitespaces)
        guard !trimmed.isEmpty, !store.busy else { return }
        Task { await store.connectWireless(trimmed) }
    }

    private func loadLogs() async {
        guard let dev = store.device else { return }
        loadingLogs = true
        defer { loadingLogs = false }
        do {
            logcatText = try await store.adb.fetchLogcatSnapshot(serial: dev.serial, filterTag: logTagFilter, minLevel: logLevel)
        } catch {
            store.feedback = AppFeedback(kind: .error, title: "读取日志失败", message: error.localizedDescription)
        }
    }

    private func exportSanitizedLogs() {
        let sanitized = AdbService.sanitizeLogText(filteredLogLines, serial: store.device?.serial)
        let panel = NSSavePanel()
        panel.nameFieldStringValue = "omniquest-logcat-sanitized.txt"
        if panel.runModal() == .OK, let url = panel.url {
            do {
                try sanitized.write(to: url, atomically: true, encoding: .utf8)
                store.feedback = AppFeedback(kind: .success, title: "已脱敏导出日志", message: "已自动隐藏设备序列号、局域网 IP 与令牌字段。")
            } catch {
                store.feedback = AppFeedback(kind: .error, title: "导出失败", message: error.localizedDescription)
            }
        }
    }

    private func runTerminal() async {
        guard let dev = store.device else { return }
        runningTerminal = true
        defer { runningTerminal = false }
        do {
            let out = try await store.adb.runScopedAdbCommand(device: dev, rawCommand: terminalCommand)
            terminalOutput = "$ adb -s \(dev.serial) shell \(terminalCommand)\n\(out)"
        } catch {
            terminalOutput = "错误：\(error.localizedDescription)"
        }
    }

    private func executeReboot(mode: String?) async {
        guard let dev = store.device else { return }
        store.busy = true
        defer { store.busy = false }
        do {
            let msg = try await store.adb.rebootDevice(device: dev, mode: mode)
            store.feedback = AppFeedback(kind: .success, title: "已发送重启指令", message: msg)
        } catch {
            store.feedback = AppFeedback(kind: .error, title: "重启失败", message: error.localizedDescription)
        }
    }

    private func statusIcon(_ status: DiagnosticItem.Status) -> String {
        switch status {
        case .ok: return "checkmark.circle.fill"
        case .warn: return "exclamationmark.triangle.fill"
        case .error: return "xmark.circle.fill"
        }
    }

    private func statusColor(_ status: DiagnosticItem.Status) -> Color {
        switch status {
        case .ok: return .green
        case .warn: return .orange
        case .error: return .red
        }
    }

    private func copyReport() {
        let header = "OmniQuest 小帮手 诊断报告 (macOS)\n----------------------------------------"
        let lines = store.diagnostics.map { "[\($0.status.rawValue)] \($0.title)：\($0.summary)\($0.detail.map { "\n       \($0)" } ?? "")" }
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(([header] + lines).joined(separator: "\n"), forType: .string)
        copied = true
        Task {
            try? await Task.sleep(nanoseconds: 1_800_000_000)
            copied = false
        }
    }
}
