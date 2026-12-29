import CoreAudio
import Foundation

/// Controls Mac default output device mute state when audio routing is set to "headset" only,
/// and cleanly restores the user's original mute state on stop or mode switch.
final class MacAudioController: @unchecked Sendable {
    private let lock = NSLock()
    private var didMuteForCast = false
    private var originalMuteState: UInt32 = 0

    func applyAudioMode(_ mode: String) {
        lock.lock()
        defer { lock.unlock() }

        if mode == "headset" {
            guard !didMuteForCast else { return }
            if let dev = defaultOutputDevice(), let current = getMute(dev) {
                originalMuteState = current
                if current == 0 {
                    _ = setMute(dev, muted: true)
                    didMuteForCast = true
                }
            }
        } else {
            restoreLocked()
        }
    }

    func restore() {
        lock.lock()
        defer { lock.unlock() }
        restoreLocked()
    }

    private func restoreLocked() {
        guard didMuteForCast else { return }
        didMuteForCast = false
        if let dev = defaultOutputDevice() {
            _ = setMute(dev, muted: originalMuteState != 0)
        }
    }

    private func defaultOutputDevice() -> AudioDeviceID? {
        var deviceID = AudioDeviceID(0)
        var size = UInt32(MemoryLayout<AudioDeviceID>.size)
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDefaultOutputDevice,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        let status = AudioObjectGetPropertyData(
            AudioObjectID(kAudioObjectSystemObject),
            &address,
            0,
            nil,
            &size,
            &deviceID
        )
        return (status == noErr && deviceID != 0) ? deviceID : nil
    }

    private func getMute(_ device: AudioDeviceID) -> UInt32? {
        var muted: UInt32 = 0
        var size = UInt32(MemoryLayout<UInt32>.size)
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyMute,
            mScope: kAudioDevicePropertyScopeOutput,
            mElement: kAudioObjectPropertyElementMain
        )
        guard AudioObjectHasProperty(device, &address) else { return nil }
        let status = AudioObjectGetPropertyData(device, &address, 0, nil, &size, &muted)
        return status == noErr ? muted : nil
    }

    private func setMute(_ device: AudioDeviceID, muted: Bool) -> Bool {
        var value: UInt32 = muted ? 1 : 0
        let size = UInt32(MemoryLayout<UInt32>.size)
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyMute,
            mScope: kAudioDevicePropertyScopeOutput,
            mElement: kAudioObjectPropertyElementMain
        )
        guard AudioObjectHasProperty(device, &address) else { return false }
        return AudioObjectSetPropertyData(device, &address, 0, nil, size, &value) == noErr
    }
}
