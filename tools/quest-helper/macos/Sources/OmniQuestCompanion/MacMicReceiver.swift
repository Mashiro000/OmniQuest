import AudioToolbox
import CoreAudio
import Foundation
import Network

/// Receives 48kHz mono 16-bit PCM microphone audio from Quest 3 over a low-latency TCP stream
/// and plays it into a macOS virtual audio loopback device (e.g., BlackHole 2ch / VB-Cable / Soundflower)
/// so any macOS app can use Quest 3 as a real system microphone.
final class MacMicReceiver: @unchecked Sendable {
    struct StartResult {
        let port: UInt16
        let outputDeviceName: String
        let hasVirtualMic: Bool
        let message: String
    }

    private let tokenValidator: @Sendable (String, String) -> Bool
    private let queue = DispatchQueue(label: "com.omniquest.companion.mic.rx", qos: .userInteractive)
    private var listener: NWListener?
    private var activeConn: NWConnection?
    private var authenticated = false
    private var authBuffer = Data()

    private var audioQueue: AudioQueueRef?
    private var buffers: [AudioQueueBufferRef] = []
    private var freeBuffers: [AudioQueueBufferRef] = []
    private let bufLock = NSLock()
    private var pcmRing = Data()
    private var isRunning = false
    private var previousDefaultInputDevice: AudioDeviceID?

    init(tokenValidator: @escaping @Sendable (String, String) -> Bool) {
        self.tokenValidator = tokenValidator
    }

    func start(sampleRate: Int = 48000, channels: Int = 1) async throws -> StartResult {
        stop()

        var virtualDev = Self.findVirtualAudioOutputDevice()
        if virtualDev == nil {
            // Auto-install our own bundled OmniQuestMic.driver (one-click Touch ID prompt, zero external tools!)
            if Self.installBundledVirtualMicDriver() {
                for _ in 0..<16 {
                    try? await Task.sleep(nanoseconds: 250_000_000)
                    if let found = Self.findVirtualAudioOutputDevice() {
                        virtualDev = found
                        break
                    }
                }
            }
        }
        let deviceName = virtualDev?.name ?? "未检测到虚拟声卡"
        let hasVirtual = virtualDev != nil

        // Only open AudioQueue when a virtual loopback device exists (prevents howling feedback on speakers!)
        if let vDev = virtualDev {
            try setupAudioQueue(sampleRate: Double(sampleRate), channels: UInt32(max(1, min(2, channels))), deviceUID: vDev.uid)
            // Automatically switch macOS system Default Input Device to the virtual loopback mic
            previousDefaultInputDevice = Self.getDefaultInputDevice()
            _ = Self.setDefaultInputDevice(vDev.deviceID)
        }

        let boundPort = try await startListener()
        isRunning = true

        let msg = if hasVirtual {
            "已启用头显麦克风 → \(deviceName)（已自动设为 Mac 默认麦克风输入）"
        } else {
            "虚拟麦克风驱动安装被取消，请在 macOS 授权弹窗中允许安装内置「OmniQuest 头显麦克风」驱动"
        }

        return StartResult(
            port: boundPort,
            outputDeviceName: deviceName,
            hasVirtualMic: hasVirtual,
            message: msg
        )
    }

    func stop() {
        isRunning = false
        activeConn?.cancel()
        activeConn = nil
        listener?.cancel()
        listener = nil
        authenticated = false
        authBuffer.removeAll()

        if let aq = audioQueue {
            AudioQueueStop(aq, true)
            AudioQueueDispose(aq, true)
            audioQueue = nil
        }
        if let prevInput = previousDefaultInputDevice {
            _ = Self.setDefaultInputDevice(prevInput)
            previousDefaultInputDevice = nil
        }
        bufLock.lock()
        buffers.removeAll()
        freeBuffers.removeAll()
        pcmRing.removeAll()
        bufLock.unlock()
    }

    private func startListener() async throws -> UInt16 {
        let params = NWParameters.tcp
        params.includePeerToPeer = true
        if let tcp = params.defaultProtocolStack.transportProtocol as? NWProtocolTCP.Options {
            tcp.noDelay = true
        }
        let newListener = try NWListener(using: params, on: .any)
        listener = newListener

        return try await withCheckedThrowingContinuation { cont in
            let resumed = OnceFlag()
            newListener.stateUpdateHandler = { state in
                switch state {
                case .ready:
                    if let port = newListener.port?.rawValue, resumed.claim() {
                        cont.resume(returning: port)
                    }
                case .failed(let err):
                    if resumed.claim() { cont.resume(throwing: err) }
                case .cancelled:
                    if resumed.claim() {
                        cont.resume(throwing: NSError(domain: "MacMicReceiver", code: 2, userInfo: [NSLocalizedDescriptionKey: "麦克风监听已取消"]))
                    }
                default:
                    break
                }
            }
            newListener.newConnectionHandler = { [weak self] conn in
                self?.accept(conn)
            }
            newListener.start(queue: queue)
        }
    }

    private func accept(_ conn: NWConnection) {
        activeConn?.cancel()
        activeConn = conn
        authenticated = false
        authBuffer.removeAll()
        conn.start(queue: queue)
        receiveChunk(from: conn)
    }

    private func receiveChunk(from conn: NWConnection) {
        conn.receive(minimumIncompleteLength: 1, maximumLength: 16384) { [weak self] data, _, isComplete, error in
            guard let self else { return }
            if let data, !data.isEmpty {
                if !self.authenticated {
                    self.authBuffer.append(data)
                    if let nl = self.authBuffer.firstIndex(of: 0x0A) {
                        let lineData = self.authBuffer.subdata(in: 0..<nl)
                        let remainder = self.authBuffer.subdata(in: (nl + 1)..<self.authBuffer.count)
                        self.authBuffer.removeAll()
                        if self.verifyAuth(lineData) {
                            self.authenticated = true
                            let okBytes = Data("{\"type\":\"mic_ready\"}\n".utf8)
                            conn.send(content: okBytes, completion: .contentProcessed { _ in })
                            if !remainder.isEmpty {
                                self.enqueuePcm(remainder)
                            }
                        } else {
                            conn.cancel()
                            return
                        }
                    }
                } else {
                    self.enqueuePcm(data)
                }
            }
            if isComplete || error != nil {
                conn.cancel()
                if self.activeConn === conn { self.activeConn = nil }
                return
            }
            if self.activeConn === conn && self.isRunning {
                self.receiveChunk(from: conn)
            }
        }
    }

    private func verifyAuth(_ data: Data) -> Bool {
        guard let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              (obj["type"] as? String) == "mic_auth",
              let devId = obj["deviceId"] as? String,
              let tok = obj["token"] as? String else {
            return false
        }
        return tokenValidator(devId, tok)
    }

    private func setupAudioQueue(sampleRate: Double, channels: UInt32, deviceUID: String) throws {
        var asbd = AudioStreamBasicDescription(
            mSampleRate: sampleRate,
            mFormatID: kAudioFormatLinearPCM,
            mFormatFlags: kLinearPCMFormatFlagIsSignedInteger | kLinearPCMFormatFlagIsPacked,
            mBytesPerPacket: 2 * channels,
            mFramesPerPacket: 1,
            mBytesPerFrame: 2 * channels,
            mChannelsPerFrame: channels,
            mBitsPerChannel: 16,
            mReserved: 0
        )

        var aq: AudioQueueRef?
        let refcon = Unmanaged.passUnretained(self).toOpaque()
        let status = AudioQueueNewOutput(
            &asbd,
            { userData, _, buffer in
                guard let userData else { return }
                let receiver = Unmanaged<MacMicReceiver>.fromOpaque(userData).takeUnretainedValue()
                receiver.onBufferCompleted(buffer)
            },
            refcon,
            nil,
            nil,
            0,
            &aq
        )
        guard status == noErr, let aq else {
            throw NSError(domain: "MacMicReceiver", code: Int(status), userInfo: [NSLocalizedDescriptionKey: "无法初始化音频输出队列 (\(status))"])
        }

        var cfUid: CFString = deviceUID as CFString
        withUnsafePointer(to: &cfUid) { ptr in
            _ = AudioQueueSetProperty(aq, kAudioQueueProperty_CurrentDevice, ptr, UInt32(MemoryLayout<CFString>.size))
        }

        let bufferSize: UInt32 = 1920 * channels // 20ms @ 48kHz
        bufLock.lock()
        buffers.removeAll()
        freeBuffers.removeAll()
        for _ in 0..<8 {
            var buf: AudioQueueBufferRef?
            if AudioQueueAllocateBuffer(aq, bufferSize, &buf) == noErr, let buf {
                buffers.append(buf)
                freeBuffers.append(buf)
            }
        }
        bufLock.unlock()

        audioQueue = aq
        AudioQueueStart(aq, nil)
    }

    private func enqueuePcm(_ data: Data) {
        guard let aq = audioQueue else { return }
        bufLock.lock()
        pcmRing.append(data)
        // Cap ring buffer at ~120ms to guarantee low latency
        if pcmRing.count > 12000 {
            pcmRing.removeFirst(pcmRing.count - 4000)
        }
        while !freeBuffers.isEmpty && pcmRing.count >= 1920 {
            let buf = freeBuffers.removeFirst()
            let chunkLen = min(Int(buf.pointee.mAudioDataBytesCapacity), pcmRing.count)
            let chunk = pcmRing.prefix(chunkLen)
            pcmRing.removeFirst(chunkLen)
            chunk.withUnsafeBytes { raw in
                if let base = raw.baseAddress {
                    memcpy(buf.pointee.mAudioData, base, chunkLen)
                }
            }
            buf.pointee.mAudioDataByteSize = UInt32(chunkLen)
            AudioQueueEnqueueBuffer(aq, buf, 0, nil)
        }
        bufLock.unlock()
    }

    private func onBufferCompleted(_ buffer: AudioQueueBufferRef) {
        guard let aq = audioQueue else { return }
        bufLock.lock()
        if pcmRing.count >= 1920 {
            let chunkLen = min(Int(buffer.pointee.mAudioDataBytesCapacity), pcmRing.count)
            let chunk = pcmRing.prefix(chunkLen)
            pcmRing.removeFirst(chunkLen)
            chunk.withUnsafeBytes { raw in
                if let base = raw.baseAddress {
                    memcpy(buffer.pointee.mAudioData, base, chunkLen)
                }
            }
            buffer.pointee.mAudioDataByteSize = UInt32(chunkLen)
            AudioQueueEnqueueBuffer(aq, buffer, 0, nil)
        } else {
            freeBuffers.append(buffer)
        }
        bufLock.unlock()
    }

    static func installBundledVirtualMicDriver() -> Bool {
        guard let srcURL = Bundle.main.resourceURL?.appendingPathComponent("OmniQuestMic.driver"),
              FileManager.default.fileExists(atPath: srcURL.path) else {
            return false
        }
        let escapedSrc = srcURL.path.replacingOccurrences(of: "'", with: "'\\''")
        let shellCmd = "rm -rf '/Library/Audio/Plug-Ins/HAL/OmniQuestMic.driver' && cp -R '\(escapedSrc)' '/Library/Audio/Plug-Ins/HAL/OmniQuestMic.driver' && chown -R root:wheel '/Library/Audio/Plug-Ins/HAL/OmniQuestMic.driver' && killall -9 coreaudiod"
        let appleScript = "do shell script \"\(shellCmd.replacingOccurrences(of: "\\", with: "\\\\").replacingOccurrences(of: "\"", with: "\\\""))\" with administrator privileges with prompt \"OmniQuest 小帮手需要安装内置虚拟麦克风驱动，以便将 Quest 头显麦克风直接提供给 Mac 使用。\""
        let proc = Process()
        proc.executableURL = URL(fileURLWithPath: "/usr/bin/osascript")
        proc.arguments = ["-e", appleScript]
        do {
            try proc.run()
            proc.waitUntilExit()
            return proc.terminationStatus == 0
        } catch {
            return false
        }
    }

    static func getDefaultInputDevice() -> AudioDeviceID? {
        var prop = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDefaultInputDevice,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var devId = AudioDeviceID(0)
        var size = UInt32(MemoryLayout<AudioDeviceID>.size)
        guard AudioObjectGetPropertyData(AudioObjectID(kAudioObjectSystemObject), &prop, 0, nil, &size, &devId) == noErr,
              devId != kAudioObjectUnknown else { return nil }
        return devId
    }

    @discardableResult
    static func setDefaultInputDevice(_ deviceID: AudioDeviceID) -> Bool {
        var prop = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDefaultInputDevice,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var devId = deviceID
        let size = UInt32(MemoryLayout<AudioDeviceID>.size)
        return AudioObjectSetPropertyData(AudioObjectID(kAudioObjectSystemObject), &prop, 0, nil, size, &devId) == noErr
    }

    static func findVirtualAudioOutputDevice() -> (deviceID: AudioDeviceID, name: String, uid: String)? {
        var prop = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDevices,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var size: UInt32 = 0
        guard AudioObjectGetPropertyDataSize(AudioObjectID(kAudioObjectSystemObject), &prop, 0, nil, &size) == noErr else {
            return nil
        }
        let count = Int(size) / MemoryLayout<AudioDeviceID>.size
        var devices = [AudioDeviceID](repeating: 0, count: count)
        guard AudioObjectGetPropertyData(AudioObjectID(kAudioObjectSystemObject), &prop, 0, nil, &size, &devices) == noErr else {
            return nil
        }

        let virtualKeywords = ["blackhole", "vb-cable", "vbcable", "soundflower", "loopback", "existential", "virtual", "omniquest"]
        for dev in devices {
            // Check output stream count > 0
            var outProp = AudioObjectPropertyAddress(
                mSelector: kAudioDevicePropertyStreams,
                mScope: kAudioDevicePropertyScopeOutput,
                mElement: kAudioObjectPropertyElementMain
            )
            var outSize: UInt32 = 0
            guard AudioObjectGetPropertyDataSize(dev, &outProp, 0, nil, &outSize) == noErr, outSize > 0 else {
                continue
            }

            var nameProp = AudioObjectPropertyAddress(
                mSelector: kAudioObjectPropertyName,
                mScope: kAudioObjectPropertyScopeGlobal,
                mElement: kAudioObjectPropertyElementMain
            )
            var nameRef: Unmanaged<CFString>?
            var nameSize = UInt32(MemoryLayout<Unmanaged<CFString>?>.size)
            guard AudioObjectGetPropertyData(dev, &nameProp, 0, nil, &nameSize, &nameRef) == noErr,
                  let cfName = nameRef?.takeRetainedValue() else { continue }
            let name = cfName as String

            let lower = name.lowercased()
            if virtualKeywords.contains(where: { lower.contains($0) }) {
                var uidProp = AudioObjectPropertyAddress(
                    mSelector: kAudioDevicePropertyDeviceUID,
                    mScope: kAudioObjectPropertyScopeGlobal,
                    mElement: kAudioObjectPropertyElementMain
                )
                var uidRef: Unmanaged<CFString>?
                var uidSize = UInt32(MemoryLayout<Unmanaged<CFString>?>.size)
                if AudioObjectGetPropertyData(dev, &uidProp, 0, nil, &uidSize, &uidRef) == noErr,
                   let cfUid = uidRef?.takeRetainedValue() {
                    return (dev, name, cfUid as String)
                }
            }
        }
        return nil
    }
}

private final class OnceFlag: @unchecked Sendable {
    private let lock = NSLock()
    private var used = false
    func claim() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        if used { return false }
        used = true
        return true
    }
}
