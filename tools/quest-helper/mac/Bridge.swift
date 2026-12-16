import Foundation
import CryptoKit

struct Issue: LocalizedError {
    let message: String
    init(_ text: String) { message = text }
    var errorDescription: String? { message }
}

struct Release: Decodable {
    let tag_name: String
    let assets: [Asset]
    struct Asset: Decodable {
        let name: String
        let browser_download_url: String
        let digest: String?
        let size: Int
    }
    func apk() throws -> Asset {
        let matches = assets.filter {
            let name = $0.name.lowercased()
            return name.hasPrefix("omniquest") && name.hasSuffix(".apk") &&
                !name.contains("debug") && !name.contains("omnispace") && !name.contains("test") &&
                $0.browser_download_url.hasPrefix("https://github.com/Mashiro000/OmniQuest/releases/download/")
        }
        guard matches.count == 1, let one = matches.first, one.digest?.hasPrefix("sha256:") == true else {
            throw Issue("发布页没有唯一且可校验的正式版 APK，请检查 GitHub Release。")
        }
        return one
    }
}

struct Device {
    let serial: String
    let model: String
    let installed: Bool
}

final class Bridge {
    #if HELPER_TEST
    let package = "com.mashiro.omniquest.helpertest"
    #else
    let package = "com.mashiro.omniquest"
    #endif
    let fm = FileManager.default
    let tmp = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
    var adb = ""
    init() throws { try fm.createDirectory(at: tmp, withIntermediateDirectories: true) }
    deinit { try? fm.removeItem(at: tmp) }

    @discardableResult
    func run(_ path: String, _ args: [String], seconds: Int = 12) throws -> String {
        let proc = Process()
        proc.executableURL = URL(fileURLWithPath: path)
        proc.arguments = args
        let output = tmp.appendingPathComponent(UUID().uuidString)
        fm.createFile(atPath: output.path, contents: nil)
        defer { try? fm.removeItem(at: output) }
        let handle = try FileHandle(forWritingTo: output)
        defer { try? handle.close() }
        proc.standardOutput = handle
        proc.standardError = handle
        let done = DispatchSemaphore(value: 0)
        proc.terminationHandler = { _ in done.signal() }
        try proc.run()
        if done.wait(timeout: .now() + .seconds(seconds)) == .timedOut {
            if proc.isRunning { proc.terminate() }
            throw Issue("操作超时，请检查 USB 连接或网络后重试。")
        }
        let text = try String(contentsOf: output, encoding: .utf8).trimmingCharacters(in: .whitespacesAndNewlines)
        guard proc.terminationStatus == 0 else {
            if text.contains("unauthorized") { throw Issue("请戴上头显，允许这台电脑进行 USB 调试。") }
            if text.contains("more than one") { throw Issue("检测到多台 USB 设备，请只连接一台 Quest。") }
            if text.contains("offline") { throw Issue("设备离线，请解锁头显并重新插拔数据线。") }
            if text.contains("no devices") || text.contains("no device") || text.contains("device '-d' not found") {
                throw Issue("请用 USB 数据线连接 Quest，并开启开发者模式。")
            }
            if text.contains("UPDATE_INCOMPATIBLE") { throw Issue("安装签名不一致，已保留原应用和数据。") }
            throw Issue(String(text.suffix(260)))
        }
        return text
    }

    func download(_ url: String, _ file: URL) throws {
        try run("/usr/bin/curl", ["--proto","=https","--proto-redir","=https","-fsSL","--retry","2","--connect-timeout","15","--max-time","300","-A","OmniQuest-Helper/1.0","-o",file.path,url], seconds: 360)
    }

    func verify(_ file: URL, _ digest: String, size: Int? = nil) throws {
        let data = try Data(contentsOf: file, options: .mappedIfSafe)
        let hash = SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
        guard hash == digest, size == nil || data.count == size else { throw Issue("下载文件校验失败，已中止操作。") }
    }

    func prepare() throws {
        guard let binary = Bundle.main.executableURL?.deletingLastPathComponent().appendingPathComponent("adb"),
              fm.isExecutableFile(atPath: binary.path) else { throw Issue("缺少内置 ADB，请完整解压助手。") }
        adb = binary.path
    }

    func detect() throws -> Device {
        let id = try run(adb, ["-d","get-serialno"]).components(separatedBy: .newlines).last ?? ""
        guard id.range(of: #"^[A-Za-z0-9._-]+$"#, options: .regularExpression) != nil, id != "unknown" else {
            throw Issue("未检测到已授权的 Quest，请检查 USB 调试授权。")
        }
        let model = try run(adb, ["-s",id,"shell","getprop","ro.product.model"])
        let maker = try run(adb, ["-s",id,"shell","getprop","ro.product.manufacturer"])
        guard ["oculus","meta"].contains(maker.lowercased()), model.lowercased().contains("quest") else {
            throw Issue("当前 USB 设备不是 Meta Quest，未执行操作。")
        }
        let apps = try run(adb, ["-s",id,"shell","pm","list","packages",package])
        return Device(serial: id, model: model, installed: apps.components(separatedBy: .newlines).contains("package:" + package))
    }

    func latest(_ status: (String) -> Void) throws -> URL {
        let meta = tmp.appendingPathComponent("release.json")
        try download("https://api.github.com/repos/Mashiro000/OmniQuest/releases/latest", meta)
        let release = try JSONDecoder().decode(Release.self, from: Data(contentsOf: meta))
        let asset = try release.apk()
        status("正在下载 \(release.tag_name) · \(asset.size / 1_000_000) MB")
        let file = tmp.appendingPathComponent("OmniQuest.apk")
        try download(asset.browser_download_url, file)
        status("正在核对 SHA-256…")
        try verify(file, String((asset.digest ?? "").dropFirst(7)), size: asset.size)
        return file
    }

    func perform(_ action: String, device: Device, apk: URL? = nil) throws -> String {
        let current = try detect()
        guard current.serial == device.serial else { throw Issue("设备已切换，操作已取消。") }
        let prefix = ["-s", current.serial]
        if action == "install", let file = apk {
            let result = try run(adb, prefix + ["install","-r",file.path], seconds: 180)
            let after = try detect()
            guard result.contains("Success"), after.serial == device.serial, after.installed else { throw Issue("安装未完成，请检查头显空间和签名。") }
            return "已安装最新版 OmniQuest。"
        }
        guard current.installed else { throw Issue("未安装 OmniQuest 正式版。") }
        try run(adb, prefix + ["shell","am","force-stop",package])
        if action == "stop" { return "已停止 OmniQuest，应用数据已保留。" }
        guard action == "remove" else { throw Issue("未知操作") }
        let result = try run(adb, prefix + ["uninstall",package], seconds: 60)
        let after = try detect()
        guard result.contains("Success"), after.serial == device.serial, !after.installed else { throw Issue("无法确认卸载结果，请检查连接。") }
        return "已卸载 OmniQuest 正式版。"
    }
}
