import AppKit
import CoreGraphics
import Foundation

/// Seamless 4-edge (or single-edge) PC -> Quest mouse & keyboard takeover ("电脑输入").
/// Default mode "any" allows sliding the Mac cursor off ANY of the 4 borders (left/right/top/bottom)
/// directly into Quest, matching Windows Mixed Reality Link's continuous workspace feel.
final class MacCrossScreenController: @unchecked Sendable {
    enum EdgeMode: String {
        case any, left, right, top, bottom
    }

    private let lock = NSLock()
    private var enabled = false
    private var edgeMode: EdgeMode = .any
    private var activeExitEdge: String = "right"
    private var controllingQuest = false
    private var edgePushAccumulator: Double = 0
    private var lastEdgeCandidate: String = ""
    private var returnCooldownUntil: TimeInterval = 0
    private var eventTap: CFMachPort?
    private var runLoopSource: CFRunLoopSource?

    var onSendEvent: (([String: Any]) -> Void)?
    var onControlStateChanged: ((Bool) -> Void)?

    var isEnabled: Bool {
        lock.lock()
        defer { lock.unlock() }
        return enabled
    }

    var isTapInstalled: Bool {
        eventTap != nil
    }

    func retryInstallTapIfNeeded() {
        guard isEnabled, eventTap == nil else { return }
        DispatchQueue.main.async { [weak self] in
            self?.installEventTap()
        }
    }

    func configure(enabled: Bool, edgeRaw: String) {
        let parsedMode = EdgeMode(rawValue: edgeRaw.lowercased()) ?? .any
        lock.lock()
        let wasEnabled = self.enabled
        self.enabled = enabled
        self.edgeMode = parsedMode
        lock.unlock()

        if enabled && !wasEnabled {
            DispatchQueue.main.async { [weak self] in
                self?.installEventTap()
            }
        } else if !enabled {
            releaseQuestControl(nudgeInside: false)
            DispatchQueue.main.async { [weak self] in
                self?.removeEventTap()
            }
        }
    }

    func returnToMac() {
        releaseQuestControl(nudgeInside: true)
    }

    func stop() {
        configure(enabled: false, edgeRaw: "any")
    }

    private func installEventTap() {
        guard eventTap == nil else { return }
        guard AXIsProcessTrusted() else { return }

        let mask: CGEventMask =
            (1 << CGEventType.mouseMoved.rawValue) |
            (1 << CGEventType.leftMouseDown.rawValue) |
            (1 << CGEventType.leftMouseUp.rawValue) |
            (1 << CGEventType.leftMouseDragged.rawValue) |
            (1 << CGEventType.rightMouseDown.rawValue) |
            (1 << CGEventType.rightMouseUp.rawValue) |
            (1 << CGEventType.rightMouseDragged.rawValue) |
            (1 << CGEventType.otherMouseDown.rawValue) |
            (1 << CGEventType.otherMouseUp.rawValue) |
            (1 << CGEventType.scrollWheel.rawValue) |
            (1 << CGEventType.keyDown.rawValue) |
            (1 << CGEventType.keyUp.rawValue)

        let refcon = Unmanaged.passUnretained(self).toOpaque()
        guard let tap = CGEvent.tapCreate(
            tap: .cgSessionEventTap,
            place: .headInsertEventTap,
            options: .defaultTap,
            eventsOfInterest: mask,
            callback: { _, type, event, userInfo in
                guard let userInfo else { return Unmanaged.passUnretained(event) }
                let ctrl = Unmanaged<MacCrossScreenController>.fromOpaque(userInfo).takeUnretainedValue()
                return ctrl.handleTapEvent(type: type, event: event)
            },
            userInfo: refcon
        ) else {
            return
        }

        let source = CFMachPortCreateRunLoopSource(kCFAllocatorDefault, tap, 0)
        CFRunLoopAddSource(CFRunLoopGetMain(), source, .commonModes)
        CGEvent.tapEnable(tap: tap, enable: true)
        eventTap = tap
        runLoopSource = source
    }

    private func removeEventTap() {
        if let tap = eventTap {
            CGEvent.tapEnable(tap: tap, enable: false)
        }
        if let src = runLoopSource {
            CFRunLoopRemoveSource(CFRunLoopGetMain(), src, .commonModes)
        }
        eventTap = nil
        runLoopSource = nil
    }

    private func handleTapEvent(type: CGEventType, event: CGEvent) -> Unmanaged<CGEvent>? {
        if type == .tapDisabledByTimeout || type == .tapDisabledByUserInput {
            if let tap = eventTap {
                CGEvent.tapEnable(tap: tap, enable: true)
            }
            return Unmanaged.passUnretained(event)
        }

        lock.lock()
        let isEnabled = enabled
        let isControlling = controllingQuest
        let curMode = edgeMode
        let cooldown = returnCooldownUntil
        lock.unlock()

        guard isEnabled else {
            return Unmanaged.passUnretained(event)
        }

        if !isControlling {
            if type == .keyDown {
                let keyCode = Int(event.getIntegerValueField(.keyboardEventKeycode))
                let flags = event.flags
                // Direct toggle hotkey: Ctrl + Option + M (keyCode 46) jumps mouse straight into Quest!
                if keyCode == 46 && flags.contains(.maskControl) && flags.contains(.maskAlternate) {
                    enterQuestControl(exitedEdge: "right")
                    return nil
                }
            }
            if type == .mouseMoved || type == .leftMouseDragged {
                let now = Date().timeIntervalSince1970
                if now < cooldown { return Unmanaged.passUnretained(event) }
                let loc = event.location
                let dx = event.getDoubleValueField(.mouseEventDeltaX)
                let dy = event.getDoubleValueField(.mouseEventDeltaY)
                if let exitedEdge = detectEdgeExit(at: loc, dx: dx, dy: dy, mode: curMode) {
                    enterQuestControl(exitedEdge: exitedEdge)
                    return nil
                }
            }
            return Unmanaged.passUnretained(event)
        }

        // Currently controlling Quest — forward & swallow local Mac event
        switch type {
        case .mouseMoved, .leftMouseDragged, .rightMouseDragged:
            let dx = event.getDoubleValueField(.mouseEventDeltaX)
            let dy = event.getDoubleValueField(.mouseEventDeltaY)
            if abs(dx) > 0.01 || abs(dy) > 0.01 {
                onSendEvent?([
                    "type": "quest_input",
                    "kind": "mouse_move",
                    "dx": dx,
                    "dy": dy
                ])
            }
            return nil

        case .leftMouseDown, .leftMouseUp:
            onSendEvent?([
                "type": "quest_input",
                "kind": "mouse_button",
                "button": 0,
                "down": type == .leftMouseDown
            ])
            return nil

        case .rightMouseDown, .rightMouseUp:
            onSendEvent?([
                "type": "quest_input",
                "kind": "mouse_button",
                "button": 1,
                "down": type == .rightMouseDown
            ])
            return nil

        case .otherMouseDown, .otherMouseUp:
            onSendEvent?([
                "type": "quest_input",
                "kind": "mouse_button",
                "button": 2,
                "down": type == .otherMouseDown
            ])
            return nil

        case .scrollWheel:
            let dy = event.getDoubleValueField(.scrollWheelEventPointDeltaAxis1)
            let dx = event.getDoubleValueField(.scrollWheelEventPointDeltaAxis2)
            onSendEvent?([
                "type": "quest_input",
                "kind": "mouse_scroll",
                "dx": dx,
                "dy": dy
            ])
            return nil

        case .keyDown, .keyUp:
            let keyCode = Int(event.getIntegerValueField(.keyboardEventKeycode))
            let flags = event.flags
            // Release hotkey: Ctrl + Option + Esc (53) OR Ctrl + Option + M (46)
            if type == .keyDown && (keyCode == 53 || keyCode == 46) && flags.contains(.maskControl) && flags.contains(.maskAlternate) {
                releaseQuestControl(nudgeInside: true)
                return nil
            }
            var chars = ""
            if type == .keyDown {
                var len = 0
                var buf = [UniChar](repeating: 0, count: 4)
                event.keyboardGetUnicodeString(maxStringLength: 4, actualStringLength: &len, unicodeString: &buf)
                if len > 0 {
                    chars = String(utf16CodeUnits: buf, count: len)
                }
            }
            onSendEvent?([
                "type": "quest_input",
                "kind": "key",
                "keyCode": keyCode,
                "down": type == .keyDown,
                "chars": chars
            ])
            return nil

        default:
            return Unmanaged.passUnretained(event)
        }
    }

    private func detectEdgeExit(at loc: CGPoint, dx: Double, dy: Double, mode: EdgeMode) -> String? {
        var minX = CGFloat.greatestFiniteMagnitude
        var minY = CGFloat.greatestFiniteMagnitude
        var maxX = -CGFloat.greatestFiniteMagnitude
        var maxY = -CGFloat.greatestFiniteMagnitude

        var displayCount: UInt32 = 0
        var activeDisplays = [CGDirectDisplayID](repeating: 0, count: 8)
        if CGGetActiveDisplayList(8, &activeDisplays, &displayCount) == .success && displayCount > 0 {
            for i in 0..<Int(displayCount) {
                let b = CGDisplayBounds(activeDisplays[i])
                minX = min(minX, b.minX)
                minY = min(minY, b.minY)
                maxX = max(maxX, b.maxX)
                maxY = max(maxY, b.maxY)
            }
        } else {
            let b = CGDisplayBounds(CGMainDisplayID())
            minX = b.minX; minY = b.minY; maxX = b.maxX; maxY = b.maxY
        }

        // Check all allowed edges (mode == .any allows ALL 4 borders!)
        var candidate = ""
        if (mode == .any || mode == .right) && loc.x >= maxX - 3.0 && dx >= 0.0 {
            candidate = "right"
        } else if (mode == .any || mode == .left) && loc.x <= minX + 3.0 && dx <= 0.0 {
            candidate = "left"
        } else if (mode == .any || mode == .top) && loc.y <= minY + 3.0 && dy <= 0.0 {
            candidate = "top"
        } else if (mode == .any || mode == .bottom) && loc.y >= maxY - 3.0 && dy >= 0.0 {
            candidate = "bottom"
        }

        lock.lock()
        defer { lock.unlock() }
        if !candidate.isEmpty {
            if candidate != lastEdgeCandidate {
                lastEdgeCandidate = candidate
                edgePushAccumulator = 0
            }
            // Count consecutive clamped edge pushes so even 0-delta clamped trackpads trigger reliably
            edgePushAccumulator += 1.0
            if edgePushAccumulator >= 3.0 {
                edgePushAccumulator = 0
                lastEdgeCandidate = ""
                return candidate
            }
        } else {
            edgePushAccumulator = 0
            lastEdgeCandidate = ""
        }
        return nil
    }

    private func enterQuestControl(exitedEdge: String) {
        lock.lock()
        if controllingQuest { lock.unlock(); return }
        controllingQuest = true
        activeExitEdge = exitedEdge
        lock.unlock()

        CGAssociateMouseAndMouseCursorPosition(0)
        CGDisplayHideCursor(CGMainDisplayID())
        onSendEvent?([
            "type": "quest_input_state",
            "active": true,
            "edge": exitedEdge
        ])
        onControlStateChanged?(true)
    }

    private func releaseQuestControl(nudgeInside: Bool) {
        lock.lock()
        let wasControlling = controllingQuest
        controllingQuest = false
        let exitEdge = activeExitEdge
        returnCooldownUntil = Date().timeIntervalSince1970 + 0.35
        edgePushAccumulator = 0
        lastEdgeCandidate = ""
        lock.unlock()

        guard wasControlling else { return }

        if nudgeInside {
            let cur = CGEvent(source: nil)?.location ?? CGPoint(x: 400, y: 400)
            let nudged: CGPoint
            switch exitEdge {
            case "right": nudged = CGPoint(x: cur.x - 18, y: cur.y)
            case "left": nudged = CGPoint(x: cur.x + 18, y: cur.y)
            case "top": nudged = CGPoint(x: cur.x, y: cur.y + 18)
            case "bottom": nudged = CGPoint(x: cur.x, y: cur.y - 18)
            default: nudged = CGPoint(x: cur.x - 18, y: cur.y)
            }
            CGWarpMouseCursorPosition(nudged)
        }
        CGAssociateMouseAndMouseCursorPosition(1)
        CGDisplayShowCursor(CGMainDisplayID())
        onSendEvent?([
            "type": "quest_input_state",
            "active": false,
            "edge": exitEdge
        ])
        onControlStateChanged?(false)
    }
}
