import AVFoundation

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
    private let engine = AVAudioEngine()
    private var running = false

    func start() throws {
        let input = engine.inputNode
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
        running = true
    }

    func stop() {
        guard running else { return }
        running = false
        engine.inputNode.removeTap(onBus: 0)
        engine.stop()
    }

    /// Speech sits around -50...-10 dBFS; map that onto 0...1.
    private static func level(_ buffer: AVAudioPCMBuffer) -> Float {
        guard let samples = buffer.floatChannelData?[0], buffer.frameLength > 0 else { return 0 }
        var sum: Float = 0
        for i in 0..<Int(buffer.frameLength) { sum += samples[i] * samples[i] }
        let db = 20 * log10(max(sqrt(sum / Float(buffer.frameLength)), 1e-6))
        return min(max((db + 50) / 40, 0), 1)
    }
}

enum MicError: LocalizedError {
    case noInput
    var errorDescription: String? { "No microphone available" }
}
