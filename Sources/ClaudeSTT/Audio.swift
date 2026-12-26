import AVFoundation
import CoreAudio

/// A connected device with at least one input channel. `uid` survives reconnects; `id` doesn't.
struct AudioInput {
    let id: AudioDeviceID
    let uid: String
    let name: String
    let transport: String  // bltn, blue, usb , virt…

    static func all() -> [AudioInput] {
        var address = AudioObjectPropertyAddress(mSelector: kAudioHardwarePropertyDevices, mScope: kAudioObjectPropertyScopeGlobal, mElement: kAudioObjectPropertyElementMain)
        var size: UInt32 = 0
        guard AudioObjectGetPropertyDataSize(AudioObjectID(kAudioObjectSystemObject), &address, 0, nil, &size) == noErr else { return [] }
        var ids = [AudioDeviceID](repeating: 0, count: Int(size) / MemoryLayout<AudioDeviceID>.size)
        guard AudioObjectGetPropertyData(AudioObjectID(kAudioObjectSystemObject), &address, 0, nil, &size, &ids) == noErr else { return [] }
        return ids.compactMap { id in
            guard inputChannels(id) > 0, let uid = string(id, kAudioDevicePropertyDeviceUID), let name = string(id, kAudioObjectPropertyName) else { return nil }
            return AudioInput(id: id, uid: uid, name: name, transport: fourCC(id, kAudioDevicePropertyTransportType))
        }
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
        var address = AudioObjectPropertyAddress(mSelector: selector, mScope: kAudioObjectPropertyScopeGlobal, mElement: kAudioObjectPropertyElementMain)
        var value: UInt32 = 0
        var size = UInt32(MemoryLayout<UInt32>.size)
        guard AudioObjectGetPropertyData(id, &address, 0, nil, &size, &value) == noErr else { return "?" }
        return String(bytes: withUnsafeBytes(of: value.bigEndian, Array.init), encoding: .ascii) ?? "?"
    }
}

/// Turns PCM in any format into what the voice socket takes: 16 kHz mono 16-bit little-endian.
final class PCMConverter {
    static let format = AVAudioFormat(commonFormat: .pcmFormatInt16, sampleRate: 16000, channels: 1, interleaved: true)!
    private let converter: AVAudioConverter
    private let ratio: Double

    init?(from input: AVAudioFormat) {
        guard let converter = AVAudioConverter(from: input, to: Self.format) else { return nil }
        converter.downmix = true
        self.converter = converter
        ratio = Self.format.sampleRate / input.sampleRate
    }

    func convert(_ buffer: AVAudioPCMBuffer) -> Data {
        let capacity = AVAudioFrameCount(Double(buffer.frameLength) * ratio) + 64
        guard let out = AVAudioPCMBuffer(pcmFormat: Self.format, frameCapacity: capacity) else { return Data() }
        var fed = false
        converter.convert(to: out, error: nil) { _, status in
            if fed { status.pointee = .noDataNow; return nil }
            fed = true
            status.pointee = .haveData
            return buffer
        }
        return Data(bytes: out.int16ChannelData![0], count: Int(out.frameLength) * 2)
    }
}

/// The microphone as socket-ready chunks plus a 0...1 voice level, both delivered on main.
final class Mic {
    var onChunk: ((Data) -> Void)?
    var onLevel: ((Float) -> Void)?
    private var engine: AVAudioEngine?

    /// Records from the input with this UID, or the system default when it's nil or not connected. A fresh engine each time, so it never holds on to a device that has since gone.
    func start(device uid: String?) throws {
        let engine = AVAudioEngine()
        let input = engine.inputNode
        if let uid, var id = AudioInput.all().first(where: { $0.uid == uid })?.id, let unit = input.audioUnit {
            AudioUnitSetProperty(unit, kAudioOutputUnitProperty_CurrentDevice, kAudioUnitScope_Global, 0, &id, UInt32(MemoryLayout<AudioDeviceID>.size))
        }
        let format = input.outputFormat(forBus: 0)
        guard format.sampleRate > 0, let converter = PCMConverter(from: format) else { throw MicError.noInput }
        input.installTap(onBus: 0, bufferSize: 4096, format: format) { [weak self] buffer, _ in
            let data = converter.convert(buffer)
            let level = Self.level(buffer)
            DispatchQueue.main.async {
                self?.onLevel?(level)
                if !data.isEmpty { self?.onChunk?(data) }
            }
        }
        engine.prepare()
        do { try engine.start() } catch { input.removeTap(onBus: 0); throw error }
        self.engine = engine
    }

    /// The device the running engine records from, for the log.
    var device: AudioDeviceID? {
        guard let unit = engine?.inputNode.audioUnit else { return nil }
        var id = AudioDeviceID(0)
        var size = UInt32(MemoryLayout<AudioDeviceID>.size)
        return AudioUnitGetProperty(unit, kAudioOutputUnitProperty_CurrentDevice, kAudioUnitScope_Global, 0, &id, &size) == noErr ? id : nil
    }

    func stop() {
        guard let engine else { return }
        self.engine = nil
        engine.inputNode.removeTap(onBus: 0)
        engine.stop()
    }

    private static func level(_ buffer: AVAudioPCMBuffer) -> Float {
        guard let samples = buffer.floatChannelData?[0] else { return 0 }
        return level(UnsafeBufferPointer(start: samples, count: Int(buffer.frameLength)))
    }

    /// The level of a chunk that's already in the socket's format.
    static func level(pcm: Data) -> Float {
        level(pcm.withUnsafeBytes { raw in
            stride(from: 0, to: raw.count - 1, by: 2).map { Float(Int16(littleEndian: raw.loadUnaligned(fromByteOffset: $0, as: Int16.self))) / 32768 }
        })
    }

    /// Speech sits around -50...-10 dBFS; map that onto 0...1.
    private static func level(_ samples: some Collection<Float>) -> Float {
        guard !samples.isEmpty else { return 0 }
        let db = 20 * log10(max(sqrt(samples.reduce(0) { $0 + $1 * $1 } / Float(samples.count)), 1e-6))
        return min(max((db + 50) / 40, 0), 1)
    }
}

enum MicError: LocalizedError {
    case noInput
    var errorDescription: String? { "No microphone available" }
}
