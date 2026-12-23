import SwiftUI
import UIKit

/// The site's own colours, in both themes.
enum Ink {
    private static func pair(_ light: UInt32, _ dark: UInt32) -> UIColor {
        UIColor { trait in
            let hex = trait.userInterfaceStyle == .dark ? dark : light
            return UIColor(red: CGFloat(hex >> 16 & 255) / 255, green: CGFloat(hex >> 8 & 255) / 255, blue: CGFloat(hex & 255) / 255, alpha: 1)
        }
    }
    static let paper = pair(0xF8F6F1, 0x121212), text = pair(0x1F1F1D, 0xE8E6E1), soft = pair(0x6A6761, 0xA3A19C)
    static let tile = pair(0xEEEBE4, 0x1B1B1A), raised = pair(0xFDFCF9, 0x1A1A19), line = pair(0xDEDAD1, 0x2E2E2C), hair = pair(0xEBE8E1, 0x1E1E1D)
    static let track = pair(0xE6E3DC, 0x262625), bar = pair(0x3B3A37, 0xCFCDC8), alarm = pair(0xC4262E, 0xFF9298)
    static let card = pair(0x1F1F1D, 0xF1EFEA), cardEdge = pair(0x4A4945, 0xCFCCC4), cardInk = pair(0xF1EFEA, 0x121212), cardSoft = pair(0xC9C6BF, 0x4A4945)
}
extension Color {
    static let paper = Color(Ink.paper), ink = Color(Ink.text), soft = Color(Ink.soft), tile = Color(Ink.tile), raised = Color(Ink.raised)
    static let line = Color(Ink.line), hair = Color(Ink.hair), track = Color(Ink.track), bar = Color(Ink.bar), alarm = Color(Ink.alarm)
}

enum ReadingFace: String, CaseIterable, Identifiable, Codable {
    case newsreader, georgia, times, sans
    var id: Self { self }
    var name: String { switch self { case .newsreader: "Newsreader"; case .georgia: "Georgia"; case .times: "Times"; case .sans: "无衬线" } }
}

enum Face {
    /// Newsreader for English with its optical size set, Noto Serif SC behind it for Chinese.
    static func serif(_ size: CGFloat, weight: CGFloat = 400) -> UIFont { make("Newsreader16pt-Regular", size, weight) }
    /// The same letters in a line box tall enough for Chinese. System labels and text fields cut off whatever sticks out of the line,
    /// and Newsreader's own line stops below the top of a Chinese character. Weights 400 to 500.
    static func headline(_ size: CGFloat, weight: CGFloat = 500) -> UIFont { make("GistHeadline-Regular", size, weight) }
    private static func make(_ name: String, _ size: CGFloat, _ weight: CGFloat) -> UIFont {
        let axes: [Int: CGFloat] = [0x77676874: weight, 0x6F70737A: min(72, max(6, size))] // wght, opsz
        let descriptor = UIFontDescriptor(fontAttributes: [
            .name: name,
            UIFontDescriptor.AttributeName(rawValue: kCTFontVariationAttribute as String): axes,
            .cascadeList: [UIFontDescriptor(fontAttributes: [.name: "NotoSerifSC-Medium"])],
        ])
        return UIFont(descriptor: descriptor, size: size)
    }
    static func reading(_ face: ReadingFace, _ size: CGFloat) -> UIFont {
        switch face {
        case .newsreader: serif(size)
        case .georgia: UIFont(name: "Georgia", size: size) ?? serif(size)
        case .times: UIFont(name: "TimesNewRomanPSMT", size: size) ?? serif(size)
        case .sans: .systemFont(ofSize: size)
        }
    }
    static func song(_ size: CGFloat) -> UIFont { UIFont(name: "NotoSerifSC-Medium", size: size) ?? .systemFont(ofSize: size) }
}
extension Font {
    static func serif(_ size: CGFloat, _ weight: CGFloat = 500) -> Font { Font(Face.serif(size, weight: weight)) }
    static func song(_ size: CGFloat) -> Font { Font(Face.song(size)) }
}

extension View {
    /// Liquid Glass on iOS 26, a quiet material before that.
    @ViewBuilder func glass(_ shape: some InsettableShape, interactive: Bool = false) -> some View {
        #if compiler(>=6.2)
        if #available(iOS 26, *) { glassEffect(interactive ? .regular.interactive() : .regular, in: shape) } else { frosted(shape) }
        #else
        frosted(shape)
        #endif
    }
    private func frosted(_ shape: some InsettableShape) -> some View {
        background(.ultraThinMaterial, in: shape).overlay(shape.strokeBorder(Color.line, lineWidth: 0.5)).shadow(color: .black.opacity(0.12), radius: 18, y: 8)
    }
    func panel(_ padding: CGFloat = 18) -> some View {
        self.padding(padding).frame(maxWidth: .infinity, alignment: .leading).overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).strokeBorder(Color.line, lineWidth: 1))
    }
    func page() -> some View { scrollContentBackground(.hidden).background(Color.paper.ignoresSafeArea()) }
}

/// Filled ink button, the one strong element on a screen.
struct SolidButton: ButtonStyle {
    @Environment(\.isEnabled) private var enabled
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.font(.system(size: 16, weight: .semibold)).foregroundStyle(Color.paper).frame(maxWidth: .infinity, minHeight: 50)
            .background(Color.ink, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .opacity(enabled ? 1 : 0.35).scaleEffect(configuration.isPressed ? 0.97 : 1).animation(.snappy(duration: 0.2), value: configuration.isPressed)
    }
}
/// The whole label takes the tap: glass and clear shapes let touches through on their own.
struct PressStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View { configuration.label.contentShape(Rectangle()).scaleEffect(configuration.isPressed ? 0.965 : 1).animation(.snappy(duration: 0.22), value: configuration.isPressed) }
}
struct FieldStyle: ViewModifier {
    @FocusState private var focused: Bool
    func body(content: Content) -> some View {
        content.focused($focused).font(.system(size: 16)).padding(.horizontal, 14).frame(minHeight: 48)
            .overlay(RoundedRectangle(cornerRadius: 13, style: .continuous).strokeBorder(focused ? Color.ink : Color.line, lineWidth: 1)).animation(.easeOut(duration: 0.15), value: focused)
    }
}
extension View { func field() -> some View { modifier(FieldStyle()) } }

/// Wraps chips onto as many lines as they need.
struct Flow: Layout {
    var spacing: CGFloat = 7
    private func rows(_ width: CGFloat, _ subviews: Subviews) -> (frames: [CGRect], height: CGFloat) {
        var frames: [CGRect] = [], x: CGFloat = 0, y: CGFloat = 0, row: CGFloat = 0
        for view in subviews {
            let size = view.sizeThatFits(ProposedViewSize(width: width, height: nil))
            if x > 0, x + size.width > width { x = 0; y += row + spacing; row = 0 }
            frames.append(CGRect(origin: CGPoint(x: x, y: y), size: size)); x += size.width + spacing; row = max(row, size.height)
        }
        return (frames, y + row)
    }
    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize { let width = proposal.width ?? 320; return CGSize(width: width, height: rows(width, subviews).height) }
    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        for (view, frame) in zip(subviews, rows(bounds.width, subviews).frames) { view.place(at: CGPoint(x: bounds.minX + frame.minX, y: bounds.minY + frame.minY), proposal: ProposedViewSize(frame.size)) }
    }
}

struct Shimmer: View {
    var width: CGFloat? = nil, height: CGFloat = 11
    @State private var on = false
    var body: some View {
        RoundedRectangle(cornerRadius: height / 2).fill(Color.ink.opacity(on ? 0.2 : 0.07)).frame(width: width, height: height)
            .onAppear { withAnimation(.easeInOut(duration: 0.75).repeatForever()) { on = true } }
    }
}

struct Nothing: View {
    var symbol: String, text: String
    var body: some View {
        VStack(spacing: 14) { Image(systemName: symbol).font(.system(size: 30, weight: .light)); Text(text).font(.song(16)).multilineTextAlignment(.center) }
            .foregroundStyle(Color.soft).frame(maxWidth: .infinity).padding(.vertical, 110).padding(.horizontal, 40)
    }
}

enum Haptic {
    static func tap(_ style: UIImpactFeedbackGenerator.FeedbackStyle = .light, _ strength: CGFloat = 1) { UIImpactFeedbackGenerator(style: style).impactOccurred(intensity: strength) }
    static func done() { UINotificationFeedbackGenerator().notificationOccurred(.success) }
}

enum Appearance: String, CaseIterable, Identifiable {
    case system, light, dark
    var id: Self { self }
    var name: String { switch self { case .system: "跟随系统"; case .light: "白天"; case .dark: "黑夜" } }
    var style: UIUserInterfaceStyle { switch self { case .system: .unspecified; case .light: .light; case .dark: .dark } }
    @MainActor static var window: UIWindow? { UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.keyWindow }.first }

    /// The new theme spreads out from the finger, like on the site.
    @MainActor func apply(from point: CGPoint? = nil) {
        guard let window = Self.window, window.overrideUserInterfaceStyle != style else { return }
        guard let point, !UIAccessibility.isReduceMotionEnabled, let old = window.snapshotView(afterScreenUpdates: false) else { window.overrideUserInterfaceStyle = style; return }
        window.addSubview(old)
        window.overrideUserInterfaceStyle = style
        let bounds = window.bounds
        let ring: (CGFloat) -> CGPath = { radius in
            let path = CGMutablePath(); path.addRect(bounds); path.addEllipse(in: CGRect(x: point.x - radius, y: point.y - radius, width: radius * 2, height: radius * 2)); return path
        }
        let mask = CAShapeLayer(); mask.fillRule = .evenOdd; mask.path = ring(1); old.layer.mask = mask
        let far = hypot(max(point.x, bounds.width - point.x), max(point.y, bounds.height - point.y))
        CATransaction.begin()
        CATransaction.setCompletionBlock { old.removeFromSuperview() }
        let grow = CABasicAnimation(keyPath: "path"); grow.fromValue = ring(1); grow.toValue = ring(far); grow.duration = 0.62
        grow.timingFunction = CAMediaTimingFunction(controlPoints: 0.65, 0, 0.35, 1); grow.fillMode = .forwards; grow.isRemovedOnCompletion = false
        mask.add(grow, forKey: nil)
        CATransaction.commit()
    }
}

/// Floating cards tell the article where they are, so a touch on a card never reaches the words underneath.
enum Shield { @MainActor static var frames: [String: CGRect] = [:] }
extension View {
    func shield(_ name: String) -> some View {
        onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { Shield.frames[name] = $0 }.onDisappear { Shield.frames[name] = nil }
    }
}

/// Knows how many fingers are down and where the last one landed, without getting in the way of any gesture.
final class TouchSpy: UIGestureRecognizer, UIGestureRecognizerDelegate {
    @MainActor static var isTouching = false
    @MainActor static var last = CGPoint.zero
    @MainActor static var lastActivity = Date.now
    @MainActor static func install(on given: UIWindow? = nil) {
        guard let window = given ?? Appearance.window, !(window.gestureRecognizers ?? []).contains(where: { $0 is TouchSpy }) else { return }
        let spy = TouchSpy(target: nil, action: nil); spy.cancelsTouchesInView = false; spy.delaysTouchesEnded = false; spy.delegate = spy
        window.addGestureRecognizer(spy)
    }
    override func canPrevent(_ other: UIGestureRecognizer) -> Bool { false }
    override func canBePrevented(by other: UIGestureRecognizer) -> Bool { false }
    private func note(_ event: UIEvent) {
        let live = (event.allTouches ?? []).filter { $0.phase != .ended && $0.phase != .cancelled }
        Self.isTouching = !live.isEmpty; Self.lastActivity = .now
        if !Self.isTouching { state = .failed }
    }
    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent) { if let touch = touches.first { Self.last = touch.location(in: nil) }; note(event) }
    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent) { note(event) }
    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent) { note(event) }
    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent) { note(event) }
    func gestureRecognizer(_ a: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith b: UIGestureRecognizer) -> Bool { true }
}
