import CryptoKit
import Foundation

struct AdbError: LocalizedError {
    let title: String
    let message: String
    let suggestion: String
    let detail: String?

    var errorDescription: String? { message }

    static func translated(_ raw: String) -> AdbError {
        let lower = raw.lowercased()
        if lower.contains("unauthorized") {
            return AdbError(
                title: "电脑尚未授权",
                message: "请在头显内点击「允许 USB 调试」。",
                suggestion: "戴上头显，勾选「一律允许」并确认。",
                detail: raw
            )
        }
        if lower.contains("no devices") || lower.contains("device not found") {
            return AdbError(
                title: "未检测到 Quest",
                message: "请检查数据线或无线 ADB 连接。",
                suggestion: "确认已开启开发者模式并使用支持数据传输的线材。",
                detail: raw
            )
        }
        if lower.contains("install_failed_update_incompatible") || lower.contains("signatures do not match") {
            return AdbError(
                title: "签名不一致",
                message: "已保留头显原有应用及其数据，请使用相同签名的正式版。",
                suggestion: "不要混装调试版与正式版安装包。",
                detail: raw
            )
        }
        if lower.contains("install_failed_insufficient_storage") {
            return AdbError(
                title: "存储空间不足",
                message: "头显剩余空间不足以安装此 APK。",
                suggestion: "请先在「文件与媒体」或头显中清理部分文件后重试。",
                detail: raw
            )
        }
        if lower.contains("install_failed_version_downgrade") {
            return AdbError(
                title: "版本低于已安装版本",
                message: "为保护应用数据，已中止降级安装。",
                suggestion: "请选择更新的正式版或先手动卸载旧版。",
                detail: raw
            )
        }
        if lower.contains("install_failed_older_sdk") {
            return AdbError(
                title: "系统版本过低",
                message: "当前头显 Horizon OS 版本低于安装包要求。",
                suggestion: "请先在头显设置中更新系统。",
                detail: raw
            )
        }
        return AdbError(
            title: "操作未能完成",
            message: "执行 ADB 命令时出现异常。",
            suggestion: "请保持头显连接稳固，或在「工具与诊断」中重启 ADB 后重试。",
            detail: raw.isEmpty ? nil : raw
        )
    }
}

actor AdbService {
    static let omniPackageName = "com.mashiro.omniquest"
    static let shizukuProvider = "content://com.mashiro.omniquest.shizuku"
    static let minCompanionVersion = 4
    static let repoReleasesAPI = URL(string: "https://api.github.com/repos/Mashiro000/OmniQuest/releases?per_page=50")!
    static let releasePageBase = "https://github.com/Mashiro000/OmniQuest/releases"
    static let allowedDownloadPrefix = "https://github.com/Mashiro000/OmniQuest/releases/download/"

    private func resolveAdbURL() throws -> URL {
        let fm = FileManager.default
        var candidates: [URL] = []

        if let resURL = Bundle.main.resourceURL {
            candidates.append(resURL.appendingPathComponent("adb/adb"))
            candidates.append(resURL.appendingPathComponent("resources/adb/adb"))
            candidates.append(resURL.appendingPathComponent("adb"))
        }

        let execDir = URL(fileURLWithPath: CommandLine.arguments[0]).deletingLastPathComponent()
        candidates.append(execDir.appendingPathComponent("adb"))
        candidates.append(execDir.appendingPathComponent("../Resources/adb/adb").standardized)

        let cwd = URL(fileURLWithPath: fm.currentDirectoryPath)
        candidates.append(cwd.appendingPathComponent("resources/adb/adb"))
        candidates.append(cwd.appendingPathComponent("../resources/adb/adb").standardized)

        for url in candidates where fm.isExecutableFile(atPath: url.path) {
            return url
        }
        throw AdbError(
            title: "未找到内置 ADB",
            message: "应用包内缺少 ADB 组件，无法连接 Quest。",
            suggestion: "请重新完整解压或使用 build.sh 重新打包。",
            detail: nil
        )
    }

    func resolveVerifierData() throws -> Data {
        let fm = FileManager.default
        var candidates: [URL] = []
        if let resURL = Bundle.main.resourceURL {
            candidates.append(resURL.appendingPathComponent("QuestVerifier.dex"))
        }
        let execDir = URL(fileURLWithPath: CommandLine.arguments[0]).deletingLastPathComponent()
        candidates.append(execDir.appendingPathComponent("../Resources/QuestVerifier.dex").standardized)

        let cwd = URL(fileURLWithPath: fm.currentDirectoryPath)
        candidates.append(cwd.appendingPathComponent("verifier/QuestVerifier.dex"))
        candidates.append(cwd.appendingPathComponent("../verifier/QuestVerifier.dex").standardized)

        for url in candidates where fm.fileExists(atPath: url.path) {
            return try Data(contentsOf: url)
        }
        throw AdbError(
            title: "缺少安全校验组件",
            message: "未找到 QuestVerifier.dex，已停止安装与激活。",
            suggestion: "请确认应用包完整无损。",
            detail: nil
        )
    }

    func noticeText() -> String {
        let fm = FileManager.default
        var candidates: [URL] = []
        if let resURL = Bundle.main.resourceURL {
            candidates.append(resURL.appendingPathComponent("NOTICE.txt"))
        }
        let cwd = URL(fileURLWithPath: fm.currentDirectoryPath)
        candidates.append(cwd.appendingPathComponent("resources/NOTICE.txt"))
        candidates.append(cwd.appendingPathComponent("../resources/NOTICE.txt").standardized)

        for url in candidates where fm.fileExists(atPath: url.path) {
            if let text = try? String(contentsOf: url, encoding: .utf8) {
                return text
            }
        }
        return "本工具内置 Android SDK Platform-Tools (ADB)，其原始许可声明随分发包中的 NOTICE.txt 一并提供。"
    }

    func runRaw(_ args: [String], timeout: TimeInterval = 15) async -> (ok: Bool, output: String) {
        let adbURL: URL
        do {
            adbURL = try resolveAdbURL()
        } catch {
            return (false, error.localizedDescription)
        }

        return await withCheckedContinuation { continuation in
            let process = Process()
            process.executableURL = adbURL
            process.arguments = args
            process.currentDirectoryURL = adbURL.deletingLastPathComponent()

            let stdoutPipe = Pipe()
            let stderrPipe = Pipe()
            process.standardOutput = stdoutPipe
            process.standardError = stderrPipe
            process.standardInput = FileHandle.nullDevice

            final class ContinuationBox: @unchecked Sendable {
                private let lock = NSLock()
                private var finished = false
                private let continuation: CheckedContinuation<(ok: Bool, output: String), Never>

                init(_ continuation: CheckedContinuation<(ok: Bool, output: String), Never>) {
                    self.continuation = continuation
                }

                func finish(ok: Bool, output: String) {
                    lock.lock()
                    defer { lock.unlock() }
                    guard !finished else { return }
                    finished = true
                    continuation.resume(returning: (ok, output))
                }
            }

            let box = ContinuationBox(continuation)

            let timer = DispatchSource.makeTimerSource(queue: .global())
            timer.schedule(deadline: .now() + timeout)
            timer.setEventHandler {
                if process.isRunning {
                    process.terminate()
                }
                box.finish(ok: false, output: "命令超时（\(Int(timeout)) 秒）")
            }
            timer.resume()

            // Read both streams during execution. Waiting for termination first deadlocks on large catalogs.
            let streams = DispatchGroup()
            final class Buffer: @unchecked Sendable { var data = Data() }
            let stdout = Buffer(), stderr = Buffer()
            process.terminationHandler = { proc in
                streams.wait()
                timer.cancel()
                let outData = stdout.data
                let errData = stderr.data
                let out = String(data: outData, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                let err = String(data: errData, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                let combined: String
                if !err.isEmpty && !out.isEmpty {
                    combined = proc.terminationStatus == 0 ? out : "\(err)\n\(out)"
                } else {
                    combined = out.isEmpty ? err : out
                }
                box.finish(ok: proc.terminationStatus == 0, output: combined)
            }

            streams.enter()
            streams.enter()
            do {
                try process.run()
                for (pipe, buffer) in [(stdoutPipe, stdout), (stderrPipe, stderr)] {
                    DispatchQueue.global(qos: .utility).async {
                        buffer.data = pipe.fileHandleForReading.readDataToEndOfFile()
                        streams.leave()
                    }
                }
            } catch {
                streams.leave()
                streams.leave()
                timer.cancel()
                box.finish(ok: false, output: error.localizedDescription)
            }
        }
    }

    func run(_ args: [String], timeout: TimeInterval = 15) async throws -> String {
        let (ok, output) = await runRaw(args, timeout: timeout)
        if ok {
            return output
        }
        throw AdbError.translated(output)
    }

    func shell(_ serial: String, _ command: String, timeout: TimeInterval = 15) async throws -> String {
        try await run(["-s", serial, "shell", command], timeout: timeout)
    }

    func escapeShellArg(_ value: String) -> String {
        "'" + value.replacingOccurrences(of: "'", with: "'\"'\"'") + "'"
    }

    /// Streams `adb track-devices` so USB plug/unplug and authorization changes trigger immediate detection.
    nonisolated func startDeviceTracker(onChange: @escaping @Sendable () -> Void) -> Task<Void, Never> {
        Task.detached(priority: .utility) { [weak self] in
            while !Task.isCancelled {
                guard let self, let adbURL = try? await self.resolveAdbURL() else {
                    try? await Task.sleep(nanoseconds: 2_000_000_000)
                    continue
                }
                let process = Process()
                process.executableURL = adbURL
                process.arguments = ["track-devices"]
                process.currentDirectoryURL = adbURL.deletingLastPathComponent()
                let pipe = Pipe()
                process.standardOutput = pipe
                process.standardError = Pipe()
                let handle = pipe.fileHandleForReading
                handle.readabilityHandler = { fh in
                    let data = fh.availableData
                    if !data.isEmpty {
                        onChange()
                    }
                }
                do {
                    try process.run()
                    await withTaskCancellationHandler {
                        await withCheckedContinuation { (cont: CheckedContinuation<Void, Never>) in
                            process.terminationHandler = { _ in cont.resume() }
                        }
                    } onCancel: {
                        if process.isRunning { process.terminate() }
                    }
                } catch {}
                handle.readabilityHandler = nil
                if !Task.isCancelled {
                    try? await Task.sleep(nanoseconds: 1_500_000_000)
                }
            }
        }
    }

    func detectDevices() async throws -> [DeviceInfo] {
        let list = try await run(["devices"], timeout: 8)
        var ready: [String] = []
        var unauthorized = false
        for line in list.split(separator: "\n") {
            let parts = line.split(whereSeparator: { $0.isWhitespace })
            if parts.count >= 2 {
                let id = String(parts[0])
                let state = String(parts[1])
                if state == "device" {
                    ready.append(id)
                } else if state == "unauthorized" {
                    unauthorized = true
                }
            }
        }
        guard !ready.isEmpty else {
            if unauthorized {
                throw AdbError(
                    title: "电脑尚未授权",
                    message: "请在头显内允许这台 Mac 调试。",
                    suggestion: "戴上头显，在弹窗中勾选「一律允许」并点击允许。",
                    detail: nil
                )
            }
            throw AdbError(
                title: "未连接 Quest",
                message: "请用 USB 数据线连接头显，或先开启无线调试。",
                suggestion: "确认手机 Meta Horizon App 已开启头显开发者模式。",
                detail: nil
            )
        }

        // Group transports by hardware serial (USB + wireless deduplication)
        var byHardware: [String: (primary: String, transports: [DeviceTransport])] = [:]
        var nonQuestModels: [String] = []
        for serial in ready {
            let model = (try? await shell(serial, "getprop ro.product.model", timeout: 5)) ?? ""
            let manufacturer = (try? await shell(serial, "getprop ro.product.manufacturer", timeout: 5)) ?? ""
            let makerLower = manufacturer.lowercased()
            let modelLower = model.lowercased()
            if (makerLower != "oculus" && makerLower != "meta") || !modelLower.contains("quest") {
                nonQuestModels.append(model.isEmpty ? serial : model)
                continue
            }
            let hw = ((try? await shell(serial, "getprop ro.serialno", timeout: 5)) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let hwKey = hw.isEmpty ? serial : hw
            let transport = DeviceTransport(serial: serial, isWireless: serial.contains(":"))
            if var existing = byHardware[hwKey] {
                existing.transports.append(transport)
                // Prefer USB transport as primary when both USB and wireless are connected
                if !transport.isWireless && existing.primary.contains(":") {
                    existing.primary = serial
                }
                byHardware[hwKey] = existing
            } else {
                byHardware[hwKey] = (serial, [transport])
            }
        }

        guard !byHardware.isEmpty else {
            throw AdbError(
                title: "当前设备不是 Meta Quest",
                message: "检测到「\(nonQuestModels.joined(separator: ", "))」，为安全起见未执行操作。",
                suggestion: "请连接 Meta Quest 头显。",
                detail: nonQuestModels.joined(separator: ", ")
            )
        }

        var devices: [DeviceInfo] = []
        for (_, entry) in byHardware.sorted(by: { $0.key < $1.key }) {
            if let info = try? await inspectDevice(serial: entry.primary, transports: entry.transports) {
                devices.append(info)
            }
        }
        guard !devices.isEmpty else {
            throw AdbError(title: "设备信息读取失败", message: "无法获取已连接 Quest 的状态信息。", suggestion: "请重新插拔数据线或重启 ADB 服务。", detail: nil)
        }
        return devices
    }

    func inspectDevice(serial: String, transports: [DeviceTransport] = []) async throws -> DeviceInfo {
        let model = (try? await shell(serial, "getprop ro.product.model", timeout: 6)) ?? "Quest"
        let manufacturer = (try? await shell(serial, "getprop ro.product.manufacturer", timeout: 6)) ?? ""
        let modelLower = model.lowercased()
        let friendly = modelLower.hasPrefix("meta ") ? model : (modelLower.hasPrefix("quest") ? "Meta \(model)" : model)
        let androidVersion = (try? await shell(serial, "getprop ro.build.version.release", timeout: 5)) ?? ""
        let sdkInt = Int((try? await shell(serial, "getprop ro.build.version.sdk", timeout: 5)) ?? "")
        let cpuAbi = (try? await shell(serial, "getprop ro.product.cpu.abi", timeout: 4))?.trimmingCharacters(in: .whitespacesAndNewlines)

        var batteryLevel: Int?
        var batteryCharging = false
        var batteryTempC: Double?
        if let batt = try? await shell(serial, "dumpsys battery", timeout: 5) {
            for line in batt.split(separator: "\n") {
                let t = line.trimmingCharacters(in: .whitespaces)
                if t.hasPrefix("level:"), let v = Int(t.dropFirst(6).trimmingCharacters(in: .whitespaces)) {
                    batteryLevel = v
                } else if t.hasPrefix("status:") {
                    let s = t.dropFirst(7).trimmingCharacters(in: .whitespaces)
                    batteryCharging = (s == "2" || s == "5")
                } else if t.hasPrefix("temperature:"), let v = Double(t.dropFirst(12).trimmingCharacters(in: .whitespaces)) {
                    batteryTempC = v / 10.0
                }
            }
        }

        var uptimeText: String?
        if let rawUp = try? await shell(serial, "cat /proc/uptime", timeout: 4),
           let secs = Double(rawUp.split(whereSeparator: { $0.isWhitespace }).first ?? "") {
            let totalMins = Int(secs / 60)
            let hours = totalMins / 60
            let mins = totalMins % 60
            uptimeText = hours > 0 ? "\(hours) 小时 \(mins) 分钟" : "\(mins) 分钟"
        }

        var totalRam: Int64?
        var availRam: Int64?
        if let mem = try? await shell(serial, "grep -E 'MemTotal:|MemAvailable:' /proc/meminfo", timeout: 4) {
            for line in mem.split(separator: "\n") {
                let cols = line.split(whereSeparator: { $0.isWhitespace })
                if cols.count >= 2, let kb = Int64(cols[1]) {
                    if line.hasPrefix("MemTotal:") { totalRam = kb * 1024 }
                    if line.hasPrefix("MemAvailable:") { availRam = kb * 1024 }
                }
            }
        }

        var refreshHz: Double?
        if let hzOut = try? await shell(serial, "getprop debug.oculus.refreshRate", timeout: 4),
           let hz = Double(hzOut.trimmingCharacters(in: .whitespacesAndNewlines)), hz > 0 {
            refreshHz = hz
        }

        var storageTotal: Int64?
        var storageUsed: Int64?
        if let df = try? await shell(serial, "df -k /data | tail -n 1", timeout: 5) {
            let cols = df.split(whereSeparator: { $0.isWhitespace })
            if cols.count >= 4, let totalKB = Int64(cols[1]), let usedKB = Int64(cols[2]) {
                storageTotal = totalKB * 1024
                storageUsed = usedKB * 1024
            }
        }

        var wifiIp: String?
        if let route = try? await shell(serial, "ip route | grep wlan0 | head -n 1", timeout: 4) {
            let parts = route.split(whereSeparator: { $0.isWhitespace })
            if let srcIdx = parts.firstIndex(of: "src"), srcIdx + 1 < parts.count {
                wifiIp = String(parts[srcIdx + 1])
            }
        }
        var wifiSsid: String?
        if let ssidOut = try? await shell(serial, "dumpsys wifi | grep -m1 'mWifiInfo SSID:'", timeout: 4),
           let range = ssidOut.range(of: #"SSID:\s*\"?([^\",]+)"#, options: .regularExpression) {
            let token = String(ssidOut[range]).replacingOccurrences(of: "SSID:", with: "").replacingOccurrences(of: "\"", with: "").trimmingCharacters(in: .whitespaces)
            if !token.isEmpty && token != "<unknown ssid>" { wifiSsid = token }
        }

        let pkgListOut = (try? await shell(serial, "pm list packages -3", timeout: 6)) ?? ""
        let userPackages = pkgListOut.split(separator: "\n").filter { $0.hasPrefix("package:") }
        let installedAppCount = userPackages.count

        let targetLine = "package:\(Self.omniPackageName)"
        let installed = userPackages.contains { $0.trimmingCharacters(in: .whitespaces) == targetLine }

        var installedVersion: String?
        var installedVersionCode: Int?
        var serviceActive: Bool?

        if installed {
            if let dump = try? await shell(serial, "dumpsys package \(Self.omniPackageName) | grep -E 'versionName=|versionCode=' | head -n 4", timeout: 6) {
                if let range = dump.range(of: #"versionName=([^\s]+)"#, options: .regularExpression) {
                    installedVersion = String(dump[range].dropFirst("versionName=".count))
                }
                if let range = dump.range(of: #"versionCode=(\d+)"#, options: .regularExpression) {
                    installedVersionCode = Int(dump[range].dropFirst("versionCode=".count))
                }
            }
            if let uid = try? await queryCompanionUid(serial) {
                serviceActive = (uid == 2000)
            }
        }

        let resolvedTransports = transports.isEmpty ? [DeviceTransport(serial: serial, isWireless: serial.contains(":"))] : transports

        return DeviceInfo(
            serial: serial,
            appScope: try await appScope(serial),
            model: model,
            friendlyModel: friendly,
            manufacturer: manufacturer,
            androidVersion: androidVersion,
            sdkInt: sdkInt,
            batteryLevel: batteryLevel,
            batteryCharging: batteryCharging,
            batteryTempC: batteryTempC,
            uptimeText: uptimeText,
            cpuAbi: cpuAbi?.isEmpty == true ? nil : cpuAbi,
            totalRamBytes: totalRam,
            availRamBytes: availRam,
            refreshRateHz: refreshHz,
            storageTotalBytes: storageTotal,
            storageUsedBytes: storageUsed,
            wifiIp: wifiIp,
            wifiSsid: wifiSsid,
            isWireless: serial.contains(":"),
            installed: installed,
            installedVersion: installedVersion,
            installedVersionCode: installedVersionCode,
            serviceActive: serviceActive,
            installedAppCount: installedAppCount,
            transports: resolvedTransports
        )
    }

    func detectDevice() async throws -> DeviceInfo {
        let all = try await detectDevices()
        return all[0]
    }

    private func queryCompanionUid(_ serial: String) async throws -> Int {
        let out = try await shell(serial, "content call --uri \(Self.shizukuProvider) --method companionStatus", timeout: 5)
        guard let marker = out.range(of: "omniquestShellUid=") else {
            throw AdbError(title: "服务状态不可用", message: "未收到正式版激活接口响应。", suggestion: "请确认已安装 OmniQuest 正式版。", detail: out)
        }
        let tail = out[marker.upperBound...]
        let numText = tail.prefix(while: { $0.isNumber || $0 == "-" })
        guard let uid = Int(numText) else {
            throw AdbError(title: "服务状态不可用", message: "无法解析激活状态。", suggestion: "请重试。", detail: out)
        }
        return uid
    }

    private struct VerifiedApk {
        let version: Int
        let base: String
        let lib: String
    }

    private func isSafeDevicePath(_ path: String) -> Bool {
        guard !path.contains("..") else { return false }
        let allowed = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "/._~+=-"))
        return path.unicodeScalars.allSatisfy { allowed.contains($0) && $0.isASCII }
    }

    private func verifyApk(serial: String, remoteApkPath: String?) async throws -> VerifiedApk {
        let dexData = try resolveVerifierData()
        let name = "oq-\(UUID().uuidString).dex"
        let localURL = FileManager.default.temporaryDirectory.appendingPathComponent(name)
        let remoteDex = "/data/local/tmp/\(name)"
        try dexData.write(to: localURL)

        defer {
            try? FileManager.default.removeItem(at: localURL)
        }

        do {
            _ = try await run(["-s", serial, "push", localURL.path, remoteDex], timeout: 20)
            let arg = remoteApkPath.map { " \($0)" } ?? ""
            let cmd = "CLASSPATH=\(remoteDex) app_process /system/bin QuestVerifier none\(arg)"
            let (ok, reply) = await runRaw(["-s", serial, "shell", cmd], timeout: 25)
            _ = await runRaw(["-s", serial, "shell", "rm -f \(remoteDex)"], timeout: 6)

            if !ok {
                if reply.contains("SIGNATURE_CONFLICT") || reply.contains("INSTALLED_SIGNER") {
                    throw AdbError(title: "签名不一致", message: "已保留原有应用及其数据，请使用相同签名的正式版。", suggestion: "不要混装调试版与正式版。", detail: reply)
                }
                if reply.contains("VERSION_DOWNGRADE") {
                    throw AdbError(title: "版本过低", message: "保留头显上已安装的新版本。", suggestion: "请选择更高版本。", detail: reply)
                }
                throw AdbError(title: "无法验证正式版身份", message: "包名或签名不匹配、版本过低，或头显无法完成校验。", suggestion: "请选择本项目签名的 OmniQuest 正式版。", detail: reply)
            }

            func value(_ prefix: String) -> String {
                for line in reply.split(separator: "\n") where line.hasPrefix(prefix) {
                    return String(line.dropFirst(prefix.count))
                }
                return ""
            }

            guard let ver = Int(value("OQ_VERIFIED ")) else {
                throw AdbError(title: "无法验证正式版身份", message: "校验输出异常。", suggestion: "请重试。", detail: reply)
            }
            let base = value("OQ_BASE ")
            let lib = value("OQ_LIB ")
            if remoteApkPath == nil {
                guard base.hasSuffix("/base.apk"),
                      base.hasPrefix("/data/app/"),
                      base.contains("/\(Self.omniPackageName)-"),
                      isSafeDevicePath(base) else {
                    throw AdbError(title: "无法验证正式版路径", message: "已安装路径不符合安全要求。", suggestion: "请重新安装正式版。", detail: base)
                }
                let dir = String(base.dropLast("/base.apk".count))
                guard lib == "\(dir)/lib/arm64" else {
                    throw AdbError(title: "无法验证正式版组件路径", message: "原生库目录校验未通过。", suggestion: "请重新安装正式版。", detail: lib)
                }
            }
            return VerifiedApk(version: ver, base: base, lib: lib)
        } catch {
            _ = await runRaw(["-s", serial, "shell", "rm -f \(remoteDex)"], timeout: 6)
            throw error
        }
    }

    func activate(serial: String) async throws -> String {
        let verified = try await verifyApk(serial: serial, remoteApkPath: nil)
        let uid = (try? await queryCompanionUid(serial)) ?? -1
        if uid != 2000 && uid != -1 {
            throw AdbError(title: "已有其他服务", message: "请先在头显内关闭当前 Root 服务。", suggestion: "关闭后重试激活。", detail: "uid=\(uid)")
        }
        for permission in ["DUMP", "WRITE_SECURE_SETTINGS"] {
            _ = try? await shell(serial, "pm grant \(Self.omniPackageName) android.permission.\(permission)")
        }
        if uid != 2000 {
            // Stop any stale embedded Shizuku process so the fresh instance always calls sendEmbeddedBinder into the current OmniQuest process.
            _ = try? await shell(serial, "pkill -f omniquest_shizuku 2>/dev/null || true", timeout: 5)
            let cmd = "trap '' HUP; CLASSPATH='\(verified.base)' /system/bin/nohup /system/bin/app_process -Domniquest.manager.package=\(Self.omniPackageName) -Domniquest.desktop=true -Dshizuku.library.path='\(verified.lib)' /system/bin --nice-name=omniquest_shizuku rikka.shizuku.server.ShizukuService >/dev/null 2>&1 </dev/null & sleep 0.4"
            _ = try await shell(serial, cmd)
        }
        for _ in 0..<18 {
            if (try? await queryCompanionUid(serial)) == 2000 {
                let launch = await runRaw(["-s", serial, "shell", "am start -n \(Self.omniPackageName)/com.omniquest.app.MainActivity"], timeout: 10)
                return (launch.ok && !launch.output.contains("Error"))
                    ? "已授予权限并激活内置 Shizuku 服务，可拔线使用。"
                    : "权限与服务已激活，请在头显内打开 OmniQuest。"
            }
            try await Task.sleep(nanoseconds: 400_000_000)
        }
        // Fallback: verify Shizuku server process is running even if provider doesn't expose companionStatus
        let ps = (try? await shell(serial, "ps -A 2>/dev/null | grep omniquest_shizuku || true", timeout: 5)) ?? ""
        if ps.contains("omniquest_shizuku") {
            _ = await runRaw(["-s", serial, "shell", "am start -n \(Self.omniPackageName)/com.omniquest.app.MainActivity"], timeout: 10)
            return "已授予权限并启动内置 Shizuku 服务，请在头显内查看。"
        }
        throw AdbError(title: "服务启动超时", message: "未能确认已获得 Shell 服务。", suggestion: "保持 USB 连接，可直接点击重试激活。", detail: nil)
    }

    func installLocalApk(serial: String, apkURL: URL, activateAfter: Bool) async throws -> String {
        let staged = "/data/local/tmp/oq-\(UUID().uuidString).apk"
        do {
            _ = try await run(["-s", serial, "push", apkURL.path, staged], timeout: 180)
            _ = try await verifyApk(serial: serial, remoteApkPath: staged)
            let installOut = try await run(["-s", serial, "shell", "pm", "install", "-r", staged], timeout: 180)
            _ = await runRaw(["-s", serial, "shell", "rm -f \(staged)"], timeout: 6)
            guard installOut.contains("Success") else {
                throw AdbError.translated(installOut)
            }
            if activateAfter {
                let actMsg = try await activate(serial: serial)
                return "安装成功。\(actMsg)"
            }
            return "已安装 OmniQuest 正式版。"
        } catch {
            _ = await runRaw(["-s", serial, "shell", "rm -f \(staged)"], timeout: 6)
            throw error
        }
    }

    func installRelease(serial: String, release: ReleaseInfo, activateAfter: Bool, onProgress: @escaping @Sendable (String, Double?) -> Void) async throws -> String {
        guard release.isInstallable, let downloadURL = release.downloadURL else {
            throw AdbError(title: "所选版本不可用", message: release.blockedReason ?? "缺少校验信息。", suggestion: "请选择其他有效正式版。", detail: nil)
        }
        onProgress("正在连接下载服务器…", 0)
        var req = URLRequest(url: downloadURL)
        req.setValue("OmniQuest-Companion/2.1", forHTTPHeaderField: "User-Agent")
        req.timeoutInterval = 300

        let (bytes, response) = try await URLSession.shared.bytes(for: req)
        if let http = response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
            throw AdbError(title: "下载失败", message: "服务器返回状态码 \(http.statusCode)。", suggestion: "请检查网络连接后重试，或使用本地 APK 安装。", detail: nil)
        }

        let expectedTotal = release.sizeBytes > 0 ? release.sizeBytes : response.expectedContentLength
        let localApk = FileManager.default.temporaryDirectory.appendingPathComponent("OmniQuest-\(UUID().uuidString).apk")
        FileManager.default.createFile(atPath: localApk.path, contents: nil)
        defer { try? FileManager.default.removeItem(at: localApk) }

        let handle = try FileHandle(forWritingTo: localApk)
        var hasher = SHA256()
        var downloaded: Int64 = 0
        var lastPct = -1
        var buffer = Data()
        buffer.reserveCapacity(65_536)

        for try await byte in bytes {
            buffer.append(byte)
            if buffer.count >= 65_536 {
                hasher.update(data: buffer)
                try handle.write(contentsOf: buffer)
                downloaded += Int64(buffer.count)
                buffer.removeAll(keepingCapacity: true)

                if expectedTotal > 0 {
                    let frac = min(1.0, Double(downloaded) / Double(expectedTotal))
                    let pct = Int(frac * 100)
                    if pct != lastPct {
                        lastPct = pct
                        let doneMB = Double(downloaded) / 1_000_000
                        let totalMB = Double(expectedTotal) / 1_000_000
                        onProgress(String(format: "正在下载 %@（%.1f / %.1f MB）", release.tagName, doneMB, totalMB), frac)
                    }
                }
            }
        }
        if !buffer.isEmpty {
            hasher.update(data: buffer)
            try handle.write(contentsOf: buffer)
            downloaded += Int64(buffer.count)
            buffer.removeAll()
        }
        try handle.close()

        onProgress("正在核对安装包完整性（SHA-256）…", 1.0)
        let digest = hasher.finalize().map { String(format: "%02x", $0) }.joined()
        if (expectedTotal > 0 && downloaded != expectedTotal) || digest.lowercased() != release.sha256.lowercased() {
            throw AdbError(
                title: "安装包校验失败",
                message: "下载文件的大小或 SHA-256 与官方发布记录不一致，已中止安装。",
                suggestion: "请检查网络后重新下载。",
                detail: digest
            )
        }

        onProgress("正在安装 \(release.tagName) 到头显，请保持连接…", nil)
        return try await installLocalApk(serial: serial, apkURL: localApk, activateAfter: activateAfter)
    }

    private static func parseSemVer(_ tag: String) -> (Int, Int, Int)? {
        let clean = tag.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "^[vV]", with: "", options: .regularExpression)
        let parts = clean.split(separator: ".")
        guard (parts.count == 2 || parts.count == 3),
              let major = Int(parts[0]),
              let minor = Int(parts[1]) else { return nil }
        let patch = parts.count == 3 ? (Int(parts[2]) ?? -1) : 0
        guard patch >= 0 else { return nil }
        return (major, minor, patch)
    }

    private static func isAtLeast112(_ ver: (Int, Int, Int)) -> Bool {
        if ver.0 != 1 { return ver.0 > 1 }
        if ver.1 != 1 { return ver.1 > 1 }
        return ver.2 >= 2
    }

    func fetchReleases() async throws -> [ReleaseInfo] {
        if let apiList = try? await fetchReleasesFromAPI(), !apiList.isEmpty {
            return apiList
        }
        return try await fetchReleasesFromHTML()
    }

    private func fetchReleasesFromAPI() async throws -> [ReleaseInfo] {
        var req = URLRequest(url: Self.repoReleasesAPI)
        req.cachePolicy = .reloadIgnoringLocalCacheData
        req.setValue("OmniQuest-Companion/2.1", forHTTPHeaderField: "User-Agent")
        req.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
        req.timeoutInterval = 8
        let (data, response) = try await URLSession.shared.data(for: req)
        if let http = response as? HTTPURLResponse, http.statusCode != 200 {
            throw AdbError(title: "无法读取正式版列表", message: "GitHub 接口返回状态 \(http.statusCode)。", suggestion: "正在尝试发布页回退。", detail: nil)
        }
        struct RawAsset: Decodable {
            let name: String
            let browser_download_url: String
            let size: Int64
            let digest: String?
        }
        struct RawRelease: Decodable {
            let tag_name: String
            let name: String?
            let prerelease: Bool
            let draft: Bool
            let assets: [RawAsset]
        }
        let decoded = try JSONDecoder().decode([RawRelease].self, from: data)
        return Self.normalizeReleases(decoded.compactMap { rel -> (ver: (Int, Int, Int), info: ReleaseInfo)? in
            guard !rel.draft, !rel.prerelease, let ver = Self.parseSemVer(rel.tag_name) else { return nil }
            if !Self.isAtLeast112(ver) {
                return (ver, ReleaseInfo(
                    tagName: rel.tag_name,
                    releaseName: rel.name ?? rel.tag_name,
                    assetName: "",
                    downloadURL: nil,
                    sha256: "",
                    sizeBytes: 0,
                    blockedReason: "存在已知问题，禁止安装"
                ))
            }
            let candidates = rel.assets.filter { asset in
                let lower = asset.name.lowercased()
                return lower.hasPrefix("omniquest")
                    && lower.hasSuffix(".apk")
                    && !lower.contains("debug")
                    && !lower.contains("omnispace")
                    && !lower.contains("test")
                    && asset.browser_download_url.hasPrefix(Self.allowedDownloadPrefix)
            }
            guard candidates.count == 1,
                  let apk = candidates.first,
                  let url = URL(string: apk.browser_download_url) else {
                return (ver, ReleaseInfo(
                    tagName: rel.tag_name,
                    releaseName: rel.name ?? rel.tag_name,
                    assetName: "",
                    downloadURL: nil,
                    sha256: "",
                    sizeBytes: 0,
                    blockedReason: "安装包或校验信息不可用"
                ))
            }
            let rawDigest = (apk.digest ?? "").replacingOccurrences(of: "sha256:", with: "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            let validHex = rawDigest.count == 64 && rawDigest.allSatisfy { $0.isHexDigit }
            return (ver, ReleaseInfo(
                tagName: rel.tag_name,
                releaseName: rel.name ?? rel.tag_name,
                assetName: apk.name,
                downloadURL: validHex ? url : nil,
                sha256: validHex ? rawDigest : "",
                sizeBytes: apk.size,
                blockedReason: validHex ? nil : "缺少校验值"
            ))
        })
    }

    private func fetchReleasesFromHTML() async throws -> [ReleaseInfo] {
        guard let pageURL = URL(string: Self.releasePageBase) else { return [] }
        var req = URLRequest(url: pageURL)
        req.cachePolicy = .reloadIgnoringLocalCacheData
        req.setValue("OmniQuest-Companion/2.1", forHTTPHeaderField: "User-Agent")
        req.timeoutInterval = 12
        let (data, _) = try await URLSession.shared.data(for: req)
        let html = String(data: data, encoding: .utf8) ?? ""

        let parts = html.components(separatedBy: "data-release-anchor=\"release-")
        var tags: [String] = []
        for sectionRaw in parts.dropFirst() {
            guard let section = sectionRaw.components(separatedBy: "</section>").first,
                  let quoteIdx = section.firstIndex(of: "\"") else { continue }
            let tag = String(section[..<quoteIdx])
            guard Self.parseSemVer(tag) != nil else { continue }
            if section.contains(">Pre-release<") || section.contains(">Prerelease<") { continue }
            if !section.contains("src=\"\(Self.releasePageBase)/expanded_assets/\(tag)\"") { continue }
            tags.append(tag)
        }

        guard !tags.isEmpty else {
            throw AdbError(title: "无法读取正式版列表", message: "GitHub 接口与发布页均未返回可识别的版本。", suggestion: "请检查网络后刷新重试，或使用本地 APK 安装。", detail: nil)
        }

        var collected: [(ver: (Int, Int, Int), info: ReleaseInfo)] = []
        for tag in tags {
            guard let ver = Self.parseSemVer(tag) else { continue }
            if !Self.isAtLeast112(ver) {
                collected.append((ver, ReleaseInfo(
                    tagName: tag,
                    releaseName: tag,
                    assetName: "",
                    downloadURL: nil,
                    sha256: "",
                    sizeBytes: 0,
                    blockedReason: "存在已知问题，禁止安装"
                )))
                continue
            }
            guard let assetsURL = URL(string: "\(Self.releasePageBase)/expanded_assets/\(tag)") else { continue }
            var assetReq = URLRequest(url: assetsURL)
            assetReq.cachePolicy = .reloadIgnoringLocalCacheData
            assetReq.setValue("OmniQuest-Companion/2.1", forHTTPHeaderField: "User-Agent")
            assetReq.timeoutInterval = 10
            guard let (assetData, _) = try? await URLSession.shared.data(for: assetReq),
                  let assetHTML = String(data: assetData, encoding: .utf8) else { continue }

            let prefix = "\(Self.allowedDownloadPrefix)\(tag)/"
            var matched: [(name: String, url: URL, sha: String)] = []
            for rowRaw in assetHTML.components(separatedBy: "<li ").dropFirst() {
                guard let row = rowRaw.components(separatedBy: "</li>").first,
                      let hrefRange = row.range(of: "href=\"") else { continue }
                let afterHref = row[hrefRange.upperBound...]
                guard let endQuote = afterHref.firstIndex(of: "\"") else { continue }
                let path = String(afterHref[..<endQuote])
                let fullURL = "https://github.com\(path)"
                guard fullURL.hasPrefix(prefix) else { continue }
                let name = String(fullURL.dropFirst(prefix.count))
                let lower = name.lowercased()
                guard !name.contains("/"),
                      lower.hasPrefix("omniquest"),
                      lower.hasSuffix(".apk"),
                      !lower.contains("debug"),
                      !lower.contains("omnispace"),
                      !lower.contains("test"),
                      let url = URL(string: fullURL) else { continue }
                var sha = ""
                if let shaRange = row.range(of: #"value="sha256:[a-f0-9]{64}""#, options: .regularExpression) {
                    let token = String(row[shaRange])
                    sha = token.replacingOccurrences(of: "value=\"sha256:", with: "").replacingOccurrences(of: "\"", with: "")
                }
                matched.append((name, url, sha))
            }
            if matched.count == 1, matched[0].sha.count == 64 {
                collected.append((ver, ReleaseInfo(
                    tagName: tag,
                    releaseName: tag,
                    assetName: matched[0].name,
                    downloadURL: matched[0].url,
                    sha256: matched[0].sha,
                    sizeBytes: 0,
                    blockedReason: nil
                )))
            } else {
                collected.append((ver, ReleaseInfo(
                    tagName: tag,
                    releaseName: tag,
                    assetName: "",
                    downloadURL: nil,
                    sha256: "",
                    sizeBytes: 0,
                    blockedReason: "安装包或校验信息不可用"
                )))
            }
        }
        return Self.normalizeReleases(collected)
    }

    private static func normalizeReleases(_ items: [(ver: (Int, Int, Int), info: ReleaseInfo)]) -> [ReleaseInfo] {
        var seen = Set<String>()
        let sorted = items.sorted { lhs, rhs in
            if lhs.ver.0 != rhs.ver.0 { return lhs.ver.0 > rhs.ver.0 }
            if lhs.ver.1 != rhs.ver.1 { return lhs.ver.1 > rhs.ver.1 }
            return lhs.ver.2 > rhs.ver.2
        }
        var result: [ReleaseInfo] = []
        for entry in sorted {
            let key = "\(entry.ver.0).\(entry.ver.1).\(entry.ver.2)"
            if seen.insert(key).inserted {
                result.append(entry.info)
            }
        }
        return result
    }

    func forceStop(serial: String, packageName: String = omniPackageName) async throws -> String {
        _ = try await shell(serial, "am force-stop \(escapeShellArg(packageName))")
        return "已强制停止 \(packageName)，应用数据已保留。"
    }

    func pauseKeyMappings(serial: String) async throws -> String {
        let out = try await shell(serial, "content call --uri \(Self.shizukuProvider) --method pauseKeyMappings")
        guard out.contains("omniquestMappingsPaused=true") else {
            throw AdbError(title: "未确认关闭按键映射", message: "头显未返回暂停确认。", suggestion: "请确认已安装最新正式版。", detail: out)
        }
        return "已关闭全部按键映射，规则已保留。"
    }

    func listFiles(serial: String, path: String) async throws -> [RemoteFileItem] {
        let cleanBase = path.hasSuffix("/") && path.count > 1 ? String(path.dropLast()) : path
        // Always append trailing slash so Android symlinks like /sdcard -> /storage/self/primary list their contents.
        let listTarget = cleanBase.hasSuffix("/") ? cleanBase : "\(cleanBase)/"
        let safePath = escapeShellArg(listTarget)
        let (ok, out) = await runRaw(["-s", serial, "shell", "ls -la \(safePath)"], timeout: 12)
        if !ok {
            if out.lowercased().contains("no such file") { return [] }
            throw AdbError.translated(out)
        }
        var items: [RemoteFileItem] = []
        for rawLine in out.split(separator: "\n") {
            let line = String(rawLine).trimmingCharacters(in: .whitespaces)
            if line.isEmpty || line.hasPrefix("total ") { continue }
            let cols = line.split(whereSeparator: { $0.isWhitespace })
            guard cols.count >= 8 else { continue }
            let perms = String(cols[0])
            guard !perms.isEmpty else { continue }
            let isDir = perms.hasPrefix("d")
            let size = Int64(cols[4]) ?? 0
            let dateText = "\(cols[5]) \(cols[6])"
            var cursor = line.startIndex
            for _ in 0..<7 {
                while cursor < line.endIndex && !line[cursor].isWhitespace { cursor = line.index(after: cursor) }
                while cursor < line.endIndex && line[cursor].isWhitespace { cursor = line.index(after: cursor) }
            }
            let name = String(line[cursor...]).trimmingCharacters(in: .whitespaces)
            if name == "." || name == ".." || name.isEmpty { continue }
            items.append(RemoteFileItem(name: name, path: "\(cleanBase)/\(name)", isDirectory: isDir, sizeBytes: size, modifiedText: dateText))
        }
        return items.sorted {
            if $0.isDirectory != $1.isDirectory { return $0.isDirectory }
            return $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending
        }
    }

    func pushFile(serial: String, localURL: URL, remoteDir: String) async throws -> String {
        let cleanBase = remoteDir.hasSuffix("/") ? String(remoteDir.dropLast()) : remoteDir
        let remotePath = "\(cleanBase)/\(localURL.lastPathComponent)"
        _ = try await run(["-s", serial, "push", localURL.path, remotePath], timeout: 180)
        return "已传输「\(localURL.lastPathComponent)」到头显。"
    }

    func pullFile(serial: String, remotePath: String, destination: URL) async throws -> String {
        _ = try await run(["-s", serial, "pull", remotePath, destination.path], timeout: 180)
        return "已导出到 \(destination.lastPathComponent)。"
    }

    func makeDirectory(serial: String, remotePath: String) async throws {
        _ = try await shell(serial, "mkdir -p \(escapeShellArg(remotePath))")
    }

    func deletePath(serial: String, remotePath: String) async throws {
        _ = try await shell(serial, "rm -rf \(escapeShellArg(remotePath))")
    }

    func restartAdb() async -> String {
        _ = await runRaw(["kill-server"], timeout: 6)
        let (ok, out) = await runRaw(["start-server"], timeout: 10)
        return ok ? "已重启 ADB 服务。" : "重启 ADB 失败：\(out)"
    }

    func connectWireless(endpoint: String) async throws -> String {
        let trimmed = endpoint.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            throw AdbError(title: "地址为空", message: "请输入头显 IP:端口。", suggestion: "例如 192.168.1.25:5555。", detail: nil)
        }
        let target = trimmed.contains(":") ? trimmed : "\(trimmed):5555"
        let out = try await run(["connect", target], timeout: 12)
        if out.lowercased().contains("connected to") || out.lowercased().contains("already connected") {
            return "已无线连接到 \(target)。"
        }
        throw AdbError(title: "无线连接失败", message: out, suggestion: "请确认头显与电脑在同一局域网且已开启无线调试。", detail: out)
    }

    func pushClipboardText(serial: String, text: String) async throws -> String {
        let escaped = escapeShellArg(text)
        _ = try await shell(serial, "am broadcast -a clipper.set -e text \(escaped) >/dev/null 2>&1 || true", timeout: 5)
        let tmpRemote = "/sdcard/Download/OmniQuest-Clipboard.txt"
        let tmpLocal = FileManager.default.temporaryDirectory.appendingPathComponent("oq-clip-\(UUID().uuidString).txt")
        try text.write(to: tmpLocal, atomically: true, encoding: .utf8)
        defer { try? FileManager.default.removeItem(at: tmpLocal) }
        _ = try await run(["-s", serial, "push", tmpLocal.path, tmpRemote], timeout: 15)
        return "已将剪贴板内容同步到头显 Download/OmniQuest-Clipboard.txt。"
    }

    func runDiagnostics(device: DeviceInfo?) async -> [DiagnosticItem] {
        var items: [DiagnosticItem] = []

        let adbURL = try? resolveAdbURL()
        let adbCheck = await runRaw(["version"], timeout: 5)
        let firstLine = adbCheck.output.split(separator: "\n").first.map(String.init) ?? "已就绪"
        items.append(DiagnosticItem(
            id: "adb",
            title: "内置 ADB 引擎",
            status: adbCheck.ok ? .ok : .error,
            summary: adbCheck.ok ? "正常（\(firstLine)）" : "不可用",
            detail: adbURL?.path
        ))

        let devList = await runRaw(["devices", "-l"], timeout: 6)
        let deviceLines = devList.output.split(separator: "\n").dropFirst().map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }

        if !devList.ok {
            items.append(DiagnosticItem(
                id: "usb",
                title: "设备连接识别",
                status: .error,
                summary: "ADB 服务未能列出设备",
                detail: devList.output
            ))
        } else if deviceLines.isEmpty {
            items.append(DiagnosticItem(
                id: "usb",
                title: "设备连接识别",
                status: .warn,
                summary: "未检测到已连接设备",
                detail: "请检查数据线是否支持数据传输，并确认已开启头显开发者模式。"
            ))
        } else if deviceLines.contains(where: { $0.contains("unauthorized") }) {
            items.append(DiagnosticItem(
                id: "usb",
                title: "设备连接识别",
                status: .warn,
                summary: "已发现头显，等待头显内允许 USB 调试",
                detail: "请戴上头显，勾选「一律允许」并点击「允许」。"
            ))
        } else if deviceLines.contains(where: { $0.contains("offline") }) {
            items.append(DiagnosticItem(
                id: "usb",
                title: "设备连接识别",
                status: .warn,
                summary: "设备处于离线状态",
                detail: "请重新插拔数据线或点击「重启 ADB 服务」。"
            ))
        } else if deviceLines.count > 1 {
            items.append(DiagnosticItem(
                id: "usb",
                title: "设备连接识别",
                status: .warn,
                summary: "检测到 \(deviceLines.count) 台设备（请仅保留一台 Quest）",
                detail: deviceLines.joined(separator: "\n")
            ))
        } else {
            items.append(DiagnosticItem(
                id: "usb",
                title: "设备连接识别",
                status: .ok,
                summary: "已识别 1 台已授权设备",
                detail: deviceLines.first
            ))
        }

        if let dev = device {
            items.append(DiagnosticItem(
                id: "device",
                title: "头显型号与系统",
                status: .ok,
                summary: "\(dev.friendlyModel) · Android \(dev.androidVersion)（\(dev.isWireless ? "无线 ADB" : "USB")）",
                detail: "序列号：\(dev.serial)"
            ))
            items.append(DiagnosticItem(
                id: "app",
                title: "OmniQuest 正式版",
                status: dev.installed ? .ok : .warn,
                summary: dev.installed ? "已安装 v\(dev.installedVersion ?? "未知")" : "尚未安装正式版",
                detail: Self.omniPackageName
            ))
            items.append(DiagnosticItem(
                id: "service",
                title: "权限与内置服务",
                status: dev.serviceActive == true ? .ok : .warn,
                summary: dev.serviceActive == true ? "已激活" : (dev.serviceActive == false ? "待激活" : "未确认"),
                detail: "DUMP + WRITE_SECURE_SETTINGS + 内置 Shizuku"
            ))
            if let free = dev.storageFreeBytes {
                items.append(DiagnosticItem(
                    id: "storage",
                    title: "可用存储空间",
                    status: free > 2 * 1024 * 1024 * 1024 ? .ok : .warn,
                    summary: formatBytes(free),
                    detail: nil
                ))
            }
        }
        return items
    }
}
