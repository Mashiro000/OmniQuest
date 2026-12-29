import CryptoKit
import Foundation

extension AdbService {
    static let allowedRoots = ["/sdcard", "/storage/emulated"]

    static func normalizeRemotePath(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "/sdcard" }
        var parts: [String] = []
        for comp in trimmed.split(separator: "/") {
            let s = String(comp)
            if s.isEmpty || s == "." { continue }
            if s == ".." {
                if !parts.isEmpty { parts.removeLast() }
            } else {
                parts.append(s)
            }
        }
        let normalized = "/" + parts.joined(separator: "/")
        return normalized.isEmpty ? "/sdcard" : normalized
    }

    static func validateManagedPath(_ raw: String) throws -> String {
        let path = normalizeRemotePath(raw)
        if path.contains("\0") || path.contains("\n") || path.contains("\r") {
            throw AdbError(title: "路径无效", message: "路径包含非法控制字符。", suggestion: "请检查文件名或目标目录。", detail: raw)
        }
        let inBounds = allowedRoots.contains { path == $0 || path.hasPrefix($0 + "/") }
        guard inBounds else {
            throw AdbError(title: "路径越界", message: "仅允许在头显用户存储目录（/sdcard）内执行文件操作。", suggestion: "请选择 /sdcard 下的目录。", detail: path)
        }
        return path
    }

    static func validateFileName(_ name: String) throws -> String {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, trimmed != ".", trimmed != "..",
              !trimmed.contains("/"), !trimmed.contains("\\"), !trimmed.contains("\0") else {
            throw AdbError(title: "名称无效", message: "文件名不能为空或包含路径分隔符（/ 或 \\）。", suggestion: "请使用常规字符命名。", detail: name)
        }
        return trimmed
    }

    func remotePathExists(serial: String, remotePath: String) async throws -> Bool {
        let safe = try Self.validateManagedPath(remotePath)
        let out = try await shell(serial, "[ -e \(escapeShellArg(safe)) ] && echo EXISTS || echo MISSING", timeout: 6)
        return out.contains("EXISTS")
    }

    func remoteFileSize(serial: String, remotePath: String) async -> Int64? {
        guard let safe = try? Self.validateManagedPath(remotePath) else { return nil }
        let out = (try? await shell(serial, "stat -c %s \(escapeShellArg(safe)) 2>/dev/null || wc -c < \(escapeShellArg(safe))", timeout: 8)) ?? ""
        return Int64(out.trimmingCharacters(in: .whitespacesAndNewlines))
    }

    func remoteSha256(serial: String, remotePath: String) async -> String? {
        guard let safe = try? Self.validateManagedPath(remotePath) else { return nil }
        let out = (try? await shell(serial, "sha256sum \(escapeShellArg(safe)) 2>/dev/null", timeout: 30)) ?? ""
        let token = out.split(whereSeparator: { $0.isWhitespace }).first.map(String.init) ?? ""
        return token.count == 64 ? token.lowercased() : nil
    }

    func renamePath(device: DeviceInfo, from: String, newName: String) async throws {
        try await confirmDevice(device)
        let src = try Self.validateManagedPath(from)
        let cleanName = try Self.validateFileName(newName)
        let parent = (src as NSString).deletingLastPathComponent
        let dst = try Self.validateManagedPath("\(parent)/\(cleanName)")
        if src == dst { return }
        if try await remotePathExists(serial: device.serial, remotePath: dst) {
            throw AdbError(title: "目标已存在", message: "同目录下已存在「\(cleanName)」，未覆盖。", suggestion: "请更换名称后再重命名。", detail: dst)
        }
        _ = try await shell(device.serial, "mv -n \(escapeShellArg(src)) \(escapeShellArg(dst))", timeout: 20)
    }

    func copyOrMovePath(device: DeviceInfo, source: String, destDir: String, move: Bool) async throws {
        try await confirmDevice(device)
        let src = try Self.validateManagedPath(source)
        let dir = try Self.validateManagedPath(destDir)
        let leaf = (src as NSString).lastPathComponent
        let dst = try Self.validateManagedPath("\(dir)/\(leaf)")
        if src == dst {
            throw AdbError(title: "无需操作", message: "源路径与目标路径相同。", suggestion: "请选择其他目标目录。", detail: dst)
        }
        if dst == src || dst.hasPrefix(src + "/") {
            throw AdbError(title: "检测到循环路径", message: "不能将文件夹\(move ? "移动" : "复制")到其自身或子目录中。", suggestion: "请选择其他目标目录。", detail: "\(src) -> \(dst)")
        }
        if try await remotePathExists(serial: device.serial, remotePath: dst) {
            throw AdbError(title: "目标已存在", message: "目标目录已存在「\(leaf)」，已中止以防覆盖。", suggestion: "请先重命名或选择空目录。", detail: dst)
        }
        let cmd = move
            ? "mv -n \(escapeShellArg(src)) \(escapeShellArg(dst))"
            : "cp -r \(escapeShellArg(src)) \(escapeShellArg(dst))"
        _ = try await shell(device.serial, cmd, timeout: 120)
    }

    func listSubdirectories(serial: String, path: String) async -> [String] {
        guard let safe = try? Self.validateManagedPath(path) else { return [] }
        let out = (try? await shell(serial, "find \(escapeShellArg(safe)) -maxdepth 1 -mindepth 1 -type d 2>/dev/null | sort", timeout: 10)) ?? ""
        return out.split(separator: "\n").map(String.init).filter { !$0.isEmpty }
    }

    func discoverMedia(device: DeviceInfo) async throws -> [MediaLibraryItem] {
        try await confirmDevice(device)
        let roots = [
            "/sdcard/Oculus/Screenshots",
            "/sdcard/Oculus/VideoShots",
            "/sdcard/DCIM",
            "/sdcard/Pictures",
            "/sdcard/Movies"
        ]
        var items: [MediaLibraryItem] = []
        let script = roots.map { root in
            "if [ -d \(escapeShellArg(root)) ]; then find \(escapeShellArg(root)) -maxdepth 3 -type f \\( -iname '*.png' -o -iname '*.jpg' -o -iname '*.jpeg' -o -iname '*.webp' -o -iname '*.mp4' -o -iname '*.mkv' -o -iname '*.mov' \\) -exec stat -c '%Y|%s|%n' {} + 2>/dev/null; fi"
        }.joined(separator: "; ")

        let (ok, output) = await runRaw(["-s", device.serial, "shell", script], timeout: 25)
        if !ok && output.isEmpty { return [] }

        let df = DateFormatter()
        df.locale = Locale(identifier: "zh_CN")
        df.dateFormat = "yyyy-MM-dd HH:mm"

        for raw in output.split(separator: "\n") {
            let parts = raw.split(separator: "|", maxSplits: 2).map(String.init)
            guard parts.count == 3, let epoch = TimeInterval(parts[0]), let size = Int64(parts[1]) else { continue }
            let path = parts[2].trimmingCharacters(in: .whitespacesAndNewlines)
            let name = (path as NSString).lastPathComponent
            let folder = ((path as NSString).deletingLastPathComponent as NSString).lastPathComponent
            let lower = name.lowercased()
            let isVideo = lower.hasSuffix(".mp4") || lower.hasSuffix(".mkv") || lower.hasSuffix(".mov")
            let is360 = lower.contains("360") || lower.contains("vr180") || lower.contains("equirect")
            let isStereo = lower.contains("sbs") || lower.contains("3d") || lower.contains("stereo") || lower.contains("tb_") || lower.contains("_lr")
            let dateText = epoch > 0 ? df.string(from: Date(timeIntervalSince1970: epoch)) : "未知"

            items.append(MediaLibraryItem(
                id: path,
                name: name,
                remotePath: path,
                folderName: folder,
                sizeBytes: size,
                modifiedEpoch: epoch,
                modifiedText: dateText,
                isVideo: isVideo,
                is360Likely: is360,
                isStereoLikely: isStereo,
                localPreviewURL: nil
            ))
        }
        return items.sorted { $0.modifiedEpoch > $1.modifiedEpoch }
    }

    func fetchMediaPreview(device: DeviceInfo, item: MediaLibraryItem) async throws -> URL {
        let fm = FileManager.default
        let cacheDir = fm.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("com.mashiro.omniquest.companion/media/\(device.appScope.key)")
        try fm.createDirectory(at: cacheDir, withIntermediateDirectories: true)
        let ext = (item.name as NSString).pathExtension
        let key = SHA256.hash(data: Data("\(item.remotePath)|\(item.sizeBytes)|\(Int64(item.modifiedEpoch))".utf8))
            .map { String(format: "%02x", $0) }.joined()
        let dest = cacheDir.appendingPathComponent("\(key).\(ext.isEmpty ? "bin" : ext)")
        if fm.fileExists(atPath: dest.path) {
            return dest
        }
        let tmp = cacheDir.appendingPathComponent(".part-\(UUID().uuidString)")
        defer { try? fm.removeItem(at: tmp) }
        _ = try await run(["-s", device.serial, "pull", item.remotePath, tmp.path], timeout: 300)
        try fm.moveItem(at: tmp, to: dest)
        return dest
    }

    // MARK: - Phase 3: Storage Analysis (Read-Only, Safe)

    func analyzeStorage(device: DeviceInfo, installedPackages: Set<String>) async throws -> StorageAnalysisReport {
        try await confirmDevice(device)
        var unreadableNotes: [String] = []

        func duBytes(_ path: String) async -> Int64 {
            let out = (try? await shell(device.serial, "du -sk \(escapeShellArg(path)) 2>/dev/null | awk '{print $1}'", timeout: 25)) ?? ""
            guard let kb = Int64(out.trimmingCharacters(in: .whitespacesAndNewlines)) else { return 0 }
            return kb * 1024
        }

        let obbBytes = await duBytes("/sdcard/Android/obb")
        let mediaScreenshots = await duBytes("/sdcard/Oculus/Screenshots")
        let mediaVideos = await duBytes("/sdcard/Oculus/VideoShots")
        let mediaDcim = await duBytes("/sdcard/DCIM")
        let mediaMovies = await duBytes("/sdcard/Movies")
        let mediaPictures = await duBytes("/sdcard/Pictures")
        let totalMediaBytes = mediaScreenshots + mediaVideos + mediaDcim + mediaMovies + mediaPictures
        let downloadBytes = await duBytes("/sdcard/Download")

        // Estimate installed APK bytes from pm path or catalog
        let apkBytesOut = (try? await shell(device.serial, "du -sk /data/app 2>/dev/null | awk '{print $1}'", timeout: 15)) ?? ""
        let apkBytes: Int64
        let apkEstimated: Bool
        if let kb = Int64(apkBytesOut.trimmingCharacters(in: .whitespacesAndNewlines)), kb > 0 {
            apkBytes = kb * 1024
            apkEstimated = false
        } else {
            apkBytes = 0
            apkEstimated = true
            unreadableNotes.append("受 Android 权限限制，/data/app 总体大小不可直接读取，APK 分类显示为估算或未知。")
        }
        unreadableNotes.append("受 Android 11+ 分区存储限制，/sdcard/Android/data（应用存档）不会判定为垃圾，也不会纳入自动清理。")

        let knownSum = apkBytes + obbBytes + totalMediaBytes + downloadBytes
        let unknownBytes = max(0, (device.storageUsedBytes ?? 0) - knownSum)

        let categories: [StorageCategoryStat] = [
            StorageCategoryStat(id: "apk", title: "应用安装包 (APK)", bytes: apkBytes, isEstimated: apkEstimated, note: apkEstimated ? "权限受限，请在「应用与游戏」查看单个应用大小" : "来自 /data/app"),
            StorageCategoryStat(id: "obb", title: "游戏数据包 (OBB)", bytes: obbBytes, isEstimated: false, note: "/sdcard/Android/obb"),
            StorageCategoryStat(id: "media", title: "可见媒体（截图/录屏/相册）", bytes: totalMediaBytes, isEstimated: false, note: "Screenshots / VideoShots / DCIM / Pictures / Movies"),
            StorageCategoryStat(id: "download", title: "下载目录 (Download)", bytes: downloadBytes, isEstimated: false, note: "/sdcard/Download"),
            StorageCategoryStat(id: "other", title: "系统、应用数据与未知空间", bytes: unknownBytes, isEstimated: true, note: "含系统分区、应用存档与不可读目录，不可直接清理")
        ]

        // Scan visible files under /sdcard (excluding Android/data and Android/obb for general large/dup scans)
        let scanCmd = """
        find /sdcard -maxdepth 5 -type f ! -path '/sdcard/Android/data/*' ! -path '/sdcard/Android/obb/*' -exec stat -c '%s|%n' {} + 2>/dev/null
        """
        let scanOut = (try? await shell(device.serial, scanCmd, timeout: 35)) ?? ""
        var allFiles: [(size: Int64, path: String)] = []
        for line in scanOut.split(separator: "\n") {
            let parts = line.split(separator: "|", maxSplits: 1).map(String.init)
            guard parts.count == 2, let size = Int64(parts[0]), size > 0 else { continue }
            allFiles.append((size, parts[1]))
        }

        // Top 30 large files (>= 20 MB)
        let largeFiles: [StorageCandidateItem] = allFiles
            .filter { $0.size >= 20 * 1024 * 1024 }
            .sorted { $0.size > $1.size }
            .prefix(30)
            .map { entry in
                StorageCandidateItem(
                    id: entry.path,
                    name: (entry.path as NSString).lastPathComponent,
                    path: entry.path,
                    sizeBytes: entry.size,
                    category: "大文件",
                    detail: (entry.path as NSString).deletingLastPathComponent,
                    sha256: nil
                )
            }

        // Duplicate detection: group by exact size (>= 1 MB), then verify SHA-256
        let bySize = Dictionary(grouping: allFiles.filter { $0.size >= 1 * 1024 * 1024 }, by: { $0.size })
            .filter { $0.value.count >= 2 }
        var dupGroups: [[StorageCandidateItem]] = []
        var hashChecked = 0
        for (size, candidates) in bySize.sorted(by: { $0.key > $1.key }) {
            if hashChecked >= 60 { break }
            var byHash: [String: [StorageCandidateItem]] = [:]
            for c in candidates {
                hashChecked += 1
                guard let hash = await remoteSha256(serial: device.serial, remotePath: c.path) else { continue }
                let item = StorageCandidateItem(
                    id: c.path,
                    name: (c.path as NSString).lastPathComponent,
                    path: c.path,
                    sizeBytes: size,
                    category: "重复文件",
                    detail: "SHA-256: \(hash.prefix(12))…",
                    sha256: hash
                )
                byHash[hash, default: []].append(item)
            }
            for group in byHash.values where group.count >= 2 {
                dupGroups.append(group.sorted { $0.path < $1.path })
            }
        }

        // Download leftovers (APK/ZIP/APKS/XAPK/tmp in /sdcard/Download)
        let leftovers: [StorageCandidateItem] = allFiles
            .filter { $0.path.hasPrefix("/sdcard/Download/") }
            .filter {
                let lower = $0.path.lowercased()
                return lower.hasSuffix(".apk") || lower.hasSuffix(".apks") || lower.hasSuffix(".xapk")
                    || lower.hasSuffix(".apkm") || lower.hasSuffix(".zip") || lower.hasSuffix(".tmp")
            }
            .sorted { $0.size > $1.size }
            .map { entry in
                StorageCandidateItem(
                    id: entry.path,
                    name: (entry.path as NSString).lastPathComponent,
                    path: entry.path,
                    sizeBytes: entry.size,
                    category: "下载残留安装包/压缩包",
                    detail: "位于 Download，安装后通常可确认清理",
                    sha256: nil
                )
            }

        // Suspected orphaned OBB folders (only when package list is known)
        var orphanedObbs: [StorageCandidateItem] = []
        if !installedPackages.isEmpty {
            let obbDirs = await listSubdirectories(serial: device.serial, path: "/sdcard/Android/obb")
            for dir in obbDirs {
                let pkg = (dir as NSString).lastPathComponent
                if !installedPackages.contains(pkg) {
                    let size = await duBytes(dir)
                    if size > 0 {
                        orphanedObbs.append(StorageCandidateItem(
                            id: dir,
                            name: pkg,
                            path: dir,
                            sizeBytes: size,
                            category: "疑似卸载残留 OBB",
                            detail: "当前用户未检测到已安装的 \(pkg)，清理前请核对是否计划重装",
                            sha256: nil
                        ))
                    }
                }
            }
        } else {
            unreadableNotes.append("未加载已安装应用列表，跳过疑似卸载残留 OBB 检测。")
        }

        return StorageAnalysisReport(
            scannedAt: Date(),
            totalBytes: device.storageTotalBytes,
            usedBytes: device.storageUsedBytes,
            freeBytes: device.storageFreeBytes,
            categories: categories,
            largeFiles: largeFiles,
            duplicateGroups: dupGroups,
            downloadLeftovers: leftovers,
            orphanedObbs: orphanedObbs.sorted { $0.sizeBytes > $1.sizeBytes },
            unreadableNotes: unreadableNotes
        )
    }
}
