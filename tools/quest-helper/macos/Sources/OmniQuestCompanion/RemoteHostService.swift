import AppKit
import ApplicationServices
import CoreGraphics
import Foundation
import Network
import Security

private struct TrustedDeviceRecord: Codable {
    let deviceId: String
    var deviceName: String
    let token: String
    let pairedAtMs: Int64
}

private final class PeerSession: @unchecked Sendable {
    let id = UUID()
    let connection: NWConnection
    var deviceId: String = ""
    var deviceName: String = "Quest 头显"
    var isPaired: Bool = false
    var receiveBuffer = Data()

    init(connection: NWConnection) {
        self.connection = connection
    }

    var displayLabel: String {
        let host = connection.endpoint.debugDescription
        return isPaired ? "\(deviceName) (\(host))" : "待配对 (\(host))"
    }
}

@MainActor
final class RemoteHostService: ObservableObject {
    @Published var isBroadcasting = false
    @Published var port: UInt16 = 45880
    @Published var pairingCode: String = RemoteHostService.generateCode()
    @Published var localIP: String = RemoteHostService.detectLocalIP()
    @Published var screenRecordingGranted: Bool = false
    @Published var accessibilityGranted: Bool = false
    @Published var statusText: String = "未开启"
    @Published var connectedPeers: [String] = []
    @Published var isCasting: Bool = false

    let hostName: String = Host.current().localizedName ?? "我的 Mac"
    let hostId: String
    private let osVersion: String = ProcessInfo.processInfo.operatingSystemVersionString
    private var listener: NWListener?
    private var udpListener: NWListener?
    private var peers: [UUID: PeerSession] = [:]
    private var trustedDevices: [String: TrustedDeviceRecord] = [:]
    private var permissionTimer: Timer?
    private let networkQueue = DispatchQueue(label: "com.omniquest.companion.remote")
    private var castStreamers: [Int: DesktopCastStreamer] = [:]
    private var lastActiveSlot: Int = 0
    private let virtualDisplayManager = VirtualDisplayManager()
    private let crossScreenController = MacCrossScreenController()
    private var micReceiver: MacMicReceiver?

    private static let hostIdKey = "omniquest_remote_host_id"
    private static let trustedDevicesKey = "omniquest_remote_trusted_devices"
    private static let autoBroadcastKey = "omniquest_remote_broadcast_enabled"
    private static let discoveryUdpPort: UInt16 = 45881

    init() {
        let defaults = UserDefaults.standard
        if let saved = defaults.string(forKey: Self.hostIdKey), !saved.isEmpty {
            hostId = saved
        } else {
            let fresh = UUID().uuidString
            defaults.set(fresh, forKey: Self.hostIdKey)
            hostId = fresh
        }
        trustedDevices = Self.loadTrustedDevices()
        refreshPermissions()

        // Default to keeping LAN broadcast enabled across restarts unless user explicitly turned it off
        let shouldAutoStart: Bool
        if defaults.object(forKey: Self.autoBroadcastKey) == nil {
            shouldAutoStart = true
            defaults.set(true, forKey: Self.autoBroadcastKey)
        } else {
            shouldAutoStart = defaults.bool(forKey: Self.autoBroadcastKey)
        }
        if shouldAutoStart {
            start(persistPreference: false)
        }
    }

    func refreshPermissions() {
        let prevScreen = screenRecordingGranted
        let prevAx = accessibilityGranted
        screenRecordingGranted = CGPreflightScreenCaptureAccess()
        accessibilityGranted = AXIsProcessTrusted()
        if accessibilityGranted {
            crossScreenController.retryInstallTapIfNeeded()
        }
        localIP = Self.detectLocalIP()
        if prevScreen != screenRecordingGranted || prevAx != accessibilityGranted {
            broadcastStatusToPairedPeers()
        }
    }

    func requestScreenRecording() {
        _ = CGRequestScreenCaptureAccess()
        if let url = URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_ScreenCapture") {
            NSWorkspace.shared.open(url)
        }
        refreshPermissions()
        broadcastStatusToPairedPeers()
    }

    func requestAccessibility() {
        let options = [kAXTrustedCheckOptionPrompt.takeUnretainedValue() as String: true] as CFDictionary
        _ = AXIsProcessTrustedWithOptions(options)
        if let url = URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_Accessibility") {
            NSWorkspace.shared.open(url)
        }
        refreshPermissions()
        broadcastStatusToPairedPeers()
    }

    func regenerateCode() {
        pairingCode = Self.generateCode()
    }

    func revokeAllTrustedDevices() {
        trustedDevices.removeAll()
        Self.saveTrustedDevices(trustedDevices)
        stopCasting()
        for peer in peers.values {
            peer.connection.cancel()
        }
        peers.removeAll()
        syncPeerList()
    }

    func start(persistPreference: Bool = true) {
        if persistPreference {
            UserDefaults.standard.set(true, forKey: Self.autoBroadcastKey)
        }
        guard !isBroadcasting else { return }
        refreshPermissions()
        do {
            let params = NWParameters.tcp
            params.includePeerToPeer = true
            let newListener = try NWListener(using: params, on: NWEndpoint.Port(rawValue: port) ?? .any)
            newListener.service = NWListener.Service(
                name: hostName,
                type: "_omniquest-pc._tcp",
                domain: "local.",
                txtRecord: NWTXTRecord([
                    "os": "macos",
                    "name": hostName,
                    "hostId": hostId,
                    "ip": localIP,
                    "v": "1"
                ])
            )
            newListener.stateUpdateHandler = { [weak self] state in
                Task { @MainActor in
                    guard let self else { return }
                    switch state {
                    case .ready:
                        if let actualPort = newListener.port?.rawValue {
                            self.port = actualPort
                        }
                        self.isBroadcasting = true
                        self.statusText = "正在局域网广播 · 等待头显发现"
                        self.startPermissionMonitor()
                        self.startUdpDiscoveryResponder()
                    case .failed(let err):
                        self.isBroadcasting = false
                        self.stopPermissionMonitor()
                        self.stopUdpDiscoveryResponder()
                        self.statusText = "启动失败：\(err.localizedDescription)"
                    case .cancelled:
                        self.isBroadcasting = false
                        self.stopPermissionMonitor()
                        self.stopUdpDiscoveryResponder()
                        self.statusText = "已停止"
                    default:
                        break
                    }
                }
            }
            newListener.newConnectionHandler = { [weak self] conn in
                Task { @MainActor in
                    self?.acceptConnection(conn)
                }
            }
            newListener.start(queue: networkQueue)
            listener = newListener
        } catch {
            statusText = "无法启动监听：\(error.localizedDescription)"
            isBroadcasting = false
        }
    }

    func stop(persistPreference: Bool = true) {
        if persistPreference {
            UserDefaults.standard.set(false, forKey: Self.autoBroadcastKey)
        }
        stopCasting()
        crossScreenController.stop()
        micReceiver?.stop()
        micReceiver = nil
        virtualDisplayManager.destroyAll()
        stopPermissionMonitor()
        stopUdpDiscoveryResponder()
        for peer in peers.values {
            peer.connection.cancel()
        }
        peers.removeAll()
        listener?.cancel()
        listener = nil
        isBroadcasting = false
        connectedPeers.removeAll()
        statusText = "已停止"
    }

    func toggle() {
        if isBroadcasting { stop(persistPreference: true) } else { start(persistPreference: true) }
    }

    private func stopCasting(slot: Int? = nil) {
        if let slot {
            castStreamers[slot]?.stop()
            castStreamers.removeValue(forKey: slot)
        } else {
            for streamer in castStreamers.values {
                streamer.stop()
            }
            castStreamers.removeAll()
        }
        isCasting = !castStreamers.isEmpty
    }

    private func startUdpDiscoveryResponder() {
        stopUdpDiscoveryResponder()
        let params = NWParameters.udp
        params.allowLocalEndpointReuse = true
        guard let udpPort = NWEndpoint.Port(rawValue: Self.discoveryUdpPort),
              let listener = try? NWListener(using: params, on: udpPort) else {
            return
        }
        listener.newConnectionHandler = { [weak self] conn in
            conn.start(queue: self?.networkQueue ?? .global())
            conn.receiveMessage { data, _, _, _ in
                guard let self, let data,
                      let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                      (obj["type"] as? String) == "discover" else {
                    conn.cancel()
                    return
                }
                Task { @MainActor in
                    let reply: [String: Any] = [
                        "type": "announce",
                        "hostId": self.hostId,
                        "hostName": self.hostName,
                        "os": "macos",
                        "osVersion": self.osVersion,
                        "ip": self.localIP,
                        "port": Int(self.port),
                        "v": 1
                    ]
                    if let bytes = try? JSONSerialization.data(withJSONObject: reply) {
                        conn.send(content: bytes, completion: .contentProcessed { _ in
                            conn.cancel()
                        })
                    } else {
                        conn.cancel()
                    }
                }
            }
        }
        listener.start(queue: networkQueue)
        udpListener = listener
    }

    private func stopUdpDiscoveryResponder() {
        udpListener?.cancel()
        udpListener = nil
    }

    private func startPermissionMonitor() {
        stopPermissionMonitor()
        permissionTimer = Timer.scheduledTimer(withTimeInterval: 2.0, repeats: true) { [weak self] _ in
            Task { @MainActor in
                guard let self, self.isBroadcasting else { return }
                self.refreshPermissions()
            }
        }
    }

    private func stopPermissionMonitor() {
        permissionTimer?.invalidate()
        permissionTimer = nil
    }

    private func acceptConnection(_ conn: NWConnection) {
        let peer = PeerSession(connection: conn)
        peers[peer.id] = peer
        syncPeerList()

        conn.stateUpdateHandler = { [weak self] state in
            Task { @MainActor in
                guard let self else { return }
                switch state {
                case .failed, .cancelled:
                    self.peers.removeValue(forKey: peer.id)
                    if !self.peers.values.contains(where: { $0.isPaired }) {
                        self.stopCasting()
                        self.crossScreenController.stop()
                        self.micReceiver?.stop()
                        self.micReceiver = nil
                    }
                    self.syncPeerList()
                default:
                    break
                }
            }
        }
        conn.start(queue: networkQueue)
        receiveNextChunk(from: peer)
    }

    private func receiveNextChunk(from peer: PeerSession) {
        peer.connection.receive(minimumIncompleteLength: 1, maximumLength: 65536) { [weak self] data, _, isComplete, error in
            Task { @MainActor in
                guard let self else { return }
                if let data, !data.isEmpty {
                    peer.receiveBuffer.append(data)
                    self.drainLines(for: peer)
                }
                if isComplete || error != nil {
                    peer.connection.cancel()
                    self.peers.removeValue(forKey: peer.id)
                    if !self.peers.values.contains(where: { $0.isPaired }) {
                        self.stopCasting()
                        self.crossScreenController.stop()
                        self.micReceiver?.stop()
                        self.micReceiver = nil
                    }
                    self.syncPeerList()
                    return
                }
                if self.peers[peer.id] != nil {
                    self.receiveNextChunk(from: peer)
                }
            }
        }
    }

    private func drainLines(for peer: PeerSession) {
        let newline = Data([0x0A])
        while let range = peer.receiveBuffer.range(of: newline) {
            let lineData = peer.receiveBuffer.subdata(in: 0..<range.lowerBound)
            peer.receiveBuffer.removeSubrange(0..<range.upperBound)
            if !lineData.isEmpty {
                handleMessage(lineData, from: peer)
            }
        }
    }

    private func handleMessage(_ data: Data, from peer: PeerSession) {
        guard let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let type = object["type"] as? String else {
            return
        }

        switch type {
        case "pair":
            let code = (object["code"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let deviceId = (object["deviceId"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let resolvedId = deviceId.isEmpty ? UUID().uuidString : deviceId
            if let name = object["deviceName"] as? String, !name.trimmingCharacters(in: .whitespaces).isEmpty {
                peer.deviceName = name.trimmingCharacters(in: .whitespaces)
            }
            if code == pairingCode {
                let token = Self.generateAuthToken()
                let record = TrustedDeviceRecord(
                    deviceId: resolvedId,
                    deviceName: peer.deviceName,
                    token: token,
                    pairedAtMs: Int64(Date().timeIntervalSince1970 * 1000)
                )
                trustedDevices[resolvedId] = record
                Self.saveTrustedDevices(trustedDevices)

                peer.deviceId = resolvedId
                peer.isPaired = true
                refreshPermissions()
                syncPeerList()
                send(currentPayload(type: "pair_result", extra: [
                    "ok": true,
                    "token": token,
                    "message": "配对成功"
                ]), to: peer)
                send(currentPayload(type: "status"), to: peer)
                sendDisplayList(to: peer)
                sendWindowList(to: peer)
                sendInstalledApps(to: peer)
            } else {
                peer.isPaired = false
                syncPeerList()
                send([
                    "type": "pair_result",
                    "ok": false,
                    "message": "配对码不正确，请在 Mac 小帮手中核对 6 位配对码"
                ], to: peer)
            }

        case "auth":
            let deviceId = (object["deviceId"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let token = (object["token"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            if let name = object["deviceName"] as? String, !name.trimmingCharacters(in: .whitespaces).isEmpty {
                peer.deviceName = name.trimmingCharacters(in: .whitespaces)
            }
            if !deviceId.isEmpty, let saved = trustedDevices[deviceId], saved.token == token {
                var updated = saved
                updated.deviceName = peer.deviceName
                trustedDevices[deviceId] = updated
                Self.saveTrustedDevices(trustedDevices)

                peer.deviceId = deviceId
                peer.isPaired = true
                refreshPermissions()
                syncPeerList()
                send(currentPayload(type: "auth_result", extra: [
                    "ok": true,
                    "message": "免码重连成功"
                ]), to: peer)
                send(currentPayload(type: "status"), to: peer)
                sendDisplayList(to: peer)
                sendWindowList(to: peer)
                sendInstalledApps(to: peer)
            } else {
                peer.isPaired = false
                send([
                    "type": "auth_result",
                    "ok": false,
                    "reason": "TOKEN_INVALID",
                    "message": "配对凭证已失效，请重新输入 6 位配对码"
                ], to: peer)
            }

        case "unpair":
            let deviceId = (object["deviceId"] as? String ?? peer.deviceId).trimmingCharacters(in: .whitespacesAndNewlines)
            let token = (object["token"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            if !deviceId.isEmpty, (peer.isPaired || trustedDevices[deviceId]?.token == token) {
                trustedDevices.removeValue(forKey: deviceId)
                Self.saveTrustedDevices(trustedDevices)
            }
            peer.isPaired = false
            stopCasting()
            send(["type": "unpair_result", "ok": true], to: peer)
            syncPeerList()

        case "ping":
            let t = object["t"] ?? 0
            send(["type": "pong", "t": t], to: peer)

        case "refresh_status":
            guard peer.isPaired else { return }
            refreshPermissions()
            send(currentPayload(type: "status"), to: peer)
            sendDisplayList(to: peer)

        case "list_displays":
            guard peer.isPaired else { return }
            sendDisplayList(to: peer)

        case "list_windows":
            guard peer.isPaired else { return }
            sendWindowList(to: peer)

        case "list_installed_apps":
            guard peer.isPaired else { return }
            let force = (object["force"] as? Bool) ?? false
            sendInstalledApps(to: peer, forceRefresh: force)

        case "launch_app":
            guard peer.isPaired else { return }
            let bundleId = (object["bundleId"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let appPath = (object["path"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let maxW = (object["maxWidth"] as? Int) ?? 1920
            let maxH = (object["maxHeight"] as? Int) ?? 1080
            let fps = (object["fps"] as? Int) ?? 60
            let bitrateMbps = (object["bitrateMbps"] as? Int) ?? 14
            let codec = (object["codec"] as? String) ?? "hevc"
            let showCursor = (object["showCursor"] as? Bool) ?? true
            let audioMode = (object["audioMode"] as? String) ?? "headset"
            launchAndCastApp(
                peer: peer,
                bundleId: bundleId,
                appPath: appPath,
                maxWidth: maxW,
                maxHeight: maxH,
                fps: fps,
                bitrateMbps: bitrateMbps,
                codec: codec,
                showCursor: showCursor,
                audioMode: audioMode
            )

        case "resize_window":
            guard peer.isPaired else { return }
            let width = (object["width"] as? Int) ?? 0
            let height = (object["height"] as? Int) ?? 0
            let windowId = UInt32((object["windowId"] as? Int) ?? 0)
            guard width >= 360, height >= 260, let streamer = castStreamers[0] else { return }
            if streamer.resizeActiveWindow(width: width, height: height) {
                let maxW = (object["maxWidth"] as? Int) ?? 1920
                let maxH = (object["maxHeight"] as? Int) ?? 1080
                let fps = (object["fps"] as? Int) ?? 60
                let bitrateMbps = (object["bitrateMbps"] as? Int) ?? 14
                let codec = (object["codec"] as? String) ?? "hevc"
                let showCursor = (object["showCursor"] as? Bool) ?? true
                let audioMode = (object["audioMode"] as? String) ?? "headset"
                Task { @MainActor in
                    try? await Task.sleep(nanoseconds: 220_000_000)
                    self.startCastForPeer(
                        peer,
                        slot: 0,
                        maxWidth: maxW,
                        maxHeight: maxH,
                        fps: fps,
                        bitrateMbps: bitrateMbps,
                        codec: codec,
                        showCursor: showCursor,
                        audioMode: audioMode,
                        displayId: 0,
                        windowId: windowId
                    )
                }
            }

        case "set_virtual_display":
            guard peer.isPaired else { return }
            let enabled = (object["enabled"] as? Bool) ?? false
            let slot = (object["slot"] as? Int) ?? 1
            let width = (object["width"] as? Int) ?? 2560
            let height = (object["height"] as? Int) ?? 1440
            let fps = Double((object["fps"] as? Int) ?? 60)
            if enabled {
                let created = virtualDisplayManager.create(slot: slot, width: width, height: height, refreshRate: fps, hiDPI: true)
                Task { @MainActor in
                    try? await Task.sleep(nanoseconds: 500_000_000)
                    self.sendDisplayList(to: peer, extraMessage: created != nil ? "虚拟屏 \(slot) 已创建（\(width)×\(height)）" : "当前 macOS 暂不支持运行时虚拟显示器")
                }
            } else {
                stopCasting(slot: slot)
                virtualDisplayManager.destroy(slot: slot)
                Task { @MainActor in
                    try? await Task.sleep(nanoseconds: 350_000_000)
                    self.sendDisplayList(to: peer, extraMessage: "已关闭虚拟屏 \(slot)")
                }
            }

        case "create_virtual_screen":
            guard peer.isPaired else { return }
            let slot = (object["slot"] as? Int) ?? 1
            let width = (object["width"] as? Int) ?? 1920
            let height = (object["height"] as? Int) ?? 1080
            let fps = Double((object["fps"] as? Int) ?? 60)
            guard slot == 1 || slot == 2 else {
                send(["type": "virtual_screen_result", "ok": false, "slot": slot, "message": "最多只能添加 2 个虚拟扩展屏"], to: peer)
                return
            }
            let created = virtualDisplayManager.create(slot: slot, width: width, height: height, refreshRate: fps, hiDPI: true)
            Task { @MainActor in
                try? await Task.sleep(nanoseconds: 550_000_000)
                if let dispId = created {
                    self.send([
                        "type": "virtual_screen_result",
                        "ok": true,
                        "slot": slot,
                        "displayId": Int(dispId),
                        "width": width,
                        "height": height,
                        "message": "虚拟扩展屏 \(slot) 已就绪（\(width)×\(height)）"
                    ], to: peer)
                } else {
                    self.send([
                        "type": "virtual_screen_result",
                        "ok": false,
                        "slot": slot,
                        "message": "当前 macOS 无法创建虚拟扩展屏"
                    ], to: peer)
                }
                self.sendDisplayList(to: peer)
            }

        case "destroy_virtual_screen":
            guard peer.isPaired else { return }
            let slot = (object["slot"] as? Int) ?? 1
            stopCasting(slot: slot)
            virtualDisplayManager.destroy(slot: slot)
            Task { @MainActor in
                try? await Task.sleep(nanoseconds: 300_000_000)
                self.sendDisplayList(to: peer, extraMessage: "已销毁虚拟扩展屏 \(slot)")
            }

        case "request_permission":
            guard peer.isPaired else { return }
            let permission = object["permission"] as? String ?? ""
            switch permission {
            case "screen_recording":
                requestScreenRecording()
            case "accessibility":
                requestAccessibility()
            default:
                refreshPermissions()
            }
            send(currentPayload(type: "status"), to: peer)

        case "start_cast":
            guard peer.isPaired else { return }
            let slot = (object["slot"] as? Int) ?? 0
            let maxW = (object["maxWidth"] as? Int) ?? 1920
            let maxH = (object["maxHeight"] as? Int) ?? 1080
            let fps = (object["fps"] as? Int) ?? 60
            let bitrateMbps = (object["bitrateMbps"] as? Int) ?? 14
            let codec = (object["codec"] as? String) ?? "hevc"
            let showCursor = (object["showCursor"] as? Bool) ?? true
            // Only slot 0 streams system audio (captures global Mac mix); sub-screens mute stream to avoid echo
            let requestedAudio = (object["audioMode"] as? String) ?? "headset"
            let audioMode = (slot == 0) ? requestedAudio : "computer"
            let displayId = UInt32((object["displayId"] as? Int) ?? 0)
            let windowId = UInt32((object["windowId"] as? Int) ?? 0)
            startCastForPeer(
                peer,
                slot: slot,
                maxWidth: maxW,
                maxHeight: maxH,
                fps: fps,
                bitrateMbps: bitrateMbps,
                codec: codec,
                showCursor: showCursor,
                audioMode: audioMode,
                displayId: displayId,
                windowId: windowId
            )

        case "set_audio_mode":
            guard peer.isPaired else { return }
            let audioMode = (object["audioMode"] as? String) ?? "headset"
            castStreamers[0]?.updateAudioMode(audioMode)
            send(["type": "audio_mode_result", "ok": true, "audioMode": audioMode], to: peer)

        case "set_pc_input":
            guard peer.isPaired else { return }
            let enabled = (object["enabled"] as? Bool) ?? false
            let edge = (object["edge"] as? String) ?? "right"
            crossScreenController.onSendEvent = { [weak self] payload in
                Task { @MainActor in
                    guard let self else { return }
                    for p in self.peers.values where p.isPaired {
                        self.send(payload, to: p)
                    }
                }
            }
            crossScreenController.configure(enabled: enabled, edgeRaw: edge)
            send(["type": "pc_input_ack", "enabled": enabled, "edge": edge], to: peer)

        case "quest_input_return":
            guard peer.isPaired else { return }
            crossScreenController.returnToMac()

        case "start_mic_upload":
            guard peer.isPaired else { return }
            let sampleRate = (object["sampleRate"] as? Int) ?? 48000
            let channels = (object["channels"] as? Int) ?? 1
            let trustedSnapshot = trustedDevices
            micReceiver?.stop()
            let receiver = MacMicReceiver(tokenValidator: { devId, tok in
                trustedSnapshot[devId]?.token == tok
            })
            micReceiver = receiver
            Task { @MainActor in
                do {
                    let res = try await receiver.start(sampleRate: sampleRate, channels: channels)
                    self.send([
                        "type": "mic_upload_result",
                        "ok": true,
                        "micPort": Int(res.port),
                        "outputDevice": res.outputDeviceName,
                        "hasVirtualMic": res.hasVirtualMic,
                        "message": res.message
                    ], to: peer)
                } catch {
                    self.micReceiver?.stop()
                    self.micReceiver = nil
                    self.send([
                        "type": "mic_upload_result",
                        "ok": false,
                        "hasVirtualMic": false,
                        "message": error.localizedDescription
                    ], to: peer)
                }
            }

        case "stop_mic_upload":
            guard peer.isPaired else { return }
            micReceiver?.stop()
            micReceiver = nil
            send(["type": "mic_upload_stopped", "ok": true], to: peer)

        case "stop_cast":
            guard peer.isPaired else { return }
            let slot = object["slot"] as? Int
            if let s = slot, s >= 0 {
                stopCasting(slot: s)
                send(["type": "cast_stopped", "slot": s], to: peer)
            } else {
                stopCasting(slot: nil)
                send(["type": "cast_stopped", "slot": -1], to: peer)
            }
            syncPeerList()

        case "pointer":
            guard peer.isPaired else { return }
            let slot = (object["slot"] as? Int) ?? 0
            let action = object["action"] as? String ?? ""
            let x = (object["x"] as? Double) ?? 0.5
            let y = (object["y"] as? Double) ?? 0.5
            let button = (object["button"] as? Int) ?? 0
            let dx = (object["dx"] as? Double) ?? 0.0
            let dy = (object["dy"] as? Double) ?? 0.0
            let relative = (object["relative"] as? Bool) ?? false
            lastActiveSlot = slot
            (castStreamers[slot] ?? castStreamers[0] ?? castStreamers.values.first)?
                .injectPointer(action: action, x: x, y: y, button: button, dx: dx, dy: dy, relative: relative)

        case "key_text":
            guard peer.isPaired else { return }
            if let text = object["text"] as? String {
                (castStreamers[lastActiveSlot] ?? castStreamers[0] ?? castStreamers.values.first)?.injectText(text)
            }

        case "key_event":
            guard peer.isPaired else { return }
            let code = (object["code"] as? String) ?? ""
            let down = (object["down"] as? Bool) ?? true
            let modifiers = (object["modifiers"] as? [String]) ?? []
            if !code.isEmpty {
                (castStreamers[lastActiveSlot] ?? castStreamers[0] ?? castStreamers.values.first)?
                    .injectKeyEvent(codeName: code, down: down, modifiers: modifiers)
            }

        case "key_special":
            guard peer.isPaired else { return }
            if let key = object["key"] as? String {
                (castStreamers[lastActiveSlot] ?? castStreamers[0] ?? castStreamers.values.first)?.injectSpecialKey(key)
            }

        case "clipboard_set":
            guard peer.isPaired else { return }
            if let text = object["text"] as? String {
                let pb = NSPasteboard.general
                pb.clearContents()
                pb.setString(text, forType: .string)
                send(["type": "clipboard_ack", "ok": true], to: peer)
            }

        case "clipboard_get":
            guard peer.isPaired else { return }
            let text = NSPasteboard.general.string(forType: .string) ?? ""
            send(["type": "clipboard_result", "text": text], to: peer)

        default:
            break
        }
    }

    private func sendDisplayList(to peer: PeerSession, extraMessage: String? = nil) {
        let virtSlots = virtualDisplayManager.slotDisplayMap()
        Task { @MainActor in
            let displays = await DesktopCastStreamer.enumerateDisplays(virtualSlots: virtSlots)
            let mapped: [[String: Any]] = displays.map { d in
                [
                    "id": Int(d.id),
                    "name": d.name,
                    "width": d.width,
                    "height": d.height,
                    "physicalWidth": d.physicalWidth,
                    "physicalHeight": d.physicalHeight,
                    "refreshRate": d.refreshRate,
                    "isMain": d.isMain,
                    "isVirtual": d.isVirtual
                ]
            }
            let slotJson: [String: Int] = Dictionary(uniqueKeysWithValues: virtSlots.map { (String($0.key), Int($0.value)) })
            var payload: [String: Any] = [
                "type": "displays_result",
                "virtualDisplayActive": !virtSlots.isEmpty,
                "virtualDisplaySlots": slotJson,
                "displays": mapped
            ]
            if let msg = extraMessage {
                payload["message"] = msg
            }
            self.send(payload, to: peer)
        }
    }

    private func sendWindowList(to peer: PeerSession) {
        Task { @MainActor in
            let windows = await DesktopCastStreamer.enumerateWindows()
            let mapped: [[String: Any]] = windows.map { w in
                [
                    "windowId": Int(w.windowId),
                    "pid": Int(w.pid),
                    "bundleId": w.bundleId,
                    "appName": w.appName,
                    "title": w.title,
                    "width": w.width,
                    "height": w.height,
                    "iconBase64": w.iconBase64
                ]
            }
            self.send([
                "type": "windows_result",
                "windows": mapped
            ], to: peer)
        }
    }

    private func startCastForPeer(
        _ peer: PeerSession,
        slot: Int,
        maxWidth: Int,
        maxHeight: Int,
        fps: Int,
        bitrateMbps: Int,
        codec: String,
        showCursor: Bool,
        audioMode: String,
        displayId: UInt32,
        windowId: UInt32
    ) {
        let trustedSnapshot = trustedDevices
        let streamer = DesktopCastStreamer(
            tokenValidator: { devId, tok in
                trustedSnapshot[devId]?.token == tok
            },
            onError: { [weak self] msg in
                Task { @MainActor in
                    guard let self else { return }
                    self.castStreamers.removeValue(forKey: slot)
                    self.isCasting = !self.castStreamers.isEmpty
                    self.statusText = msg
                    for p in self.peers.values where p.isPaired {
                        self.send(["type": "cast_error", "slot": slot, "message": msg], to: p)
                    }
                }
            }
        )
        castStreamers[slot]?.stop()
        castStreamers[slot] = streamer

        // Smart multi-screen bitrate budget: keep sub-screens within clean Wi-Fi ceiling when 2+ screens run
        let effectiveBitrate = (slot > 0 && castStreamers.count >= 2) ? min(bitrateMbps, 14) : bitrateMbps

        Task { @MainActor in
            do {
                let info = try await streamer.start(
                    maxWidth: maxWidth,
                    maxHeight: maxHeight,
                    fps: fps,
                    bitrateMbps: effectiveBitrate,
                    codec: codec,
                    showCursor: showCursor,
                    audioMode: audioMode,
                    preferredDisplayID: displayId,
                    preferredWindowID: windowId
                )
                self.screenRecordingGranted = true
                self.isCasting = true
                self.broadcastStatusToPairedPeers()
                let slotLabel = slot > 0 ? "虚拟屏 \(slot)" : info.displayName
                self.statusText = "正在投屏 \(self.castStreamers.count) 块屏幕（\(slotLabel) \(info.width)×\(info.height) @ \(info.fps)fps）"
                self.send([
                    "type": "start_cast_result",
                    "ok": true,
                    "slot": slot,
                    "streamPort": Int(info.streamPort),
                    "width": info.width,
                    "height": info.height,
                    "fps": info.fps,
                    "codec": info.codec,
                    "audioEnabled": info.audioEnabled,
                    "audioMode": info.audioMode,
                    "displayId": Int(info.displayID),
                    "windowId": Int(info.windowID),
                    "displayName": slotLabel
                ], to: peer)
            } catch {
                self.stopCasting(slot: slot)
                self.send([
                    "type": "start_cast_result",
                    "ok": false,
                    "slot": slot,
                    "message": error.localizedDescription
                ], to: peer)
            }
        }
    }

    private func sendInstalledApps(to peer: PeerSession, forceRefresh: Bool = false) {
        Task.detached(priority: .userInitiated) {
            let apps = DesktopCastStreamer.enumerateInstalledApps(forceRefresh: forceRefresh)
            let list: [[String: Any]] = apps.map { app in
                [
                    "bundleId": app.bundleId,
                    "name": app.name,
                    "path": app.path,
                    "iconBase64": app.iconBase64
                ]
            }
            await MainActor.run {
                self.send([
                    "type": "installed_apps_result",
                    "apps": list
                ], to: peer)
            }
        }
    }

    private func launchAndCastApp(
        peer: PeerSession,
        bundleId: String,
        appPath: String,
        maxWidth: Int,
        maxHeight: Int,
        fps: Int,
        bitrateMbps: Int,
        codec: String,
        showCursor: Bool,
        audioMode: String
    ) {
        Task { @MainActor in
            let appURL: URL?
            if !appPath.isEmpty {
                appURL = URL(fileURLWithPath: appPath)
            } else if !bundleId.isEmpty {
                appURL = NSWorkspace.shared.urlForApplication(withBundleIdentifier: bundleId)
            } else {
                appURL = nil
            }
            guard let url = appURL else {
                self.send([
                    "type": "start_cast_result",
                    "ok": false,
                    "slot": 0,
                    "message": "未找到对应的 Mac 应用"
                ], to: peer)
                return
            }

            let config = NSWorkspace.OpenConfiguration()
            config.activates = true
            _ = try? await NSWorkspace.shared.openApplication(at: url, configuration: config)

            // Wait up to 4 seconds for the app's main window to appear
            var foundWindowId: UInt32 = 0
            for _ in 0..<16 {
                let windows = await DesktopCastStreamer.enumerateWindows()
                if let match = windows.first(where: { !bundleId.isEmpty && $0.bundleId == bundleId }) {
                    foundWindowId = match.windowId
                    break
                }
                try? await Task.sleep(nanoseconds: 250_000_000)
            }

            if foundWindowId > 0 {
                self.startCastForPeer(
                    peer,
                    slot: 0,
                    maxWidth: maxWidth,
                    maxHeight: maxHeight,
                    fps: fps,
                    bitrateMbps: bitrateMbps,
                    codec: codec,
                    showCursor: showCursor,
                    audioMode: audioMode,
                    displayId: 0,
                    windowId: foundWindowId
                )
            } else {
                self.send([
                    "type": "start_cast_result",
                    "ok": false,
                    "slot": 0,
                    "message": "已启动 Mac 应用，但未检测到可见窗口（请确认该应用已打开主窗口）"
                ], to: peer)
            }
        }
    }

    private func currentPayload(type: String, extra: [String: Any] = [:]) -> [String: Any] {
        var payload: [String: Any] = [
            "type": type,
            "hostId": hostId,
            "hostName": hostName,
            "os": "macos",
            "osVersion": osVersion,
            "screenRecordingGranted": screenRecordingGranted,
            "accessibilityGranted": accessibilityGranted,
            "isElevated": false,
            "canCastDesktop": true,
            "isCasting": isCasting,
            "virtualDisplayActive": virtualDisplayManager.isActive,
            "timestamp": Int64(Date().timeIntervalSince1970 * 1000)
        ]
        for (k, v) in extra {
            payload[k] = v
        }
        return payload
    }

    private func broadcastStatusToPairedPeers() {
        let payload = currentPayload(type: "status")
        for peer in peers.values where peer.isPaired {
            send(payload, to: peer)
        }
    }

    private func send(_ payload: [String: Any], to peer: PeerSession) {
        guard var data = try? JSONSerialization.data(withJSONObject: payload, options: []) else { return }
        data.append(0x0A)
        peer.connection.send(content: data, completion: .contentProcessed { _ in })
    }

    private func syncPeerList() {
        connectedPeers = peers.values.map { $0.displayLabel }
        if isBroadcasting {
            let pairedCount = peers.values.filter { $0.isPaired }.count
            if isCasting {
                // Keep casting status text
            } else if pairedCount > 0 {
                statusText = "已连接 \(pairedCount) 台头显 · 正在同步权限状态"
            } else {
                statusText = "正在局域网广播 · 等待头显发现"
            }
        }
    }

    private static func generateCode() -> String {
        String(format: "%06d", Int.random(in: 0...999_999))
    }

    private static func generateAuthToken() -> String {
        var bytes = [UInt8](repeating: 0, count: 32)
        _ = SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes)
        return bytes.map { String(format: "%02x", $0) }.joined()
    }

    private static func loadTrustedDevices() -> [String: TrustedDeviceRecord] {
        guard let data = UserDefaults.standard.data(forKey: trustedDevicesKey),
              let list = try? JSONDecoder().decode([TrustedDeviceRecord].self, from: data) else {
            return [:]
        }
        return Dictionary(uniqueKeysWithValues: list.map { ($0.deviceId, $0) })
    }

    private static func saveTrustedDevices(_ map: [String: TrustedDeviceRecord]) {
        if let data = try? JSONEncoder().encode(Array(map.values)) {
            UserDefaults.standard.set(data, forKey: trustedDevicesKey)
        }
    }

    private static func detectLocalIP() -> String {
        var fallback = "未获取局域网 IP"
        var ifaddr: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&ifaddr) == 0, let firstAddr = ifaddr else { return fallback }
        defer { freeifaddrs(ifaddr) }

        for ptr in sequence(first: firstAddr, next: { $0.pointee.ifa_next }) {
            let interface = ptr.pointee
            let addrFamily = interface.ifa_addr.pointee.sa_family
            if addrFamily == UInt8(AF_INET) {
                let name = String(cString: interface.ifa_name)
                var hostname = [CChar](repeating: 0, count: Int(NI_MAXHOST))
                if getnameinfo(interface.ifa_addr, socklen_t(interface.ifa_addr.pointee.sa_len),
                               &hostname, socklen_t(hostname.count), nil, 0, NI_NUMERICHOST) == 0 {
                    let ip = String(cString: hostname)
                    if ip.hasPrefix("127.") || ip.hasPrefix("169.254.") { continue }
                    if name == "en0" || name == "en1" {
                        return ip
                    }
                    if fallback == "未获取局域网 IP" {
                        fallback = ip
                    }
                }
            }
        }
        return fallback
    }
}
