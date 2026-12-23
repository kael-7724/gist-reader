import SwiftUI
import UIKit

struct CardSession: Identifiable {
    let id = UUID()
    var pool: [Word], wall: [Word], frames: [Int: CGRect], phrases: Bool
}

@Observable final class CardScore {
    var passed = 0
    var total = 0
    var playing = false
    var finished = false
    var hint: String? = "点牌翻开"
}

/// The flashcard table, laid over the whole screen.
struct CardTableScreen: View {
    @Environment(Store.self) private var store
    let session: CardSession
    var onClose: () -> Void
    @State private var score = CardScore()
    @State private var link = TableLink()
    @State private var fading = false

    var body: some View {
        ZStack {
            Color.paper.ignoresSafeArea()
            CardTable(session: session, score: score, link: link, onReview: { store.review($0, $1) }, onClosed: { withAnimation(.easeOut(duration: 0.25)) { fading = true } completion: { onClose() } }).ignoresSafeArea()
            VStack {
                HStack {
                    Button { link.table?.collect() } label: { Image(systemName: "xmark").font(.system(size: 16, weight: .semibold)).frame(width: 44, height: 44) }.glass(Circle(), interactive: true).accessibilityLabel("收起")
                    Spacer()
                    HStack(alignment: .firstTextBaseline, spacing: 4) { Text("\(score.passed)").font(.serif(27, 600)).contentTransition(.numericText(value: Double(score.passed))); Text("/ \(score.total)").font(.serif(17, 400)).foregroundStyle(Color.soft) }
                        .padding(.horizontal, 6).accessibilityElement(children: .ignore).accessibilityLabel("已过关 \(score.passed)，共 \(score.total)").accessibilityIdentifier("score")
                }.padding(.horizontal, 18)
                Spacer()
                if let hint = score.hint, score.playing { Text(hint).font(.system(size: 13)).foregroundStyle(Color.soft).padding(.bottom, 18).transition(.opacity) }
            }.foregroundStyle(Color.ink).opacity(score.playing || score.finished ? 1 : 0).animation(.easeOut(duration: 0.35), value: score.playing)
            if score.finished {
                VStack(spacing: 26) {
                    Text("全部过关").font(Font(Face.headline(42)))
                    HStack(spacing: 10) {
                        Button { link.table?.dealAgain() } label: { Text(session.pool.count > score.total ? "下一组" : "再来一次").frame(width: 100) }.buttonStyle(SolidButton()).frame(width: 130)
                        Button { link.table?.collect() } label: { Text("收起").font(.system(size: 16, weight: .semibold)).frame(width: 110, height: 50).overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(Color.line)) }.buttonStyle(PressStyle())
                    }
                }.foregroundStyle(Color.ink).transition(.opacity.combined(with: .scale(scale: 0.94)))
            }
        }
        .opacity(fading ? 0 : 1).animation(.spring(duration: 0.5), value: score.finished)
    }
}
final class TableLink { weak var table: CardTableView? }

private struct CardTable: UIViewRepresentable {
    let session: CardSession, score: CardScore, link: TableLink
    var onReview: (Int, Memory.Grade) -> Void, onClosed: () -> Void
    func makeUIView(context: Context) -> CardTableView { let view = CardTableView(session: session, score: score); view.onReview = onReview; view.onClosed = onClosed; link.table = view; return view }
    func updateUIView(_ view: CardTableView, context: Context) {}
}

private let cardSize = CGSize(width: 280, height: 180), cardRadius: CGFloat = 22
private func mix(_ a: CGFloat, _ b: CGFloat, _ t: CGFloat) -> CGFloat { a + (b - a) * t }

private struct Pose {
    var x: CGFloat, y: CGFloat, r: CGFloat = 0, s: CGFloat, h: CGFloat, radius: CGFloat, alpha: CGFloat = 1
    static func table(_ x: CGFloat, _ y: CGFloat, _ r: CGFloat, _ s: CGFloat, alpha: CGFloat = 1) -> Pose { Pose(x: x, y: y, r: r, s: s, h: cardSize.height * s, radius: cardRadius * s, alpha: alpha) }
    static func wall(_ f: CGRect) -> Pose { let s = f.width / cardSize.width; return Pose(x: f.midX, y: f.midY, s: s, h: f.height, radius: 15) }
    func mixed(_ b: Pose, _ t: CGFloat) -> Pose { Pose(x: mix(x, b.x, t), y: mix(y, b.y, t), r: mix(r, b.r, t), s: mix(s, b.s, t), h: mix(h, b.h, t), radius: mix(radius, b.radius, t), alpha: mix(alpha, b.alpha, t)) }
}

/// One card: a blank back, an English face, and the tile it was in the word book.
private final class Token: UIView {
    enum Side { case wall, back, front }
    let word: Word
    private let back = UIView(), front = UIView(), wall = UIView(), english = UILabel(), chinese = UILabel()
    private(set) var side = Side.back
    var pose = Pose.table(0, 0, 0, 0.4) { didSet { place() } }
    var home = Pose.table(0, 0, 0, 0.4)
    var speed = CGVector.zero, spin: CGFloat = 0
    var gone = false, frozen = false
    private var showsChinese: CGFloat = 0

    init(_ word: Word) {
        self.word = word
        super.init(frame: CGRect(origin: .zero, size: cardSize))
        isUserInteractionEnabled = false; isAccessibilityElement = true; accessibilityTraits = .button; accessibilityLabel = "牌"; accessibilityIdentifier = "card"
        for face in [back, front] { face.backgroundColor = Ink.card; face.layer.cornerCurve = .continuous; face.layer.shadowColor = UIColor.black.cgColor; face.layer.shadowOpacity = 0.32; face.layer.shadowRadius = 9; face.layer.shadowOffset = CGSize(width: 0, height: 4); addSubview(face) }
        wall.backgroundColor = Ink.tile; wall.layer.cornerRadius = 15; wall.layer.cornerCurve = .continuous; wall.clipsToBounds = true; addSubview(wall)
        let length = word.text.count
        english.font = Face.serif(length > 24 ? 24 : length > 13 ? 29 : 36, weight: 700); english.textColor = Ink.cardInk; english.text = word.text
        chinese.font = Face.song(18); chinese.textColor = Ink.cardSoft; chinese.text = word.translation; chinese.alpha = 0
        for label in [english, chinese] { label.numberOfLines = 3; label.textAlignment = .center; label.adjustsFontSizeToFitWidth = true; label.minimumScaleFactor = 0.6; label.contentScaleFactor = UIScreen.main.scale * 1.35; front.addSubview(label) }
        show(.back, angle: 0); place()
    }
    required init?(coder: NSCoder) { fatalError() }

    /// Copies the look of the word-book tile, so the wall seems to turn over by itself.
    func dress(as frame: CGRect) {
        wall.bounds = CGRect(origin: .zero, size: frame.size); wall.center = CGPoint(x: bounds.midX, y: bounds.midY)
        let name = UILabel(), meaning = UILabel()
        name.font = Face.serif(18, weight: 600); name.textColor = Ink.text; name.text = word.text; name.numberOfLines = 2; name.adjustsFontSizeToFitWidth = true; name.minimumScaleFactor = 0.8
        meaning.font = Face.song(13); meaning.textColor = Ink.soft; meaning.text = word.translation
        let width = frame.width - 26, size = name.sizeThatFits(CGSize(width: width, height: 60)), other = meaning.sizeThatFits(CGSize(width: width, height: 30)), top = (frame.height - size.height - other.height - 2) / 2
        name.frame = CGRect(x: 13, y: top, width: width, height: size.height); meaning.frame = CGRect(x: 13, y: top + size.height + 2, width: width, height: other.height)
        wall.subviews.forEach { $0.removeFromSuperview() }; wall.addSubview(name); wall.addSubview(meaning)
    }

    private func place() {
        center = CGPoint(x: pose.x, y: pose.y); alpha = pose.alpha
        transform = CGAffineTransform(rotationAngle: pose.r * .pi / 180).scaledBy(x: pose.s, y: pose.s)
        let height = pose.h / pose.s, box = CGRect(x: 0, y: (cardSize.height - height) / 2, width: cardSize.width, height: height)
        for face in [back, front] where face.bounds.size != box.size || face.layer.cornerRadius != pose.radius / pose.s {
            face.layer.borderWidth = 0.8 / pose.s; face.layer.borderColor = Ink.cardEdge.resolvedColor(with: traitCollection).cgColor
            face.bounds = CGRect(origin: .zero, size: box.size); face.center = CGPoint(x: box.midX, y: box.midY); face.layer.cornerRadius = pose.radius / pose.s
            face.layer.shadowPath = UIBezierPath(roundedRect: face.bounds, cornerRadius: pose.radius / pose.s).cgPath
        }
    }

    /// `angle` runs from -90° (edge on, coming in) through 0 (facing you) to 90° (edge on, leaving).
    func show(_ side: Side, angle: CGFloat) {
        self.side = side
        back.isHidden = side != .back; front.isHidden = side != .front; wall.isHidden = side != .wall
        var turn = CATransform3DIdentity; turn.m34 = -1 / 720; turn = CATransform3DRotate(turn, angle * .pi / 180, 0, 1, 0)
        if side == .wall { turn = CATransform3DScale(turn, 1 / pose.s, 1 / pose.s, 1); wall.layer.transform = turn } else { (side == .back ? back : front).layer.transform = turn }
    }

    func reveal(_ amount: CGFloat) {
        showsChinese = amount
        let width = cardSize.width - 44, a = min(120, english.sizeThatFits(CGSize(width: width, height: 120)).height), b = min(66, chinese.sizeThatFits(CGSize(width: width, height: 66)).height)
        let shift = (b + 12) / 2 * amount, middle = front.bounds.midY
        english.frame = CGRect(x: 22, y: middle - a / 2 - shift, width: width, height: a)
        chinese.frame = CGRect(x: 22, y: middle - a / 2 - shift + a + 12 + (1 - amount) * 8, width: width, height: b); chinese.alpha = amount
    }
    func touches(_ point: CGPoint) -> Bool {
        let p = CGPoint(x: point.x - pose.x, y: point.y - pose.y), a = -pose.r * .pi / 180
        let q = CGPoint(x: p.x * cos(a) - p.y * sin(a), y: p.x * sin(a) + p.y * cos(a))
        return abs(q.x) <= cardSize.width * pose.s / 2 + 4 && abs(q.y) <= pose.h / 2 + 4
    }
    override func accessibilityActivate() -> Bool { (superview as? CardTableView)?.tap(self); return true }
}

final class CardTableView: UIView {
    var onReview: (Int, Memory.Grade) -> Void = { _, _ in }
    var onClosed: () -> Void = {}
    private enum Phase { case waiting, flying, playing, closing }
    private let session: CardSession, score: CardScore
    private var phase = Phase.waiting
    private var tokens: [Token] = [], extras: [Token] = []
    private var reviewed = Set<Int>()
    private var lifted: Token?, liftedChinese = false, busy = false
    private let veil = UIView()
    private var rings: [CAShapeLayer] = []
    private var top: CGFloat = 0
    private var still: Bool { UIAccessibility.isReduceMotionEnabled }

    init(session: CardSession, score: CardScore) {
        self.session = session; self.score = score
        super.init(frame: .zero)
        backgroundColor = .clear; isMultipleTouchEnabled = false; clipsToBounds = true
        veil.backgroundColor = Ink.paper.withAlphaComponent(0.8); veil.alpha = 0; veil.isUserInteractionEnabled = false; addSubview(veil); veil.layer.zPosition = 9000
        for _ in 0..<3 { let ring = CAShapeLayer(); ring.fillColor = nil; ring.lineWidth = 1; ring.opacity = 0; layer.addSublayer(ring); rings.append(ring) }
    }
    required init?(coder: NSCoder) { fatalError() }

    // MARK: Clock

    private struct Job { var delay: Double, length: Double, ease: (CGFloat) -> CGFloat, step: (CGFloat) -> Void, done: () -> Void }
    private var jobs: [Int: Job] = [:], nextJob = 0, clock: CADisplayLink?, now = 0.0
    private static let linear: (CGFloat) -> CGFloat = { $0 }, easeOut: (CGFloat) -> CGFloat = { 1 - pow(1 - $0, 3) }, easeIn: (CGFloat) -> CGFloat = { $0 * $0 }, both: (CGFloat) -> CGFloat = { $0 < 0.5 ? 4 * $0 * $0 * $0 : 1 - pow(-2 * $0 + 2, 3) / 2 }, glide: (CGFloat) -> CGFloat = { 1 - pow(1 - $0, 4) }

    private func tween(_ length: Double, delay: Double = 0, _ step: @escaping (CGFloat) -> Void, done: @escaping () -> Void = {}) { tween(length, delay: delay, Self.easeOut, step, done: done) }
    private func tween(_ length: Double, delay: Double = 0, _ ease: @escaping (CGFloat) -> CGFloat, _ step: @escaping (CGFloat) -> Void, done: @escaping () -> Void = {}) {
        jobs[nextJob] = Job(delay: now + (still ? 0 : delay), length: still ? 0.001 : length, ease: ease, step: step, done: done); nextJob += 1
    }
    @objc private func tick(_ link: CADisplayLink) {
        let dt = min(0.034, max(0.001, link.targetTimestamp - link.timestamp)); now += dt
        for (id, job) in jobs.sorted(by: { $0.key < $1.key }) where now >= job.delay && jobs[id] != nil {
            let t = min(1, (now - job.delay) / job.length)
            job.step(job.ease(CGFloat(t)))
            if t >= 1 { jobs[id] = nil; job.done() }
        }
        if phase == .playing { breeze(CGFloat(dt)) }
    }
    override func didMoveToWindow() {
        super.didMoveToWindow()
        clock?.invalidate(); clock = nil
        guard window != nil else { return }
        let link = CADisplayLink(target: self, selector: #selector(tick)); link.preferredFrameRateRange = CAFrameRateRange(minimum: 60, maximum: 120, preferred: 120); link.add(to: .main, forMode: .common); clock = link
    }
    override func layoutSubviews() {
        super.layoutSubviews()
        veil.frame = bounds
        if phase == .waiting, bounds.width > 50, window != nil { top = max(safeAreaInsets.top, window?.safeAreaInsets.top ?? 0) + 58; open() }
    }

    // MARK: 1. The word wall turns over in a diagonal wave

    private func pick() -> [Word] { Memory.deck(session.pool, skip: { reviewed.contains($0.id) }, recall: { $0.recall }) }
    private func visible(_ id: Int) -> CGRect? {
        guard let frame = session.frames[id] else { return nil }
        let local = convert(frame, from: nil)
        return local.maxY > 50 && local.minY < bounds.height - 40 && local.width > 30 ? local : nil
    }
    private func seat(_ deck: [Word]) {
        tokens.forEach { $0.removeFromSuperview() }
        tokens = deck.map(Token.init); tokens.enumerated().forEach { i, token in token.layer.zPosition = CGFloat(i + 1); token.reveal(0); addSubview(token) }
        accessibilityElements = tokens
        score.total = deck.count; score.passed = 0; score.finished = false
    }

    private func open() {
        phase = .flying
        let deck = pick(); seat(deck)
        let chosen = Set(deck.map(\.id))
        extras = session.wall.filter { !chosen.contains($0.id) }.compactMap { word in
            guard let frame = visible(word.id) else { return nil }
            let token = Token(word); token.dress(as: frame); token.pose = .wall(frame); token.show(.wall, angle: 0); token.isAccessibilityElement = false; insertSubview(token, at: 0); return token
        }
        for token in extras { tween(0.32, { token.alpha = 1 - $0 }) }
        var latest = 0.0
        for token in tokens {
            guard let frame = visible(token.word.id) else { token.pose = .table(.random(in: 0...bounds.width), -240, 0, 0.35, alpha: 0); continue }
            token.dress(as: frame); token.pose = .wall(frame); token.show(.wall, angle: 0)
            let wave = Double(frame.midX / bounds.width) * 0.17 + Double(frame.midY / bounds.height) * 0.34
            latest = max(latest, wave + 0.53)
            tween(0.21, delay: wave, Self.easeIn, { token.show(.wall, angle: $0 * 90) }, done: { [weak self] in
                Haptic.tap(.light, 0.45)
                self?.tween(0.32, { token.show(.back, angle: -90 + $0 * 90) })
            })
        }
        tween(latest + 0.12, Self.linear, { _ in }, done: { [weak self] in self?.scatter() })
    }

    private func spots(_ count: Int) -> [Pose] {
        let s: CGFloat = bounds.width < 640 ? 0.315 : 0.44, w = cardSize.width * s, h = cardSize.height * s, bottom = safeAreaInsets.bottom + 40
        let area = CGSize(width: max(w, bounds.width - 24 - w), height: max(h, bounds.height - top - bottom - h))
        let columns = max(1, Int((CGFloat(count) * area.width / area.height).squareRoot().rounded(.up))), rows = max(1, Int((Double(count) / Double(columns)).rounded(.up)))
        return Array(0..<(columns * rows)).shuffled().prefix(count).map { cell in
            let cw = area.width / CGFloat(columns), ch = area.height / CGFloat(rows)
            return .table(12 + w / 2 + (CGFloat(cell % columns) + 0.5 + .random(in: -0.4...0.4)) * cw, top + h / 2 + (CGFloat(cell / columns) + 0.5 + .random(in: -0.4...0.4)) * ch, .random(in: -24...24), s)
        }
    }

    // MARK: 2. Two gusts carry the cards past each other and drop them all over the table

    private func scatter() {
        let places = spots(tokens.count)
        guard !places.isEmpty else { onClosed(); return }
        let s = places[0].s, angle = CGFloat.random(in: 0.25...(.pi - 0.25)), along = CGVector(dx: cos(angle), dy: sin(angle)), across = CGVector(dx: -along.dy, dy: along.dx)
        let middle = CGPoint(x: bounds.midX, y: (top + bounds.height) / 2), span = hypot(bounds.width, bounds.height)
        let a: (CGFloat, CGFloat) -> CGFloat = { ($0 - middle.x) * along.dx + ($1 - middle.y) * along.dy }, c: (CGFloat, CGFloat) -> CGFloat = { ($0 - middle.x) * across.dx + ($1 - middle.y) * across.dy }
        let reach = [(0, top), (bounds.width, top), (0, bounds.height), (bounds.width, bounds.height)].map { abs(a($0.0, $0.1)) }.max()! + 40
        for token in tokens where token.alpha == 0 { // Cards that were off screen ride in on either wind.
            let side = (Bool.random() ? 1 : -1) * (reach + .random(in: 40...180)), off = CGFloat.random(in: -0.35...0.35) * span
            token.pose = .table(middle.x + along.dx * side + across.dx * off, middle.y + along.dy * side + across.dy * off, .random(in: -20...20), s)
        }
        // Band by band across the wind, cards from one side are matched with places on the other.
        let bands = max(1, Int((Double(tokens.count) / 2).squareRoot().rounded()))
        let cards = tokens.sorted { c($0.pose.x, $0.pose.y) < c($1.pose.x, $1.pose.y) }, seats = places.sorted { c($0.x, $0.y) < c($1.x, $1.y) }
        for band in 0..<bands {
            let range = (band * cards.count / bands)..<((band + 1) * cards.count / bands)
            for (token, place) in zip(cards[range].sorted { a($0.pose.x, $0.pose.y) < a($1.pose.x, $1.pose.y) }, seats[range].sorted { a($0.x, $0.y) > a($1.x, $1.y) }) { token.home = place }
        }
        Haptic.tap(.soft, 1)
        var last = 0.0
        for token in tokens {
            token.layer.zPosition = CGFloat(Int.random(in: 1...max(2, tokens.count)))
            let from = token.pose, kick = (Bool.random() ? 1 : -1) * CGFloat.random(in: 0.04...0.11) * span, hit = Double(max(0, reach - abs(a(from.x, from.y))) / 1150) + .random(in: 0...0.09)
            let rate = CGFloat.random(in: 3.6...4.6), wobble = (size: CGFloat.random(in: 3...8), speed: CGFloat.random(in: 2.2...3.4), start: CGFloat.random(in: 0...6.28))
            var home = token.home; home.r = max(-40, min(40, home.r * 0.5 + (kick < 0 ? -1 : 1) * .random(in: 6...24))); token.home = home
            last = max(last, hit + 1.75)
            tween(1.75, delay: hit, Self.linear, { t in
                let u = t * 1.75, f = 1 - (1 + rate * u) * exp(-rate * u), swerve = kick * sin(.pi * f)
                let flutter = wobble.size * sin(u * wobble.speed * 6.28 + wobble.start) * exp(-3.2 * u) * (1 - exp(-10 * u)), k = min(1, u / 0.35), up = 1 + 0.09 * sin(.pi * min(1, u / 0.8))
                var pose = from.mixed(home, k * k * (3 - 2 * k))
                pose.s *= up; pose.h *= up; pose.radius *= up
                pose.x = mix(from.x, home.x, f) + across.dx * (swerve + flutter); pose.y = mix(from.y, home.y, f) + across.dy * (swerve + flutter); pose.r = mix(from.r, home.r, f) + flutter * 0.3
                token.pose = pose
            }, done: { token.pose = home })
        }
        tween(last + 0.05, Self.linear, { _ in }, done: { [weak self] in self?.play() })
    }
    private func play() { phase = .playing; busy = false; score.playing = true; score.hint = "点牌翻开" }

    // MARK: 3. Turning, putting back, collecting

    private var middle: Pose { let s = min(1.24, (bounds.width - 40) / cardSize.width, (bounds.height - 260) / cardSize.height); return .table(bounds.midX, bounds.midY - 10, 0, s) }
    private var pile: Pose { .table(bounds.width - 48, top - 34, -12, 0.06, alpha: 0) }
    private func flip(_ token: Token, to side: Token.Side, delay: Double = 0) {
        let from = token.side
        tween(0.17, delay: delay, Self.easeIn, { token.show(from, angle: $0 * 90) }, done: { [weak self] in self?.tween(0.3, { token.show(side, angle: -90 + $0 * 90) }) })
    }
    private func move(_ token: Token, to pose: Pose, _ length: Double, _ ease: @escaping (CGFloat) -> CGFloat = CardTableView.glide, done: @escaping () -> Void = {}) { let from = token.pose; tween(length, ease, { token.pose = from.mixed(pose, $0) }, done: done) }

    fileprivate func tap(_ token: Token) {
        guard phase == .playing, !busy, !token.gone else { return }
        if lifted == nil {
            busy = true; lifted = token; liftedChinese = false; token.frozen = true; token.layer.zPosition = 9001; token.reveal(0)
            Haptic.tap(.medium, 0.8); score.hint = "再点看中文"; accessibilityElements = [token]
            tween(0.35, { [veil] in veil.alpha = $0 }); move(token, to: middle, 0.56); flip(token, to: .front, delay: 0.06)
            token.accessibilityLabel = token.word.text
            tween(0.5, Self.linear, { _ in }, done: { [weak self] in self?.busy = false })
        } else if lifted === token {
            if !liftedChinese { liftedChinese = true; score.hint = "认识，再点一下　没想起来，点旁边"; Haptic.tap(.soft); token.accessibilityLabel = "\(token.word.text)，\(token.word.translation)"; tween(0.42, Self.glide, { token.reveal($0) }) }
            else { pass(token) }
        }
    }
    private func pass(_ token: Token) {
        busy = true; lifted = nil; token.gone = true; reviewed.insert(token.word.id); onReview(token.word.id, .good); Haptic.done(); score.hint = nil
        tween(0.3, { [veil] in veil.alpha = 1 - $0 })
        var up = middle; up.s *= 1.05; up.h *= 1.05
        move(token, to: up, 0.14) { [weak self] in
            guard let self else { return }
            move(token, to: pile, 0.42, { $0 * $0 * $0 }) { [weak self] in
                guard let self else { return }
                token.isHidden = true; busy = false
                withAnimation(.spring(duration: 0.4, bounce: 0.4)) { self.score.passed += 1 }
                accessibilityElements = tokens.filter { !$0.gone }
                if tokens.allSatisfy(\.gone) { score.playing = false; score.finished = true }
            }
        }
    }
    private func putBack() {
        guard let token = lifted, !busy else { return }
        busy = true; lifted = nil; score.hint = nil
        if liftedChinese { onReview(token.word.id, .again); Haptic.tap(.rigid, 0.7) } else { Haptic.tap(.light) }
        tween(0.3, { [veil] in veil.alpha = 1 - $0 }); flip(token, to: .back)
        token.accessibilityLabel = "牌"; accessibilityElements = tokens.filter { !$0.gone }
        move(token, to: token.home, 0.54, done: { [weak self] in self?.busy = false; token.frozen = false; token.layer.zPosition = self?.nextLevel() ?? 100 })
    }
    private var level: CGFloat = 100
    private func nextLevel() -> CGFloat { level = min(8000, level + 1); return level }

    func dealAgain() {
        guard score.finished, phase == .playing else { return }
        phase = .flying; seat(pick())
        let places = spots(tokens.count)
        for (i, token) in tokens.enumerated() {
            token.pose = pile; token.home = places[i]
            let from = pile
            tween(0.56, delay: Double(i) * 0.016, { token.pose = from.mixed(places[i], $0) })
        }
        Haptic.tap(.soft)
        tween(0.62 + Double(tokens.count) * 0.016, Self.linear, { _ in }, done: { [weak self] in self?.play() })
    }

    /// The cards fly back into the wall and turn face up again.
    func collect() {
        guard phase == .playing, !busy else { return }
        phase = .closing; score.playing = false; score.finished = false; wind = nil
        jobs.removeAll(); tween(0.25, { [veil] in veil.alpha *= 1 - $0 }); lifted = nil; Haptic.tap(.soft)
        var last = 0.0
        for token in tokens {
            token.isHidden = false
            let from = token.gone ? pile : token.pose, frame = visible(token.word.id)
            token.pose = from
            if token.side == .front { flip(token, to: .back) }
            let to = frame.map(Pose.wall) ?? .table(.random(in: 0...bounds.width), bounds.height + 180, .random(in: -20...20), 0.3, alpha: 0)
            let delay = frame.map { Double(1 - $0.midY / bounds.height) * 0.3 } ?? 0, length = Double.random(in: 0.54...0.66)
            last = max(last, delay + length + 0.5)
            tween(length, delay: delay, Self.both, { token.pose = from.mixed(to, $0) }, done: { [weak self] in if frame != nil { self?.flip(token, to: .wall) } })
        }
        for token in extras { tween(0.45, delay: 0.25, { token.alpha = $0 }) }
        tween(last, Self.linear, { _ in }, done: { [weak self] in self?.onClosed() })
    }

    // MARK: 4. Fingers: tap a card, drag a card, or hold the bare table to blow

    private var wind: (point: CGPoint, puff: CGFloat, since: Double)?
    private var held: (token: Token, start: CGPoint, from: Pose, moved: Bool)?
    private var gust = 0.0

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let point = touches.first?.location(in: self), phase == .playing, !busy else { return }
        if let token = lifted { if token.touches(point) { tap(token) } else { putBack() }; return }
        if let token = tokens.filter({ !$0.gone && !$0.frozen && $0.touches(point) }).max(by: { $0.layer.zPosition < $1.layer.zPosition }) { held = (token, point, token.pose, false); token.speed = .zero; token.spin = 0 }
        else { wind = (point, 13_000, now); score.hint = nil; Haptic.tap(.soft, 0.9) }
    }
    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let point = touches.first?.location(in: self) else { return }
        if wind != nil { wind?.point = point; return }
        guard var grip = held else { return }
        let dx = point.x - grip.start.x, dy = point.y - grip.start.y
        if !grip.moved { guard hypot(dx, dy) > 7 else { return }; grip.moved = true; grip.token.frozen = true; grip.token.layer.zPosition = nextLevel(); Haptic.tap(.light, 0.6); held = grip }
        var pose = grip.from; pose.x += dx; pose.y += dy; pose.r *= 0.5; pose.s *= 1.09; pose.h *= 1.09; pose.radius *= 1.09
        grip.token.pose = pose
    }
    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) { release(true) }
    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) { release(false) }
    private func release(_ finished: Bool) {
        wind = nil
        guard let grip = held else { return }
        held = nil
        if !grip.moved { if finished { tap(grip.token) }; return }
        var rest = grip.token.pose; rest.s = grip.from.s; rest.h = grip.from.h; rest.radius = grip.from.radius; rest.r += .random(in: -6...6)
        (rest.x, rest.y) = inside(rest.x, rest.y, rest.s); grip.token.home = rest
        let from = grip.token.pose
        tween(0.34, { t in let spring = 1 - pow(1 - t, 3) * cos(t * 4); grip.token.pose = from.mixed(rest, spring) }, done: { grip.token.pose = rest; grip.token.frozen = false })
    }
    private func inside(_ x: CGFloat, _ y: CGFloat, _ s: CGFloat) -> (CGFloat, CGFloat) { let half = cardSize.width * s / 2; return (max(half, min(bounds.width - half, x)), max(top + 10, min(bounds.height - safeAreaInsets.bottom - 34, y))) }

    /// Holding the bare table blows outward from the finger; cards slide, spin and settle by friction.
    private func breeze(_ dt: CGFloat) {
        let radius: CGFloat = bounds.width < 640 ? 175 : 260
        if wind != nil, now - gust > 0.085 { gust = now; Haptic.tap(.soft, 0.28 + 0.12 * CGFloat(sin(now * 5))) }
        for token in tokens where !token.gone && !token.frozen && held?.token !== token {
            var v = token.speed
            if let wind {
                let dx = token.pose.x - wind.point.x, dy = token.pose.y - wind.point.y, d = max(1, hypot(dx, dy))
                if d < radius {
                    let fall = pow(1 - d / radius, 2), force = (5000 + wind.puff) * fall, swirl = (CGFloat(token.word.id % 7) / 7 - 0.5) * 0.9
                    v.dx += (dx / d - dy / d * swirl) * force * dt; v.dy += (dy / d + dx / d * swirl) * force * dt
                }
            }
            guard hypot(v.dx, v.dy) > 3 || abs(token.spin) > 3 else { token.speed = .zero; token.spin = 0; continue }
            let drag = exp(-3.4 * dt); v.dx *= drag; v.dy *= drag
            token.spin += ((v.dx * 0.55 - v.dy * 0.35) * 0.3 - token.spin * 3) * dt
            var pose = token.home; pose.x += v.dx * dt; pose.y += v.dy * dt; pose.r += token.spin * dt
            let kept = inside(pose.x, pose.y, pose.s)
            if kept.0 != pose.x { v.dx *= -0.45; pose.x = kept.0 }; if kept.1 != pose.y { v.dy *= -0.45; pose.y = kept.1 }
            token.speed = v; token.home = pose
            let up = 1 + min(0.1, hypot(v.dx, v.dy) / 8000); pose.s *= up; pose.h *= up; pose.radius *= up; token.pose = pose
        }
        if wind != nil { wind!.puff = max(0, wind!.puff - 90_000 * dt) }
        CATransaction.begin(); CATransaction.setDisableActions(true)
        for (i, ring) in rings.enumerated() {
            guard let wind else { ring.opacity = max(0, ring.opacity - Float(dt) * 2); continue }
            let p = ((now - wind.since) * 0.95 + Double(i) / 3).truncatingRemainder(dividingBy: 1), size = 28 + CGFloat(p) * (radius - 28)
            ring.path = UIBezierPath(ovalIn: CGRect(x: wind.point.x - size, y: wind.point.y - size, width: size * 2, height: size * 2)).cgPath
            ring.strokeColor = Ink.soft.resolvedColor(with: traitCollection).cgColor; ring.opacity = now - wind.since > Double(i) * 0.3 ? Float(pow(1 - p, 1.6) * 0.6) : 0
        }
        CATransaction.commit()
    }
}
