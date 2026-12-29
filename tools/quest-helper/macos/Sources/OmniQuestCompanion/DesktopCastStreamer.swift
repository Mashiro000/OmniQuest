import AppKit
import AudioToolbox
import CoreGraphics
import CoreMedia
import CoreVideo
import Foundation
import Network
import ScreenCaptureKit
import VideoToolbox

@available(macOS 13.0, *)
final class DesktopCastStreamer: NSObject, SCStreamOutput, SCStreamDelegate, @unchecked Sendable {
    struct CastInfo {
        let streamPort: UInt16
        let width: Int
        let height: Int
        let fps: Int
        let codec: String
        let audioEnabled: Bool
        let audioMode: String
        let displayID: UInt32
        let windowID: UInt32
        let displayName: String
    }

    struct WindowSummary {
        let windowId: UInt32
        let pid: Int32
        let bundleId: String
        let appName: String
        let title: String
        let width: Int
        let height: Int
        let iconBase64: String
    }

    struct InstalledAppSummary {
        let bundleId: String
        let name: String
        let path: String
        let iconBase64: String
    }

    struct DisplaySummary {
        let id: UInt32
        let name: String
        let width: Int
        let height: Int
        let physicalWidth: Int
        let physicalHeight: Int
        let refreshRate: Int
        let isMain: Bool
        let isVirtual: Bool
    }

    private let tokenValidator: @Sendable (String, String) -> Bool
    private let onError: @Sendable (String) -> Void
    private let stateQueue = DispatchQueue(label: "com.omniquest.companion.cast.state")
    private let captureQueue = DispatchQueue(label: "com.omniquest.companion.cast.capture", qos: .userInteractive)
    private let audioQueue = DispatchQueue(label: "com.omniquest.companion.cast.audio", qos: .userInteractive)

    private var streamListener: NWListener?
    private var activeStreamConn: NWConnection?
    private var streamAuthenticated = false
    private var streamAuthBuffer = Data()
    private var inFlightVideoFrames = 0

    private var scStream: SCStream?
    private var compressionSession: VTCompressionSession?
    private var forceNextKeyFrame = true
    private var captureWidth: Int = 1920
    private var captureHeight: Int = 1080
    private var captureFps: Int = 60
    private var activeCodec: String = "hevc"
    private var audioEnabled: Bool = true
    private var audioMode: String = "headset"
    private var targetDisplayID: CGDirectDisplayID = CGMainDisplayID()
    private var targetWindowID: CGWindowID = 0
    private var targetWindowPid: pid_t = 0
    private static let iconCacheLock = NSLock()
    private static var iconBase64Cache: [String: String] = [:]
    private static var installedAppsCache: [InstalledAppSummary] = []
    private static var installedAppsCachedAt: Date = .distantPast

    private var leftButtonDown = false
    private var rightButtonDown = false
    private var lastCursorPoint = CGPoint.zero
    private let audioController = MacAudioController()

    init(
        tokenValidator: @escaping @Sendable (String, String) -> Bool,
        onError: @escaping @Sendable (String) -> Void
    ) {
        self.tokenValidator = tokenValidator
        self.onError = onError
        super.init()
    }

    static func enumerateDisplays(virtualSlots: [Int: CGDirectDisplayID]) async -> [DisplaySummary] {
        guard let content = try? await SCShareableContent.excludingDesktopWindows(false, onScreenWindowsOnly: true) else {
            return []
        }
        let mainID = CGMainDisplayID()
        let idToSlot = Dictionary(uniqueKeysWithValues: virtualSlots.map { ($0.value, $0.key) })
        return content.displays.enumerated().map { idx, disp in
            let mode = CGDisplayCopyDisplayMode(disp.displayID)
            let physW = mode?.pixelWidth ?? disp.width
            let physH = mode?.pixelHeight ?? disp.height
            let hz = max(60, Int((mode?.refreshRate ?? 60.0).rounded()))
            let isMain = disp.displayID == mainID
            let virtSlot = idToSlot[disp.displayID]
            let isVirt = virtSlot != nil
            let label = if let s = virtSlot {
                "OmniQuest 虚拟屏 \(s)"
            } else if isMain {
                "Mac 主显示器"
            } else {
                "显示器 \(idx + 1)"
            }
            return DisplaySummary(
                id: disp.displayID,
                name: label,
                width: disp.width,
                height: disp.height,
                physicalWidth: max(disp.width, physW),
                physicalHeight: max(disp.height, physH),
                refreshRate: hz,
                isMain: isMain,
                isVirtual: isVirt
            )
        }
    }

    static func enumerateWindows() async -> [WindowSummary] {
        guard let content = try? await SCShareableContent.excludingDesktopWindows(true, onScreenWindowsOnly: true) else {
            return []
        }
        let ownBundle = Bundle.main.bundleIdentifier ?? "com.mashiro.omniquest.companion"
        var results: [WindowSummary] = []
        for win in content.windows {
            guard win.windowLayer == 0,
                  let app = win.owningApplication,
                  app.bundleIdentifier != ownBundle,
                  app.bundleIdentifier != "com.apple.dock",
                  app.bundleIdentifier != "com.apple.WindowManager",
                  app.bundleIdentifier != "com.apple.controlcenter",
                  app.bundleIdentifier != "com.apple.notificationcenterui",
                  win.frame.width >= 160,
                  win.frame.height >= 120 else {
                continue
            }
            let title = (win.title ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let displayTitle = title.isEmpty ? app.applicationName : title
            let iconB64 = cachedAppIconBase64(bundleId: app.bundleIdentifier, pid: app.processID)
            results.append(
                WindowSummary(
                    windowId: win.windowID,
                    pid: app.processID,
                    bundleId: app.bundleIdentifier,
                    appName: app.applicationName,
                    title: displayTitle,
                    width: Int(win.frame.width.rounded()),
                    height: Int(win.frame.height.rounded()),
                    iconBase64: iconB64
                )
            )
        }
        return results
    }

    static func enumerateInstalledApps(forceRefresh: Bool = false) -> [InstalledAppSummary] {
        iconCacheLock.lock()
        if !forceRefresh && !installedAppsCache.isEmpty && Date().timeIntervalSince(installedAppsCachedAt) < 60 {
            let cached = installedAppsCache
            iconCacheLock.unlock()
            return cached
        }
        iconCacheLock.unlock()

        let fm = FileManager.default
        let ownBundle = Bundle.main.bundleIdentifier ?? "com.mashiro.omniquest.companion"
        let roots: [URL] = [
            URL(fileURLWithPath: "/Applications", isDirectory: true),
            URL(fileURLWithPath: "/System/Applications", isDirectory: true),
            fm.homeDirectoryForCurrentUser.appendingPathComponent("Applications", isDirectory: true)
        ]

        var seen = Set<String>()
        var apps: [InstalledAppSummary] = []

        for root in roots {
            guard let items = try? fm.contentsOfDirectory(
                at: root,
                includingPropertiesForKeys: [.isDirectoryKey],
                options: [.skipsHiddenFiles]
            ) else { continue }

            for url in items where url.pathExtension.lowercased() == "app" {
                let bundle = Bundle(url: url)
                let bundleId = bundle?.bundleIdentifier ?? url.lastPathComponent
                if bundleId == ownBundle || seen.contains(bundleId) { continue }
                seen.insert(bundleId)

                let rawName = (bundle?.object(forInfoDictionaryKey: "CFBundleDisplayName") as? String)
                    ?? (bundle?.object(forInfoDictionaryKey: "CFBundleName") as? String)
                    ?? url.deletingPathExtension().lastPathComponent
                let name = rawName.trimmingCharacters(in: .whitespacesAndNewlines)
                if name.isEmpty { continue }

                let iconB64 = cachedFileIconBase64(key: "app:\(bundleId)", path: url.path)
                apps.append(InstalledAppSummary(
                    bundleId: bundleId,
                    name: name,
                    path: url.path,
                    iconBase64: iconB64
                ))
            }
        }

        apps.sort { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
        iconCacheLock.lock()
        installedAppsCache = apps
        installedAppsCachedAt = Date()
        iconCacheLock.unlock()
        return apps
    }

    private static func cachedFileIconBase64(key: String, path: String) -> String {
        iconCacheLock.lock()
        if let hit = iconBase64Cache[key] {
            iconCacheLock.unlock()
            return hit
        }
        iconCacheLock.unlock()

        var encoded = ""
        let icon = NSWorkspace.shared.icon(forFile: path)
        let targetSize = NSSize(width: 96, height: 96)
        if let rep = NSBitmapImageRep(
            bitmapDataPlanes: nil,
            pixelsWide: 96,
            pixelsHigh: 96,
            bitsPerSample: 8,
            samplesPerPixel: 4,
            hasAlpha: true,
            isPlanar: false,
            colorSpaceName: .deviceRGB,
            bytesPerRow: 0,
            bitsPerPixel: 0
        ) {
            NSGraphicsContext.saveGraphicsState()
            NSGraphicsContext.current = NSGraphicsContext(bitmapImageRep: rep)
            icon.draw(in: NSRect(origin: .zero, size: targetSize), from: .zero, operation: .copy, fraction: 1.0)
            NSGraphicsContext.restoreGraphicsState()
            if let png = rep.representation(using: .png, properties: [:]) {
                encoded = png.base64EncodedString()
            }
        }

        iconCacheLock.lock()
        iconBase64Cache[key] = encoded
        iconCacheLock.unlock()
        return encoded
    }

    /// Resizes the currently targeted single Mac window using Accessibility API.
    func resizeActiveWindow(width: Int, height: Int) -> Bool {
        let (winID, pid) = stateQueue.sync { (self.targetWindowID, self.targetWindowPid) }
        guard winID != 0, pid > 0, AXIsProcessTrusted() else { return false }

        let appEl = AXUIElementCreateApplication(pid)
        var windowsRef: CFTypeRef?
        guard AXUIElementCopyAttributeValue(appEl, kAXWindowsAttribute as CFString, &windowsRef) == .success,
              let axWindows = windowsRef as? [AXUIElement],
              let targetAxWin = axWindows.first else {
            return false
        }

        var size = CGSize(width: CGFloat(max(360, min(3840, width))), height: CGFloat(max(260, min(2160, height))))
        guard let sizeVal = AXValueCreate(.cgSize, &size) else { return false }
        let err = AXUIElementSetAttributeValue(targetAxWin, kAXSizeAttribute as CFString, sizeVal)
        return err == .success
    }

    private static func cachedAppIconBase64(bundleId: String, pid: pid_t) -> String {
        let key = bundleId.isEmpty ? "pid:\(pid)" : bundleId
        iconCacheLock.lock()
        if let hit = iconBase64Cache[key] {
            iconCacheLock.unlock()
            return hit
        }
        iconCacheLock.unlock()

        var encoded = ""
        if let app = NSRunningApplication(processIdentifier: pid), let icon = app.icon {
            let targetSize = NSSize(width: 48, height: 48)
            let rep = NSBitmapImageRep(
                bitmapDataPlanes: nil,
                pixelsWide: 48,
                pixelsHigh: 48,
                bitsPerSample: 8,
                samplesPerPixel: 4,
                hasAlpha: true,
                isPlanar: false,
                colorSpaceName: .deviceRGB,
                bytesPerRow: 0,
                bitsPerPixel: 0
            )
            if let rep {
                NSGraphicsContext.saveGraphicsState()
                NSGraphicsContext.current = NSGraphicsContext(bitmapImageRep: rep)
                icon.draw(in: NSRect(origin: .zero, size: targetSize), from: .zero, operation: .copy, fraction: 1.0)
                NSGraphicsContext.restoreGraphicsState()
                if let png = rep.representation(using: .png, properties: [:]) {
                    encoded = png.base64EncodedString()
                }
            }
        }
        iconCacheLock.lock()
        iconBase64Cache[key] = encoded
        iconCacheLock.unlock()
        return encoded
    }

    func start(
        maxWidth: Int = 1920,
        maxHeight: Int = 1080,
        fps: Int = 60,
        bitrateMbps: Int = 14,
        codec: String = "hevc",
        showCursor: Bool = true,
        audioMode: String = "headset",
        preferredDisplayID: UInt32 = 0,
        preferredWindowID: UInt32 = 0
    ) async throws -> CastInfo {
        stop()

        let content: SCShareableContent
        do {
            content = try await SCShareableContent.excludingDesktopWindows(false, onScreenWindowsOnly: false)
        } catch {
            throw NSError(domain: "OmniQuestCast", code: 1, userInfo: [
                NSLocalizedDescriptionKey: "未获得「屏幕录制」权限（请确认在系统设置中勾选新版小帮手后重试）：\(error.localizedDescription)"
            ])
        }

        let filter: SCContentFilter
        let physW: Int
        let physH: Int
        let chosenDisplayID: CGDirectDisplayID
        let chosenWindowID: CGWindowID
        let chosenWindowPid: pid_t
        let castLabel: String

        if preferredWindowID != 0 {
            guard let targetWin = content.windows.first(where: { $0.windowID == preferredWindowID }) else {
                throw NSError(domain: "OmniQuestCast", code: 4, userInfo: [
                    NSLocalizedDescriptionKey: "未找到指定的 Mac 窗口，可能已关闭或最小化，请刷新窗口列表后重试"
                ])
            }
            filter = SCContentFilter(desktopIndependentWindow: targetWin)
            let backingScale = Int(NSScreen.main?.backingScaleFactor.rounded() ?? 2)
            physW = max(320, Int(targetWin.frame.width.rounded()) * max(1, backingScale))
            physH = max(240, Int(targetWin.frame.height.rounded()) * max(1, backingScale))
            chosenDisplayID = CGMainDisplayID()
            chosenWindowID = targetWin.windowID
            chosenWindowPid = targetWin.owningApplication?.processID ?? 0
            let appName = targetWin.owningApplication?.applicationName ?? "Mac 应用"
            let title = (targetWin.title ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            castLabel = title.isEmpty ? appName : "\(appName) · \(title)"
            // Bring window app to front when starting single-window cast
            if chosenWindowPid > 0 {
                DispatchQueue.main.async {
                    NSRunningApplication(processIdentifier: chosenWindowPid)?.activate(options: [.activateIgnoringOtherApps])
                }
            }
        } else {
            let display: SCDisplay
            if preferredDisplayID != 0, let matched = content.displays.first(where: { $0.displayID == preferredDisplayID }) {
                display = matched
            } else if let main = content.displays.first(where: { $0.displayID == CGMainDisplayID() }) ?? content.displays.first {
                display = main
            } else {
                throw NSError(domain: "OmniQuestCast", code: 2, userInfo: [
                    NSLocalizedDescriptionKey: "未检测到可用的 Mac 显示器"
                ])
            }
            filter = SCContentFilter(display: display, excludingWindows: [])
            let mode = CGDisplayCopyDisplayMode(display.displayID)
            physW = max(display.width, mode?.pixelWidth ?? display.width)
            physH = max(display.height, mode?.pixelHeight ?? display.height)
            chosenDisplayID = display.displayID
            chosenWindowID = 0
            chosenWindowPid = 0
            castLabel = display.displayID == CGMainDisplayID() ? "Mac 主显示器" : "显示器 \(display.displayID)"
        }

        let alignedW: Int
        let alignedH: Int
        if maxWidth <= 0 || maxHeight <= 0 {
            alignedW = max(320, (physW / 2) * 2)
            alignedH = max(240, (physH / 2) * 2)
        } else {
            let scale = min(1.0, min(Double(maxWidth) / Double(physW), Double(maxHeight) / Double(physH)))
            alignedW = max(320, (Int(Double(physW) * scale) / 2) * 2)
            alignedH = max(240, (Int(Double(physH) * scale) / 2) * 2)
        }

        let clampedFps = min(120, max(15, fps))
        let bitrate = min(40, max(3, bitrateMbps)) * 1_000_000
        let resolvedCodec = (codec.lowercased() == "h264") ? "h264" : "hevc"
        let resolvedAudioMode = ["headset", "both", "computer"].contains(audioMode) ? audioMode : "headset"
        let streamAudio = (resolvedAudioMode != "computer")

        stateQueue.sync {
            self.targetDisplayID = chosenDisplayID
            self.targetWindowID = chosenWindowID
            self.targetWindowPid = chosenWindowPid
            self.captureWidth = alignedW
            self.captureHeight = alignedH
            self.captureFps = clampedFps
            self.activeCodec = resolvedCodec
            self.audioEnabled = streamAudio
            self.audioMode = resolvedAudioMode
            self.forceNextKeyFrame = true
        }

        try setupEncoder(width: alignedW, height: alignedH, fps: clampedFps, bitrate: bitrate, codec: resolvedCodec)
        let boundPort = try await startStreamListener()

        let config = SCStreamConfiguration()
        config.width = alignedW
        config.height = alignedH
        config.scalesToFit = true
        config.minimumFrameInterval = CMTime(value: 1, timescale: CMTimeScale(clampedFps))
        config.pixelFormat = kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange
        config.showsCursor = showCursor
        config.queueDepth = 3
        if streamAudio {
            config.capturesAudio = true
            config.sampleRate = 48000
            config.channelCount = 2
            config.excludesCurrentProcessAudio = true
        }

        let stream = SCStream(filter: filter, configuration: config, delegate: self)
        try stream.addStreamOutput(self, type: .screen, sampleHandlerQueue: captureQueue)
        if streamAudio {
            try stream.addStreamOutput(self, type: .audio, sampleHandlerQueue: audioQueue)
        }
        try await stream.startCapture()

        // Single-window ScreenCaptureKit only captures that window's process audio,
        // so NEVER mute Mac system speakers during single-window cast (otherwise Bilibili/music on Mac goes silent!).
        if chosenWindowID == 0 {
            audioController.applyAudioMode(resolvedAudioMode)
        } else {
            audioController.restore()
        }

        stateQueue.sync {
            self.scStream = stream
        }

        return CastInfo(
            streamPort: boundPort,
            width: alignedW,
            height: alignedH,
            fps: clampedFps,
            codec: resolvedCodec,
            audioEnabled: streamAudio,
            audioMode: resolvedAudioMode,
            displayID: chosenDisplayID,
            windowID: chosenWindowID,
            displayName: castLabel
        )
    }

    func updateAudioMode(_ mode: String) {
        let resolved = ["headset", "both", "computer"].contains(mode) ? mode : "headset"
        let isSingleWindow = stateQueue.sync { () -> Bool in
            self.audioMode = resolved
            self.audioEnabled = (resolved != "computer")
            return self.targetWindowID != 0
        }
        if !isSingleWindow {
            audioController.applyAudioMode(resolved)
        }
    }

    func stop() {
        audioController.restore()

        var streamToStop: SCStream?
        var listenerToStop: NWListener?
        var connToStop: NWConnection?
        var sessionToStop: VTCompressionSession?

        stateQueue.sync {
            streamToStop = self.scStream
            self.scStream = nil
            listenerToStop = self.streamListener
            self.streamListener = nil
            connToStop = self.activeStreamConn
            self.activeStreamConn = nil
            self.streamAuthenticated = false
            self.streamAuthBuffer.removeAll()
            self.inFlightVideoFrames = 0
            sessionToStop = self.compressionSession
            self.compressionSession = nil
            self.leftButtonDown = false
            self.rightButtonDown = false
        }

        connToStop?.cancel()
        listenerToStop?.cancel()
        if let s = streamToStop {
            Task { try? await s.stopCapture() }
        }
        if let vt = sessionToStop {
            VTCompressionSessionCompleteFrames(vt, untilPresentationTimeStamp: .invalid)
            VTCompressionSessionInvalidate(vt)
        }
    }

    // MARK: - Pointer & Keyboard Input Injection (CGEvent)

    private func currentTargetBounds() -> CGRect {
        let (dispId, winId) = stateQueue.sync { (self.targetDisplayID, self.targetWindowID) }
        if winId != 0,
           let list = CGWindowListCopyWindowInfo([.optionIncludingWindow], winId) as? [[String: Any]],
           let first = list.first,
           let boundsDict = first[kCGWindowBounds as String] as? [String: Any],
           let rect = CGRect(dictionaryRepresentation: boundsDict as CFDictionary),
           rect.width > 10, rect.height > 10 {
            return rect
        }
        return CGDisplayBounds(dispId)
    }

    func injectPointer(action: String, x: Double, y: Double, button: Int, dx: Double, dy: Double, relative: Bool = false) {
        guard AXIsProcessTrusted() else { return }
        let bounds = currentTargetBounds()
        let winPid = stateQueue.sync { self.targetWindowPid }
        if action == "down" && winPid > 0 {
            if NSWorkspace.shared.frontmostApplication?.processIdentifier != winPid {
                DispatchQueue.main.async {
                    NSRunningApplication(processIdentifier: winPid)?.activate(options: [.activateIgnoringOtherApps])
                }
            }
        }

        let pt: CGPoint
        if relative {
            let current = CGEvent(source: nil)?.location ?? stateQueue.sync { self.lastCursorPoint }
            let nextX = min(bounds.maxX - 1, max(bounds.minX, current.x + dx))
            let nextY = min(bounds.maxY - 1, max(bounds.minY, current.y + dy))
            pt = CGPoint(x: nextX, y: nextY)
        } else {
            let clampedX = min(1.0, max(0.0, x))
            let clampedY = min(1.0, max(0.0, y))
            pt = CGPoint(
                x: bounds.origin.x + clampedX * bounds.size.width,
                y: bounds.origin.y + clampedY * bounds.size.height
            )
        }

        let isRight = (button == 1)
        switch action {
        case "down":
            stateQueue.sync {
                if isRight { self.rightButtonDown = true } else { self.leftButtonDown = true }
                self.lastCursorPoint = pt
            }
            let type: CGEventType = isRight ? .rightMouseDown : .leftMouseDown
            let btn: CGMouseButton = isRight ? .right : .left
            CGEvent(mouseEventSource: nil, mouseType: type, mouseCursorPosition: pt, mouseButton: btn)?
                .post(tap: .cghidEventTap)

        case "move":
            let (lDown, rDown) = stateQueue.sync { () -> (Bool, Bool) in
                self.lastCursorPoint = pt
                return (self.leftButtonDown, self.rightButtonDown)
            }
            let type: CGEventType
            let btn: CGMouseButton
            if rDown {
                type = .rightMouseDragged
                btn = .right
            } else if lDown {
                type = .leftMouseDragged
                btn = .left
            } else {
                type = .mouseMoved
                btn = .left
            }
            CGEvent(mouseEventSource: nil, mouseType: type, mouseCursorPosition: pt, mouseButton: btn)?
                .post(tap: .cghidEventTap)

        case "up":
            stateQueue.sync {
                if isRight { self.rightButtonDown = false } else { self.leftButtonDown = false }
                self.lastCursorPoint = pt
            }
            let type: CGEventType = isRight ? .rightMouseUp : .leftMouseUp
            let btn: CGMouseButton = isRight ? .right : .left
            CGEvent(mouseEventSource: nil, mouseType: type, mouseCursorPosition: pt, mouseButton: btn)?
                .post(tap: .cghidEventTap)

        case "scroll":
            let scrollY = Int32(dy.rounded())
            let scrollX = Int32(dx.rounded())
            if let ev = CGEvent(
                scrollWheelEvent2Source: nil,
                units: .pixel,
                wheelCount: 2,
                wheel1: scrollY,
                wheel2: scrollX,
                wheel3: 0
            ) {
                ev.location = pt
                ev.post(tap: .cghidEventTap)
            }

        default:
            break
        }
    }

    func injectText(_ text: String) {
        guard AXIsProcessTrusted(), !text.isEmpty else { return }
        for scalar in text.utf16 {
            var ch = scalar
            if let down = CGEvent(keyboardEventSource: nil, virtualKey: 0, keyDown: true) {
                down.keyboardSetUnicodeString(stringLength: 1, unicodeString: &ch)
                down.post(tap: .cghidEventTap)
            }
            if let up = CGEvent(keyboardEventSource: nil, virtualKey: 0, keyDown: false) {
                up.keyboardSetUnicodeString(stringLength: 1, unicodeString: &ch)
                up.post(tap: .cghidEventTap)
            }
        }
    }

    func injectKeyEvent(codeName: String, down: Bool, modifiers: [String]) {
        guard AXIsProcessTrusted(), let keyCode = Self.macKeyCode(for: codeName) else { return }
        var flags: CGEventFlags = []
        for mod in modifiers {
            switch mod.lowercased() {
            case "cmd", "meta", "win": flags.insert(.maskCommand)
            case "ctrl", "control": flags.insert(.maskControl)
            case "alt", "option", "opt": flags.insert(.maskAlternate)
            case "shift": flags.insert(.maskShift)
            case "fn": flags.insert(.maskSecondaryFn)
            default: break
            }
        }
        if let ev = CGEvent(keyboardEventSource: nil, virtualKey: keyCode, keyDown: down) {
            ev.flags = flags
            ev.post(tap: .cghidEventTap)
        }
    }

    func injectSpecialKey(_ key: String) {
        guard AXIsProcessTrusted() else { return }
        let lower = key.lowercased()
        switch lower {
        case "cmd_c": injectCombo("KeyC", ["cmd"])
        case "cmd_v": injectCombo("KeyV", ["cmd"])
        case "cmd_a": injectCombo("KeyA", ["cmd"])
        case "cmd_z": injectCombo("KeyZ", ["cmd"])
        case "cmd_w": injectCombo("KeyW", ["cmd"])
        case "cmd_tab": injectCombo("Tab", ["cmd"])
        case "cmd_space": injectCombo("Space", ["cmd"])
        default:
            if let code = Self.macKeyCode(for: key) {
                CGEvent(keyboardEventSource: nil, virtualKey: code, keyDown: true)?.post(tap: .cghidEventTap)
                CGEvent(keyboardEventSource: nil, virtualKey: code, keyDown: false)?.post(tap: .cghidEventTap)
            }
        }
    }

    private func injectCombo(_ codeName: String, _ mods: [String]) {
        injectKeyEvent(codeName: codeName, down: true, modifiers: mods)
        injectKeyEvent(codeName: codeName, down: false, modifiers: mods)
    }

    private static func macKeyCode(for name: String) -> CGKeyCode? {
        switch name.lowercased() {
        case "keya", "a": return 0
        case "keys", "s": return 1
        case "keyd", "d": return 2
        case "keyf", "f": return 3
        case "keyh", "h": return 4
        case "keyg", "g": return 5
        case "keyz", "z": return 6
        case "keyx", "x": return 7
        case "keyc", "c": return 8
        case "keyv", "v": return 9
        case "keyb", "b": return 11
        case "keyq", "q": return 12
        case "keyw", "w": return 13
        case "keye", "e": return 14
        case "keyr", "r": return 15
        case "keyy", "y": return 16
        case "keyt", "t": return 17
        case "digit1", "1": return 18
        case "digit2", "2": return 19
        case "digit3", "3": return 20
        case "digit4", "4": return 21
        case "digit6", "6": return 22
        case "digit5", "5": return 23
        case "equal", "=": return 24
        case "digit9", "9": return 25
        case "digit7", "7": return 26
        case "minus", "-": return 27
        case "digit8", "8": return 28
        case "digit0", "0": return 29
        case "bracketright", "]": return 30
        case "keyo", "o": return 31
        case "keyu", "u": return 32
        case "bracketleft", "[": return 33
        case "keyi", "i": return 34
        case "keyp", "p": return 35
        case "enter", "return": return 36
        case "keyl", "l": return 37
        case "keyj", "j": return 38
        case "quote", "'": return 39
        case "keyk", "k": return 40
        case "semicolon", ";": return 41
        case "backslash", "\\": return 42
        case "comma", ",": return 43
        case "slash", "/": return 44
        case "keyn", "n": return 45
        case "keym", "m": return 46
        case "period", ".": return 47
        case "tab": return 48
        case "space": return 49
        case "backquote", "`": return 50
        case "backspace", "delete": return 51
        case "escape", "esc": return 53
        case "metaright", "cmd_right": return 54
        case "metaleft", "cmd", "win": return 55
        case "shiftleft", "shift": return 56
        case "capslock", "caps": return 57
        case "altleft", "option", "alt": return 58
        case "controlleft", "ctrl", "control": return 59
        case "shiftright": return 60
        case "altright", "option_right": return 61
        case "controlright": return 62
        case "fn": return 63
        case "numpaddecimal", "num_.": return 65
        case "numpadmultiply", "num_*": return 67
        case "numpadadd", "num_+": return 69
        case "numlock", "num_clear": return 71
        case "numpaddivide", "num_/": return 75
        case "numpadenter", "num_enter": return 76
        case "numpadsubtract", "num_-": return 78
        case "numpad0", "num_0": return 82
        case "numpad1", "num_1": return 83
        case "numpad2", "num_2": return 84
        case "numpad3", "num_3": return 85
        case "numpad4", "num_4": return 86
        case "numpad5", "num_5": return 87
        case "numpad6", "num_6": return 88
        case "numpad7", "num_7": return 89
        case "numpad8", "num_8": return 91
        case "numpad9", "num_9": return 92
        case "f5": return 96
        case "f6": return 97
        case "f7": return 98
        case "f3": return 99
        case "f8": return 100
        case "f9": return 101
        case "f11": return 103
        case "f10": return 109
        case "f12": return 111
        case "insert", "help": return 114
        case "home": return 115
        case "pageup", "pgup": return 116
        case "forwarddelete", "del": return 117
        case "f4": return 118
        case "end": return 119
        case "f2": return 120
        case "pagedown", "pgdn": return 121
        case "f1": return 122
        case "arrowleft", "left": return 123
        case "arrowright", "right": return 124
        case "arrowdown", "down": return 125
        case "arrowup", "up": return 126
        default: return nil
        }
    }

    // MARK: - Video & Audio Stream Listener

    private func startStreamListener() async throws -> UInt16 {
        let params = NWParameters.tcp
        params.includePeerToPeer = true
        if let tcp = params.defaultProtocolStack.transportProtocol as? NWProtocolTCP.Options {
            tcp.noDelay = true
        }
        let listener = try NWListener(using: params, on: .any)
        final class OnceFlag: @unchecked Sendable { var done = false }
        let once = OnceFlag()
        return try await withCheckedThrowingContinuation { cont in
            listener.stateUpdateHandler = { [weak self] state in
                guard !once.done else { return }
                switch state {
                case .ready:
                    once.done = true
                    let port = listener.port?.rawValue ?? 0
                    self?.streamListener = listener
                    cont.resume(returning: port)
                case .failed(let err):
                    once.done = true
                    listener.cancel()
                    cont.resume(throwing: err)
                case .cancelled:
                    once.done = true
                    cont.resume(throwing: NSError(domain: "OmniQuestCast", code: 3, userInfo: [
                        NSLocalizedDescriptionKey: "推流监听已取消"
                    ]))
                default:
                    break
                }
            }
            listener.newConnectionHandler = { [weak self] conn in
                self?.acceptStreamConnection(conn)
            }
            listener.start(queue: stateQueue)
        }
    }

    private func acceptStreamConnection(_ conn: NWConnection) {
        let previous = activeStreamConn
        activeStreamConn = conn
        streamAuthenticated = false
        streamAuthBuffer.removeAll()
        inFlightVideoFrames = 0
        previous?.cancel()

        conn.stateUpdateHandler = { [weak self] state in
            guard let self else { return }
            switch state {
            case .failed, .cancelled:
                if self.activeStreamConn === conn {
                    self.activeStreamConn = nil
                    self.streamAuthenticated = false
                    self.inFlightVideoFrames = 0
                }
            default:
                break
            }
        }
        conn.start(queue: stateQueue)
        readStreamHandshake(conn)
    }

    private func readStreamHandshake(_ conn: NWConnection) {
        conn.receive(minimumIncompleteLength: 1, maximumLength: 4096) { [weak self] data, _, isComplete, error in
            guard let self else { return }
            if let data, !data.isEmpty {
                self.streamAuthBuffer.append(data)
                if let nl = self.streamAuthBuffer.range(of: Data([0x0A])) {
                    let line = self.streamAuthBuffer.subdata(in: 0..<nl.lowerBound)
                    self.streamAuthBuffer.removeAll()
                    self.handleStreamHandshake(line, conn: conn)
                    return
                }
            }
            if isComplete || error != nil {
                conn.cancel()
                return
            }
            if self.activeStreamConn === conn && !self.streamAuthenticated {
                self.readStreamHandshake(conn)
            }
        }
    }

    private func handleStreamHandshake(_ data: Data, conn: NWConnection) {
        guard let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              (obj["type"] as? String) == "stream_auth",
              let deviceId = obj["deviceId"] as? String,
              let token = obj["token"] as? String,
              tokenValidator(deviceId, token) else {
            conn.cancel()
            return
        }

        let readyPayload: [String: Any] = [
            "type": "stream_ready",
            "width": captureWidth,
            "height": captureHeight,
            "fps": captureFps,
            "codec": activeCodec,
            "audioEnabled": audioEnabled,
            "sampleRate": 48000,
            "channels": 2
        ]
        guard var readyBytes = try? JSONSerialization.data(withJSONObject: readyPayload) else {
            conn.cancel()
            return
        }
        readyBytes.append(0x0A)
        conn.send(content: readyBytes, completion: .contentProcessed { [weak self] err in
            guard let self else { return }
            if err != nil {
                conn.cancel()
                return
            }
            self.stateQueue.async {
                if self.activeStreamConn === conn {
                    self.streamAuthenticated = true
                    self.forceNextKeyFrame = true
                }
            }
        })
    }

    // MARK: - VideoToolbox HEVC / H.264 Low-Latency Encoder

    private func setupEncoder(width: Int, height: Int, fps: Int, bitrate: Int, codec: String) throws {
        let codecType: CMVideoCodecType = (codec == "hevc") ? kCMVideoCodecType_HEVC : kCMVideoCodecType_H264
        var session: VTCompressionSession?
        let status = VTCompressionSessionCreate(
            allocator: kCFAllocatorDefault,
            width: Int32(width),
            height: Int32(height),
            codecType: codecType,
            encoderSpecification: nil,
            imageBufferAttributes: nil,
            compressedDataAllocator: nil,
            outputCallback: nil,
            refcon: nil,
            compressionSessionOut: &session
        )
        guard status == noErr, let vt = session else {
            throw NSError(domain: "OmniQuestCast", code: Int(status), userInfo: [
                NSLocalizedDescriptionKey: "无法创建 \(codec.uppercased()) 硬件编码器 (\(status))"
            ])
        }

        VTSessionSetProperty(vt, key: kVTCompressionPropertyKey_RealTime, value: kCFBooleanTrue)
        VTSessionSetProperty(vt, key: kVTCompressionPropertyKey_AllowFrameReordering, value: kCFBooleanFalse)
        VTSessionSetProperty(vt, key: kVTCompressionPropertyKey_MaxFrameDelayCount, value: 0 as CFNumber)
        if codec == "hevc" {
            VTSessionSetProperty(vt, key: kVTCompressionPropertyKey_ProfileLevel, value: kVTProfileLevel_HEVC_Main_AutoLevel)
        } else {
            VTSessionSetProperty(vt, key: kVTCompressionPropertyKey_ProfileLevel, value: kVTProfileLevel_H264_High_AutoLevel)
        }
        VTSessionSetProperty(vt, key: kVTCompressionPropertyKey_AverageBitRate, value: bitrate as CFNumber)
        // Cap burst rate to 1.4x average bitrate per second to avoid multi-screen Wi-Fi stalls on IDR frames
        let bytesPerSec = Int(Double(bitrate) * 1.4 / 8.0)
        let dataRateLimits: [NSNumber] = [NSNumber(value: bytesPerSec), NSNumber(value: 1)]
        VTSessionSetProperty(vt, key: kVTCompressionPropertyKey_DataRateLimits, value: dataRateLimits as CFArray)
        VTSessionSetProperty(vt, key: kVTCompressionPropertyKey_ExpectedFrameRate, value: fps as CFNumber)
        // Longer keyframe interval (6s) prevents simultaneous multi-screen IDR bursts while static screens emit 0 frames
        VTSessionSetProperty(vt, key: kVTCompressionPropertyKey_MaxKeyFrameInterval, value: (fps * 6) as CFNumber)
        VTSessionSetProperty(vt, key: kVTCompressionPropertyKey_MaxKeyFrameIntervalDuration, value: 6.0 as CFNumber)
        VTCompressionSessionPrepareToEncodeFrames(vt)

        stateQueue.sync {
            self.compressionSession = vt
        }
    }

    // MARK: - SCStreamOutput & SCStreamDelegate

    func stream(_ stream: SCStream, didOutputSampleBuffer sampleBuffer: CMSampleBuffer, of type: SCStreamOutputType) {
        guard CMSampleBufferIsValid(sampleBuffer) else { return }
        if type == .audio {
            handleAudioSample(sampleBuffer)
            return
        }
        guard type == .screen, let imageBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }

        let (vt, shouldForceKey, hasClient) = stateQueue.sync {
            let force = self.forceNextKeyFrame
            if force && self.streamAuthenticated {
                self.forceNextKeyFrame = false
            }
            return (self.compressionSession, force, self.streamAuthenticated && self.activeStreamConn != nil)
        }
        guard hasClient, let session = vt else { return }

        let pts = CMSampleBufferGetPresentationTimeStamp(sampleBuffer)
        let duration = CMSampleBufferGetDuration(sampleBuffer)
        var frameProps: CFDictionary?
        if shouldForceKey {
            frameProps = [kVTEncodeFrameOptionKey_ForceKeyFrame: kCFBooleanTrue] as CFDictionary
        }

        VTCompressionSessionEncodeFrame(
            session,
            imageBuffer: imageBuffer,
            presentationTimeStamp: pts,
            duration: duration,
            frameProperties: frameProps,
            infoFlagsOut: nil
        ) { [weak self] status, _, encodedSample in
            guard status == noErr, let encodedSample, let self else { return }
            self.handleEncodedVideoSample(encodedSample)
        }
    }

    func stream(_ stream: SCStream, didStopWithError error: Error) {
        onError("录屏流已中断：\(error.localizedDescription)")
        stop()
    }

    private func handleEncodedVideoSample(_ sampleBuffer: CMSampleBuffer) {
        let attachments = CMSampleBufferGetSampleAttachmentsArray(sampleBuffer, createIfNecessary: false) as? [[CFString: Any]]
        let notSync = (attachments?.first?[kCMSampleAttachmentKey_NotSync] as? Bool) ?? false
        let isKeyFrame = !notSync

        var annexB = Data()
        let startCode: [UInt8] = [0x00, 0x00, 0x00, 0x01]
        let isHevc = stateQueue.sync { self.activeCodec == "hevc" }

        if isKeyFrame, let formatDesc = CMSampleBufferGetFormatDescription(sampleBuffer) {
            var paramCount = 0
            if isHevc {
                CMVideoFormatDescriptionGetHEVCParameterSetAtIndex(
                    formatDesc, parameterSetIndex: 0,
                    parameterSetPointerOut: nil, parameterSetSizeOut: nil,
                    parameterSetCountOut: &paramCount, nalUnitHeaderLengthOut: nil
                )
                for idx in 0..<paramCount {
                    var ptr: UnsafePointer<UInt8>?
                    var size = 0
                    if CMVideoFormatDescriptionGetHEVCParameterSetAtIndex(
                        formatDesc, parameterSetIndex: idx,
                        parameterSetPointerOut: &ptr, parameterSetSizeOut: &size,
                        parameterSetCountOut: nil, nalUnitHeaderLengthOut: nil
                    ) == noErr, let ptr, size > 0 {
                        annexB.append(contentsOf: startCode)
                        annexB.append(ptr, count: size)
                    }
                }
            } else {
                CMVideoFormatDescriptionGetH264ParameterSetAtIndex(
                    formatDesc, parameterSetIndex: 0,
                    parameterSetPointerOut: nil, parameterSetSizeOut: nil,
                    parameterSetCountOut: &paramCount, nalUnitHeaderLengthOut: nil
                )
                for idx in 0..<paramCount {
                    var ptr: UnsafePointer<UInt8>?
                    var size = 0
                    if CMVideoFormatDescriptionGetH264ParameterSetAtIndex(
                        formatDesc, parameterSetIndex: idx,
                        parameterSetPointerOut: &ptr, parameterSetSizeOut: &size,
                        parameterSetCountOut: nil, nalUnitHeaderLengthOut: nil
                    ) == noErr, let ptr, size > 0 {
                        annexB.append(contentsOf: startCode)
                        annexB.append(ptr, count: size)
                    }
                }
            }
        }

        guard let blockBuffer = CMSampleBufferGetDataBuffer(sampleBuffer) else { return }
        var totalLen = 0
        var dataPointer: UnsafeMutablePointer<Int8>?
        guard CMBlockBufferGetDataPointer(blockBuffer, atOffset: 0, lengthAtOffsetOut: nil, totalLengthOut: &totalLen, dataPointerOut: &dataPointer) == kCMBlockBufferNoErr,
              let basePtr = dataPointer else { return }

        var offset = 0
        while offset + 4 <= totalLen {
            var nalLenBE: UInt32 = 0
            memcpy(&nalLenBE, basePtr.advanced(by: offset), 4)
            let nalLen = Int(UInt32(bigEndian: nalLenBE))
            offset += 4
            if nalLen <= 0 || offset + nalLen > totalLen { break }
            annexB.append(contentsOf: startCode)
            let rawPtr = UnsafeRawPointer(basePtr.advanced(by: offset)).assumingMemoryBound(to: UInt8.self)
            annexB.append(rawPtr, count: nalLen)
            offset += nalLen
        }

        guard !annexB.isEmpty else { return }

        let pts = CMSampleBufferGetPresentationTimeStamp(sampleBuffer)
        let ptsUs: Int64 = pts.isValid && pts.timescale > 0
            ? Int64((Double(pts.value) / Double(pts.timescale)) * 1_000_000.0)
            : Int64(Date().timeIntervalSince1970 * 1_000_000.0)

        var packet = Data(capacity: 13 + annexB.count)
        var lenBE = UInt32(annexB.count).bigEndian
        var ptsBE = ptsUs.bigEndian
        let flags: UInt8 = isKeyFrame ? 0x01 : 0x00
        withUnsafeBytes(of: &lenBE) { packet.append(contentsOf: $0) }
        withUnsafeBytes(of: &ptsBE) { packet.append(contentsOf: $0) }
        packet.append(flags)
        packet.append(annexB)

        stateQueue.async { [weak self] in
            guard let self, self.streamAuthenticated, let conn = self.activeStreamConn else { return }
            if !isKeyFrame && self.inFlightVideoFrames >= 6 {
                return
            }
            self.inFlightVideoFrames += 1
            conn.send(content: packet, completion: .contentProcessed { [weak self] err in
                self?.stateQueue.async {
                    guard let self else { return }
                    self.inFlightVideoFrames = max(0, self.inFlightVideoFrames - 1)
                    if err != nil && self.activeStreamConn === conn {
                        conn.cancel()
                        self.activeStreamConn = nil
                        self.streamAuthenticated = false
                    }
                }
            })
        }
    }

    // MARK: - ScreenCaptureKit System Audio (48kHz Stereo Float32 -> Int16 Interleaved PCM)

    private func handleAudioSample(_ sampleBuffer: CMSampleBuffer) {
        let shouldSend = stateQueue.sync { self.streamAuthenticated && self.audioEnabled && self.activeStreamConn != nil }
        guard shouldSend else { return }

        guard let formatDesc = CMSampleBufferGetFormatDescription(sampleBuffer),
              let asbdPtr = CMAudioFormatDescriptionGetStreamBasicDescription(formatDesc) else {
            return
        }
        let asbd = asbdPtr.pointee
        let numFrames = CMSampleBufferGetNumSamples(sampleBuffer)
        guard numFrames > 0 else { return }

        var blockBuffer: CMBlockBuffer?
        var bufferListSizeNeeded = 0
        CMSampleBufferGetAudioBufferListWithRetainedBlockBuffer(
            sampleBuffer,
            bufferListSizeNeededOut: &bufferListSizeNeeded,
            bufferListOut: nil,
            bufferListSize: 0,
            blockBufferAllocator: nil,
            blockBufferMemoryAllocator: nil,
            flags: 0,
            blockBufferOut: nil
        )
        guard bufferListSizeNeeded > 0 else { return }

        let rawABL = UnsafeMutableRawPointer.allocate(byteCount: bufferListSizeNeeded, alignment: MemoryLayout<AudioBufferList>.alignment)
        defer { rawABL.deallocate() }
        let ablPtr = rawABL.assumingMemoryBound(to: AudioBufferList.self)

        let status = CMSampleBufferGetAudioBufferListWithRetainedBlockBuffer(
            sampleBuffer,
            bufferListSizeNeededOut: nil,
            bufferListOut: ablPtr,
            bufferListSize: bufferListSizeNeeded,
            blockBufferAllocator: kCFAllocatorDefault,
            blockBufferMemoryAllocator: kCFAllocatorDefault,
            flags: kCMSampleBufferFlag_AudioBufferList_Assure16ByteAlignment,
            blockBufferOut: &blockBuffer
        )
        guard status == noErr else { return }

        let buffers = UnsafeMutableAudioBufferListPointer(ablPtr)
        let isFloat = (asbd.mFormatFlags & kAudioFormatFlagIsFloat) != 0
        let isNonInterleaved = (asbd.mFormatFlags & kAudioFormatFlagIsNonInterleaved) != 0

        var pcm16 = [Int16](repeating: 0, count: numFrames * 2)
        if isFloat {
            if isNonInterleaved && buffers.count >= 2,
               let lRaw = buffers[0].mData?.assumingMemoryBound(to: Float.self),
               let rRaw = buffers[1].mData?.assumingMemoryBound(to: Float.self) {
                let count = min(numFrames, Int(buffers[0].mDataByteSize) / 4, Int(buffers[1].mDataByteSize) / 4)
                for i in 0..<count {
                    pcm16[i * 2] = Self.floatToInt16(lRaw[i])
                    pcm16[i * 2 + 1] = Self.floatToInt16(rRaw[i])
                }
            } else if let raw = buffers.first?.mData?.assumingMemoryBound(to: Float.self) {
                let channels = max(1, Int(asbd.mChannelsPerFrame))
                let available = Int(buffers[0].mDataByteSize) / (4 * channels)
                let count = min(numFrames, available)
                for i in 0..<count {
                    let l = raw[i * channels]
                    let r = channels >= 2 ? raw[i * channels + 1] : l
                    pcm16[i * 2] = Self.floatToInt16(l)
                    pcm16[i * 2 + 1] = Self.floatToInt16(r)
                }
            } else {
                return
            }
        } else {
            return
        }

        let pcmBytes = pcm16.withUnsafeBytes { Data($0) }
        guard !pcmBytes.isEmpty else { return }

        let pts = CMSampleBufferGetPresentationTimeStamp(sampleBuffer)
        let ptsUs: Int64 = pts.isValid && pts.timescale > 0
            ? Int64((Double(pts.value) / Double(pts.timescale)) * 1_000_000.0)
            : 0

        var packet = Data(capacity: 13 + pcmBytes.count)
        var lenBE = UInt32(pcmBytes.count).bigEndian
        var ptsBE = ptsUs.bigEndian
        let flags: UInt8 = 0x80 // Audio PCM packet flag
        withUnsafeBytes(of: &lenBE) { packet.append(contentsOf: $0) }
        withUnsafeBytes(of: &ptsBE) { packet.append(contentsOf: $0) }
        packet.append(flags)
        packet.append(pcmBytes)

        stateQueue.async { [weak self] in
            guard let self, self.streamAuthenticated, self.audioEnabled, let conn = self.activeStreamConn else { return }
            conn.send(content: packet, completion: .contentProcessed { _ in })
        }
    }

    private static func floatToInt16(_ sample: Float) -> Int16 {
        let clamped = max(-1.0, min(1.0, sample))
        return Int16((clamped * 32767.0).rounded())
    }
}
