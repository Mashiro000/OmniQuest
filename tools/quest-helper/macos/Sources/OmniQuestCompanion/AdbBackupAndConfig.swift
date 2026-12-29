import CryptoKit
import Foundation

struct BackupAppEntry: Codable, Equatable, Identifiable {
    var id: String { packageName }
    let packageName: String
    let label: String
    let versionName: String
    let versionCode: Int64
    let archiveFile: String?
    let sha256: String?
    let sizeBytes: Int64
    let hasSplits: Bool
    let obbCount: Int
    let obbReadable: Bool
    let note: String?
}

struct BackupManifest: Codable, Equatable {
    let formatVersion: Int
    let createdAtISO: String
    let sourceDeviceModel: String
    let sourceHardwareSerial: String
    let sourceAndroidVersion: String
    let sourceUser: Int
    let includesApks: Bool
    let includesReadableFiles: Bool
    let includesOmniQuestConfig: Bool
    let apps: [BackupAppEntry]
    let skippedItems: [String]
    let inaccessibleItems: [String]
}

struct RestoreDryRunItem: Identifiable, Equatable {
    let id = UUID()
    let packageName: String
    let label: String
    let archiveFile: String
    let status: String // "可安装", "已存在同版本", "冲突/不可安装"
    let signatureMatch: Bool
    let detail: String
    let canInstall: Bool
}

struct PermissionStatusItem: Identifiable, Equatable {
    let id: String
    let name: String
    let granted: Bool
    let description: String
}

extension AdbService {
    // MARK: - Phase 5: Backup, Incremental Backup & Dry-Run Restore

    static func sha256File(_ url: URL) throws -> String {
        let handle = try FileHandle(forReadingFrom: url)
        defer { try? handle.close() }
        var hasher = SHA256()
        while autoreleasepool(invoking: {
            let chunk = handle.readData(ofLength: 256 * 1024)
            if chunk.isEmpty { return false }
            hasher.update(data: chunk)
            return true
        }) {}
        return hasher.finalize().map { String(format: "%02x", $0) }.joined()
    }

    func createBackup(
        device: DeviceInfo,
        apps: [QuestAppItem],
        destinationDir: URL,
        includeApks: Bool,
        includeReadableConfig: Bool,
        incremental: Bool,
        onProgress: @escaping @Sendable (String, Double?) -> Void
    ) async throws -> BackupManifest {
        try await confirmDevice(device)
        let fm = FileManager.default
        let packagesDir = destinationDir.appendingPathComponent("packages", isDirectory: true)
        let configDir = destinationDir.appendingPathComponent("omniquest-config", isDirectory: true)
        try fm.createDirectory(at: packagesDir, withIntermediateDirectories: true)
        try fm.createDirectory(at: configDir, withIntermediateDirectories: true)

        var previousByPkg: [String: BackupAppEntry] = [:]
        let manifestURL = destinationDir.appendingPathComponent("manifest.json")
        if incremental, let data = try? Data(contentsOf: manifestURL),
           let prev = try? JSONDecoder().decode(BackupManifest.self, from: data) {
            for entry in prev.apps { previousByPkg[entry.packageName] = entry }
        }

        var entries: [BackupAppEntry] = []
        var skipped: [String] = []
        var inaccessible: [String] = [
            "Android/data 私有应用存档受系统分区存储限制无法通过非 Root ADB 完整备份；安装包备份不等同于完整游戏存档备份。"
        ]

        let targetApps = apps.filter { !$0.system }
        for (idx, app) in targetApps.enumerated() {
            let frac = targetApps.isEmpty ? 1.0 : Double(idx) / Double(targetApps.count)
            onProgress("备份 \(idx + 1)/\(targetApps.count)：\(app.displayName)", frac)

            if !includeApks {
                entries.append(BackupAppEntry(
                    packageName: app.packageName,
                    label: app.displayName,
                    versionName: app.version,
                    versionCode: app.code,
                    archiveFile: nil,
                    sha256: nil,
                    sizeBytes: max(0, app.bytes),
                    hasSplits: app.paths.count > 1,
                    obbCount: app.obb.count,
                    obbReadable: app.obbReadable,
                    note: "仅清单快照"
                ))
                continue
            }

            let expectedFile = packagesDir.appendingPathComponent(app.exportName)
            if incremental,
               let prev = previousByPkg[app.packageName],
               prev.versionCode == app.code,
               fm.fileExists(atPath: expectedFile.path),
               let currentHash = try? Self.sha256File(expectedFile),
               currentHash == prev.sha256 {
                entries.append(prev)
                skipped.append("\(app.displayName)（版本未变且校验一致，增量跳过）")
                continue
            }

            if !app.obbReadable {
                inaccessible.append("\(app.displayName) (\(app.packageName))：OBB 目录不可读，仅导出安装包。")
            }

            do {
                if fm.fileExists(atPath: expectedFile.path) {
                    // Preserve non-overwrite rule: write to versioned filename if conflict
                    let altDir = packagesDir.appendingPathComponent("v\(app.code)", isDirectory: true)
                    try fm.createDirectory(at: altDir, withIntermediateDirectories: true)
                    _ = try await exportPackage(app, device: device, directory: altDir)
                    let exportedURL = altDir.appendingPathComponent(app.exportName)
                    let hash = try Self.sha256File(exportedURL)
                    let size = Int64((try? exportedURL.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
                    entries.append(BackupAppEntry(
                        packageName: app.packageName,
                        label: app.displayName,
                        versionName: app.version,
                        versionCode: app.code,
                        archiveFile: "packages/v\(app.code)/\(app.exportName)",
                        sha256: hash,
                        sizeBytes: size,
                        hasSplits: app.paths.count > 1,
                        obbCount: app.obb.count,
                        obbReadable: app.obbReadable,
                        note: "已保留旧版本，新版存于子目录"
                    ))
                } else {
                    _ = try await exportPackage(app, device: device, directory: packagesDir)
                    let hash = try Self.sha256File(expectedFile)
                    let size = Int64((try? expectedFile.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
                    entries.append(BackupAppEntry(
                        packageName: app.packageName,
                        label: app.displayName,
                        versionName: app.version,
                        versionCode: app.code,
                        archiveFile: "packages/\(app.exportName)",
                        sha256: hash,
                        sizeBytes: size,
                        hasSplits: app.paths.count > 1,
                        obbCount: app.obb.count,
                        obbReadable: app.obbReadable,
                        note: app.obbReadable ? nil : "OBB 不可读"
                    ))
                }
            } catch {
                skipped.append("\(app.displayName) 导出失败：\(error.localizedDescription)")
            }
        }

        if includeReadableConfig {
            onProgress("备份头显可读的 OmniQuest 配置导出文件…", 0.95)
            let remoteConfigPaths = [
                "/sdcard/Download/OmniKey.json",
                "/sdcard/Download/OmniKey-profile.json",
                "/sdcard/Download/OmniQuest-Config"
            ]
            for remote in remoteConfigPaths {
                if (try? await remotePathExists(serial: device.serial, remotePath: remote)) == true {
                    let leaf = (remote as NSString).lastPathComponent
                    let dest = configDir.appendingPathComponent(leaf)
                    if !fm.fileExists(atPath: dest.path) {
                        _ = await runRaw(["-s", device.serial, "pull", remote, dest.path], timeout: 60)
                    }
                }
            }
        }

        let manifest = BackupManifest(
            formatVersion: 1,
            createdAtISO: ISO8601DateFormatter().string(from: Date()),
            sourceDeviceModel: device.friendlyModel,
            sourceHardwareSerial: device.appScope.hardware,
            sourceAndroidVersion: device.androidVersion,
            sourceUser: device.appScope.user,
            includesApks: includeApks,
            includesReadableFiles: includeReadableConfig,
            includesOmniQuestConfig: includeReadableConfig,
            apps: entries,
            skippedItems: skipped,
            inaccessibleItems: inaccessible
        )

        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        let manifestData = try encoder.encode(manifest)
        try manifestData.write(to: manifestURL, options: .atomic)
        onProgress("备份完成", 1.0)
        return manifest
    }

    func dryRunRestoreBackup(device: DeviceInfo, backupDir: URL) async throws -> (manifest: BackupManifest, items: [RestoreDryRunItem]) {
        try await confirmDevice(device)
        let manifestURL = backupDir.appendingPathComponent("manifest.json")
        let data = try Data(contentsOf: manifestURL)
        let manifest = try JSONDecoder().decode(BackupManifest.self, from: data)

        var results: [RestoreDryRunItem] = []
        for entry in manifest.apps {
            guard let relPath = entry.archiveFile else {
                results.append(RestoreDryRunItem(
                    packageName: entry.packageName,
                    label: entry.label,
                    archiveFile: "",
                    status: "仅清单记录",
                    signatureMatch: true,
                    detail: "此条目不包含安装包文件",
                    canInstall: false
                ))
                continue
            }
            let fileURL = backupDir.appendingPathComponent(relPath)
            guard FileManager.default.fileExists(atPath: fileURL.path) else {
                results.append(RestoreDryRunItem(
                    packageName: entry.packageName,
                    label: entry.label,
                    archiveFile: relPath,
                    status: "文件缺失",
                    signatureMatch: false,
                    detail: "备份目录中找不到 \(relPath)",
                    canInstall: false
                ))
                continue
            }
            if let expectedSha = entry.sha256, let actualSha = try? Self.sha256File(fileURL), actualSha != expectedSha {
                results.append(RestoreDryRunItem(
                    packageName: entry.packageName,
                    label: entry.label,
                    archiveFile: relPath,
                    status: "校验不通过",
                    signatureMatch: false,
                    detail: "SHA-256 与备份清单不符，文件可能已损坏",
                    canInstall: false
                ))
                continue
            }

            // Stage and run QuestPackages check dry-run on target device
            let ext = fileURL.pathExtension.lowercased()
            let remote = "/data/local/tmp/oq-\(UUID().uuidString)." + (ext == "apk" ? "apk" : "zip")
            do {
                _ = try await run(["-s", device.serial, "push", fileURL.path, remote], timeout: 300)
                let checkOut = try await performPackageCommand(
                    device,
                    args: ["check", String(device.appScope.user), remote],
                    marker: "OQ_CHECK_JSON "
                )
                _ = await runRaw(["-s", device.serial, "shell", "rm -f \(remote)"])

                struct CheckReport: Decodable {
                    let packageName: String
                    let versionCode: Int64
                    let installedVersionCode: Int64
                    let signatureMatch: Bool
                    let apkCount: Int
                    let obbCount: Int
                    let skippedVariants: [String]
                }
                if let parsed = try? JSONDecoder().decode(CheckReport.self, from: Data(checkOut.utf8)) {
                    let variantNote = parsed.skippedVariants.isEmpty ? "" : " · 自动跳过不兼容变体 \(parsed.skippedVariants.count) 个"
                    let statusText = !parsed.signatureMatch
                        ? "签名冲突"
                        : (parsed.installedVersionCode == parsed.versionCode ? "同版本已安装" : "可恢复安装")
                    results.append(RestoreDryRunItem(
                        packageName: entry.packageName,
                        label: entry.label,
                        archiveFile: relPath,
                        status: statusText,
                        signatureMatch: parsed.signatureMatch,
                        detail: "APK \(parsed.apkCount) 个，OBB \(parsed.obbCount) 个\(variantNote)",
                        canInstall: parsed.signatureMatch
                    ))
                } else {
                    results.append(RestoreDryRunItem(
                        packageName: entry.packageName,
                        label: entry.label,
                        archiveFile: relPath,
                        status: "可恢复安装",
                        signatureMatch: true,
                        detail: "预检通过",
                        canInstall: true
                    ))
                }
            } catch {
                _ = await runRaw(["-s", device.serial, "shell", "rm -f \(remote)"])
                results.append(RestoreDryRunItem(
                    packageName: entry.packageName,
                    label: entry.label,
                    archiveFile: relPath,
                    status: "冲突/跳过",
                    signatureMatch: false,
                    detail: error.localizedDescription,
                    canInstall: false
                ))
            }
        }
        return (manifest, results)
    }
}
