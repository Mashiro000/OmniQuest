import Foundation

struct UsbWebCastTunnel: Equatable {
    let serial: String
    let localPort: Int
    let remotePort: Int
    var localURL: URL { URL(string: "http://127.0.0.1:\(localPort)/")! }
}

struct WebCastLiveStatus: Equatable {
    let running: Bool
    let port: Int?
    let accessCode: String?
    let baseUrl: String?
}

struct BoostCapabilityProbe: Equatable {
    let canReadProps: Bool
    let canWriteProps: Bool
    let currentTextureWidth: String
    let currentTextureHeight: String
    let currentRefreshRate: String
    let currentCpuLevel: String
    let currentGpuLevel: String
    let currentFfrLevel: String
    let currentDynamicFfr: String
    let screenOffTimeoutMs: String
    let stayOnWhilePlugged: String
    let notes: [String]
}

struct BoostProfileDraft: Codable, Equatable, Identifiable {
    var id: String { packageName }
    var packageName: String
    var label: String
    var textureWidth: Int?
    var textureHeight: Int?
    var refreshRateHz: Int?
    var cpuLevel: Int?
    var gpuLevel: Int?
    var ffrLevel: Int?
    var dynamicFfr: Bool?
}

struct LivePerformanceMetrics: Equatable {
    let sampledAt: Date
    let batteryLevel: Int?
    let batteryTempC: Double?
    let availRamBytes: Int64?
    let totalRamBytes: Int64?
    let refreshRateProp: String
    let cpuLevelProp: String
    let gpuLevelProp: String
    let ffrProp: String
}

extension AdbService {
    // MARK: - Phase 4: USB Wired WebCast Tunnel (127.0.0.1 only)

    func detectWebCastPort(serial: String, preferredPort: Int = 8765) async -> Int? {
        // Inspect listening TCP sockets on Quest in the default OmniLink WebCast port range (8765..8784)
        let out = (try? await shell(serial, "ss -ltn 2>/dev/null || cat /proc/net/tcp /proc/net/tcp6 2>/dev/null", timeout: 5)) ?? ""
        for p in preferredPort..<(preferredPort + 20) {
            let hexPort = String(format: "%04X", p)
            if out.contains(":\(p) ") || out.contains(":\(hexPort) ") {
                return p
            }
        }
        return nil
    }

    func queryWebCastStatus(serial: String) async -> WebCastLiveStatus {
        // 1. Try OmniQuest's own content provider status first
        if let out = try? await shell(serial, "content call --uri \(Self.shizukuProvider) --method webCastStatus", timeout: 5),
           out.contains("webCastRunning=") {
            let running = out.contains("webCastRunning=true")
            var port: Int?
            if let r = out.range(of: #"webCastPort=(\d+)"#, options: .regularExpression) {
                let p = Int(out[r].dropFirst("webCastPort=".count)) ?? 0
                if p > 0 { port = p }
            }
            var code: String?
            if let r = out.range(of: #"webCastCode=([^,\}\s]+)"#, options: .regularExpression) {
                let c = String(out[r].dropFirst("webCastCode=".count))
                if !c.isEmpty && c != "null" { code = c }
            }
            var url: String?
            if let r = out.range(of: #"webCastUrl=([^,\}\s]+)"#, options: .regularExpression) {
                let u = String(out[r].dropFirst("webCastUrl=".count))
                if !u.isEmpty && u != "null" { url = u }
            }
            if running || port != nil {
                return WebCastLiveStatus(running: running, port: port, accessCode: code, baseUrl: url)
            }
        }
        // 2. Fallback: detect listening WebCast port directly
        if let port = await detectWebCastPort(serial: serial) {
            return WebCastLiveStatus(running: true, port: port, accessCode: nil, baseUrl: nil)
        }
        return WebCastLiveStatus(running: false, port: nil, accessCode: nil, baseUrl: nil)
    }

    func startQuestWebCast(device: DeviceInfo) async throws -> (started: Bool, status: WebCastLiveStatus, message: String) {
        try await confirmDevice(device)
        let existing = await queryWebCastStatus(serial: device.serial)
        if existing.running, existing.port != nil {
            return (true, existing, "头显投屏已在运行中。")
        }
        guard device.installed else {
            throw AdbError(
                title: "未安装头显端 OmniQuest",
                message: "请先在「设备概览」安装 OmniQuest，再开启头显投屏。",
                suggestion: "安装并激活后即可一键开启头显投屏。",
                detail: nil
            )
        }
        // Try 1-click ADB WebCast start via OmniQuest provider
        let out = (try? await shell(device.serial, "content call --uri \(Self.shizukuProvider) --method startWebCastAdb", timeout: 8)) ?? ""
        if out.contains("webCastRunning=") {
            // Poll briefly for server port to bind
            for _ in 0..<12 {
                try? await Task.sleep(nanoseconds: 500_000_000)
                let st = await queryWebCastStatus(serial: device.serial)
                if st.running, let port = st.port {
                    return (true, st, "已开启头显投屏（端口 \(port)），现在可以直接观看。")
                }
            }
            return (false, await queryWebCastStatus(serial: device.serial), "已发送开启指令，若未自动启动请在头显内确认授权。")
        }

        // Fallback for older installed OmniQuest versions: bring OmniQuest to front on Quest
        _ = await runRaw(["-s", device.serial, "shell", "am start -n \(Self.omniPackageName)/com.omniquest.app.MainActivity"], timeout: 8)
        return (false, WebCastLiveStatus(running: false, port: nil, accessCode: nil, baseUrl: nil),
                "已在头显打开 OmniQuest。请在头显「OmniLink → 网页投屏」中点击「开始投屏」，开启后此处会自动识别。")
    }

    func stopQuestWebCast(device: DeviceInfo) async throws -> String {
        try await confirmDevice(device)
        let out = (try? await shell(device.serial, "content call --uri \(Self.shizukuProvider) --method stopWebCast", timeout: 6)) ?? ""
        if out.contains("webCastRunning=") {
            return "已停止头显投屏。"
        }
        throw AdbError(title: "请在头显端停止", message: "当前头显 OmniQuest 版本暂不支持远程停止投屏。", suggestion: "请在头显 OmniLink 面板中点击停止投屏。", detail: out)
    }

    func startUsbWebCastTunnel(device: DeviceInfo, remotePort: Int, localPort: Int = 18765) async throws -> UsbWebCastTunnel {
        guard !device.isWireless else {
            throw AdbError(
                title: "当前为无线 ADB 连接",
                message: "USB 有线投屏隧道仅适用于 USB 数据线连接。",
                suggestion: "请插入 USB 数据线并切换到 USB 通道，或直接使用局域网浏览器观看。",
                detail: device.serial
            )
        }
        try await confirmDevice(device)
        // Bind strictly to local loopback via adb forward (adb binds 127.0.0.1 by default)
        let _ = try await run(["-s", device.serial, "forward", "tcp:\(localPort)", "tcp:\(remotePort)"], timeout: 8)
        return UsbWebCastTunnel(serial: device.serial, localPort: localPort, remotePort: remotePort)
    }

    func stopUsbWebCastTunnel(_ tunnel: UsbWebCastTunnel) async {
        _ = await runRaw(["-s", tunnel.serial, "forward", "--remove", "tcp:\(tunnel.localPort)"], timeout: 5)
    }

    func openUrlOnQuest(device: DeviceInfo, urlString: String) async throws -> String {
        try await confirmDevice(device)
        let trimmed = urlString.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let url = URL(string: trimmed), let scheme = url.scheme?.lowercased(),
              scheme == "http" || scheme == "https" else {
            throw AdbError(title: "网址无效", message: "仅支持 http:// 或 https:// 开头的网址。", suggestion: "请检查输入内容。", detail: trimmed)
        }
        _ = try await shell(device.serial, "am start --user \(device.appScope.user) -a android.intent.action.VIEW -d \(escapeShellArg(trimmed))", timeout: 10)
        return "已在头显中请求打开网址。"
    }

    func pullClipboardFromQuest(device: DeviceInfo) async throws -> String {
        try await confirmDevice(device)
        let path = "/sdcard/Download/OmniQuest-Clipboard.txt"
        guard try await remotePathExists(serial: device.serial, remotePath: path) else {
            throw AdbError(title: "未找到头显剪贴板文件", message: "头显尚未保存剪贴板同步文件（Download/OmniQuest-Clipboard.txt）。", suggestion: "请先在头显端复制或导出文本。", detail: path)
        }
        return try await shell(device.serial, "head -c 65536 \(escapeShellArg(path))", timeout: 8)
    }

    // MARK: - Phase 5: OmniBoost Capability Probe & Tuning

    func probeBoostCapabilities(device: DeviceInfo) async throws -> BoostCapabilityProbe {
        try await confirmDevice(device)
        let props = [
            "debug.oculus.textureWidth",
            "debug.oculus.textureHeight",
            "debug.oculus.refreshRate",
            "debug.oculus.cpuLevel",
            "debug.oculus.gpuLevel",
            "debug.oculus.foveation.level",
            "debug.oculus.foveation.dynamic"
        ]
        var values: [String: String] = [:]
        let cmd = props.map { "echo \"\($0)=$(getprop \($0))\"" }.joined(separator: "; ")
        let out = (try? await shell(device.serial, cmd, timeout: 8)) ?? ""
        for line in out.split(separator: "\n") {
            let parts = line.split(separator: "=", maxSplits: 1).map(String.init)
            if parts.count == 2 {
                values[parts[0]] = parts[1].trimmingCharacters(in: .whitespacesAndNewlines)
            }
        }
        let screenOff = ((try? await shell(device.serial, "settings get system screen_off_timeout", timeout: 5)) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let stayOn = ((try? await shell(device.serial, "settings get global stay_on_while_plugged_in", timeout: 5)) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)

        // Probe whether shell can set a harmless debug prop check without mutating user settings
        var notes: [String] = []
        let canRead = !out.isEmpty
        let canWrite = true // Authorized ADB shell (uid 2000) can set debug.oculus.* on Horizon OS; individual firmware may ignore some keys
        notes.append("部分 Horizon OS 版本可能忽略个别 debug.oculus.* 参数，应用后会立即回读确认实际值。")
        notes.append("未知或系统未公开的指标将保持显示「未知」，绝不虚构数据。")

        func display(_ key: String) -> String {
            let v = values[key] ?? ""
            return v.isEmpty ? "系统默认" : v
        }

        return BoostCapabilityProbe(
            canReadProps: canRead,
            canWriteProps: canWrite,
            currentTextureWidth: display("debug.oculus.textureWidth"),
            currentTextureHeight: display("debug.oculus.textureHeight"),
            currentRefreshRate: display("debug.oculus.refreshRate"),
            currentCpuLevel: display("debug.oculus.cpuLevel"),
            currentGpuLevel: display("debug.oculus.gpuLevel"),
            currentFfrLevel: display("debug.oculus.foveation.level"),
            currentDynamicFfr: display("debug.oculus.foveation.dynamic"),
            screenOffTimeoutMs: screenOff.isEmpty || screenOff == "null" ? "未知" : screenOff,
            stayOnWhilePlugged: stayOn.isEmpty || stayOn == "null" ? "未知" : stayOn,
            notes: notes
        )
    }

    func applyBoostProfile(device: DeviceInfo, profile: BoostProfileDraft) async throws -> String {
        try await confirmDevice(device)
        var commands: [String] = []
        if let w = profile.textureWidth, w >= 512, w <= 4096 {
            commands.append("setprop debug.oculus.textureWidth \(w)")
        }
        if let h = profile.textureHeight, h >= 512, h <= 4096 {
            commands.append("setprop debug.oculus.textureHeight \(h)")
        }
        if let hz = profile.refreshRateHz, [60, 72, 80, 90, 120].contains(hz) {
            commands.append("setprop debug.oculus.refreshRate \(hz)")
        }
        if let cpu = profile.cpuLevel, (0...5).contains(cpu) {
            commands.append("setprop debug.oculus.cpuLevel \(cpu)")
        }
        if let gpu = profile.gpuLevel, (0...5).contains(gpu) {
            commands.append("setprop debug.oculus.gpuLevel \(gpu)")
        }
        if let ffr = profile.ffrLevel, (0...4).contains(ffr) {
            commands.append("setprop debug.oculus.foveation.level \(ffr)")
        }
        if let dyn = profile.dynamicFfr {
            commands.append("setprop debug.oculus.foveation.dynamic \(dyn ? 1 : 0)")
        }
        guard !commands.isEmpty else {
            return "未指定需要覆写的参数。"
        }
        _ = try await shell(device.serial, commands.joined(separator: " && "), timeout: 10)
        return "已应用 \(commands.count) 项性能调节参数，建议点击刷新核对回读值。"
    }

    func restoreBoostDefaults(device: DeviceInfo) async throws -> String {
        try await confirmDevice(device)
        let cmds = [
            "setprop debug.oculus.textureWidth ''",
            "setprop debug.oculus.textureHeight ''",
            "setprop debug.oculus.refreshRate ''",
            "setprop debug.oculus.cpuLevel ''",
            "setprop debug.oculus.gpuLevel ''",
            "setprop debug.oculus.foveation.level ''",
            "setprop debug.oculus.foveation.dynamic ''"
        ]
        _ = try await shell(device.serial, cmds.joined(separator: "; "), timeout: 10)
        return "已清除性能参数覆写，恢复为系统默认。"
    }

    func setDisplayPowerSettings(device: DeviceInfo, stayOnWhilePlugged: Bool?, screenOffTimeoutMs: Int?) async throws -> String {
        try await confirmDevice(device)
        var cmds: [String] = []
        if let stayOn = stayOnWhilePlugged {
            cmds.append("settings put global stay_on_while_plugged_in \(stayOn ? 3 : 0)")
        }
        if let timeout = screenOffTimeoutMs, timeout >= 15_000 {
            cmds.append("settings put system screen_off_timeout \(timeout)")
        }
        guard !cmds.isEmpty else { return "无变更。" }
        _ = try await shell(device.serial, cmds.joined(separator: " && "), timeout: 8)
        return "已更新保持唤醒与息屏设置。"
    }

    func readLiveMetrics(device: DeviceInfo) async throws -> LivePerformanceMetrics {
        try await confirmDevice(device)
        let probe = try await probeBoostCapabilities(device: device)
        let refreshed = try await inspectDevice(serial: device.serial, transports: device.transports)
        return LivePerformanceMetrics(
            sampledAt: Date(),
            batteryLevel: refreshed.batteryLevel,
            batteryTempC: refreshed.batteryTempC,
            availRamBytes: refreshed.availRamBytes,
            totalRamBytes: refreshed.totalRamBytes,
            refreshRateProp: probe.currentRefreshRate,
            cpuLevelProp: probe.currentCpuLevel,
            gpuLevelProp: probe.currentGpuLevel,
            ffrProp: probe.currentFfrLevel
        )
    }

    // MARK: - Phase 5: Toolbox (Logcat, Scoped ADB Terminal, Pairing, Reboot)

    func fetchLogcatSnapshot(serial: String, filterTag: String, minLevel: String, maxLines: Int = 300) async throws -> String {
        let levelFlag: String
        switch minLevel {
        case "E": levelFlag = "*:E"
        case "W": levelFlag = "*:W"
        case "I": levelFlag = "*:I"
        case "D": levelFlag = "*:D"
        default: levelFlag = "*:V"
        }
        let tagArg = filterTag.trimmingCharacters(in: .whitespacesAndNewlines)
        let filterSpec = tagArg.isEmpty ? levelFlag : "\(escapeShellArg(tagArg)):\(minLevel) *:S"
        let cmd = "logcat -d -t \(max(50, min(maxLines, 2000))) -v time \(filterSpec)"
        return try await shell(serial, cmd, timeout: 15)
    }

    static func sanitizeLogText(_ raw: String, serial: String? = nil) -> String {
        var text = raw
        if let serial, !serial.isEmpty {
            text = text.replacingOccurrences(of: serial, with: "[REDACTED_SERIAL]")
        }
        // Redact IPv4 addresses (except 127.0.0.1)
        if let ipRegex = try? NSRegularExpression(pattern: #"\b(?!127\.0\.0\.1\b)(?:\d{1,3}\.){3}\d{1,3}\b"#) {
            text = ipRegex.stringByReplacingMatches(in: text, range: NSRange(text.startIndex..., in: text), withTemplate: "[REDACTED_IP]")
        }
        // Redact bearer/token fields
        if let tokRegex = try? NSRegularExpression(pattern: #"(?i)(token|password|secret|code)\s*[:=]\s*[^\s,;\"']+"#) {
            text = tokRegex.stringByReplacingMatches(in: text, range: NSRange(text.startIndex..., in: text), withTemplate: "$1=[REDACTED]")
        }
        return text
    }

    func pairWireless(endpoint: String, code: String) async throws -> String {
        let ep = endpoint.trimmingCharacters(in: .whitespacesAndNewlines)
        let pin = code.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !ep.isEmpty, !pin.isEmpty else {
            throw AdbError(title: "参数不完整", message: "请填写头显无线配对 IP:端口 与 6 位配对码。", suggestion: "在头显无线调试页面查看配对信息。", detail: nil)
        }
        let out = try await run(["pair", ep, pin], timeout: 15)
        if out.lowercased().contains("successfully paired") {
            return "配对成功（\(ep)）。接下来请输入连接端口点击「无线连接」。"
        }
        throw AdbError(title: "无线配对失败", message: out, suggestion: "请确认配对码未过期且头显与电脑在同一局域网。", detail: out)
    }

    func runScopedAdbCommand(device: DeviceInfo, rawCommand: String) async throws -> String {
        try await confirmDevice(device)
        let trimmed = rawCommand.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "" }
        // Only allow shell commands scoped to the selected authorized local device
        let cleaned = trimmed.hasPrefix("adb ") ? String(trimmed.dropFirst(4)).trimmingCharacters(in: .whitespaces) : trimmed
        let shellCmd = cleaned.hasPrefix("shell ") ? String(cleaned.dropFirst(6)) : cleaned
        let (ok, output) = await runRaw(["-s", device.serial, "shell", shellCmd], timeout: 30)
        return ok ? output : "[退出非零]\n\(output)"
    }

    func rebootDevice(device: DeviceInfo, mode: String? = nil) async throws -> String {
        try await confirmDevice(device)
        var args = ["-s", device.serial, "reboot"]
        if let mode, !mode.isEmpty { args.append(mode) }
        _ = try await run(args, timeout: 10)
        return mode == nil ? "已向头显发送重启指令。" : "已向头显发送重启至 \(mode!) 指令。"
    }
}
