import Foundation

@MainActor
final class TransferQueueManager: ObservableObject {
    @Published var tasks: [TransferTaskItem] = []
    @Published var isProcessing = false
    @Published var pausedForDeviceSwitch = false

    private let adb: AdbService
    private var workerTask: Task<Void, Never>?
    private var activeTaskID: UUID?
    private var cancelCurrent = false
    private let storeURL: URL

    init(adb: AdbService) {
        self.adb = adb
        let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("com.mashiro.omniquest.companion", isDirectory: true)
        try? FileManager.default.createDirectory(at: appSupport, withIntermediateDirectories: true)
        self.storeURL = appSupport.appendingPathComponent("transfer-queue.json")
        load()
    }

    func load() {
        guard let data = try? Data(contentsOf: storeURL),
              var loaded = try? JSONDecoder().decode([TransferTaskItem].self, from: data) else {
            return
        }
        // Any task that was running when the app closed becomes paused so user can resume safely
        for i in loaded.indices where loaded[i].status == .running {
            loaded[i].status = .paused
            loaded[i].speedBytesPerSec = 0
        }
        tasks = loaded
    }

    func persist() {
        if let data = try? JSONEncoder().encode(tasks) {
            try? data.write(to: storeURL, options: .atomic)
        }
    }

    func onDeviceSwitched(newScope: AppScope?) {
        var changed = false
        for i in tasks.indices {
            if tasks[i].status == .running || tasks[i].status == .queued {
                if let scope = newScope,
                   tasks[i].deviceHardware == scope.hardware && tasks[i].deviceUser == scope.user {
                    continue
                }
                tasks[i].status = .paused
                tasks[i].speedBytesPerSec = 0
                changed = true
            }
        }
        if changed {
            pausedForDeviceSwitch = true
            cancelCurrent = true
            workerTask?.cancel()
            isProcessing = false
            persist()
        }
    }

    func enqueueUpload(localURLs: [URL], remoteDir: String, device: DeviceInfo) {
        let cleanDir = AdbService.normalizeRemotePath(remoteDir)
        let fm = FileManager.default
        for url in localURLs {
            var isDir: ObjCBool = false
            guard fm.fileExists(atPath: url.path, isDirectory: &isDir) else { continue }
            let size = Self.localSize(url: url, isDir: isDir.boolValue)
            let remotePath = "\(cleanDir)/\(url.lastPathComponent)"
            let task = TransferTaskItem(
                id: UUID(),
                direction: .upload,
                localPath: url.path,
                remotePath: remotePath,
                isDirectory: isDir.boolValue,
                deviceHardware: device.appScope.hardware,
                deviceUser: device.appScope.user,
                totalBytes: size,
                transferredBytes: 0,
                speedBytesPerSec: 0,
                status: .queued,
                errorMessage: nil,
                verified: false,
                createdAt: Date()
            )
            tasks.insert(task, at: 0)
        }
        persist()
        startProcessing(device: device)
    }

    func enqueueDownload(items: [RemoteFileItem], destinationDir: URL, device: DeviceInfo) {
        for item in items {
            let localPath = destinationDir.appendingPathComponent(item.name).path
            let task = TransferTaskItem(
                id: UUID(),
                direction: .download,
                localPath: localPath,
                remotePath: item.path,
                isDirectory: item.isDirectory,
                deviceHardware: device.appScope.hardware,
                deviceUser: device.appScope.user,
                totalBytes: max(0, item.sizeBytes),
                transferredBytes: 0,
                speedBytesPerSec: 0,
                status: .queued,
                errorMessage: nil,
                verified: false,
                createdAt: Date()
            )
            tasks.insert(task, at: 0)
        }
        persist()
        startProcessing(device: device)
    }

    func startProcessing(device: DeviceInfo?) {
        guard let device, !isProcessing else { return }
        pausedForDeviceSwitch = false
        isProcessing = true
        cancelCurrent = false

        workerTask = Task { [weak self] in
            guard let self else { return }
            defer {
                self.isProcessing = false
                self.activeTaskID = nil
                self.persist()
            }

            while !Task.isCancelled {
                guard let idx = self.tasks.lastIndex(where: {
                    $0.status == .queued &&
                    $0.deviceHardware == device.appScope.hardware &&
                    $0.deviceUser == device.appScope.user
                }) else {
                    break
                }
                await self.executeTask(at: idx, device: device)
            }
        }
    }

    func retry(id: UUID, device: DeviceInfo?) {
        guard let idx = tasks.firstIndex(where: { $0.id == id }) else { return }
        tasks[idx].status = .queued
        tasks[idx].errorMessage = nil
        tasks[idx].transferredBytes = 0
        tasks[idx].speedBytesPerSec = 0
        tasks[idx].verified = false
        persist()
        startProcessing(device: device)
    }

    func resumeAll(device: DeviceInfo?) {
        guard let device else { return }
        for i in tasks.indices where tasks[i].status == .paused
            && tasks[i].deviceHardware == device.appScope.hardware
            && tasks[i].deviceUser == device.appScope.user {
            tasks[i].status = .queued
        }
        persist()
        startProcessing(device: device)
    }

    func cancel(id: UUID) {
        guard let idx = tasks.firstIndex(where: { $0.id == id }) else { return }
        if activeTaskID == id {
            cancelCurrent = true
            workerTask?.cancel()
        }
        tasks[idx].status = .cancelled
        tasks[idx].speedBytesPerSec = 0
        persist()
    }

    func clearFinished() {
        tasks.removeAll { $0.status == .completed || $0.status == .cancelled }
        persist()
    }

    private func executeTask(at idx: Int, device: DeviceInfo) async {
        guard tasks.indices.contains(idx) else { return }
        let id = tasks[idx].id
        activeTaskID = id
        tasks[idx].status = .running
        tasks[idx].errorMessage = nil
        persist()

        let task = tasks[idx]
        let startTime = Date()
        let fm = FileManager.default

        do {
            try await adb.confirmDevice(device)
            if task.direction == .upload {
                let exists = try await adb.remotePathExists(serial: device.serial, remotePath: task.remotePath)
                if exists {
                    throw AdbError(title: "目标已存在", message: "头显已存在「\(task.displayName)」，为避免覆盖已中止。", suggestion: "请先重命名或移走原文件。", detail: task.remotePath)
                }
                let remoteParent = (task.remotePath as NSString).deletingLastPathComponent
                let stagingName = ".oq-stage-\(id.uuidString.prefix(8))-\(task.displayName)"
                let remoteStaging = "\(remoteParent)/\(stagingName)"
                do {
                    _ = try await adb.run(["-s", device.serial, "push", task.localPath, remoteStaging], timeout: 1800)
                    if Task.isCancelled || cancelCurrent {
                        _ = await adb.runRaw(["-s", device.serial, "shell", "rm -rf \(await adb.escapeShellArg(remoteStaging))"], timeout: 10)
                        throw CancellationError()
                    }
                    _ = try await adb.shell(device.serial, "mv -n \(await adb.escapeShellArg(remoteStaging)) \(await adb.escapeShellArg(task.remotePath))", timeout: 20)
                } catch {
                    // Clean only current temporary staging
                    _ = await adb.runRaw(["-s", device.serial, "shell", "rm -rf \(await adb.escapeShellArg(remoteStaging))"], timeout: 10)
                    throw error
                }
                let verified: Bool
                if task.isDirectory {
                    verified = (try? await adb.remotePathExists(serial: device.serial, remotePath: task.remotePath)) ?? false
                } else {
                    let remoteSize = await adb.remoteFileSize(serial: device.serial, remotePath: task.remotePath)
                    verified = (remoteSize == task.totalBytes)
                }
                let elapsed = max(0.05, Date().timeIntervalSince(startTime))
                if let i = tasks.firstIndex(where: { $0.id == id }) {
                    tasks[i].transferredBytes = task.totalBytes
                    tasks[i].speedBytesPerSec = Double(task.totalBytes) / elapsed
                    tasks[i].verified = verified
                    tasks[i].status = .completed
                }
            } else {
                // Download with non-overwriting temp staging
                if fm.fileExists(atPath: task.localPath) {
                    throw AdbError(title: "本地已存在", message: "目标路径已存在「\(task.displayName)」，未覆盖。", suggestion: "请先移走本地同名文件或选择其他目录。", detail: task.localPath)
                }
                let destURL = URL(fileURLWithPath: task.localPath)
                let parentDir = destURL.deletingLastPathComponent()
                let localStaging = parentDir.appendingPathComponent(".oq-part-\(id.uuidString.prefix(8))-\(destURL.lastPathComponent)")
                do {
                    _ = try await adb.run(["-s", device.serial, "pull", task.remotePath, localStaging.path], timeout: 1800)
                    if Task.isCancelled || cancelCurrent {
                        try? fm.removeItem(at: localStaging)
                        throw CancellationError()
                    }
                    try fm.moveItem(at: localStaging, to: destURL)
                } catch {
                    try? fm.removeItem(at: localStaging)
                    throw error
                }
                let actualSize = Self.localSize(url: destURL, isDir: task.isDirectory)
                let verified = task.isDirectory ? fm.fileExists(atPath: destURL.path) : (task.totalBytes <= 0 || actualSize == task.totalBytes)
                let elapsed = max(0.05, Date().timeIntervalSince(startTime))
                if let i = tasks.firstIndex(where: { $0.id == id }) {
                    tasks[i].totalBytes = max(task.totalBytes, actualSize)
                    tasks[i].transferredBytes = actualSize
                    tasks[i].speedBytesPerSec = Double(actualSize) / elapsed
                    tasks[i].verified = verified
                    tasks[i].status = .completed
                }
            }
        } catch is CancellationError {
            if let i = tasks.firstIndex(where: { $0.id == id }) {
                tasks[i].status = .cancelled
                tasks[i].speedBytesPerSec = 0
            }
        } catch {
            if let i = tasks.firstIndex(where: { $0.id == id }) {
                tasks[i].status = .failed
                tasks[i].errorMessage = error.localizedDescription
                tasks[i].speedBytesPerSec = 0
            }
        }
        persist()
    }

    private static func localSize(url: URL, isDir: Bool) -> Int64 {
        let fm = FileManager.default
        if !isDir {
            return Int64((try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
        }
        var total: Int64 = 0
        if let enumerator = fm.enumerator(at: url, includingPropertiesForKeys: [.fileSizeKey]) {
            for case let fileURL as URL in enumerator {
                total += Int64((try? fileURL.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
            }
        }
        return total
    }
}
