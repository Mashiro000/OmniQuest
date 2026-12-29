import CoreGraphics
import Foundation
import ObjectiveC

/// Manages up to 2 runtime software virtual displays via macOS CoreGraphics (`CGVirtualDisplay`)
/// so users can add up to 2 side-by-side virtual extended screens with custom resolutions
/// (e.g. 2560x1080, 2560x1440, 3840x2160) without installing any third-party driver.
final class VirtualDisplayManager: @unchecked Sendable {
    static let maxVirtualDisplays = 2

    private struct SlotEntry {
        let displayObj: AnyObject
        let displayID: CGDirectDisplayID
        let width: Int
        let height: Int
    }

    private let lock = NSLock()
    // IMPORTANT: CGVirtualDisplay rejects DispatchQueue.main on modern macOS; must use a dedicated non-main queue.
    private let displayQueue = DispatchQueue(label: "com.omniquest.companion.vdisplay", qos: .userInteractive)
    private var slots: [Int: SlotEntry] = [:]
    private var serialCounter: UInt32 = 100

    var isActive: Bool {
        lock.lock()
        defer { lock.unlock() }
        return !slots.isEmpty
    }

    var activeCount: Int {
        lock.lock()
        defer { lock.unlock() }
        return slots.count
    }

    func displayID(forSlot slot: Int) -> CGDirectDisplayID? {
        lock.lock()
        defer { lock.unlock() }
        return slots[slot]?.displayID
    }

    func allVirtualDisplayIDs() -> Set<CGDirectDisplayID> {
        lock.lock()
        defer { lock.unlock() }
        return Set(slots.values.map { $0.displayID })
    }

    func slotDisplayMap() -> [Int: CGDirectDisplayID] {
        lock.lock()
        defer { lock.unlock() }
        var map: [Int: CGDirectDisplayID] = [:]
        for (slot, entry) in slots {
            map[slot] = entry.displayID
        }
        return map
    }

    func create(slot: Int, width: Int, height: Int, refreshRate: Double = 60.0, hiDPI: Bool = true) -> CGDirectDisplayID? {
        guard slot == 1 || slot == 2 else { return nil }
        destroy(slot: slot)

        guard let descClass = NSClassFromString("CGVirtualDisplayDescriptor") as? NSObject.Type,
              let modeClass = NSClassFromString("CGVirtualDisplayMode") as? NSObject.Type,
              let settingsClass = NSClassFromString("CGVirtualDisplaySettings") as? NSObject.Type,
              let displayClass = NSClassFromString("CGVirtualDisplay") as? NSObject.Type else {
            return nil
        }

        let safeW = max(640, min(3840, (width / 2) * 2))
        let safeH = max(480, min(2160, (height / 2) * 2))
        let serial: UInt32 = {
            lock.lock()
            defer { lock.unlock() }
            serialCounter &+= 1
            return serialCounter
        }()

        let descriptor = descClass.init()
        descriptor.setValue("OmniQuest Virtual \(slot)", forKey: "name")
        descriptor.setValue(NSNumber(value: UInt32(max(safeW, 3840))), forKey: "maxPixelsWide")
        descriptor.setValue(NSNumber(value: UInt32(max(safeH, 2160))), forKey: "maxPixelsHigh")
        descriptor.setValue(NSValue(size: NSSize(width: 600, height: 340)), forKey: "sizeInMillimeters")
        descriptor.setValue(NSNumber(value: UInt32(0x1234)), forKey: "vendorID")
        descriptor.setValue(NSNumber(value: UInt32(0x5680 + slot)), forKey: "productID")
        descriptor.setValue(NSNumber(value: serial), forKey: "serialNum")
        descriptor.setValue(displayQueue, forKey: "queue")

        let allocSel = NSSelectorFromString("alloc")
        let initSel = NSSelectorFromString("initWithDescriptor:")
        let modeInitSel = NSSelectorFromString("initWithWidth:height:refreshRate:")
        let applySel = NSSelectorFromString("applySettings:")

        guard let allocDispImp = class_getMethodImplementation(object_getClass(displayClass), allocSel),
              let initDispImp = class_getMethodImplementation(displayClass, initSel),
              let allocModeImp = class_getMethodImplementation(object_getClass(modeClass), allocSel),
              let initModeImp = class_getMethodImplementation(modeClass, modeInitSel),
              let applyImp = class_getMethodImplementation(displayClass, applySel) else {
            return nil
        }

        typealias AllocIMP = @convention(c) (AnyClass, Selector) -> AnyObject?
        typealias InitIMP = @convention(c) (AnyObject, Selector, AnyObject) -> AnyObject?
        typealias ModeInitIMP = @convention(c) (AnyObject, Selector, UInt32, UInt32, Double) -> AnyObject?
        typealias ApplyIMP = @convention(c) (AnyObject, Selector, AnyObject) -> Bool

        let allocDisp = unsafeBitCast(allocDispImp, to: AllocIMP.self)
        let initDisp = unsafeBitCast(initDispImp, to: InitIMP.self)
        let allocMode = unsafeBitCast(allocModeImp, to: AllocIMP.self)
        let initMode = unsafeBitCast(initModeImp, to: ModeInitIMP.self)
        let applyFn = unsafeBitCast(applyImp, to: ApplyIMP.self)

        guard let rawDisp = allocDisp(displayClass, allocSel),
              let display = initDisp(rawDisp, initSel, descriptor) as? NSObject else {
            return nil
        }

        var modes: [AnyObject] = []
        let presets: [(Int, Int)] = [
            (safeW, safeH),
            (2560, 1440),
            (1920, 1080),
            (3840, 2160)
        ]
        var seen = Set<String>()
        for (w, h) in presets {
            let key = "\(w)x\(h)"
            if seen.contains(key) { continue }
            seen.insert(key)
            if let mRaw = allocMode(modeClass, allocSel),
               let m = initMode(mRaw, modeInitSel, UInt32(w), UInt32(h), refreshRate) {
                modes.append(m)
            }
        }

        let settings = settingsClass.init()
        settings.setValue(NSNumber(value: hiDPI ? 1 : 0), forKey: "hiDPI")
        settings.setValue(modes, forKey: "modes")
        _ = applyFn(display, applySel, settings)

        if let idNum = display.value(forKey: "displayID") as? NSNumber, idNum.uint32Value != 0 {
            let dispId = CGDirectDisplayID(idNum.uint32Value)
            lock.lock()
            slots[slot] = SlotEntry(displayObj: display, displayID: dispId, width: safeW, height: safeH)
            lock.unlock()
            return dispId
        }
        return nil
    }

    func destroy(slot: Int) {
        lock.lock()
        slots.removeValue(forKey: slot)
        lock.unlock()
    }

    func destroyAll() {
        lock.lock()
        slots.removeAll()
        lock.unlock()
    }
}
