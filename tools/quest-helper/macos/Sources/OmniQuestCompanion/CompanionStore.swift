import AppKit
import Foundation
import SwiftUI

@MainActor
final class CompanionStore: ObservableObject {
    @Published var selectedTab: CompanionTab = .overview
    @Published var devices: [DeviceInfo] = []
    @Published var selectedHardwareID: String?
    @Published var device: DeviceInfo?
    @Published var detectError: AdbError?
    @Published var scanning = false
    @Published var deviceAliases: [String: String] = (UserDefaults.standard.dictionary(forKey: "oq.deviceAliases") as? [String: String]) ?? [:]

    @Published var releases: [ReleaseInfo] = []
    @Published var selectedTag: String = ""
    @Published var loadingVersions = false
    @Published var versionError: String?

    @Published var apps: [QuestAppItem] = []
    @Published var loadingApps = false
    @Published var showSystemApps = false
    @Published var favorites: Set<String> = []
    @Published var batchRunning = false
    @Published var cancelRequested = false
    private var catalogTask: Task<Void, Never>?
    private var catalogID = UUID()
    private var lastCatalogRefresh = Date.distantPast

    @Published var currentPath: String = "/sdcard"
    @Published var files: [RemoteFileItem] = []
    @Published var loadingFiles = false

    @Published var diagnostics: [DiagnosticItem] = []
    @Published var loadingDiagnostics = false

    @Published var busy = false
    @Published var progress: ProgressState?
    @Published var feedback: AppFeedback?

    @Published var autoActivate: Bool = UserDefaults.standard.object(forKey: "oq.autoActivate") as? Bool ?? true {
        didSet { UserDefaults.standard.set(autoActivate, forKey: "oq.autoActivate") }
    }

    @Published var noticeSheetOpen = false
    @Published var noticeText = ""
    @Published var pendingInstallApk: URL?

    let adb = AdbService()
    let remoteHost = RemoteHostService()
    lazy var transferQueue = TransferQueueManager(adb: adb)

    private var pollTask: Task<Void, Never>?
    private var trackTask: Task<Void, Never>?
    private var activeObserver: NSObjectProtocol?
    private var autoAttemptedSerial: String?
    private var lastReleasesFetch = Date.distantPast

    func alias(for dev: DeviceInfo) -> String? {
        let v = deviceAliases[dev.appScope.hardware]?.trimmingCharacters(in: .whitespacesAndNewlines)
        return (v?.isEmpty == false) ? v : nil
    }

    func displayName(for dev: DeviceInfo) -> String {
        alias(for: dev) ?? dev.friendlyModel
    }

    func setAlias(_ text: String, for dev: DeviceInfo) {
        let clean = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if clean.isEmpty {
            deviceAliases.removeValue(forKey: dev.appScope.hardware)
        } else {
            deviceAliases[dev.appScope.hardware] = clean
        }
        UserDefaults.standard.set(deviceAliases, forKey: "oq.deviceAliases")
    }

    func selectDevice(hardwareID: String) {
        selectedHardwareID = hardwareID
        if let target = devices.first(where: { $0.id == hardwareID }) {
            let changed = device?.serial != target.serial || device?.appScope != target.appScope
            if changed {
                clearCatalog()
                transferQueue.onDeviceSwitched(newScope: target.appScope)
            }
            device = target
            favorites = Set(UserDefaults.standard.stringArray(forKey: "oq.favorites." + target.appScope.key) ?? [])
            if changed {
                if selectedTab == .apps { Task { await loadApps() } }
                if selectedTab == .files { Task { await loadFiles(path: currentPath) } }
                if selectedTab == .diagnostics { Task { await refreshDiagnostics() } }
            }
        }
    }

    func switchTransport(serial: String) async {
        guard let current = device else { return }
        do {
            let refreshed = try await adb.inspectDevice(serial: serial, transports: current.transports)
            device = refreshed
            if let idx = devices.firstIndex(where: { $0.id == refreshed.id }) {
                devices[idx] = refreshed
            }
            feedback = AppFeedback(kind: .info, title: "已切换通道", message: "当前使用 \(refreshed.isWireless ? "无线 ADB" : "USB")（\(refreshed.serial)）。")
        } catch {
            feedback = AppFeedback(kind: .error, title: "切换通道失败", message: error.localizedDescription)
        }
    }

    var latestRelease: ReleaseInfo? {
        releases.first(where: { $0.isInstallable }) ?? releases.first
    }

    var selectedRelease: ReleaseInfo? {
        releases.first(where: { $0.tagName == selectedTag })
    }

    var hasUpdate: Bool {
        guard let dev = device, dev.installed, let installed = dev.installedVersion,
              let latest = latestRelease, latest.isInstallable else { return false }
        return compareVersions(latest.tagName, installed) > 0
    }

    init() {
        startPolling()
        Task { await loadReleases() }
    }

    deinit {
        pollTask?.cancel()
        trackTask?.cancel()
        if let obs = activeObserver {
            NotificationCenter.default.removeObserver(obs)
        }
    }

    func startPolling() {
        pollTask?.cancel()
        trackTask?.cancel()

        // 1. Instant event-driven USB/wireless hotplug via `adb track-devices`
        trackTask = adb.startDeviceTracker { [weak self] in
            Task { @MainActor [weak self] in
                await self?.scanDevice()
            }
        }

        // 2. Immediate re-check when user switches back to the app window
        if activeObserver == nil {
            activeObserver = NotificationCenter.default.addObserver(
                forName: NSApplication.didBecomeActiveNotification,
                object: nil,
                queue: .main
            ) { [weak self] _ in
                Task { @MainActor [weak self] in
                    await self?.scanDevice()
                }
            }
        }

        // 3. Periodic fallback poll (faster when disconnected, gentle when connected)
        pollTask = Task { [weak self] in
            while !Task.isCancelled {
                guard let self else { break }
                await self.scanDevice()
                let intervalNs: UInt64 = self.device == nil ? 1_200_000_000 : 3_000_000_000
                try? await Task.sleep(nanoseconds: intervalNs)
            }
        }
    }

    func scanDevice() async {
        if busy || scanning { return }
        scanning = true
        defer { scanning = false }

        do {
            let allFound = try await adb.detectDevices()
            devices = allFound
            let found: DeviceInfo
            if let sel = selectedHardwareID, let matched = allFound.first(where: { $0.id == sel }) {
                found = matched
            } else {
                found = allFound[0]
                selectedHardwareID = found.id
            }
            let changed = device?.serial != found.serial || device?.appScope != found.appScope
            if changed {
                clearCatalog()
                transferQueue.onDeviceSwitched(newScope: found.appScope)
            }
            device = found
            detectError = nil

            if !changed && selectedTab == .apps && !loadingApps && Date().timeIntervalSince(lastCatalogRefresh) > 45 {
                await loadApps()
            }
            if changed {
                favorites = Set(UserDefaults.standard.stringArray(forKey: "oq.favorites." + found.appScope.key) ?? [])
                if selectedTab == .apps { await loadApps() }
                if selectedTab == .files { await loadFiles(path: currentPath) }
                if selectedTab == .diagnostics { await refreshDiagnostics() }
            }

            if latestRelease == nil && !loadingVersions && Date().timeIntervalSince(lastReleasesFetch) > 30 {
                Task { await self.loadReleases() }
            }

            if !busy && autoActivate && found.installed && found.serviceActive == false && autoAttemptedSerial != found.serial {
                autoAttemptedSerial = found.serial
                await activateApp()
            }
        } catch let err as AdbError {
            if device != nil {
                clearCatalog()
                transferQueue.onDeviceSwitched(newScope: nil)
            }
            devices = []
            device = nil
            detectError = err
            autoAttemptedSerial = nil
        } catch {
            if device != nil {
                clearCatalog()
                transferQueue.onDeviceSwitched(newScope: nil)
            }
            devices = []
            device = nil
            detectError = AdbError.translated(error.localizedDescription)
            autoAttemptedSerial = nil
        }
    }

    static let panMirrorURL = "https://share.feijipan.com/s/7WfR7g09"

    func copyPanMirrorLink() {
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(Self.panMirrorURL, forType: .string)
        feedback = AppFeedback(
            kind: .success,
            title: "已复制网盘链接",
            message: "已复制到剪贴板（\(Self.panMirrorURL)），请粘贴到浏览器下载，下载后直接拖入小帮手窗口即可安装。"
        )
    }

    func loadReleases() async {
        guard !loadingVersions else { return }
        loadingVersions = true
        lastReleasesFetch = Date()
        versionError = nil
        defer { loadingVersions = false }
        do {
            let list = try await adb.fetchReleases()
            releases = list
            if selectedTag.isEmpty || !list.contains(where: { $0.tagName == selectedTag && $0.isInstallable }) {
                selectedTag = list.first(where: { $0.isInstallable })?.tagName ?? ""
            }
        } catch let err as AdbError {
            versionError = err.message
        } catch {
            versionError = error.localizedDescription
        }
    }

    func activateApp() async {
        guard let dev = device, dev.installed, !busy else { return }
        busy = true
        progress = ProgressState(label: "正在授予权限并激活内置 Shizuku 服务…", fraction: nil)
        feedback = nil
        autoAttemptedSerial = dev.serial
        defer {
            busy = false
            progress = nil
        }
        do {
            let msg = try await adb.activate(serial: dev.serial)
            feedback = AppFeedback(kind: .success, title: "激活成功", message: msg)
            await scanDevice()
        } catch let err as AdbError {
            feedback = AppFeedback(kind: .error, title: err.title, message: err.message, suggestion: err.suggestion, detail: err.detail)
        } catch {
            feedback = AppFeedback(kind: .error, title: "激活失败", message: error.localizedDescription)
        }
    }

    func installSelectedRelease() async {
        guard let dev = device, let rel = selectedRelease, !busy else { return }
        busy = true
        progress = ProgressState(label: "正在准备 \(rel.tagName)…", fraction: nil)
        feedback = nil
        autoAttemptedSerial = dev.serial
        defer {
            busy = false
            progress = nil
        }
        do {
            let msg = try await adb.installRelease(serial: dev.serial, release: rel, activateAfter: autoActivate) { [weak self] text, frac in
                Task { @MainActor in
                    self?.progress = ProgressState(label: text, fraction: frac)
                }
            }
            feedback = AppFeedback(kind: .success, title: "安装完成", message: msg)
            await scanDevice()
            if selectedTab == .apps { await loadApps() }
        } catch let err as AdbError {
            feedback = AppFeedback(kind: .error, title: err.title, message: err.message, suggestion: err.suggestion, detail: err.detail)
        } catch {
            feedback = AppFeedback(kind: .error, title: "安装失败", message: error.localizedDescription)
        }
    }

    func installLocalApk(url: URL) async {
        guard let dev = device, !busy else { return }
        busy = true
        progress = ProgressState(label: "正在安装 \(url.lastPathComponent)…", fraction: nil)
        feedback = nil
        autoAttemptedSerial = dev.serial
        defer {
            busy = false
            progress = nil
        }
        do {
            let msg = try await adb.installLocalApk(serial: dev.serial, apkURL: url, activateAfter: autoActivate)
            feedback = AppFeedback(kind: .success, title: "安装完成", message: msg)
            await scanDevice()
            if selectedTab == .apps { await loadApps() }
        } catch let err as AdbError {
            feedback = AppFeedback(kind: .error, title: err.title, message: err.message, suggestion: err.suggestion, detail: err.detail)
        } catch {
            feedback = AppFeedback(kind: .error, title: "安装失败", message: error.localizedDescription)
        }
    }

    func performPrimaryAction() async {
        guard let dev = device else { return }
        if !dev.installed {
            await installSelectedRelease()
        } else if dev.serviceActive == false || dev.serviceActive == nil {
            await activateApp()
        } else if hasUpdate {
            if let latest = latestRelease, latest.isInstallable {
                selectedTag = latest.tagName
            }
            await installSelectedRelease()
        } else {
            await activateApp()
        }
    }

    private func clearCatalog() {
        catalogTask?.cancel()
        catalogID = UUID()
        apps = []
        favorites = []
        loadingApps = false
        autoAttemptedSerial = nil
    }

    func loadApps() async {
        guard let dev = device else { return }
        catalogTask?.cancel()
        let id = UUID()
        catalogID = id
        loadingApps = true
        let showSystem = showSystemApps
        lastCatalogRefresh = Date()
        catalogTask = Task { [self] in
            defer { if id == catalogID { loadingApps = false } }
            var received = false
            do {
                try await adb.loadCatalog(device: dev, includeSystem: showSystem) { [weak self] items in
                    guard let self, self.catalogID == id else { return }
                    received = true
                    self.apps = items
                }
            } catch {
                guard id == catalogID, !Task.isCancelled else { return }
                if !received {
                    let basic = try? await adb.basicApps(dev, includeSystem: showSystem)
                    guard id == catalogID else { return }
                    apps = basic ?? []
                }
                feedback = AppFeedback(kind: .error, title: received ? "部分图标未加载" : "应用详情暂不可用",
                    message: received ? "可继续浏览并刷新重试。" : "仅显示可读取的包名，卸载和导出已停用。",
                    detail: (error as? AdbError)?.detail ?? error.localizedDescription)
            }
        }
    }

    func toggleFavorite(_ items: [QuestAppItem]) {
        guard let dev = device else { return }
        let ids = Set(items.map(\.id))
        if favorites.isSuperset(of: ids) { favorites.subtract(ids) }
        else { favorites.formUnion(ids) }
        UserDefaults.standard.set(Array(favorites), forKey: "oq.favorites." + dev.appScope.key)
    }

    func launchApp(_ app: QuestAppItem) async {
        guard let dev = device, !busy, apps.contains(where: { $0.id == app.id }) else { return }
        do {
            let msg = try await adb.launchApp(app, device: dev)
            feedback = AppFeedback(kind: .success, title: "已启动", message: msg)
        } catch {
            feedback = AppFeedback(kind: .error, title: "启动失败", message: error.localizedDescription,
                                   detail: (error as? AdbError)?.detail)
        }
    }

    func forceStop(_ pkg: String = AdbService.omniPackageName) async {
        guard let dev = device else { return }
        do {
            let msg = try await adb.forceStop(serial: dev.serial, packageName: pkg)
            feedback = AppFeedback(kind: .success, title: "已强制停止", message: msg)
            await scanDevice()
        } catch let err as AdbError {
            feedback = AppFeedback(kind: .error, title: err.title, message: err.message, suggestion: err.suggestion, detail: err.detail)
        } catch {
            feedback = AppFeedback(kind: .error, title: "操作失败", message: error.localizedDescription)
        }
    }

    func pauseKeyMappings() async {
        guard let dev = device else { return }
        do {
            let msg = try await adb.pauseKeyMappings(serial: dev.serial)
            feedback = AppFeedback(kind: .success, title: "已关闭按键映射", message: msg)
        } catch let err as AdbError {
            feedback = AppFeedback(kind: .error, title: err.title, message: err.message, suggestion: err.suggestion, detail: err.detail)
        } catch {
            feedback = AppFeedback(kind: .error, title: "操作失败", message: error.localizedDescription)
        }
    }

    func runBatch(_ jobs: [AppJob], on target: DeviceInfo) async {
        guard !busy, !jobs.isEmpty, let dev = device, dev.serial == target.serial,
              dev.appScope == target.appScope else { return }
        batchRunning = true
        cancelRequested = false
        busy = true
        feedback = nil
        var logs: [String] = []
        var failures = 0
        for (index, job) in jobs.enumerated() {
            if cancelRequested || Task.isCancelled { break }
            progress = ProgressState(label: "\(job.verb) \(index+1)/\(jobs.count) · \(job.name)",
                                     fraction: Double(index)/Double(jobs.count))
            do {
                let message: String
                switch job {
                case .install(let url):
                    message = try await adb.installPackage(device: dev, source: url, activate: autoActivate)
                case .remove(let app):
                    message = try await adb.removePackage(app, device: dev)
                case .export(let app, let directory):
                    message = try await adb.exportPackage(app, device: dev, directory: directory)
                }
                logs.append("完成 · \(job.name) · \(message)")
            } catch {
                failures += 1
                let extra = (error as? AdbError)?.detail.map { " · " + String($0.prefix(280)) } ?? ""
                logs.append("失败 · \(job.name) · \(error.localizedDescription)\(extra)")
            }
        }
        let skipped = jobs.count - logs.count
        if skipped > 0 { logs += jobs.suffix(skipped).map { "未执行 · " + $0.name } }
        feedback = AppFeedback(kind: failures > 0 ? .error : skipped > 0 ? .info : .success,
            title: skipped > 0 ? "任务已停止" : jobs[0].verb + "结束",
            message: "成功 \(jobs.count - failures - skipped) 项，失败 \(failures) 项，未执行 \(skipped) 项。",
            detail: logs.joined(separator: "\n"))
        batchRunning = false
        busy = false
        progress = nil
        cancelRequested = false
        if case .export = jobs[0] { return }
        await scanDevice()
        if device != nil { await loadApps() }
    }

    func loadFiles(path: String) async {
        guard let dev = device else { return }
        currentPath = path
        loadingFiles = true
        defer { loadingFiles = false }
        do {
            files = try await adb.listFiles(serial: dev.serial, path: path)
        } catch let err as AdbError {
            feedback = AppFeedback(kind: .error, title: err.title, message: err.message, suggestion: err.suggestion, detail: err.detail)
        } catch {
            feedback = AppFeedback(kind: .error, title: "读取目录失败", message: error.localizedDescription)
        }
    }

    func uploadFiles(_ urls: [URL]) async {
        guard let dev = device, !urls.isEmpty else { return }
        busy = true
        defer { busy = false; progress = nil }
        var uploaded = 0
        for (idx, url) in urls.enumerated() {
            let frac = urls.count > 1 ? Double(idx) / Double(urls.count) : nil
            progress = ProgressState(label: "正在上传 \(url.lastPathComponent)…", fraction: frac)
            do {
                _ = try await adb.pushFile(serial: dev.serial, localURL: url, remoteDir: currentPath)
                uploaded += 1
            } catch let err as AdbError {
                feedback = AppFeedback(kind: .error, title: err.title, message: "\(url.lastPathComponent)：\(err.message)", suggestion: err.suggestion, detail: err.detail)
                return
            } catch {
                feedback = AppFeedback(kind: .error, title: "上传失败", message: "\(url.lastPathComponent)：\(error.localizedDescription)")
                return
            }
        }
        feedback = AppFeedback(kind: .success, title: "上传完成", message: "已传输 \(uploaded) 个文件到 \(currentPath)。")
        await loadFiles(path: currentPath)
    }

    func exportFile(_ item: RemoteFileItem) async {
        guard let dev = device else { return }
        let panel = NSSavePanel()
        panel.nameFieldStringValue = item.name
        if panel.runModal() == .OK, let url = panel.url {
            busy = true
            progress = ProgressState(label: "正在导出 \(item.name)…", fraction: nil)
            defer { busy = false; progress = nil }
            do {
                let msg = try await adb.pullFile(serial: dev.serial, remotePath: item.path, destination: url)
                feedback = AppFeedback(kind: .success, title: "导出成功", message: msg)
            } catch let err as AdbError {
                feedback = AppFeedback(kind: .error, title: err.title, message: err.message, suggestion: err.suggestion, detail: err.detail)
            } catch {
                feedback = AppFeedback(kind: .error, title: "导出失败", message: error.localizedDescription)
            }
        }
    }

    func createFolder(name: String) async {
        guard let dev = device, !name.trimmingCharacters(in: .whitespaces).isEmpty else { return }
        let base = currentPath.hasSuffix("/") ? String(currentPath.dropLast()) : currentPath
        do {
            try await adb.makeDirectory(serial: dev.serial, remotePath: "\(base)/\(name)")
            await loadFiles(path: currentPath)
        } catch let err as AdbError {
            feedback = AppFeedback(kind: .error, title: err.title, message: err.message, suggestion: err.suggestion, detail: err.detail)
        } catch {
            feedback = AppFeedback(kind: .error, title: "新建失败", message: error.localizedDescription)
        }
    }

    func deleteFile(_ item: RemoteFileItem) async {
        guard let dev = device else { return }
        do {
            try await adb.deletePath(serial: dev.serial, remotePath: item.path)
            feedback = AppFeedback(kind: .success, title: "已删除", message: "已移除 \(item.name)。")
            await loadFiles(path: currentPath)
        } catch let err as AdbError {
            feedback = AppFeedback(kind: .error, title: err.title, message: err.message, suggestion: err.suggestion, detail: err.detail)
        } catch {
            feedback = AppFeedback(kind: .error, title: "删除失败", message: error.localizedDescription)
        }
    }

    func refreshDiagnostics() async {
        loadingDiagnostics = true
        defer { loadingDiagnostics = false }
        diagnostics = await adb.runDiagnostics(device: device)
    }

    func restartAdb() async {
        busy = true
        progress = ProgressState(label: "正在重启 ADB 服务…", fraction: nil)
        defer { busy = false; progress = nil }
        let msg = await adb.restartAdb()
        feedback = AppFeedback(kind: .info, title: "ADB 服务", message: msg)
        await scanDevice()
        await refreshDiagnostics()
    }

    func connectWireless(_ endpoint: String) async {
        busy = true
        progress = ProgressState(label: "正在连接 \(endpoint)…", fraction: nil)
        defer { busy = false; progress = nil }
        do {
            let msg = try await adb.connectWireless(endpoint: endpoint)
            feedback = AppFeedback(kind: .success, title: "无线连接成功", message: msg)
            await scanDevice()
        } catch let err as AdbError {
            feedback = AppFeedback(kind: .error, title: err.title, message: err.message, suggestion: err.suggestion, detail: err.detail)
        } catch {
            feedback = AppFeedback(kind: .error, title: "连接失败", message: error.localizedDescription)
        }
    }

    func pushClipboardToQuest() async {
        guard let dev = device else {
            feedback = AppFeedback(kind: .error, title: "未连接头显", message: "请先连接 Quest 再发送剪贴板内容。")
            return
        }
        guard let text = NSPasteboard.general.string(forType: .string), !text.isEmpty else {
            feedback = AppFeedback(kind: .info, title: "剪贴板为空", message: "请先在电脑复制一段文字再发送。")
            return
        }
        do {
            let msg = try await adb.pushClipboardText(serial: dev.serial, text: text)
            feedback = AppFeedback(kind: .success, title: "已发送到头显", message: msg)
        } catch let err as AdbError {
            feedback = AppFeedback(kind: .error, title: err.title, message: err.message, suggestion: err.suggestion, detail: err.detail)
        } catch {
            feedback = AppFeedback(kind: .error, title: "发送失败", message: error.localizedDescription)
        }
    }

    func openNotice() async {
        if noticeText.isEmpty {
            noticeText = await adb.noticeText()
        }
        noticeSheetOpen = true
    }

    private func compareVersions(_ a: String, _ b: String) -> Int {
        let pa = a.replacingOccurrences(of: "v", with: "", options: [.anchored, .caseInsensitive]).split(separator: ".").map { Int($0) ?? 0 }
        let pb = b.replacingOccurrences(of: "v", with: "", options: [.anchored, .caseInsensitive]).split(separator: ".").map { Int($0) ?? 0 }
        for i in 0..<max(pa.count, pb.count) {
            let diff = (i < pa.count ? pa[i] : 0) - (i < pb.count ? pb[i] : 0)
            if diff != 0 { return diff }
        }
        return 0
    }
}
