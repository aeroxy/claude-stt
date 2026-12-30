import AppKit
import AVFoundation
import Network
import os

/// Owns a dictation from shortcut to paste: the gestures, the mic, the socket and the screen.
final class Controller: NSObject, NSApplicationDelegate, NSMenuDelegate {
    private enum Mode {
        case idle
        case hold         // the hold shortcut is down
        case speculative  // a quick tap of a key that is both shortcuts: maybe a double-tap is coming
        case handsFree
        case finishing    // waiting for the final transcript
    }

    private static let tapMax: TimeInterval = 0.3        // a press shorter than this is a tap
    private static let doubleTapGap: TimeInterval = 0.4  // the second tap must come within this

    private var mode = Mode.idle { didSet { reportToPhone() } }
    private let mic = Mic()
    private let phones = PhoneServer()
    private var fromPhone = false  // this dictation's audio comes from the phone, not the mic
    private let virtualMic = VirtualMic()
    private var stt: Transcriber?
    private var text = ""
    private let shortcuts = Shortcuts()
    private let bubble = BubbleView()
    private let bubblePanel = FloatingPanel(size: NSSize(width: BubbleView.side, height: BubbleView.side))
    private let balloon = Balloon()
    private var statusItem: NSStatusItem!
    private var offline = false
    private var probeRun = 0

    // Gesture bookkeeping, keyed by Trigger.id.
    private var pressedAt: [String: Date] = [:]
    private var lastTap: (id: String, at: Date)?
    private var ignoreRelease: String?

    /// The chosen input's UID; nil follows the system default.
    private var microphone: String? {
        get { UserDefaults.standard.string(forKey: "microphone") }
        set { UserDefaults.standard.set(newValue, forKey: "microphone") }
    }

    private var showBubble: Bool {
        get { UserDefaults.standard.object(forKey: "showBubble") as? Bool ?? true }
        set { UserDefaults.standard.set(newValue, forKey: "showBubble") }
    }

    private var hint: String? {
        mode == .handsFree ? "\(shortcuts.free.label) or click to finish · esc to cancel" : nil
    }

    func applicationDidFinishLaunching(_ notification: Notification) {
        statusItem = NSStatusBar.system.statusItem(withLength: NSStatusItem.squareLength)
        statusItem.button?.image = Pixels.menuBarImage()
        let menu = NSMenu()
        menu.delegate = self
        statusItem.menu = menu

        bubblePanel.contentView = bubble
        bubblePanel.setFrameOrigin(savedOrigin())
        bubble.onClick = { [unowned self] in self.clicked() }
        bubble.onDrag = { [unowned self] in if self.balloon.visible { self.balloon.layout() } }
        bubble.onDrop = { [unowned self] in self.saveOrigin() }
        bubble.contextMenu = { [unowned self] in
            let menu = NSMenu()
            self.fill(menu)
            return menu
        }
        balloon.anchor = { [unowned self] in self.bubblePanel.convertToScreen(self.bubble.tileFrame) }
        if showBubble { bubblePanel.orderFrontRegardless() }

        shortcuts.onPress = { [unowned self] in self.pressed($0) }
        shortcuts.onRelease = { [unowned self] in self.released($0) }
        shortcuts.onOther = { [unowned self] in self.otherInput() }
        shortcuts.onEscape = { [unowned self] in
            if self.mode != .idle && self.mode != .finishing { self.cancel() }
        }

        phones.onStart = { [unowned self] in self.start(.handsFree, fromPhone: true) }
        phones.onAudio = { [unowned self] in
            guard self.fromPhone, let stt = self.stt else { return }
            stt.send($0)
            self.bubble.setLevel(Mic.level(pcm: $0))
        }
        // The phone sends its own tail before it says it's finished.
        phones.onFinish = { [unowned self] in if self.mode != .idle && self.mode != .finishing { self.finish(tail: self.fromPhone ? 0 : 0.2) } }
        phones.onGone = { [unowned self] in if self.fromPhone && self.mode == .handsFree { self.finish(tail: 0) } }  // what it heard so far
        phones.onStream = { [unowned self] in self.virtualMic.start() }
        phones.onStreamAudio = { [unowned self] in self.virtualMic.play($0) }
        phones.onStreamEnd = { [unowned self] in self.virtualMic.stop() }
        phones.onError = { [unowned self] problem in
            guard self.mode == .idle else { return }
            self.bubblePanel.orderFrontRegardless()
            self.balloon.show(problem, .error)
            self.idle(after: 4)
        }
        virtualMic.restoreInput()
        phones.resume { [unowned self] problem in if let problem { self.phones.onError?(problem) } }

        AVCaptureDevice.requestAccess(for: .audio) { _ in }
        Logger().notice("permissions: input monitoring \(CGPreflightListenEventAccess(), privacy: .public), post events \(CGPreflightPostEventAccess(), privacy: .public), accessibility \(AXIsProcessTrusted(), privacy: .public)")
        if !shortcuts.install() {
            // Until Input Monitoring is on, the balloon says so and a click opens the setting.
            _ = CGRequestListenEventAccess()
            bubblePanel.orderFrontRegardless()
            balloon.show("claude-stt needs Input Monitoring to notice your shortcut", .prompt,
                         hint: "Click the bubble, then turn on claude-stt in the list")
            Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [unowned self] timer in
                guard self.shortcuts.install() else { return }
                timer.invalidate()
                self.balloon.show("All set. Hold \(self.shortcuts.hold.label) to talk, or double-tap \(self.shortcuts.free.label) for hands-free", .final)
                self.idle(after: 4)
            }
        }
        probe()
    }

    func applicationWillTerminate(_ notification: Notification) { virtualMic.restoreInput() }

    // MARK: Gestures

    private func pressed(_ trigger: Trigger) {
        switch mode {
        case .handsFree:
            ignoreRelease = trigger.id
            finish()
        case .hold, .finishing:
            break
        case .idle, .speculative:
            if trigger.id == shortcuts.free.id, let last = lastTap, last.id == trigger.id,
               Date().timeIntervalSince(last.at) < Self.doubleTapGap {
                lastTap = nil
                ignoreRelease = trigger.id
                if mode == .speculative { enterHandsFree() } else { start(.handsFree) }
                return
            }
            if mode == .speculative { cancel() }
            pressedAt[trigger.id] = Date()
            if trigger.id == shortcuts.hold.id { start(.hold) }
        }
    }

    private func released(_ trigger: Trigger) {
        if ignoreRelease == trigger.id { ignoreRelease = nil; return }
        guard let at = pressedAt.removeValue(forKey: trigger.id) else { return }
        let tap = Date().timeIntervalSince(at) < Self.tapMax
        let isFree = trigger.id == shortcuts.free.id
        switch mode {
        case .hold:
            if !tap { finish() } else if isFree { mode = .speculative; noteTap(trigger.id) } else { cancel() }
        case .idle:
            if tap && isFree { noteTap(trigger.id) }
        default:
            break
        }
    }

    private func noteTap(_ id: String) {
        let now = Date()
        lastTap = (id, now)
        DispatchQueue.main.asyncAfter(deadline: .now() + Self.doubleTapGap) { [weak self] in
            guard let self, self.lastTap?.at == now else { return }
            self.lastTap = nil
            if self.mode == .speculative { self.cancel() }
        }
    }

    /// Any other key or click. A modifier shortcut used in a combo is neither a tap nor a hold.
    private func otherInput() {
        let combo = pressedAt.keys.filter { $0.hasPrefix("modifier:") }
        for id in combo { pressedAt[id] = nil }
        if mode == .hold && combo.contains(shortcuts.hold.id) { cancel() }
        lastTap = nil
        if mode == .speculative { cancel() }
    }

    private func clicked() {
        guard shortcuts.installed else { openInputMonitoring(); return }
        switch mode {
        case .idle: start(.handsFree)
        case .hold, .speculative, .handsFree: finish()
        case .finishing: break
        }
    }

    // MARK: Dictation

    private func start(_ newMode: Mode, fromPhone: Bool = false) {
        let stt = Transcriber()
        stt.onText = { [weak self] in self?.update($0) }
        stt.onError = { [weak self] message, refused in self?.failed(message, refused: refused) }
        let source = virtualMic.source(for: microphone)
        do {
            if !fromPhone {
                mic.onChunk = { [weak stt] in stt?.send($0) }
                mic.onLevel = { [weak self] in self?.bubble.setLevel($0) }
                try mic.start(device: source)
            }
            if let used = mic.device {
                // The kind of device (bltn, blue, usb …), never its name, which often has the owner's in it.
                let kind = AudioInput.fourCC(used, kAudioDevicePropertyTransportType)
                let which = source != microphone ? "mix in, for BlackHole" : microphone == nil ? "system default" : AudioInput.all().first { $0.id == used }?.uid == microphone ? "chosen" : "default, chosen one not connected"
                Logger().notice("mic: \(kind, privacy: .public), \(which, privacy: .public)")
            }
        } catch {
            stt.cancel()
            failed(error.localizedDescription, refused: false)
            return
        }
        self.stt = stt
        self.fromPhone = fromPhone
        phones.message = ""
        text = ""
        mode = newMode
        bubblePanel.orderFrontRegardless()
        bubble.locked = newMode == .handsFree
        bubble.state = .listening
        balloon.show("Listening…", .placeholder, hint: hint)
        statusItem.button?.contentTintColor = Palette.orange
    }

    private func enterHandsFree() {
        mode = .handsFree
        bubble.locked = true
        update(text)
    }

    private func update(_ transcript: String) {
        guard mode != .finishing else { return }
        text = transcript
        if text.isEmpty { balloon.show("Listening…", .placeholder, hint: hint) } else { balloon.show(text, .live, hint: hint) }
    }

    /// `tail` is how much longer to listen, so the last syllable isn't clipped.
    private func finish(tail: TimeInterval = 0.2) {
        guard let stt else { return }
        mode = .finishing
        bubble.state = .finishing
        balloon.show(text.isEmpty ? "Listening…" : text, text.isEmpty ? .placeholder : .final)
        DispatchQueue.main.asyncAfter(deadline: .now() + tail) { [weak self] in
            guard let self, self.stt === stt else { return }
            self.mic.stop()
            DispatchQueue.main.async {  // after the chunks already queued
                stt.finish { final in
                    guard self.stt === stt else { return }
                    self.stt = nil
                    if final.isEmpty { self.idle(after: 0); return }
                    let paste = CGPreflightPostEventAccess()
                    Logger().notice("finished: \(final.count, privacy: .public) characters, \(paste ? "pasted" : "copied", privacy: .public)")
                    if paste {
                        self.balloon.show(final, .final)
                        Paste.run(final)
                        self.idle(after: 0.35)
                    } else {
                        Paste.copy(final)
                        self.balloon.show(final, .final, hint: "Copied. Press ⌘V to paste")
                        self.idle(after: 2.5)
                    }
                }
            }
        }
    }

    private func cancel() {
        mic.stop()
        stt?.cancel()
        stt = nil
        idle(after: 0)
    }

    private func failed(_ message: String, refused: Bool) {
        mic.stop()
        stt?.cancel()
        stt = nil
        if refused && !offline {
            setOffline(true)
            DispatchQueue.main.asyncAfter(deadline: .now() + 3) { [weak self] in self?.probe() }
        }
        bubblePanel.orderFrontRegardless()
        balloon.show(message, .error)
        phones.message = message
        idle(after: 3)
    }

    private func reportToPhone() {
        switch mode {
        case .idle: phones.state = .idle
        case .hold, .speculative, .handsFree: phones.state = fromPhone ? .listening : .busy
        case .finishing: phones.state = .finishing
        }
    }

    private func idle(after delay: TimeInterval) {
        mode = .idle
        text = ""
        bubble.locked = false
        bubble.state = offline ? .offline : .idle
        statusItem.button?.contentTintColor = nil
        balloon.hide(after: delay)
        guard !showBubble else { return }
        DispatchQueue.main.asyncAfter(deadline: .now() + delay + 0.2) { [weak self] in
            guard let self, self.mode == .idle, !self.showBubble, !self.balloon.visible else { return }
            self.bubblePanel.orderOut(nil)
        }
    }

    // MARK: Proxy status

    /// A bare TCP connect to claude-proxy's host, so it logs nothing. Repeats every 3s while it's down; a new call replaces a running cycle.
    private func probe(_ run: Int? = nil) {
        if run == nil { probeRun += 1 }
        let current = run ?? probeRun
        guard current == probeRun, let port = NWEndpoint.Port(rawValue: UInt16(clamping: Endpoint.port)) else { return }
        let connection = NWConnection(host: NWEndpoint.Host(Endpoint.host), port: port, using: .tcp)
        var answered = false
        connection.stateUpdateHandler = { [weak self] state in
            let up: Bool
            switch state {
            case .ready: up = true
            case .failed, .waiting: up = false
            default: return
            }
            connection.cancel()
            guard let self, !answered else { return }
            answered = true
            guard current == self.probeRun else { return }  // the address changed meanwhile
            self.setOffline(!up)
            if !up { DispatchQueue.main.asyncAfter(deadline: .now() + 3) { [weak self] in self?.probe(current) } }
        }
        connection.start(queue: .main)
    }

    private func setOffline(_ value: Bool) {
        offline = value
        statusItem.button?.appearsDisabled = value
        if mode == .idle { bubble.state = value ? .offline : .idle }
    }

    // MARK: Menu

    func menuNeedsUpdate(_ menu: NSMenu) {
        menu.removeAllItems()
        fill(menu)
    }

    private func fill(_ menu: NSMenu) {
        if offline {
            let item = NSMenuItem(title: "Can't reach claude-proxy", action: nil, keyEquivalent: "")
            item.isEnabled = false
            item.image = NSImage(size: NSSize(width: 8, height: 8), flipped: false) { rect in
                Palette.red.setFill()
                NSBezierPath(ovalIn: rect).fill()
                return true
            }
            menu.addItem(item)
            menu.addItem(.separator())
        }
        if !shortcuts.installed {
            menu.addItem(item("Allow Input Monitoring…", #selector(openInputMonitoring)))
            menu.addItem(.separator())
        }
        let show = item("Show Bubble", #selector(toggleBubble))
        show.state = showBubble ? .on : .off
        menu.addItem(show)
        menu.addItem(.separator())
        menu.addItem(.sectionHeader(title: "Shortcuts"))
        for (title, action, current) in [("Hold to Talk…", #selector(rebindHold), shortcuts.hold.label),
                                         ("Hands-free…", #selector(rebindFree), shortcuts.free.doubled)] {
            let row = item(title, action, detail: current)
            row.toolTip = "Click, then press the key or mouse button you want"
            menu.addItem(row)
        }
        menu.addItem(.separator())
        let inputs = AudioInput.all()
        menu.addItem(picker("Microphone", none: "System Default", of: inputs, chosen: inputs.contains { $0.uid == microphone } ? microphone : nil, #selector(pickMicrophone(_:))))
        let followDefault = AudioInput(id: 0, uid: VirtualMic.followDefault, name: "System Default", transport: "")
        let mix = picker("Mix in", none: "Off", of: [followDefault] + inputs.filter { $0.uid != VirtualMic.uid }, chosen: virtualMic.mixIn, #selector(pickMixIn(_:)))
        mix.toolTip = "Sent into BlackHole while an app is recording from it"
        menu.addItem(mix)
        menu.addItem(item("Phone…", #selector(setUpPhone), detail: phones.streaming ? "Microphone" : phones.connected ? "Connected" : phones.listening ? "On" : phones.code == nil ? "Off" : "Not listening"))
        menu.addItem(item("claude-proxy…", #selector(editProxy), detail: Endpoint.base))
        menu.addItem(.separator())
        if !CGPreflightPostEventAccess() {
            menu.addItem(item("Turn On Auto-Paste…", #selector(turnOnAutoPaste)))
            menu.addItem(.separator())
        }
        let quit = NSMenuItem(title: "Quit claude-stt", action: #selector(NSApplication.terminate(_:)), keyEquivalent: "q")
        menu.addItem(quit)
    }

    /// A submenu of inputs to pick one from, or none. When `chosen` isn't among them, nothing is ticked.
    private func picker(_ title: String, none: String, of inputs: [AudioInput], chosen: String?, _ action: Selector) -> NSMenuItem {
        let rows = NSMenu()
        for (name, uid) in [(none, nil)] + inputs.map({ ($0.name, Optional($0.uid)) }) {
            let row = item(name, action)
            row.representedObject = uid
            row.state = uid == chosen ? .on : .off
            rows.addItem(row)
            if uid == nil && !inputs.isEmpty { rows.addItem(.separator()) }
        }
        let item = NSMenuItem(title: title, action: nil, keyEquivalent: "")
        item.submenu = rows
        return item
    }

    private func item(_ title: String, _ action: Selector, detail: String? = nil) -> NSMenuItem {
        let item = NSMenuItem(title: title, action: action, keyEquivalent: "")
        item.target = self
        if let detail {
            let para = NSMutableParagraphStyle()
            para.tabStops = [NSTextTab(textAlignment: .right, location: 210)]
            let font = NSFont.menuFont(ofSize: 0)
            let title = NSMutableAttributedString(string: "\(title)\t", attributes: [.font: font, .paragraphStyle: para])
            title.append(NSAttributedString(string: detail, attributes: [.font: font, .paragraphStyle: para, .foregroundColor: NSColor.secondaryLabelColor]))
            item.attributedTitle = title
        }
        return item
    }

    @objc private func toggleBubble() {
        showBubble.toggle()
        if showBubble { bubblePanel.orderFrontRegardless() } else if mode == .idle { bubblePanel.orderOut(nil) }
    }

    @objc private func rebindHold() { rebind(hold: true) }
    @objc private func rebindFree() { rebind(hold: false) }

    private func rebind(hold: Bool) {
        if mode != .idle { cancel() }
        bubblePanel.orderFrontRegardless()
        guard shortcuts.installed else {
            balloon.show("Allow Input Monitoring first, then set the shortcut", .error)
            idle(after: 3)
            return
        }
        let current = hold ? shortcuts.hold.label : shortcuts.free.doubled
        balloon.show("Press a key or mouse button for \(hold ? "Hold to Talk" : "Hands-free")", .prompt, hint: "esc keeps \(current)")
        shortcuts.record { [weak self] trigger in
            guard let self else { return }
            if let trigger {
                if hold { self.shortcuts.hold = trigger } else { self.shortcuts.free = trigger }
                Logger().notice("shortcut: \(hold ? "hold" : "hands-free", privacy: .public) = \(trigger.label, privacy: .public)")
            }
            self.idle(after: 0)
        }
    }

    /// Takes effect from the next dictation. A chosen mic that's unplugged falls back to the default until it's back.
    @objc private func pickMicrophone(_ sender: NSMenuItem) {
        microphone = sender.representedObject as? String
    }

    @objc private func pickMixIn(_ sender: NSMenuItem) {
        virtualMic.mixIn = sender.representedObject as? String
    }

    @objc private func editProxy() {
        let alert = NSAlert()
        alert.messageText = "claude-proxy address"
        alert.informativeText = "ws://host:port, or wss://… when it's behind a reverse proxy with TLS."
        let field = NSTextField(frame: NSRect(x: 0, y: 0, width: 320, height: 24))
        field.stringValue = Endpoint.base
        field.placeholderString = Endpoint.fallback
        alert.accessoryView = field
        alert.addButton(withTitle: "Save")
        alert.addButton(withTitle: "Cancel")
        alert.window.initialFirstResponder = field
        NSApp.activate()  // so the field takes typing
        guard alert.runModal() == .alertFirstButtonReturn else { return }
        guard let base = Endpoint.normalize(field.stringValue) else {
            bubblePanel.orderFrontRegardless()
            balloon.show("Not a ws:// or wss:// address: \(field.stringValue)", .error)
            idle(after: 4)
            return
        }
        Endpoint.base = base
        Logger().notice("proxy: \(base, privacy: .public)")
        probe()
    }

    /// Turns the phone on, or shows the QR code for it to scan.
    @objc private func setUpPhone() {
        if phones.code == nil {
            let alert = NSAlert()
            alert.messageText = "Dictate from your Android phone?"
            alert.informativeText = "claude-stt will accept connections from your network on port \(PhoneServer.port), only from a phone that has scanned the QR code it shows you next."
            alert.addButton(withTitle: "Turn On")
            alert.addButton(withTitle: "Cancel")
            NSApp.activate()
            guard alert.runModal() == .alertFirstButtonReturn else { return }
            phones.turnOn()
        }
        phones.resume { [unowned self] problem in
            // Not straight from here: this may be a block on the main queue, and the phone would get no answer until the dialog closed.
            RunLoop.main.perform { self.showPairing(problem) }
        }
    }

    private func showPairing(_ problem: String?) {
        guard let code = phones.code else { return }
        let addresses = PhoneServer.addresses
        let alert = NSAlert()
        alert.messageText = problem == nil ? "Scan this with claude-stt on your phone" : "Your phone can't connect"
        alert.informativeText = problem ?? (addresses.isEmpty ? "This Mac isn't on a network, so only a phone on a USB cable with adb reverse can connect." : "The phone has to be on the same network as this Mac.") + " Turning this off and on again makes a new code."
        if problem == nil { alert.accessoryView = pairingView(addresses.isEmpty ? ["127.0.0.1"] : addresses, code) }
        alert.addButton(withTitle: "Done")
        alert.addButton(withTitle: "Turn Off")
        NSApp.activate()
        if alert.runModal() == .alertSecondButtonReturn { phones.turnOff() }
    }

    /// The QR code, with the same thing below it for typing, and any other addresses this Mac has.
    private func pairingView(_ addresses: [String], _ code: String) -> NSView {
        let side: CGFloat = 200
        let filter = CIFilter(name: "CIQRCodeGenerator", parameters: ["inputMessage": Data("claude-stt://\(addresses[0]):\(PhoneServer.port)/\(code)".utf8)])!
        let qr = NSCIImageRep(ciImage: filter.outputImage!)
        let image = NSImageView(image: NSImage(size: NSSize(width: side, height: side), flipped: false) { rect in
            NSColor.white.setFill()  // scanners need the light margin, in dark mode too
            rect.fill()
            NSGraphicsContext.current?.imageInterpolation = .none
            return qr.draw(in: rect.insetBy(dx: 14, dy: 14))
        })
        let label = NSTextField(labelWithString: "\(addresses.joined(separator: " or "))\n\(PairingCode.grouped(code))")
        label.font = .monospacedSystemFont(ofSize: 11, weight: .regular)
        label.textColor = .secondaryLabelColor
        label.alignment = .center
        label.isSelectable = true
        let view = NSView(frame: NSRect(x: 0, y: 0, width: side, height: side + 38))
        image.frame = NSRect(x: 0, y: 38, width: side, height: side)
        label.frame = NSRect(x: 0, y: 0, width: side, height: 30)
        view.addSubview(image)
        view.addSubview(label)
        return view
    }

    /// Input Monitoring: watching keys and buttons, to notice the shortcuts.
    @objc private func openInputMonitoring() {
        _ = CGRequestListenEventAccess()
        openPrivacy("Privacy_ListenEvent")
    }

    /// Posting ⌘V into other apps. Optional: without it the text goes to the clipboard.
    @objc private func turnOnAutoPaste() {
        _ = CGRequestPostEventAccess()
        openPrivacy("Privacy_Accessibility")
    }

    private func openPrivacy(_ pane: String) {
        NSWorkspace.shared.open(URL(string: "x-apple.systempreferences:com.apple.preference.security?\(pane)")!)
    }

    // MARK: Bubble position

    private func savedOrigin() -> NSPoint {
        let defaults = UserDefaults.standard
        if let x = defaults.object(forKey: "bubbleX") as? Double, let y = defaults.object(forKey: "bubbleY") as? Double {
            let center = NSPoint(x: x + BubbleView.side / 2, y: y + BubbleView.side / 2)
            if NSScreen.screens.contains(where: { $0.visibleFrame.contains(center) }) { return NSPoint(x: x, y: y) }
        }
        let frame = (NSScreen.main ?? NSScreen.screens[0]).visibleFrame
        return NSPoint(x: frame.maxX - BubbleView.side - 8, y: frame.minY + frame.height * 0.25)
    }

    private func saveOrigin() {
        let origin = bubblePanel.frame.origin
        UserDefaults.standard.set(Double(origin.x), forKey: "bubbleX")
        UserDefaults.standard.set(Double(origin.y), forKey: "bubbleY")
    }
}

let app = NSApplication.shared
let controller = Controller()
app.delegate = controller
app.setActivationPolicy(.accessory)
app.run()
