import AudioToolbox

/// A connected device with at least one input channel. `uid` survives reconnects; `id` doesn't.
struct AudioInput {
    let id: AudioDeviceID
    let uid: String
    let name: String
    let transport: String  // bltn, blue, usb , virt…

    static func all() -> [AudioInput] {
        objects(AudioObjectID(kAudioObjectSystemObject), kAudioHardwarePropertyDevices).compactMap { id in
            guard inputChannels(id) > 0, let uid = string(id, kAudioDevicePropertyDeviceUID), let name = string(id, kAudioObjectPropertyName) else { return nil }
            return AudioInput(id: id, uid: uid, name: name, transport: fourCC(id, kAudioDevicePropertyTransportType))
        }
    }

    /// The processes using audio, as CoreAudio lists them. Without this one: it would hear of its own doing, and playing into a device that's also an input looks like recording it.
    static var processes: [AudioObjectID] { objects(AudioObjectID(kAudioObjectSystemObject), kAudioHardwarePropertyProcessObjectList).filter { number($0, kAudioProcessPropertyPID) != UInt32(getpid()) } }

    /// Whether `id` is the device, or an aggregate device with it inside.
    static func includes(_ id: AudioObjectID, _ device: AudioDeviceID) -> Bool {
        id == device || objects(id, kAudioAggregateDevicePropertyActiveSubDeviceList).contains(device)
    }

    /// Whether recording `id` records nothing but the device: it is that one, or an aggregate of it and devices without an input.
    static func recordsOnly(_ id: AudioObjectID, _ device: AudioDeviceID) -> Bool {
        id == device || objects(id, kAudioAggregateDevicePropertyActiveSubDeviceList).filter { inputChannels($0) > 0 } == [device]
    }

    /// Whether a process other than this one is recording from the device, by itself or as part of an aggregate one, which is what echo cancellation makes.
    static func othersRecord(_ device: AudioDeviceID) -> Bool {
        processes.contains { process in
            number(process, kAudioProcessPropertyIsRunningInput) != 0
                && objects(process, kAudioProcessPropertyDevices, kAudioObjectPropertyScopeInput).contains { includes($0, device) }
        }
    }

    /// Calls `changed` on main whenever the property does.
    static func watch(_ object: AudioObjectID, _ selector: AudioObjectPropertySelector, _ changed: @escaping () -> Void) {
        var address = AudioObjectPropertyAddress(mSelector: selector, mScope: kAudioObjectPropertyScopeWildcard, mElement: kAudioObjectPropertyElementMain)
        AudioObjectAddPropertyListenerBlock(object, &address, .main) { _, _ in changed() }
    }

    /// The Mac's default input: what an app records from unless it lets people pick a microphone.
    static var defaultID: AudioDeviceID {
        get {
            var address = defaultInput
            var id = AudioDeviceID(0)
            var size = UInt32(MemoryLayout<AudioDeviceID>.size)
            AudioObjectGetPropertyData(AudioObjectID(kAudioObjectSystemObject), &address, 0, nil, &size, &id)
            return id
        }
        set {
            var address = defaultInput
            var id = newValue
            AudioObjectSetPropertyData(AudioObjectID(kAudioObjectSystemObject), &address, 0, nil, UInt32(MemoryLayout<AudioDeviceID>.size), &id)
        }
    }

    private static let defaultInput = AudioObjectPropertyAddress(mSelector: kAudioHardwarePropertyDefaultInputDevice, mScope: kAudioObjectPropertyScopeGlobal, mElement: kAudioObjectPropertyElementMain)

    private static func objects(_ id: AudioObjectID, _ selector: AudioObjectPropertySelector, _ scope: AudioObjectPropertyScope = kAudioObjectPropertyScopeGlobal) -> [AudioObjectID] {
        var address = AudioObjectPropertyAddress(mSelector: selector, mScope: scope, mElement: kAudioObjectPropertyElementMain)
        var size: UInt32 = 0
        guard AudioObjectGetPropertyDataSize(id, &address, 0, nil, &size) == noErr else { return [] }
        var objects = [AudioObjectID](repeating: 0, count: Int(size) / MemoryLayout<AudioObjectID>.size)
        guard AudioObjectGetPropertyData(id, &address, 0, nil, &size, &objects) == noErr else { return [] }
        return Array(objects.prefix(Int(size) / MemoryLayout<AudioObjectID>.size))
    }

    private static func number(_ id: AudioObjectID, _ selector: AudioObjectPropertySelector) -> UInt32 {
        var address = AudioObjectPropertyAddress(mSelector: selector, mScope: kAudioObjectPropertyScopeGlobal, mElement: kAudioObjectPropertyElementMain)
        var value: UInt32 = 0
        var size = UInt32(MemoryLayout<UInt32>.size)
        return AudioObjectGetPropertyData(id, &address, 0, nil, &size, &value) == noErr ? value : 0
    }

    private static func inputChannels(_ id: AudioDeviceID) -> Int {
        var address = AudioObjectPropertyAddress(mSelector: kAudioDevicePropertyStreamConfiguration, mScope: kAudioDevicePropertyScopeInput, mElement: kAudioObjectPropertyElementMain)
        var size: UInt32 = 0
        guard AudioObjectGetPropertyDataSize(id, &address, 0, nil, &size) == noErr, size > 0 else { return 0 }
        let raw = UnsafeMutableRawPointer.allocate(byteCount: Int(size), alignment: MemoryLayout<AudioBufferList>.alignment)
        defer { raw.deallocate() }
        guard AudioObjectGetPropertyData(id, &address, 0, nil, &size, raw) == noErr else { return 0 }
        return UnsafeMutableAudioBufferListPointer(raw.assumingMemoryBound(to: AudioBufferList.self)).reduce(0) { $0 + Int($1.mNumberChannels) }
    }

    private static func string(_ id: AudioObjectID, _ selector: AudioObjectPropertySelector) -> String? {
        var address = AudioObjectPropertyAddress(mSelector: selector, mScope: kAudioObjectPropertyScopeGlobal, mElement: kAudioObjectPropertyElementMain)
        var value: Unmanaged<CFString>?
        var size = UInt32(MemoryLayout<Unmanaged<CFString>?>.size)
        guard AudioObjectGetPropertyData(id, &address, 0, nil, &size, &value) == noErr, let value else { return nil }
        return value.takeRetainedValue() as String
    }

    static func fourCC(_ id: AudioObjectID, _ selector: AudioObjectPropertySelector) -> String {
        let value = number(id, selector)
        guard value != 0 else { return "?" }
        return String(bytes: withUnsafeBytes(of: value.bigEndian, Array.init), encoding: .ascii) ?? "?"
    }
}

/// A microphone as chunks, socket-ready unless another rate is asked for, plus a 0...1 voice level, both delivered on main.
///
/// An audio queue, because an AVAudioEngine goes silent when it's given another device than the default input, or when the default changes under it, which the phone does as a microphone.
final class Mic {
    /// What the voice socket takes: 16 kHz mono 16-bit little-endian. The queue converts to it.
    static let format = AudioStreamBasicDescription(mSampleRate: 16000, mFormatID: kAudioFormatLinearPCM, mFormatFlags: kLinearPCMFormatFlagIsSignedInteger | kLinearPCMFormatFlagIsPacked, mBytesPerPacket: 2, mFramesPerPacket: 1, mBytesPerFrame: 2, mChannelsPerFrame: 1, mBitsPerChannel: 16, mReserved: 0)
    private static let chunkBytes: UInt32 = 2560  // 80 ms at 16 kHz

    /// Set these before starting.
    var onChunk: ((Data) -> Void)?
    var onLevel: ((Float) -> Void)?
    /// The device it started on.
    private(set) var device: AudioDeviceID?
    private var queue: AudioQueueRef?
    private let delivery = DispatchQueue(label: "mic")  // not main: stopping, on main, waits for what's being delivered
    private let rate: Double

    init(rate: Double = Mic.format.mSampleRate) { self.rate = rate }

    /// Records from the input with this UID, or the system default when it's nil or not connected. With `only`, it's that one or nothing.
    func start(device uid: String?, only: Bool = false) throws {
        stop()
        var format = Self.format
        format.mSampleRate = rate
        var new: AudioQueueRef?
        let onChunk = onChunk, onLevel = onLevel  // what's still on its way after stopping belongs to this recording, not to the next one
        AudioQueueNewInputWithDispatchQueue(&new, &format, 0, delivery) { queue, buffer, _, _, _ in
            let data = Data(bytes: buffer.pointee.mAudioData, count: Int(buffer.pointee.mAudioDataByteSize))
            AudioQueueEnqueueBuffer(queue, buffer, 0, nil)
            guard !data.isEmpty else { return }
            let level = Self.level(pcm: data)
            DispatchQueue.main.async {
                onLevel?(level)
                onChunk?(data)
            }
        }
        guard let new else { throw MicError.noInput }
        queue = new
        device = AudioInput.defaultID
        var found = false
        if let uid, let chosen = AudioInput.all().first(where: { $0.uid == uid }) {
            var uid = uid as CFString
            let set = withUnsafePointer(to: &uid) { AudioQueueSetProperty(new, kAudioQueueProperty_CurrentDevice, $0, UInt32(MemoryLayout<CFString>.size)) }
            if set == noErr { (device, found) = (chosen.id, true) }
        }
        if only && !found {
            stop()
            throw MicError.noInput
        }
        for _ in 0..<5 {
            var buffer: AudioQueueBufferRef?
            AudioQueueAllocateBuffer(new, Self.chunkBytes, &buffer)
            if let buffer { AudioQueueEnqueueBuffer(new, buffer, 0, nil) }
        }
        guard AudioQueueStart(new, nil) == noErr else {
            stop()
            throw MicError.noInput
        }
    }

    func stop() {
        device = nil
        if let queue { AudioQueueDispose(queue, true) }
        queue = nil
    }

    /// Speech sits around -50...-10 dBFS; map that onto 0...1.
    static func level(pcm: Data) -> Float {
        let samples = pcm.withUnsafeBytes { raw in
            stride(from: 0, to: raw.count - 1, by: 2).map { Float(Int16(littleEndian: raw.loadUnaligned(fromByteOffset: $0, as: Int16.self))) / 32768 }
        }
        guard !samples.isEmpty else { return 0 }
        let db = 20 * log10(max(sqrt(samples.reduce(0) { $0 + $1 * $1 } / Float(samples.count)), 1e-6))
        return min(max((db + 50) / 40, 0), 1)
    }
}

enum MicError: LocalizedError {
    case noInput
    var errorDescription: String? { "No microphone available" }
}
