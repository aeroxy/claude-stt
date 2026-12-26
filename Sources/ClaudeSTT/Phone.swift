import CryptoKit
import Foundation
import Network

/// Takes dictations from the Android app over the local network, or its microphone for other apps to use. Off until it's turned on from the menu, since it opens a port.
///
/// The phone connects over TCP and sends "CST2" and 16 random bytes; the Mac answers with 16 of its own. Both derive a key per direction from the pairing code and those 32 bytes, so recorded traffic can't be replayed. From then on everything is AES-GCM frames: a big-endian UInt16 length, then ciphertext and tag, with the frame's index as the nonce. The first byte inside says what it is:
///
///     phone to Mac: 0 still here · 1 start dictating, id · 2 audio · 3 finish · 4 be the microphone, id · 5 stop being it
///     Mac to phone: the State, the id of the last start it saw, a message for the screen in UTF-8
/// Audio is PCM as Mic.format after a 1, and as VirtualMic takes it after a 4.
///
/// Each side sends something at least every 2 s and hangs up after 6 s of silence. Its other half is android/app/src/main/java/wtf/oops/aero/claudestt/core/MacLink.kt.
final class PhoneServer {
    enum State: UInt8 {
        case idle
        case listening  // to the phone being told
        case finishing
        case busy       // listening to its own mic, or to another phone
        case streaming  // using the phone being told as its microphone
    }

    static let port: UInt16 = 7780
    fileprivate static let beat: TimeInterval = 2
    fileprivate static let patience: TimeInterval = 6

    var onStart: (() -> Void)?
    var onAudio: ((Data) -> Void)?
    var onFinish: (() -> Void)?
    /// The phone that started the last dictation has gone.
    var onGone: (() -> Void)?
    /// A phone wants to be the microphone. Nil if it now is, or why it can't be.
    var onStream: (() -> String?)?
    var onStreamAudio: ((Data) -> Void)?
    var onStreamEnd: (() -> Void)?
    /// It was listening and had to stop.
    var onError: ((String) -> Void)?

    /// What the Mac is doing, passed on to every phone as it changes.
    var state = State.idle { didSet { connections.forEach { $0.report() } } }
    /// Goes with the state: why the last try failed.
    var message = ""

    private var listener: NWListener?
    private var ticker: Timer?
    private var connections: [PhoneConnection] = []
    /// The one that started the last dictation, the only one whose audio counts.
    private var speaker: PhoneConnection?
    /// The one that is the microphone. The last to ask gets to be it.
    private var streamer: PhoneConnection?

    /// The pairing code while this is on; nil is off.
    private(set) var code: String? {
        get { UserDefaults.standard.string(forKey: "phoneCode") }
        set { UserDefaults.standard.set(newValue, forKey: "phoneCode") }
    }

    var connected: Bool { connections.contains { $0.proven } }
    var streaming: Bool { streamer != nil }
    var listening: Bool { listener != nil }

    /// Listens if it's on and isn't already. `done` hears once how that went: nil, or what's wrong.
    func resume(_ done: @escaping (String?) -> Void) {
        guard let code, listener == nil else { done(nil); return }
        let describe = { (error: Error) in "Can't listen for the phone on port \(Self.port): \(error.localizedDescription)" }
        var started = false
        let tcp = NWProtocolTCP.Options()
        tcp.noDelay = true
        let parameters = NWParameters(tls: nil, tcp: tcp)
        parameters.allowLocalEndpointReuse = true
        let listener: NWListener
        do { listener = try NWListener(using: parameters, on: NWEndpoint.Port(rawValue: Self.port)!) } catch { return done(describe(error)) }
        listener.newConnectionHandler = { [weak self] in self?.accept($0, code) }
        listener.stateUpdateHandler = { [weak self, weak listener] state in
            guard let self, self.listener === listener else { return }  // one that was turned off has nothing more to say
            switch state {
            case .ready, .waiting:  // waiting is for a network
                if !started { done(nil) }
                started = true
            case .failed(let error):  // such as a port that's taken
                self.stop()
                if started { self.onError?(describe(error)) } else { done(describe(error)) }
            default: break
            }
        }
        listener.start(queue: .main)
        self.listener = listener
        let ticker = Timer(timeInterval: Self.beat, repeats: true) { [weak self] _ in
            guard let self else { return }
            for connection in self.connections {
                if Date().timeIntervalSince(connection.heard) > Self.patience { connection.close() } else { connection.report() }
            }
        }
        RunLoop.main.add(ticker, forMode: .common)  // so it keeps going while a menu or the pairing dialog is open
        self.ticker = ticker
    }

    /// Always with a new code, so turning it off and on again shuts out every phone that had the old one.
    func turnOn() { code = PairingCode.random() }

    func turnOff() {
        code = nil
        stop()
    }

    private func stop() {
        listener?.cancel()
        listener = nil
        ticker?.invalidate()
        connections.forEach { $0.close() }
    }

    private func accept(_ connection: NWConnection, _ code: String) {
        // Strangers get dropped after `patience`; this keeps a crowd of them from using up the app's sockets meanwhile.
        guard connections.count < 8 else { connection.cancel(); return }
        let new = PhoneConnection(connection, code: code, server: self)
        connections.append(new)
        new.start()
    }

    fileprivate func received(_ frame: Data, from connection: PhoneConnection) {
        switch frame.first {
        case 1:
            if streamer === connection { endStream() }
            connection.startID = frame.dropFirst().first ?? 0
            if state == .idle {
                speaker = connection
                onStart?()
            }
            connection.report()
        case 2:
            if streamer === connection { onStreamAudio?(Data(frame.dropFirst())) } else if speaker === connection { onAudio?(Data(frame.dropFirst())) }
        case 3: onFinish?()  // from any phone, like a click on the bubble
        case 4:
            let last = streamer
            if speaker === connection {
                speaker = nil
                onGone?()
            }
            connection.startID = frame.dropFirst().first ?? 0
            message = onStream?() ?? ""
            streamer = message.isEmpty ? connection : nil
            if last !== connection { last?.report() }
            connection.report()
        case 5: if streamer === connection { endStream() }
        default: break
        }
    }

    private func endStream() {
        guard let last = streamer else { return }
        streamer = nil
        onStreamEnd?()
        last.report()
    }

    fileprivate func state(for connection: PhoneConnection) -> State {
        if streamer === connection { return .streaming }
        return state == .listening && speaker !== connection ? .busy : state
    }

    fileprivate func closed(_ connection: PhoneConnection) {
        connections.removeAll { $0 === connection }
        if streamer === connection { endStream() }
        guard speaker === connection else { return }
        speaker = nil
        onGone?()
    }

    /// This Mac's IPv4 addresses on Wi-Fi and Ethernet.
    static var addresses: [String] {
        var list: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&list) == 0 else { return [] }
        defer { freeifaddrs(list) }
        return sequence(first: list, next: { $0?.pointee.ifa_next }).compactMap { entry in
            guard let entry = entry?.pointee, let address = entry.ifa_addr, address.pointee.sa_family == UInt8(AF_INET),
                  String(cString: entry.ifa_name).hasPrefix("en") else { return nil }
            var host = [CChar](repeating: 0, count: Int(NI_MAXHOST))
            guard getnameinfo(address, socklen_t(address.pointee.sa_len), &host, socklen_t(host.count), nil, 0, NI_NUMERICHOST) == 0 else { return nil }
            let text = String(cString: host)
            return text.hasPrefix("169.254.") ? nil : text  // self-assigned: that interface isn't on a network
        }
    }
}

/// 80 random bits as 16 characters, without the ones that are easy to misread (I, L, O, U). Long enough that it can't be guessed, even from recorded traffic.
enum PairingCode {
    private static let alphabet = Array("0123456789ABCDEFGHJKMNPQRSTVWXYZ")

    static func random() -> String { String((0..<16).map { _ in alphabet.randomElement()! }) }

    /// In fours, for reading off the screen.
    static func grouped(_ code: String) -> String {
        stride(from: 0, to: code.count, by: 4).map { String(code.dropFirst($0).prefix(4)) }.joined(separator: "-")
    }
}

/// One TCP connection, from the handshake to the frames.
private final class PhoneConnection {
    private static let magic = Data("CST2".utf8)

    /// The last start the phone sent, repeated in every report so it can tell whether a report is about that dictation or an earlier one.
    var startID: UInt8 = 0
    /// When the last valid frame came in, or the connection.
    private(set) var heard = Date()
    /// It has sent a frame that only someone with the code could have made.
    private(set) var proven = false

    private let connection: NWConnection
    private let code: String
    private weak var server: PhoneServer?
    private var inbound: FrameCipher!, outbound: FrameCipher!
    private var closed = false

    init(_ connection: NWConnection, code: String, server: PhoneServer) {
        self.connection = connection
        self.code = code
        self.server = server
    }

    func start() {
        connection.stateUpdateHandler = { [weak self] in if case .failed = $0 { self?.close() } }
        connection.start(queue: .main)
        read(Self.magic.count + 16) { [weak self] hello in
            guard let self else { return }
            guard hello.starts(with: Self.magic) else { self.close(); return }
            let nonce = Data((0..<16).map { _ in UInt8.random(in: .min ... .max) })
            let salt = hello.dropFirst(Self.magic.count) + nonce
            self.inbound = FrameCipher(code: self.code, salt: salt, direction: "phone to mac")
            self.outbound = FrameCipher(code: self.code, salt: salt, direction: "mac to phone")
            self.connection.send(content: nonce, completion: .idempotent)
            self.report()  // which the phone can only read if it has the right code
            self.readFrame()
        }
    }

    func report() {
        guard !closed, outbound != nil, let server else { return }
        let sealed = outbound.seal(Data([server.state(for: self).rawValue, startID]) + Data(server.message.utf8))
        let length = withUnsafeBytes(of: UInt16(sealed.count).bigEndian) { Data($0) }
        connection.send(content: length + sealed, completion: .idempotent)
    }

    func close() {
        guard !closed else { return }
        closed = true
        connection.cancel()
        server?.closed(self)
    }

    private func readFrame() {
        read(2) { [weak self] length in
            self?.read(Int(length[0]) << 8 | Int(length[1])) { sealed in
                guard let self else { return }
                guard let frame = self.inbound.open(sealed) else { self.close(); return }
                self.heard = Date()
                self.proven = true
                self.server?.received(frame, from: self)
                self.readFrame()
            }
        }
    }

    private func read(_ count: Int, _ then: @escaping (Data) -> Void) {
        guard count > 0 else { close(); return }  // receive would never call back
        connection.receive(minimumIncompleteLength: count, maximumLength: count) { [weak self] data, _, _, _ in
            guard let self, !self.closed else { return }
            guard let data, data.count == count else { self.close(); return }
            then(Data(data))
        }
    }
}

/// AES-256-GCM for one direction of one connection. The nonce is the frame's index, so a dropped, repeated or reordered frame doesn't open.
struct FrameCipher {
    private let key: SymmetricKey
    private var index: UInt64 = 0

    init(code: String, salt: Data, direction: String) {
        key = HKDF<SHA256>.deriveKey(inputKeyMaterial: SymmetricKey(data: Data(code.utf8)), salt: salt, info: Data("claude-stt \(direction)".utf8), outputByteCount: 32)
    }

    mutating func seal(_ frame: Data) -> Data {
        let box = try! AES.GCM.seal(frame, using: key, nonce: nextNonce())
        return box.ciphertext + box.tag
    }

    mutating func open(_ sealed: Data) -> Data? {
        guard sealed.count >= 16, let box = try? AES.GCM.SealedBox(nonce: nextNonce(), ciphertext: sealed.dropLast(16), tag: sealed.suffix(16)) else { return nil }
        return try? AES.GCM.open(box, using: key)
    }

    private mutating func nextNonce() -> AES.GCM.Nonce {
        defer { index += 1 }
        return try! AES.GCM.Nonce(data: Data(count: 4) + withUnsafeBytes(of: index.bigEndian) { Data($0) })
    }
}
