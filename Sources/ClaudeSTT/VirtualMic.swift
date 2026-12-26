import AVFoundation
import os

/// Plays the phone's audio into BlackHole, a virtual device that hands whatever is played to it back as an input. So any app can use the phone by picking "BlackHole 2ch" as its microphone.
final class VirtualMic {
    /// The phone sends 48 kHz mono 16-bit little-endian. That's more than dictation needs, but calls and recordings are for people. It goes to both of BlackHole's channels.
    private static let format = AVAudioFormat(standardFormatWithSampleRate: 48000, channels: 2)!
    private static let cushion = 48 * 80  // samples held back, so a late packet isn't a gap: 80 ms
    private static let most = 48 * 250    // beyond this it skips ahead, or a stall would delay everything after it

    private let waiting = OSAllocatedUnfairLock(initialState: (samples: [Float](), filling: true))
    private var unit: AUAudioUnit?

    /// Nil, or why it can't.
    func start() -> String? {
        stop()
        guard let device = AudioInput.all().first(where: { $0.uid.hasPrefix("BlackHole") }) else {
            return "To use the phone as a microphone, install BlackHole 2ch on your Mac"
        }
        waiting.withLock { $0 = ([], true) }
        do {
            let unit = try AUAudioUnit(componentDescription: AudioComponentDescription(componentType: kAudioUnitType_Output, componentSubType: kAudioUnitSubType_HALOutput, componentManufacturer: kAudioUnitManufacturer_Apple, componentFlags: 0, componentFlagsMask: 0))
            try unit.setDeviceID(device.id)
            try unit.inputBusses[0].setFormat(Self.format)
            unit.outputProvider = { [waiting] _, _, count, _, list in
                let channels = UnsafeMutableAudioBufferListPointer(list).map { UnsafeMutableBufferPointer<Float>($0) }
                waiting.withLockUnchecked { Self.take(Int(count), from: &$0, into: channels) }
                return noErr
            }
            try unit.allocateRenderResources()
            try unit.startHardware()
            self.unit = unit
            return nil
        } catch {
            return "Can't play into BlackHole: \(error.localizedDescription)"
        }
    }

    func stop() {
        unit?.stopHardware()
        unit = nil
    }

    func play(_ pcm: Data) {
        let new = pcm.withUnsafeBytes { raw in
            stride(from: 0, to: raw.count - 1, by: 2).map { Float(Int16(littleEndian: raw.loadUnaligned(fromByteOffset: $0, as: Int16.self))) / 32768 }
        }
        waiting.withLock {
            $0.samples += new
            if $0.samples.count > Self.most { $0.samples.removeFirst($0.samples.count - Self.cushion) }
        }
    }

    /// Fills the channels, with silence where there's nothing to play. After running dry it waits for the cushion to build up again.
    private static func take(_ count: Int, from waiting: inout (samples: [Float], filling: Bool), into channels: [UnsafeMutableBufferPointer<Float>]) {
        if waiting.samples.count >= cushion { waiting.filling = false }
        let ready = waiting.filling ? 0 : min(count, waiting.samples.count)
        for channel in channels {
            for i in 0..<count { channel[i] = i < ready ? waiting.samples[i] : 0 }
        }
        waiting.samples.removeFirst(ready)
        if ready < count { waiting.filling = true }
    }
}
