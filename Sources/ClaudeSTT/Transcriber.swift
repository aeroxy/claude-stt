import Foundation

/// Where claude-proxy is, as a base URL: ws://127.0.0.1:7777 by default, or wss://… behind a reverse proxy. Set from the menu.
enum Endpoint {
    static let fallback = "ws://127.0.0.1:7777"
    private static let voicePath = "/claude_code/speech_to_text/voice_stream"

    static var base: String {
        get { UserDefaults.standard.string(forKey: "proxyURL") ?? fallback }
        set { UserDefaults.standard.set(newValue, forKey: "proxyURL") }
    }

    /// Turns what the user typed into a base URL: ws:// when there's no scheme, http(s) read as ws(s), and the voice path dropped if they pasted the whole socket URL. Nil if it isn't usable.
    static func normalize(_ input: String) -> String? {
        var text = input.trimmingCharacters(in: .whitespacesAndNewlines)
        if text.isEmpty { return fallback }
        if !text.contains("://") { text = "ws://" + text }
        guard var parts = URLComponents(string: text), let host = parts.host, !host.isEmpty else { return nil }
        switch parts.scheme?.lowercased() {
        case "ws", "http": parts.scheme = "ws"
        case "wss", "https": parts.scheme = "wss"
        default: return nil
        }
        if parts.path.hasSuffix(voicePath) { parts.path.removeLast(voicePath.count) }
        while parts.path.hasSuffix("/") { parts.path.removeLast() }
        parts.fragment = nil
        return parts.string
    }

    private static var parts: URLComponents { URLComponents(string: base) ?? URLComponents(string: fallback)! }

    static var socketURL: URL {
        var parts = parts
        parts.path += voicePath
        return parts.url!
    }

    static var host: String { parts.host ?? "127.0.0.1" }
    static var port: Int { parts.port ?? (parts.scheme == "wss" ? 443 : 80) }
    static var isLoopback: Bool { ["127.0.0.1", "localhost", "::1"].contains(host) }
}

/// One dictation over claude-proxy's voice socket. Audio sent before the socket opens is held and flushed on open, so nothing said right after the press is lost.
final class Transcriber: NSObject, URLSessionWebSocketDelegate {

    /// The whole transcript so far; each update replaces the last.
    var onText: ((String) -> Void)?
    /// A message for the balloon, and whether the proxy is unreachable.
    var onError: ((String, Bool) -> Void)?

    private var session: URLSession!
    private var task: URLSessionWebSocketTask!
    private var open = false
    private var pending: [Data] = []
    private var closing = false
    private var finished = false
    private var text = ""
    private var completion: ((String) -> Void)?

    override init() {
        super.init()
        let config = URLSessionConfiguration.ephemeral
        if Endpoint.isLoopback { config.connectionProxyDictionary = [:] }  // a system proxy is for going out, not for this Mac
        session = URLSession(configuration: config, delegate: self, delegateQueue: .main)
        task = session.webSocketTask(with: Endpoint.socketURL)
        task.resume()
        receive()
    }

    func send(_ chunk: Data) {
        guard !closing else { return }
        if open { task.send(.data(chunk)) { _ in } } else { pending.append(chunk) }
    }

    /// Ends the audio. `completion` gets the final transcript, which can revise the last update.
    func finish(_ completion: @escaping (String) -> Void) {
        closing = true
        self.completion = completion
        if open { sendClose() }
        DispatchQueue.main.asyncAfter(deadline: .now() + 4) { [weak self] in self?.end() }
    }

    func cancel() {
        finished = true
        session.invalidateAndCancel()
    }

    private func sendClose() {
        task.send(.string(#"{"type":"CloseStream"}"#)) { _ in }
    }

    private func end() {
        guard !finished else { return }
        finished = true
        completion?(text)
        session.invalidateAndCancel()
    }

    private func fail(_ error: Error) {
        guard !finished else { return }
        if closing && open { end(); return }
        finished = true
        session.invalidateAndCancel()
        let unreachable = [NSURLErrorCannotConnectToHost, NSURLErrorCannotFindHost, NSURLErrorTimedOut, NSURLErrorNotConnectedToInternet].contains((error as NSError).code)
        onError?(unreachable ? "Can't reach claude-proxy at \(Endpoint.host):\(Endpoint.port)" : describe(error), unreachable)
    }

    private func describe(_ error: Error) -> String {
        if let response = task.response as? HTTPURLResponse, response.statusCode != 101 {
            return "claude-proxy answered \(response.statusCode)" + (response.statusCode == 404 ? ": is [claude_oauth] set?" : "")
        }
        if let reason = task.closeReason.flatMap({ String(data: $0, encoding: .utf8) }), !reason.isEmpty {
            return "The voice socket closed: \(reason)"
        }
        return error.localizedDescription
    }

    private func receive() {
        task.receive { [weak self] result in
            guard let self, !self.finished else { return }
            switch result {
            case .success(.string(let message)):
                self.handle(message)
                self.receive()
            case .success:
                self.receive()
            case .failure(let error):
                self.fail(error)
            }
        }
    }

    private func handle(_ message: String) {
        guard let json = try? JSONSerialization.jsonObject(with: Data(message.utf8)) as? [String: Any] else { return }
        switch json["type"] as? String {
        case "TranscriptText":
            text = (json["data"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            onText?(text)
        case "TranscriptStreamEnd":
            end()
        default:
            break
        }
    }

    func urlSession(_ session: URLSession, webSocketTask: URLSessionWebSocketTask, didOpenWithProtocol protocol: String?) {
        open = true
        for chunk in pending { task.send(.data(chunk)) { _ in } }
        pending = []
        if closing { sendClose() }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        if let error { fail(error) }
    }
}
