import CryptoKit
import Foundation

struct AppScope: Equatable {
    let hardware: String
    let user: Int
    let language: String

    var key: String { digest("\(hardware)|\(user)") }
    func digest(_ text: String) -> String {
        SHA256.hash(data: Data(text.utf8)).map { String(format: "%02x", $0) }.joined()
    }
    func cacheName(_ item: QuestAppItem) -> String {
        digest("icons-v1|\(language)|\(item.packageName)|\(item.code)|\(item.updated)|\(item.paths.first ?? "")") + ".png"
    }
}

struct QuestAppItem: Identifiable, Decodable, Equatable {
    let packageName: String
    let label: String
    let version: String
    let code: Int64
    let installed: Int64
    let updated: Int64
    let system: Bool
    let category: String
    let paths: [String]
    let bytes: Int64
    let obb: [String]
    let obbReadable: Bool
    var iconURL: URL?

    var id: String { packageName }
    var isOmniQuest: Bool { packageName == AdbService.omniPackageName }
    var displayName: String { label.isEmpty ? packageName : label }
    var isVR: Bool { category == "com.oculus.intent.category.VR" }
    var kind: String {
        if system { return "系统" }
        if isVR { return "VR" }
        if category == "com.omniquest.intent.category.TOOL" { return "工具" }
        return category.isEmpty ? "其他" : "应用"
    }
    var sizeText: String { bytes > 0 ? formatBytes(bytes) : "未知" }
    var versionText: String { version.isEmpty ? (code > 0 ? String(code) : "未知") : version }
    var canUninstall: Bool { !system && updated > 0 }
    var bundle: Bool { paths.count > 1 || !obb.isEmpty }
    var exportName: String { packageName + (bundle ? ".apks" : ".apk") }
    var fallbackIcon: String { isVR ? "visionpro" : system ? "gearshape" : "app" }
    var artwork: URL? {
        guard let resources = Bundle.main.resourceURL else { return nil }
        let url = resources.appendingPathComponent("artwork/\(packageName).png")
        return FileManager.default.fileExists(atPath: url.path) ? url : nil
    }

    func dateText(_ ms: Int64) -> String {
        guard ms > 0 else { return "未知" }
        return Date(timeIntervalSince1970: Double(ms)/1000).formatted(date: .abbreviated, time: .shortened)
    }

    static func validPackage(_ name: String) -> Bool {
        name.range(of: #"^[a-zA-Z0-9_]+(\.[a-zA-Z0-9_]+)*$"#, options: .regularExpression) != nil
    }

    static func basic(_ line: Substring, system: Bool) -> QuestAppItem? {
        guard line.hasPrefix("package:"), let eq = line.lastIndex(of: "=") else { return nil }
        let name = String(line[line.index(after: eq)...])
        guard validPackage(name) else { return nil }
        return QuestAppItem(packageName: name, label: name, version: "", code: 0,
                            installed: 0, updated: 0, system: system, category: "",
                            paths: [String(line[..<eq].dropFirst(8))], bytes: -1, obb: [], obbReadable: false)
    }
}

struct CatalogPage<T: Decodable>: Decodable {
    let user: Int
    let language: String
    let items: [T]
}

private struct AppIconRecord: Decodable {
    let packageName: String
    let updated: Int64
    let png: String
}

extension AdbService {
    static func libraryError(_ message: String, detail: String? = nil) -> AdbError {
        AdbError(title: "应用管理", message: message, suggestion: "请刷新应用列表后再试。", detail: detail)
    }

    func appScope(_ serial: String) async throws -> AppScope {
        let reply = try await shell(serial, "getprop ro.serialno; am get-current-user; settings get system system_locales")
        let parts = reply.components(separatedBy: .newlines)
        guard parts.count >= 2, let user = Int(parts[1]), user >= 0 else {
            throw Self.libraryError("无法确认当前头显用户。", detail: reply)
        }
        return AppScope(hardware: parts[0].isEmpty ? serial : parts[0], user: user, language: parts.last ?? "")
    }

    func confirmDevice(_ device: DeviceInfo) async throws {
        guard try await appScope(device.serial) == device.appScope else {
            throw Self.libraryError("头显或当前用户已切换，本次操作已停止。")
        }
    }

    func withHelper<T>(_ serial: String, _ block: (String) async throws -> T) async throws -> T {
        let name = "oq-\(UUID().uuidString).dex"
        let local = FileManager.default.temporaryDirectory.appendingPathComponent(name)
        let remote = "/data/local/tmp/" + name
        try resolveVerifierData().write(to: local)
        defer { try? FileManager.default.removeItem(at: local) }
        do {
            _ = try await run(["-s", serial, "push", local.path, remote], timeout: 20)
            let result = try await block("chmod 444 \(remote) && CLASSPATH=\(remote) app_process /system/bin")
            _ = await runRaw(["-s", serial, "shell", "rm -f \(remote)"])
            return result
        } catch {
            _ = await runRaw(["-s", serial, "shell", "rm -f \(remote)"])
            throw error
        }
    }

    func catalog<T: Decodable>(_ type: T.Type, device: DeviceInfo, helper: String, args: [String]) async throws -> CatalogPage<T> {
        let command = helper + " QuestCatalog " + args.map(escapeShellArg).joined(separator: " ")
        let output = try await shell(device.serial, command, timeout: 45)
        guard let line = output.split(separator: "\n").last(where: { $0.hasPrefix("OQ_JSON ") }) else {
            throw Self.libraryError("头显未返回应用信息。", detail: String(output.prefix(600)))
        }
        let page = try JSONDecoder().decode(CatalogPage<T>.self, from: Data(line.dropFirst(8).utf8))
        guard page.user == device.appScope.user else { throw Self.libraryError("头显用户已更改。") }
        return page
    }

    func basicApps(_ device: DeviceInfo, includeSystem: Bool) async throws -> [QuestAppItem] {
        try await confirmDevice(device)
        let user = device.appScope.user
        let output = try await shell(device.serial, "pm list packages -3 -f --user \(user)")
        var list = output.split(separator: "\n").compactMap { QuestAppItem.basic($0, system: false) }
        if includeSystem {
            let system = try await shell(device.serial, "pm list packages -s -f --user \(user)")
            list += system.split(separator: "\n").compactMap { QuestAppItem.basic($0, system: true) }
        }
        return list
    }

    func loadCatalog(device: DeviceInfo, includeSystem: Bool,
                     publish: @escaping @MainActor ([QuestAppItem]) -> Void) async throws {
        let scope = device.appScope
        let fm = FileManager.default
        let directory = fm.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("com.mashiro.omniquest.companion/icons/\(scope.key)")
        try? fm.createDirectory(at: directory, withIntermediateDirectories: true)
        try await withHelper(device.serial) { helper in
            let page = try await catalog(QuestAppItem.self, device: device, helper: helper,
                                         args: ["list", includeSystem ? "all" : "user"])
            var items = page.items.filter { QuestAppItem.validPackage($0.packageName) }
            let localeScope = AppScope(hardware: scope.hardware, user: scope.user, language: page.language)
            let files = items.map { directory.appendingPathComponent(localeScope.cacheName($0)) }
            if includeSystem {
                let keep = Set(files.map(\.lastPathComponent))
                for f in (try? fm.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)) ?? []
                    where f.pathExtension == "png" && !keep.contains(f.lastPathComponent) {
                    try? fm.removeItem(at: f)
                }
            }
            var missing: [Int] = []
            for index in items.indices {
                let cover = items[index].artwork
                if items[index].isVR, let cover {
                    items[index].iconURL = cover
                } else if fm.fileExists(atPath: files[index].path) {
                    items[index].iconURL = files[index]
                } else {
                    items[index].iconURL = cover
                    missing.append(index)
                }
            }
            try Task.checkCancellation()
            await publish(items)
            for start in stride(from: 0, to: missing.count, by: 24) {
                try Task.checkCancellation()
                let batch = missing[start..<min(start + 24, missing.count)]
                let icons = try await catalog(AppIconRecord.self, device: device, helper: helper,
                                              args: ["icons"] + batch.map { items[$0].packageName })
                guard icons.language == page.language else { throw Self.libraryError("头显语言已更改。") }
                for index in batch {
                    guard let record = icons.items.first(where: { $0.packageName == items[index].packageName }),
                          record.updated == items[index].updated,
                          let png = Data(base64Encoded: record.png),
                          png.starts(with: [137,80,78,71,13,10,26,10]) else { continue }
                    do {
                        try png.write(to: files[index], options: .atomic)
                        items[index].iconURL = files[index]
                    } catch { continue }
                }
                try Task.checkCancellation()
                await publish(items)
            }
        }
    }
}
