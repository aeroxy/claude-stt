import AVFoundation
import os

/// Plays the phone's audio into BlackHole, a virtual device that hands whatever is played to it back as an input. So any app can use the phone by picking "BlackHole 2ch" as its microphone.
final class VirtualMic {
    /// The phone sends 48 kHz mono 16-bit little-endian. That's more than dictation needs, but calls and recordings are for people. It goes to both of BlackHole's channels.
    private static let format = AVAudioFormat(standardFormatWithSampleRate: 48000, channels: 2)!

    /// What has arrived and not been played yet. A ring of fixed size, so the audio thread never waits for memory.
    private struct Waiting {
        static let cushion = 48 * 80  // samples held back, so a late packet isn't a gap: 80 ms
        var ring = [Float](repeating: 0, count: 48 * 250)  // when it's full it skips ahead, or a stall would delay everything after it
        var first = 0, count = 0
        var filling = true

        mutating func add(_ samples: [Float]) {
            for sample in samples {
                if count == ring.count { drop(count - Self.cushion) }
                ring[(first + count) % ring.count] = sample
                count += 1
            }
        }

        /// Fills every channel, with silence where there's nothing to play. After running dry it waits for the cushion to build up again.
        mutating func play(_ frames: Int, into channels: UnsafeMutableAudioBufferListPointer) {
            if count >= max(Self.cushion, frames) { filling = false }
            let ready = filling ? 0 : min(frames, count)
            for channel in channels {
                let out = UnsafeMutableBufferPointer<Float>(channel)
                for i in 0..<frames { out[i] = i < ready ? ring[(first + i) % ring.count] : 0 }
            }
            drop(ready)
            if ready < frames { filling = true }
        }

        private mutating func drop(_ samples: Int) {
            first = (first + samples) % ring.count
            count -= samples
        }
    }

    private let waiting = OSAllocatedUnfairLock(initialState: Waiting())
    private var unit: AUAudioUnit?

    /// Nil, or why it can't.
    func start() -> String? {
        stop()
        guard let device = AudioInput.all().first(where: { $0.uid == "BlackHole2ch_UID" }) else {
            return "To use the phone as a microphone, install BlackHole 2ch on your Mac"
        }
        waiting.withLock { $0 = Waiting() }
        do {
            let unit = try AUAudioUnit(componentDescription: AudioComponentDescription(componentType: kAudioUnitType_Output, componentSubType: kAudioUnitSubType_HALOutput, componentManufacturer: kAudioUnitManufacturer_Apple, componentFlags: 0, componentFlagsMask: 0))
            try unit.setDeviceID(device.id)
            try unit.inputBusses[0].setFormat(Self.format)
            unit.outputProvider = { [waiting] _, _, frames, _, list in
                waiting.withLockUnchecked { $0.play(Int(frames), into: UnsafeMutableAudioBufferListPointer(list)) }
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
        unit?.deallocateRenderResources()
        unit = nil
    }

    func play(_ pcm: Data) {
        let new = pcm.withUnsafeBytes { raw in
            stride(from: 0, to: raw.count - 1, by: 2).map { Float(Int16(littleEndian: raw.loadUnaligned(fromByteOffset: $0, as: Int16.self))) / 32768 }
        }
        waiting.withLock { $0.add(new) }
    }
}
