import AppKit
import QuartzCore

enum Palette {
    static let orange = NSColor(srgbRed: 0xD9 / 255.0, green: 0x77 / 255.0, blue: 0x57 / 255.0, alpha: 1)
    static let ink = NSColor(srgbRed: 0x1F / 255.0, green: 0x1E / 255.0, blue: 0x1D / 255.0, alpha: 1)
    static let edge = NSColor(srgbRed: 0x1A / 255.0, green: 0x19 / 255.0, blue: 0x17 / 255.0, alpha: 1)
    static let glass = edge.withAlphaComponent(0.9)
    static let paper = NSColor(srgbRed: 0xF3 / 255.0, green: 0xF0 / 255.0, blue: 0xEA / 255.0, alpha: 1)
    static let grey = NSColor(srgbRed: 0x7A / 255.0, green: 0x74 / 255.0, blue: 0x6B / 255.0, alpha: 1)
    static let red = NSColor(srgbRed: 0xE5 / 255.0, green: 0x48 / 255.0, blue: 0x4D / 255.0, alpha: 1)
    static let errorText = NSColor(srgbRed: 1, green: 0x9A / 255.0, blue: 0x9D / 255.0, alpha: 1)
}

/// Pixel shapes on a y-down grid, the same grid as Resources/AppIcon.svg.
enum Pixels {
    static let bot = [
        CGRect(x: 2, y: 0, width: 12, height: 8), CGRect(x: 0, y: 4, width: 2, height: 2), CGRect(x: 14, y: 4, width: 2, height: 2),
        CGRect(x: 3, y: 8, width: 1, height: 2), CGRect(x: 5, y: 8, width: 1, height: 2),
        CGRect(x: 10, y: 8, width: 1, height: 2), CGRect(x: 12, y: 8, width: 1, height: 2),
    ]
    static let eyes = [CGRect(x: 4, y: 2, width: 1, height: 2), CGRect(x: 11, y: 2, width: 1, height: 2)]
    /// 7 x 9, the keyhole last so even-odd filling cuts it out.
    static let lock = [
        CGRect(x: 1, y: 1, width: 1, height: 3), CGRect(x: 5, y: 1, width: 1, height: 3), CGRect(x: 2, y: 0, width: 3, height: 1),
        CGRect(x: 0, y: 4, width: 7, height: 5), CGRect(x: 3, y: 5, width: 1, height: 2),
    ]

    /// `rects` at `unit` points per pixel, flipped into a y-up space `rows` pixels tall.
    static func path(_ rects: [CGRect], unit: CGFloat, rows: CGFloat) -> CGPath {
        let path = CGMutablePath()
        for r in rects {
            path.addRect(CGRect(x: r.minX * unit, y: (rows - r.maxY) * unit, width: r.width * unit, height: r.height * unit))
        }
        return path
    }

    /// The menu bar icon: the bot at 1pt per pixel in an 18pt box, eyes cut out. A template, so macOS tints it.
    static func menuBarImage() -> NSImage {
        let image = NSImage(size: NSSize(width: 18, height: 18), flipped: false) { _ in
            guard let ctx = NSGraphicsContext.current?.cgContext else { return false }
            ctx.translateBy(x: 1, y: 4)
            ctx.addPath(path(bot, unit: 1, rows: 10))
            ctx.fillPath()
            ctx.setBlendMode(.clear)
            ctx.addPath(path(eyes, unit: 1, rows: 10))
            ctx.fillPath()
            return true
        }
        image.isTemplate = true
        return image
    }
}

/// A borderless panel above every app and Space that never takes focus, so the paste lands in the app you were typing in.
final class FloatingPanel: NSPanel {
    init(size: NSSize) {
        super.init(contentRect: NSRect(origin: .zero, size: size), styleMask: [.borderless, .nonactivatingPanel], backing: .buffered, defer: false)
        level = .statusBar
        collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .stationary, .ignoresCycle]
        isOpaque = false
        backgroundColor = .clear
        hasShadow = false
        hidesOnDeactivate = false
        isReleasedWhenClosed = false
    }

    override var canBecomeKey: Bool { false }
    override var canBecomeMain: Bool { false }
}

/// The 44pt glass bubble with the bot inside.
final class BubbleView: NSView {
    enum State { case idle, listening, finishing, offline }

    static let disc: CGFloat = 44
    static let side: CGFloat = 88  // room for the ring at full size, its glow and the badge

    var state = State.idle { didSet { apply() } }
    var locked = false { didSet { apply() } }
    var onClick: (() -> Void)?
    var onDrag: (() -> Void)?
    var onDrop: (() -> Void)?
    var contextMenu: (() -> NSMenu)?

    let discFrame = NSRect(x: (side - disc) / 2, y: (side - disc) / 2, width: disc, height: disc)

    private let base = CALayer(), figure = CALayer(), bot = CAShapeLayer(), eyes = CAShapeLayer(), zs = CAShapeLayer()
    private let ring = CAShapeLayer(), spin = CAShapeLayer(), badge = CALayer(), dot = CALayer()
    private var dragStart: (mouse: NSPoint, origin: NSPoint)?
    private var dragged = false

    // The bot's own life while it isn't listening.
    private var routine: Timer?, nextFidget: Timer?
    private var sleeping = false
    private var lastPoke = Date()
    private var resting: Bool { state == .idle || state == .offline }
    private var still: Bool { NSWorkspace.shared.accessibilityDisplayShouldReduceMotion }

    init() {
        super.init(frame: NSRect(x: 0, y: 0, width: Self.side, height: Self.side))
        wantsLayer = true
        let d = discFrame

        base.frame = d
        base.cornerRadius = Self.disc / 2
        base.backgroundColor = Palette.glass.cgColor
        base.borderWidth = 1
        base.borderColor = NSColor(white: 1, alpha: 0.13).cgColor
        base.shadowColor = NSColor.black.cgColor
        base.shadowOpacity = 0.4
        base.shadowRadius = 9
        base.shadowOffset = CGSize(width: 0, height: -6)

        for layer in [ring, spin] {
            layer.frame = d.insetBy(dx: -4, dy: -4)
            layer.path = CGPath(ellipseIn: CGRect(origin: .zero, size: layer.frame.size).insetBy(dx: 1, dy: 1), transform: nil)
            layer.fillColor = nil
            layer.strokeColor = Palette.orange.cgColor
            layer.lineWidth = 2
            layer.opacity = 0
        }
        ring.shadowColor = Palette.orange.cgColor
        ring.shadowOpacity = 0.55
        ring.shadowRadius = 7
        ring.shadowOffset = .zero
        spin.strokeEnd = 0.3
        spin.lineCap = .round

        // 16 x 10 pixels at 1.5pt each
        figure.frame = CGRect(x: d.midX - 12, y: d.midY - 7.5, width: 24, height: 15)
        bot.fillColor = Palette.orange.cgColor
        eyes.fillColor = Palette.ink.cgColor
        zs.fillColor = Palette.paper.withAlphaComponent(0.9).cgColor
        zs.shadowColor = NSColor.black.cgColor
        zs.shadowOpacity = 0.5
        zs.shadowRadius = 1.5
        zs.shadowOffset = .zero
        for layer in [bot, eyes, zs] { figure.addSublayer(layer) }
        render(Pose())

        badge.frame = CGRect(x: d.maxX - 15, y: d.minY - 5, width: 20, height: 20)
        badge.cornerRadius = 10
        badge.backgroundColor = Palette.orange.cgColor
        badge.borderWidth = 2
        badge.borderColor = Palette.edge.cgColor
        let glyph = CAShapeLayer()
        glyph.frame = CGRect(x: 10 - 4.725, y: 10 - 6.075, width: 9.45, height: 12.15)
        glyph.path = Pixels.path(Pixels.lock, unit: 1.35, rows: 9)
        glyph.fillRule = .evenOdd
        glyph.fillColor = Palette.ink.cgColor
        badge.addSublayer(glyph)

        dot.frame = CGRect(x: d.maxX - 10.5, y: d.maxY - 10.5, width: 10.5, height: 10.5)
        dot.cornerRadius = 5.25
        dot.backgroundColor = Palette.red.cgColor
        dot.borderWidth = 2
        dot.borderColor = Palette.edge.cgColor

        for layer in [base, ring, spin, figure, badge, dot] { self.layer!.addSublayer(layer) }
        apply()
        fidgetLater(1.5, Routine.wave)  // hello
    }

    required init?(coder: NSCoder) { fatalError() }

    /// Follows the voice: the ring grows up to 1.28x.
    func setLevel(_ level: Float) {
        guard state == .listening else { return }
        let scale = 1 + 0.28 * CGFloat(level)
        CATransaction.begin()
        CATransaction.setAnimationDuration(0.09)
        ring.transform = CATransform3DMakeScale(scale, scale, 1)
        CATransaction.commit()
    }

    private func apply() {
        let listening = state == .listening
        layer?.opacity = state == .idle ? 0.92 : 1
        ring.opacity = listening ? 1 : 0
        spin.opacity = state == .finishing ? 1 : 0
        badge.opacity = locked && (listening || state == .finishing) ? 1 : 0
        dot.opacity = state == .offline ? 1 : 0
        bot.fillColor = (state == .offline ? Palette.grey : Palette.orange).cgColor
        if !listening { ring.transform = CATransform3DIdentity }

        if listening, figure.animation(forKey: "bob") == nil {
            let bob = CAKeyframeAnimation(keyPath: "transform.translation.y")
            bob.values = [0, 1.2]
            bob.keyTimes = [0, 0.5]
            bob.calculationMode = .discrete
            bob.duration = 0.44
            bob.repeatCount = .infinity
            figure.add(bob, forKey: "bob")
        } else if !listening {
            figure.removeAnimation(forKey: "bob")
        }

        if state == .finishing, spin.animation(forKey: "spin") == nil {
            let turn = CABasicAnimation(keyPath: "transform.rotation.z")
            turn.fromValue = 0
            turn.toValue = -2 * Double.pi
            turn.duration = 0.7
            turn.repeatCount = .infinity
            spin.add(turn, forKey: "spin")
        } else if state != .finishing {
            spin.removeAnimation(forKey: "spin")
        }

        if !resting {
            routine?.invalidate()
            routine = nil
            nextFidget?.invalidate()
            sleeping = false
            lastPoke = Date()
            render(Pose())
        } else if routine == nil, nextFidget?.isValid != true {
            fidgetLater()
        }
    }

    // MARK: The bot's idle life

    private func render(_ pose: Pose) {
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        bot.path = Pixels.path(pose.body, unit: 1.5, rows: 10)
        eyes.path = Pixels.path(pose.eyes, unit: 1.5, rows: 10)
        zs.path = Pixels.path(pose.extras, unit: 1.5, rows: 10)
        CATransaction.commit()
    }

    /// Plays `frames` once and goes back to idling, or loops them until something else plays.
    private func play(_ frames: Routine.Frames, looping: Bool = false) {
        routine?.invalidate()
        nextFidget?.invalidate()
        var i = 0
        func show() {
            render(frames[i].0)
            routine = after(Double(frames[i].1) / 12) { [weak self] in
                guard let self else { return }
                i += 1
                if i < frames.count {
                    show()
                } else if looping {
                    i = 0
                    show()
                } else {
                    self.routine = nil
                    self.render(Pose())
                    self.fidgetLater()
                }
            }
        }
        show()
    }

    /// Something random every few seconds while resting, or asleep after a minute untouched.
    private func fidgetLater(_ delay: Double = .random(in: 2.5...7), _ next: Routine.Frames? = nil) {
        nextFidget?.invalidate()
        guard resting, !still else { return }
        nextFidget = after(delay) { [weak self] in
            guard let self, self.resting, self.routine == nil else { return }
            if self.window?.isVisible != true { self.fidgetLater(); return }
            if Date().timeIntervalSince(self.lastPoke) > 60 {
                self.sleeping = true
                self.play(Routine.sleep, looping: true)
            } else {
                self.play(next ?? Routine.fidgets.randomElement()!)
            }
        }
    }

    /// Someone's around: wakes it if it was asleep.
    private func poke() {
        lastPoke = Date()
        guard sleeping, resting else { return }
        sleeping = false
        play(Routine.wake)
    }

    /// On the common run loop modes, so it keeps moving while a menu is open.
    private func after(_ seconds: Double, _ work: @escaping () -> Void) -> Timer {
        let timer = Timer(timeInterval: seconds, repeats: false) { _ in work() }
        RunLoop.main.add(timer, forMode: .common)
        return timer
    }

    override func updateTrackingAreas() {
        super.updateTrackingAreas()
        trackingAreas.forEach(removeTrackingArea)
        addTrackingArea(NSTrackingArea(rect: discFrame, options: [.mouseEnteredAndExited, .activeAlways], owner: self))
    }

    override func mouseEntered(with event: NSEvent) {
        let wasAsleep = sleeping
        poke()
        if !wasAsleep, resting, routine == nil, !still { play(Routine.wave) }
    }

    override func acceptsFirstMouse(for event: NSEvent?) -> Bool { true }

    override func hitTest(_ point: NSPoint) -> NSView? {
        discFrame.insetBy(dx: -3, dy: -3).contains(convert(point, from: superview)) ? self : nil
    }

    override func mouseDown(with event: NSEvent) {
        dragStart = (NSEvent.mouseLocation, window?.frame.origin ?? .zero)
        dragged = false
        poke()
    }

    override func mouseDragged(with event: NSEvent) {
        guard let start = dragStart, let window else { return }
        let now = NSEvent.mouseLocation
        let dx = now.x - start.mouse.x, dy = now.y - start.mouse.y
        if !dragged && hypot(dx, dy) < 3 { return }
        if !dragged {
            sleeping = false
            if resting && !still { play(Routine.dangle, looping: true) }
        }
        dragged = true
        lastPoke = Date()
        window.setFrameOrigin(NSPoint(x: start.origin.x + dx, y: start.origin.y + dy))
        onDrag?()
    }

    override func mouseUp(with event: NSEvent) {
        if dragged {
            if resting && !still { play(Routine.land) }  // lands where it was dropped, no flying home
            onDrop?()
        } else {
            onClick?()
        }
        dragStart = nil
    }

    override func rightMouseDown(with event: NSEvent) {
        if let menu = contextMenu?() { NSMenu.popUpContextMenu(menu, with: event, for: self) }
    }
}

/// The speech balloon beside the bubble. It grows upward from the bubble's bottom edge and opens on whichever side of it has room.
final class Balloon {
    enum Style { case placeholder, live, final, error, prompt }

    /// The bubble's disc, in screen coordinates.
    var anchor: () -> NSRect = { .zero }
    private(set) var visible = false
    private let panel = FloatingPanel(size: NSSize(width: 10, height: 10))
    private let view = BalloonView()
    private var caret: Timer?
    private var hideWork: DispatchWorkItem?

    init() {
        panel.contentView = view
        panel.hasShadow = true
        panel.ignoresMouseEvents = true
        panel.alphaValue = 0
    }

    func show(_ text: String, _ style: Style, hint: String? = nil) {
        hideWork?.cancel()
        view.text = text
        view.style = style
        view.hint = hint
        view.caretOn = true
        let blinking = style == .live || style == .placeholder
        if blinking && caret == nil {
            caret = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] _ in
                guard let self else { return }
                self.view.caretOn.toggle()
                self.view.needsDisplay = true
            }
        } else if !blinking {
            caret?.invalidate()
            caret = nil
        }
        layout()
        if !visible {
            visible = true
            panel.orderFrontRegardless()
            NSAnimationContext.runAnimationGroup { $0.duration = 0.18; panel.animator().alphaValue = 1 }
        }
    }

    func hide(after delay: TimeInterval = 0) {
        hideWork?.cancel()
        let work = DispatchWorkItem { [weak self] in
            guard let self else { return }
            self.visible = false
            self.caret?.invalidate()
            self.caret = nil
            NSAnimationContext.runAnimationGroup({ $0.duration = 0.18; self.panel.animator().alphaValue = 0 }) {
                if !self.visible { self.panel.orderOut(nil) }
            }
        }
        hideWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + delay, execute: work)
    }

    func layout() {
        let disc = anchor()
        guard let screen = NSScreen.screens.first(where: { $0.frame.intersects(disc) }) ?? NSScreen.main else { return }
        let visibleFrame = screen.visibleFrame
        let onLeft = disc.midX > visibleFrame.midX
        let body = view.measure()
        let size = NSSize(width: body.width + BalloonView.tail, height: body.height)
        var origin = NSPoint(x: onLeft ? disc.minX - 4 - size.width : disc.maxX + 4, y: disc.minY)
        origin.x = min(max(origin.x, visibleFrame.minX + 4), visibleFrame.maxX - size.width - 4)
        origin.y = min(max(origin.y, visibleFrame.minY + 4), visibleFrame.maxY - size.height - 4)
        view.tailOnRight = onLeft
        view.tailY = min(max(origin.y + size.height - disc.midY, 14), size.height - 14)
        panel.setFrame(NSRect(origin: origin, size: size), display: false)
        view.display()
        panel.invalidateShadow()
    }
}

final class BalloonView: NSView {
    static let tail: CGFloat = 6
    private static let font = NSFont.systemFont(ofSize: 15)
    private static let hintFont = NSFont.systemFont(ofSize: 13)
    private static let line: CGFloat = 21, maxLines: CGFloat = 6, maxWidth: CGFloat = 380
    private static let padX: CGFloat = 13, padY: CGFloat = 9

    var text = ""
    var hint: String?
    var style = Balloon.Style.live
    var caretOn = true
    var tailOnRight = true
    var tailY: CGFloat = 22  // from the top
    private var shown = ""
    private var textSize = NSSize.zero, hintSize = NSSize.zero

    override var isFlipped: Bool { true }

    /// Lays out the text, keeping the newest six lines, and returns the body's size.
    func measure() -> NSSize {
        let width = Self.maxWidth - 2 * Self.padX
        let maxHeight = Self.line * Self.maxLines
        shown = text
        if height(shown, width) > maxHeight {
            let words = text.split(separator: " ")
            var lo = 1, hi = max(1, words.count - 1)
            while lo < hi {
                let mid = (lo + hi) / 2
                if height("…" + words[mid...].joined(separator: " "), width) <= maxHeight { hi = mid } else { lo = mid + 1 }
            }
            shown = "…" + words[min(lo, words.count)...].joined(separator: " ")
        }
        let natural = ceil(body(shown).size().width)
        let hintWidth = hint.map { ceil(hintString($0).size().width) } ?? 0
        let w = min(max(natural, hintWidth), width)
        textSize = NSSize(width: w, height: height(shown, w))
        hintSize = hint.map { NSSize(width: w, height: ceil(bounds(hintString($0), w).height)) } ?? .zero
        let hintBlock = hint == nil ? 0 : 6 + hintSize.height
        return NSSize(width: w + 2 * Self.padX, height: textSize.height + 2 * Self.padY + hintBlock)
    }

    override func draw(_ dirtyRect: NSRect) {
        let t = Self.tail
        let body = NSRect(x: tailOnRight ? 0 : t, y: 0, width: bounds.width - t, height: bounds.height)
        let edge = tailOnRight ? body.maxX - 1 : body.minX + 1
        let tip = NSBezierPath()
        tip.move(to: NSPoint(x: edge, y: tailY - 6))
        tip.line(to: NSPoint(x: tailOnRight ? bounds.maxX : 0, y: tailY))
        tip.line(to: NSPoint(x: edge, y: tailY + 6))
        tip.close()

        // One translucent shape, so the tail doesn't double up where it meets the body.
        let ctx = NSGraphicsContext.current!.cgContext
        ctx.setAlpha(0.9)
        ctx.beginTransparencyLayer(auxiliaryInfo: nil)
        Palette.edge.setFill()
        NSBezierPath(roundedRect: body, xRadius: 14, yRadius: 14).fill()
        tip.fill()
        ctx.endTransparencyLayer()
        ctx.setAlpha(1)
        NSColor(white: 1, alpha: 0.08).setStroke()
        NSBezierPath(roundedRect: body.insetBy(dx: 0.5, dy: 0.5), xRadius: 13.5, yRadius: 13.5).stroke()

        let x = body.minX + Self.padX
        self.body(shown).draw(with: NSRect(x: x, y: Self.padY, width: textSize.width, height: textSize.height + 2), options: [.usesLineFragmentOrigin, .usesFontLeading])
        if let hint {
            hintString(hint).draw(with: NSRect(x: x, y: Self.padY + textSize.height + 6, width: hintSize.width, height: hintSize.height + 2), options: [.usesLineFragmentOrigin, .usesFontLeading])
        }
    }

    private func body(_ s: String) -> NSAttributedString {
        let para = NSMutableParagraphStyle()
        para.minimumLineHeight = Self.line
        para.maximumLineHeight = Self.line
        let color: NSColor
        switch style {
        case .placeholder: color = Palette.paper.withAlphaComponent(0.5)
        case .error: color = Palette.errorText
        default: color = Palette.paper
        }
        let out = NSMutableAttributedString(string: s, attributes: [.font: Self.font, .foregroundColor: color, .paragraphStyle: para])
        if style == .live || style == .placeholder {
            let caret = Palette.orange.withAlphaComponent(caretOn ? 1 : 0)
            out.append(NSAttributedString(string: "\u{258F}", attributes: [.font: Self.font, .foregroundColor: caret, .paragraphStyle: para]))
        }
        return out
    }

    private func hintString(_ s: String) -> NSAttributedString {
        NSAttributedString(string: s, attributes: [.font: Self.hintFont, .foregroundColor: Palette.paper.withAlphaComponent(0.58)])
    }

    private func height(_ s: String, _ width: CGFloat) -> CGFloat { ceil(bounds(body(s), width).height) }

    private func bounds(_ s: NSAttributedString, _ width: CGFloat) -> NSRect {
        s.boundingRect(with: NSSize(width: width, height: 10_000), options: [.usesLineFragmentOrigin, .usesFontLeading])
    }
}
