import Foundation

extension AdbService {
    func performPackageCommand(_ device: DeviceInfo, args: [String], marker: String) async throws -> String {
        try await confirmDevice(device)
        return try await withHelper(device.serial) { helper in
            let cmd = helper + " QuestPackages " + args.map(escapeShellArg).joined(separator: " ")
            let (ok, output) = await runRaw(["-s", device.serial, "shell", cmd], timeout: 1800)
            if let error = output.components(separatedBy: "OQ_ERROR ").last, output.contains("OQ_ERROR ") {
                throw Self.libraryError(String(error.prefix(500)))
            }
            guard ok, let result = output.split(separator: "\n").first(where: { $0.hasPrefix(marker) }) else {
                throw AdbError.translated(output)
            }
            return String(result.dropFirst(marker.count))
        }
    }

    func installPackage(device: DeviceInfo, source: URL, activate: Bool) async throws -> String {
        let ext = source.pathExtension.lowercased()
        guard ["apk", "apks", "xapk", "apkm"].contains(ext), source.isFileURL,
              (try? source.resourceValues(forKeys: [.isRegularFileKey]))?.isRegularFile == true else {
            throw Self.libraryError("请选择 APK、APKS、XAPK 或 APKM 安装包。")
        }
        try await confirmDevice(device)
        let remote = "/data/local/tmp/oq-\(UUID().uuidString)." + (ext == "apk" ? "apk" : "zip")
        let answer: String
        do {
            _ = try await run(["-s", device.serial, "push", source.path, remote], timeout: 1800)
            answer = try await performPackageCommand(device,
                args: ["install", String(device.appScope.user), remote], marker: "OQ_INSTALLED ")
        } catch {
            _ = await runRaw(["-s", device.serial, "shell", "rm -f \(remote)"])
            throw error
        }
        _ = await runRaw(["-s", device.serial, "shell", "rm -f \(remote)"])
        let pkg = String(answer.split(separator: " ").first ?? "")
        if pkg == Self.omniPackageName && activate {
            do { return try await self.activate(serial: device.serial) }
            catch { throw Self.libraryError("正式版已安装，自动激活未完成。\(error.localizedDescription)") }
        }
        return "已安装 \(pkg)"
    }

    func removePackage(_ app: QuestAppItem, device: DeviceInfo) async throws -> String {
        guard app.canUninstall else { throw Self.libraryError("无法卸载系统应用或未经核对的应用。") }
        let reply = try await performPackageCommand(device, args: ["uninstall", String(device.appScope.user),
            app.packageName, String(app.updated)], marker: "OQ_UNINSTALLED ")
        guard reply == app.packageName else { throw Self.libraryError("未收到卸载确认。") }
        return "已卸载 \(reply)"
    }

    func launchApp(_ app: QuestAppItem, device: DeviceInfo) async throws -> String {
        try await confirmDevice(device)
        let category = app.category.isEmpty ? "android.intent.category.LAUNCHER" : app.category
        let output = try await shell(device.serial,
            "am start --user \(device.appScope.user) -a android.intent.action.MAIN -c \(escapeShellArg(category)) -p \(escapeShellArg(app.id))")
        guard !output.contains("Error:"), !output.contains("Exception") else {
            throw Self.libraryError("该应用无法从启动器打开。", detail: output)
        }
        return "已在头显中启动 \(app.displayName)。"
    }

    func exportPackage(_ item: QuestAppItem, device: DeviceInfo, directory: URL) async throws -> String {
        try await confirmDevice(device)
        let latest = try await withHelper(device.serial) { helper in
            try await catalog(QuestAppItem.self, device: device, helper: helper, args: ["one", item.id])
        }
        guard let app = latest.items.first, app.id == item.id, app.updated == item.updated, !app.paths.isEmpty else {
            throw Self.libraryError("安装信息已变化，请重新选择。")
        }
        let fm = FileManager.default
        let destination = directory.appendingPathComponent(app.exportName)
        guard !fm.fileExists(atPath: destination.path) else { throw Self.libraryError("目标已存在，未覆盖 \(app.exportName)。") }
        let work = directory.appendingPathComponent(".oq-" + UUID().uuidString)
        let files = work.appendingPathComponent("files")
        try fm.createDirectory(at: files, withIntermediateDirectories: true)
        defer { try? fm.removeItem(at: work) }

        var received: Int64 = 0
        for (index, path) in app.paths.enumerated() {
            guard path.hasPrefix("/"), path.hasSuffix(".apk"), !path.contains("..") else {
                throw Self.libraryError("安装包路径无效。")
            }
            let local = files.appendingPathComponent(index == 0 ? "base.apk" : "split\(index).apk")
            _ = try await run(["-s", device.serial, "pull", path, local.path], timeout: 1800)
            received += Int64(try local.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0)
        }
        guard app.bytes < 0 || received == app.bytes else { throw Self.libraryError("分包字节数不符，已中止导出。") }
        let relative = "Android/obb/\(app.id)"
        if !app.obb.isEmpty {
            let folder = files.appendingPathComponent(relative)
            try fm.createDirectory(at: folder, withIntermediateDirectories: true)
            for name in app.obb {
                guard name.range(of: #"^[a-zA-Z0-9_.-]+\.[oO][bB][bB]$"#, options: .regularExpression) != nil else {
                    throw Self.libraryError("OBB 文件名不受支持。")
                }
                _ = try await run(["-s", device.serial, "pull", "/storage/emulated/\(device.appScope.user)/\(relative)/\(name)",
                                   folder.appendingPathComponent(name).path], timeout: 3600)
            }
        }
        let payload: URL
        if app.bundle {
            payload = work.appendingPathComponent("archive.zip")
            let zip = Process()
            zip.executableURL = URL(fileURLWithPath: "/usr/bin/zip")
            zip.currentDirectoryURL = files
            zip.arguments = ["-0", "-q", "-r", payload.path, "."]
            try zip.run()
            zip.waitUntilExit()
            guard zip.terminationStatus == 0 else { throw Self.libraryError("无法生成分包归档，请检查电脑可用空间。") }
        } else {
            payload = files.appendingPathComponent("base.apk")
        }
        try fm.moveItem(at: payload, to: destination)
        return app.exportName + (app.obbReadable ? "" : "（仅安装包，OBB 目录不可读）")
    }
}

enum AppJob {
    case install(URL)
    case export(QuestAppItem, URL)
    case remove(QuestAppItem)

    var verb: String {
        switch self {
        case .install: return "安装"
        case .export: return "导出"
        case .remove: return "卸载"
        }
    }

    var name: String {
        switch self {
        case .install(let file): return file.lastPathComponent
        case .export(let app, _), .remove(let app): return app.displayName
        }
    }
}
