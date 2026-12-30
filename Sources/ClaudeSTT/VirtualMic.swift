import AVFoundation
import os

/// Plays into BlackHole, a virtual device that hands whatever is played to it back as an input: the phone's audio while it's a microphone, and the mic picked under Mix in while an app records BlackHole. While the phone is a microphone, BlackHole is also the Mac's default input, so apps that don't let people pick a microphone hear the phone too.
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

        /// Adds what's waiting to every channel, no louder than full scale. After running dry it waits for the cushion to build up again.
        mutating func play(_ frames: Int, into channels: UnsafeMutableAudioBufferListPointer) {
            if count >= max(Self.cushion, frames) { filling = false }
            let ready = filling ? 0 : min(frames, count)
            for channel in channels {
                let out = UnsafeMutableBufferPointer<Float>(channel)
                for i in 0..<ready { out[i] = min(max(out[i] + ring[(first + i) % ring.count], -1), 1) }
            }
            drop(ready)
            if ready < frames { filling = true }
        }

        private mutating func drop(_ samples: Int) {
            first = (first + samples) % ring.count
            count -= samples
        }
    }

    static let uid = "BlackHole2ch_UID"
    /// In place of a mic's UID under Mix in: whichever is the Mac's default input.
    static let followDefault = "default"
    private struct Sources { var phone = Waiting(), extra = Waiting() }
    private let waiting = OSAllocatedUnfairLock(initialState: Sources())
    private var unit: AUAudioUnit?
    private let extra = Mic(rate: 48000)
    private var streaming = false  // the phone is a microphone
    private var watched = Set<AudioObjectID>()  // the processes listened to
    private var restarts = 0  // of the audio system

    /// The UID of a mic to pass on through BlackHole, `followDefault`, or nil for none.
    var mixIn: String? {
        get { UserDefaults.standard.string(forKey: "mixIn") }
        set {
            UserDefaults.standard.set(newValue, forKey: "mixIn")
            update()
        }
    }

    init() {
        extra.onChunk = { [unowned self] pcm in
            let new = Self.samples(pcm)
            waiting.withLock { $0.extra.add(new) }
        }
        listen()
        // For what no listener says: an app that stops recording BlackHole but goes on playing into it, or one that started before it was listened to.
        let timer = Timer(timeInterval: 2, repeats: true) { [unowned self] _ in if mixIn != nil || streaming { update() } }
        RunLoop.main.add(timer, forMode: .common)  // so it goes on while a menu is open
    }

    /// Done again when the audio system restarts, which forgets who was listening.
    private func listen() {
        let system = AudioObjectID(kAudioObjectSystemObject)
        for selector in [kAudioHardwarePropertyDevices, kAudioHardwarePropertyDefaultInputDevice] {
            watch(system, selector) { [unowned self] in look() }
        }
        watch(system, kAudioHardwarePropertyProcessObjectList) { [unowned self] in watchProcesses() }
        watch(system, kAudioHardwarePropertyServiceRestarted) { [unowned self] in
            restarts += 1
            shut()
            watched = []
            listen()
        }
        watchProcesses()
    }

    /// Listens until the audio system restarts. Should the old listeners outlive that, they're ignored, so they don't pile up.
    private func watch(_ object: AudioObjectID, _ selector: AudioObjectPropertySelector, _ changed: @escaping () -> Void) {
        let since = restarts
        AudioInput.watch(object, selector) { [unowned self] in if restarts == since { changed() } }
    }

    /// A process says when it starts or stops using audio, and when its devices change, as they do when it takes up recording while it plays.
    private func watchProcesses() {
        let now = Set(AudioInput.processes)
        for process in now.subtracting(watched) {
            for selector in [kAudioProcessPropertyIsRunning, kAudioProcessPropertyDevices] {
                watch(process, selector) { [unowned self] in look() }
            }
        }
        watched = now
        look()
    }

    /// Updates now, and again in a moment: what has just started may not count as recording yet.
    private func look() {
        update()
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { self.update() }
    }

    /// The mic to pass on now: none unless an app is recording BlackHole, so that it isn't held open all day.
    private var wanted: AudioInput? {
        guard mixIn != nil else { return nil }
        let inputs = AudioInput.all()
        guard let blackHole = inputs.first(where: { $0.uid == Self.uid }), AudioInput.othersRecord(blackHole.id) else { return nil }
        return picked(among: inputs, besides: blackHole.id)
    }

    /// The mic Mix in stands for, if it's connected. Never BlackHole, alone or inside an aggregate device, which would loop. It's the default while the phone is a microphone.
    private func picked(among inputs: [AudioInput], besides blackHole: AudioDeviceID) -> AudioInput? {
        guard let mixIn else { return nil }
        let id = AudioInput.defaultID
        guard let input = inputs.first(where: { mixIn == Self.followDefault ? $0.id == id : $0.uid == mixIn }), !AudioInput.includes(input.id, blackHole) else { return nil }
        return input
    }

    /// What the app's own dictation should record when its mic is `uid` (nil: the default). The picked mic is only sent into BlackHole for others, so where that would be BlackHole, it's the picked mic itself.
    func source(for uid: String?) -> String? {
        let inputs = AudioInput.all()
        guard !streaming, let chosen = inputs.first(where: { $0.uid == uid }) ?? inputs.first(where: { $0.id == AudioInput.defaultID }), let blackHole = inputs.first(where: { $0.uid == Self.uid }), AudioInput.recordsOnly(chosen.id, blackHole.id) else { return uid }
        return picked(among: inputs, besides: blackHole.id)?.uid ?? uid
    }

    /// Starts and stops the picked mic, and the playing, to fit what's there now.
    private func update() {
        let input = wanted
        guard streaming || input != nil else { return shut() }
        do {
            try open()
            // By ID, which is new after a reconnect too quick to be seen as gone.
            if input?.id != extra.device {
                extra.stop()
                waiting.withLock { ($0.extra.count, $0.extra.filling) = (0, true) }  // emptied in place: the audio thread may be waiting for this lock
                if let input { try extra.start(device: input.uid, only: true) }
            }
        } catch {
            Logger().notice("mix in: \(error.localizedDescription, privacy: .public)")
            if !streaming { shut() }
        }
    }

    /// The default input that BlackHole took the place of. Saved, so it can be put back after a crash too.
    private var replaced: String? {
        get { UserDefaults.standard.string(forKey: "replacedInput") }
        set { UserDefaults.standard.set(newValue, forKey: "replacedInput") }
    }

    /// Nil, or why it can't. When another phone takes over, BlackHole stays the default input all along.
    func start() -> String? {
        close()  // afresh: without what's left of the last phone, and in case the audio system has restarted
        let inputs = AudioInput.all()
        guard let device = inputs.first(where: { $0.uid == Self.uid }) else {
            stop()
            return "To use the phone as a microphone, install BlackHole 2ch on your Mac"
        }
        do {
            try open()
        } catch {
            stop()
            return "Can't play into BlackHole: \(error.localizedDescription)"
        }
        streaming = true
        let id = AudioInput.defaultID
        if let current = inputs.first(where: { $0.id == id }), id != device.id {
            replaced = current.uid
            AudioInput.defaultID = device.id
        }
        update()
        return nil
    }

    func stop() {
        streaming = false
        restoreInput()
        update()
    }

    /// Starts playing into BlackHole, unless it already is.
    private func open() throws {
        guard unit == nil else { return }
        guard let device = AudioInput.all().first(where: { $0.uid == Self.uid }) else { throw MicError.noInput }
        waiting.withLock { $0 = Sources() }
        let unit = try AUAudioUnit(componentDescription: AudioComponentDescription(componentType: kAudioUnitType_Output, componentSubType: kAudioUnitSubType_HALOutput, componentManufacturer: kAudioUnitManufacturer_Apple, componentFlags: 0, componentFlagsMask: 0))
        try unit.setDeviceID(device.id)
        try unit.inputBusses[0].setFormat(Self.format)
        unit.outputProvider = { [waiting] _, _, frames, _, list in
            let channels = UnsafeMutableAudioBufferListPointer(list)
            for channel in channels { UnsafeMutableBufferPointer<Float>(channel).update(repeating: 0) }
            waiting.withLockUnchecked {
                $0.phone.play(Int(frames), into: channels)
                $0.extra.play(Int(frames), into: channels)
            }
            return noErr
        }
        try unit.allocateRenderResources()
        try unit.startHardware()
        self.unit = unit
    }

    private func shut() {
        extra.stop()
        close()
    }

    /// Stops the playing.
    private func close() {
        unit?.stopHardware()
        unit?.deallocateRenderResources()
        unit = nil
    }

    /// Also for when the app starts, in case it didn't get to do this the last time.
    func restoreInput() {
        guard let uid = replaced else { return }
        replaced = nil
        let inputs = AudioInput.all()
        // If it isn't BlackHole anymore, someone has picked another one since.
        guard inputs.contains(where: { $0.uid == Self.uid && $0.id == AudioInput.defaultID }) else { return }
        // A Bluetooth one may have gone meanwhile, and BlackHole would leave the Mac deaf. So would most other virtual ones.
        let others = inputs.filter { $0.uid != Self.uid }
        if let input = others.first(where: { $0.uid == uid }) ?? others.first(where: { $0.transport != "virt" }) ?? others.first { AudioInput.defaultID = input.id }
    }

    func play(_ pcm: Data) {
        let new = Self.samples(pcm)
        waiting.withLock { $0.phone.add(new) }
    }

    private static func samples(_ pcm: Data) -> [Float] {
        pcm.withUnsafeBytes { raw in
            stride(from: 0, to: raw.count - 1, by: 2).map { Float(Int16(littleEndian: raw.loadUnaligned(fromByteOffset: $0, as: Int16.self))) / 32768 }
        }
    }
}
