import AppKit

/// A key, a modifier key or a mouse button (middle and up; left and right are never taken).
struct Trigger: Codable {
    enum Kind: String, Codable { case key, modifier, mouse }
    var kind: Kind
    var code: Int
    var label: String

    var id: String { "\(kind.rawValue):\(code)" }
    var doubled: String { label.count <= 2 ? "\(label) \(label)" : "\(label) ×2" }

    /// Device-dependent flag bits, so left and right ⌥ are told apart.
    static let modifierMasks: [Int: UInt64] = [59: 0x01, 56: 0x02, 60: 0x04, 55: 0x08, 54: 0x10, 58: 0x20, 61: 0x40, 62: 0x2000, 63: 0x800000]
    static let modifierLabels: [Int: String] = [55: "⌘", 54: "Right ⌘", 56: "⇧", 60: "Right ⇧", 58: "⌥", 61: "Right ⌥", 59: "⌃", 62: "Right ⌃", 63: "fn"]
    static let keyLabels: [Int: String] = [
        122: "F1", 120: "F2", 99: "F3", 118: "F4", 96: "F5", 97: "F6", 98: "F7", 100: "F8", 101: "F9", 109: "F10",
        103: "F11", 111: "F12", 105: "F13", 107: "F14", 113: "F15", 106: "F16", 64: "F17", 79: "F18", 80: "F19", 90: "F20",
        49: "Space", 48: "Tab", 36: "Return", 51: "Delete", 117: "⌦", 123: "←", 124: "→", 125: "↓", 126: "↑",
        115: "Home", 119: "End", 116: "Page Up", 121: "Page Down",
    ]

    static func mouse(_ button: Int) -> Trigger {
        Trigger(kind: .mouse, code: button, label: button == 2 ? "Middle Mouse" : "Mouse Button \(button + 1)")
    }

    static func key(_ code: Int, _ event: CGEvent) -> Trigger {
        let typed = NSEvent(cgEvent: event)?.charactersIgnoringModifiers?.uppercased() ?? ""
        return Trigger(kind: .key, code: code, label: keyLabels[code] ?? (typed.isEmpty ? "Key \(code)" : typed))
    }
}

/// Watches every key and mouse button through a listen-only event tap, which needs Input Monitoring and nothing more, and reports presses and releases of the two shortcuts. Listen-only means it can't block or change anything: a shortcut also does its usual job.
final class Shortcuts {
    var hold: Trigger { didSet { Self.save(hold, "holdShortcut") } }
    var free: Trigger { didSet { Self.save(free, "handsFreeShortcut") } }

    var onPress: ((Trigger) -> Void)?
    var onRelease: ((Trigger) -> Void)?
    /// Any other key, modifier or click.
    var onOther: (() -> Void)?
    var onEscape: (() -> Void)?

    private var tap: CFMachPort?
    private var recorder: ((Trigger?) -> Void)?
    private var recorderModifier: Int?

    var installed: Bool { tap != nil }

    init() {
        hold = Self.load("holdShortcut") ?? .mouse(3)
        free = Self.load("handsFreeShortcut") ?? Trigger(kind: .modifier, code: 58, label: "⌥")
    }

    /// Fails until Input Monitoring is granted.
    func install() -> Bool {
        if tap != nil { return true }
        guard CGPreflightListenEventAccess() else { return false }
        let types: [CGEventType] = [.keyDown, .keyUp, .flagsChanged, .otherMouseDown, .otherMouseUp, .leftMouseDown, .rightMouseDown]
        let mask = types.reduce(CGEventMask(0)) { $0 | CGEventMask(1) << CGEventMask($1.rawValue) }
        guard let tap = CGEvent.tapCreate(
            tap: .cgSessionEventTap, place: .tailAppendEventTap, options: .listenOnly, eventsOfInterest: mask,
            callback: { _, type, event, me in
                Unmanaged<Shortcuts>.fromOpaque(me!).takeUnretainedValue().handle(type, event)
                return Unmanaged.passUnretained(event)
            },
            userInfo: Unmanaged.passUnretained(self).toOpaque()
        ) else { return false }
        self.tap = tap
        CFRunLoopAddSource(CFRunLoopGetMain(), CFMachPortCreateRunLoopSource(nil, tap, 0), .commonModes)
        CGEvent.tapEnable(tap: tap, enable: true)
        return true
    }

    /// The next key, modifier or button pressed becomes a shortcut; nil if Esc is pressed.
    func record(_ done: @escaping (Trigger?) -> Void) {
        recorder = done
        recorderModifier = nil
    }

    private func handle(_ type: CGEventType, _ event: CGEvent) {
        switch type {
        case .tapDisabledByTimeout, .tapDisabledByUserInput:
            if let tap { CGEvent.tapEnable(tap: tap, enable: true) }
        case .leftMouseDown, .rightMouseDown:
            later { $0.onOther?() }
        case .otherMouseDown, .otherMouseUp:
            input(.mouse(Int(event.getIntegerValueField(.mouseEventButtonNumber))), down: type == .otherMouseDown)
        case .keyDown, .keyUp:
            guard event.getIntegerValueField(.keyboardEventAutorepeat) == 0 else { return }
            let code = Int(event.getIntegerValueField(.keyboardEventKeycode))
            if code == 53 {  // Esc
                guard type == .keyDown else { return }
                if let recorder {
                    self.recorder = nil
                    DispatchQueue.main.async { recorder(nil) }
                } else {
                    later { $0.onEscape?() }
                }
                return
            }
            input(.key(code, event), down: type == .keyDown)
        case .flagsChanged:
            let code = Int(event.getIntegerValueField(.keyboardEventKeycode))
            guard let mask = Trigger.modifierMasks[code], let label = Trigger.modifierLabels[code] else { return }
            input(Trigger(kind: .modifier, code: code, label: label), down: event.flags.rawValue & mask != 0)
        default:
            break
        }
    }

    private func input(_ trigger: Trigger, down: Bool) {
        if let recorder {
            if trigger.kind == .modifier {
                // A modifier counts once it's released without another key in between.
                if down { recorderModifier = trigger.code } else if recorderModifier == trigger.code {
                    self.recorder = nil
                    DispatchQueue.main.async { recorder(trigger) }
                }
            } else if down {
                self.recorder = nil
                DispatchQueue.main.async { recorder(trigger) }
            }
            return
        }
        guard trigger.id == hold.id || trigger.id == free.id else {
            if down { later { $0.onOther?() } }
            return
        }
        later { down ? $0.onPress?(trigger) : $0.onRelease?(trigger) }
    }

    /// Out of the tap callback right away: starting the mic there would hold up the event.
    private func later(_ work: @escaping (Shortcuts) -> Void) {
        DispatchQueue.main.async { work(self) }
    }

    private static func load(_ key: String) -> Trigger? {
        UserDefaults.standard.data(forKey: key).flatMap { try? JSONDecoder().decode(Trigger.self, from: $0) }
    }

    private static func save(_ trigger: Trigger, _ key: String) {
        UserDefaults.standard.set(try? JSONEncoder().encode(trigger), forKey: key)
    }
}
