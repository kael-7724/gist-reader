import SwiftUI
import UIKit

struct ReadingStyle: Equatable, Codable {
    var size: Double = 20, lineHeight: Double = 1.75, spacing: Double = 0
    var face = ReadingFace.newsreader
}

/// Everything that changes how the article looks. The text is rebuilt only when this changes.
struct ArticlePage: Equatable {
    enum Translation: Equatable { case waiting, ready(String), failed(String) }
    var id: Int
    var paragraphs: [String]
    var style: ReadingStyle
    var saved: Set<String>
    var phrases: [String]
    var sentences: [String]
    var marksExam: Bool
    var translations: [Translation]?
}

extension NSAttributedString.Key {
    static let savedMark = Self("gist.saved"), examMark = Self("gist.exam"), sentenceMark = Self("gist.sentence"), chinese = Self("gist.chinese"), paragraph = Self("gist.paragraph")
}

/// Draws the site's marks under the text: a soft tint for saved words, dots under exam words, a line under saved sentences.
private final class MarkLayout: NSLayoutManager {
    var unit: CGFloat = 20

    override func drawBackground(forGlyphRange glyphs: NSRange, at origin: CGPoint) {
        super.drawBackground(forGlyphRange: glyphs, at: origin)
        guard let storage = textStorage, let context = UIGraphicsGetCurrentContext() else { return }
        let characters = characterRange(forGlyphRange: glyphs, actualGlyphRange: nil)
        let each: (NSAttributedString.Key, (CGRect, CGFloat) -> Void) -> Void = { key, draw in
            storage.enumerateAttribute(key, in: characters) { value, range, _ in
                guard value != nil else { return }
                self.lines(of: range).forEach { draw($0.rect.offsetBy(dx: origin.x, dy: origin.y), $0.baseline + origin.y) }
            }
        }
        each(.savedMark) { rect, _ in
            Ink.text.withAlphaComponent(0.11).setFill()
            UIBezierPath(roundedRect: rect.insetBy(dx: -self.unit * 0.08, dy: 0), cornerRadius: self.unit * 0.2).fill()
        }
        let stroke: (CGRect, CGFloat, CGFloat, [CGFloat]) -> Void = { rect, y, alpha, dash in
            context.saveGState()
            context.setStrokeColor(Ink.text.withAlphaComponent(alpha).cgColor); context.setLineWidth(1.5)
            if !dash.isEmpty { context.setLineCap(.round); context.setLineDash(phase: 0, lengths: dash) }
            context.move(to: CGPoint(x: rect.minX + 0.75, y: y)); context.addLine(to: CGPoint(x: rect.maxX - 0.75, y: y)); context.strokePath()
            context.restoreGState()
        }
        each(.sentenceMark) { rect, baseline in stroke(rect, baseline + self.unit * 0.24, 0.35, []) }
        each(.examMark) { rect, baseline in stroke(rect, baseline + self.unit * 0.24, 0.45, [0.01, 3.4]) }
        // A rule beside each Chinese paragraph.
        storage.enumerateAttribute(.chinese, in: characters) { value, range, _ in
            guard value != nil else { return }
            let box = self.boundingRect(forGlyphRange: self.glyphRange(forCharacterRange: range, actualCharacterRange: nil), in: self.textContainers[0]).offsetBy(dx: origin.x, dy: origin.y)
            Ink.line.setFill(); UIRectFill(CGRect(x: origin.x, y: box.minY + 2, width: 2, height: max(0, box.height - 8)))
        }
    }

    /// The tight box around the letters of `range`, one per line.
    func lines(of range: NSRange) -> [(rect: CGRect, baseline: CGFloat)] {
        let glyphs = glyphRange(forCharacterRange: range, actualCharacterRange: nil)
        var result: [(CGRect, CGFloat)] = []
        guard glyphs.length > 0 else { return result }
        enumerateLineFragments(forGlyphRange: glyphs) { fragment, _, container, line, _ in
            let part = NSIntersectionRange(line, glyphs)
            guard part.length > 0 else { return }
            let box = self.boundingRect(forGlyphRange: part, in: container), baseline = fragment.minY + self.location(forGlyphAt: part.location).y
            guard box.width > 0.5 else { return }
            let top = max(0, baseline - self.unit * 0.86) // The first line has no room above it.
            result.append((CGRect(x: box.minX, y: top, width: box.width, height: baseline + self.unit * 0.3 - top), baseline))
        }
        return result
    }
}

private final class TapRule: NSObject, UIGestureRecognizerDelegate {
    func gestureRecognizer(_ a: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith b: UIGestureRecognizer) -> Bool { true }
}

final class ArticleUIView: UITextView, UITextViewDelegate {
    struct Pick: Equatable { var text: String, kind: SelectionKind, context: String, range: NSRange }
    var onPick: (Pick) -> Void = { _ in }
    var onIdleTap: () -> Void = {}
    var onRetry: (Int) -> Void = { _ in }
    var onScroll: (CGFloat) -> Void = { _ in }
    var startAt: CGFloat = 0

    private let marks = MarkLayout()
    private let store = NSTextStorage()
    private(set) var page: ArticlePage?
    private let capital = UILabel()
    private let tapRule = TapRule()
    private let tap = UITapGestureRecognizer()
    private var highlight = CALayer()
    private var pending: DispatchWorkItem?
    private var settled = NSRange(location: 0, length: 0)
    private var last = (text: "", at: Date.distantPast)
    private var watching: NSKeyValueObservation?
    private weak var scroller: UIScrollView?
    private var restored = false
    private var measured: (width: CGFloat, height: CGFloat)?

    init() {
        let container = NSTextContainer(size: CGSize(width: 320, height: CGFloat.greatestFiniteMagnitude))
        container.widthTracksTextView = false; container.lineFragmentPadding = 0
        marks.addTextContainer(container); store.addLayoutManager(marks)
        super.init(frame: .zero, textContainer: container)
        isEditable = false; isScrollEnabled = false; backgroundColor = .clear; textContainerInset = .zero; delegate = self
        tintColor = Ink.text; clipsToBounds = false; accessibilityIdentifier = "article"
        capital.isUserInteractionEnabled = false; capital.isAccessibilityElement = false; addSubview(capital)
        layer.insertSublayer(highlight, at: 0)
        tap.addTarget(self, action: #selector(tapped)); tap.delegate = tapRule; addGestureRecognizer(tap)
        setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
    }
    required init?(coder: NSCoder) { fatalError() }

    // MARK: Text

    func show(_ next: ArticlePage) {
        guard next != page else { return }
        let anchor = page?.id == next.id ? topAnchor() : nil
        if page?.style != next.style || page?.translations != next.translations { light(nil) }
        page = next; marks.unit = next.style.size
        store.setAttributedString(compose(next))
        measured = nil
        placeCapital(next)
        if let anchor { DispatchQueue.main.async { [weak self] in self?.keep(anchor) } }
    }

    private func compose(_ page: ArticlePage) -> NSAttributedString {
        let ref = Reference.shared, style = page.style, font = Face.reading(style.face, style.size)
        let result = NSMutableAttributedString()
        for (index, text) in page.paragraphs.enumerated() {
            let heading = ArticleText.isSubheading(text), size = heading ? style.size * 0.9 : style.size
            let layout = NSMutableParagraphStyle()
            layout.lineSpacing = max(0, size * style.lineHeight - font.lineHeight)
            layout.paragraphSpacing = style.size * (page.translations == nil ? 0.95 : 0.35)
            layout.paragraphSpacingBefore = heading && index > 0 ? style.size * 0.7 : 0
            var base: [NSAttributedString.Key: Any] = [.font: heading ? bold(style.face, size) : font, .foregroundColor: Ink.text, .paragraphStyle: layout, .paragraph: index]
            if style.spacing > 0 { base[.kern] = style.spacing }
            let part = NSMutableAttributedString(string: text, attributes: base), whole = text as NSString
            let phrases = ArticleText.matches(of: page.phrases, in: text, wholeWords: true)
            phrases.forEach { part.addAttribute(.savedMark, value: true, range: $0) }
            ArticleText.matches(of: page.sentences, in: text, wholeWords: false).forEach { part.addAttribute(.sentenceMark, value: true, range: $0) }
            for word in ArticleText.words(in: text) {
                let forms = ref.lemmas.candidates(whole.substring(with: word))
                if page.marksExam, forms.contains(where: ref.marks.contains) { part.addAttribute(.examMark, value: word.location, range: word) }
                if forms.contains(where: page.saved.contains), !phrases.contains(where: { NSIntersectionRange($0, word).length > 0 }) { part.addAttribute(.savedMark, value: word.location + 1, range: word) }
            }
            if index == 0, !heading, whole.length > 1 { part.addAttributes([.font: UIFont.systemFont(ofSize: 0.01), .foregroundColor: UIColor.clear, .kern: 0], range: whole.rangeOfComposedCharacterSequence(at: 0)) }
            result.append(part)
            if let translations = page.translations, index < translations.count {
                let zh = NSMutableParagraphStyle(); zh.lineSpacing = style.size * 0.42; zh.paragraphSpacing = style.size * 1.05
                zh.firstLineHeadIndent = style.size * 0.8; zh.headIndent = zh.firstLineHeadIndent
                let (line, ready): (String, Bool) = switch translations[index] { case .waiting: ("正在翻译…", false); case .ready(let text): (text.replacingOccurrences(of: "\n", with: " "), true); case .failed(let why): ("\(why)，点这里重试", false) }
                result.append(NSAttributedString(string: "\n", attributes: base))
                result.append(NSAttributedString(string: line, attributes: [.font: ready ? Face.song(style.size * 0.8) : UIFont.systemFont(ofSize: 13), .foregroundColor: Ink.soft, .paragraphStyle: zh, .chinese: index]))
                if index < page.paragraphs.count - 1 { result.append(NSAttributedString(string: "\n", attributes: [.paragraphStyle: zh, .font: UIFont.systemFont(ofSize: 13)])) }
            } else if index < page.paragraphs.count - 1 { result.append(NSAttributedString(string: "\n", attributes: base)) }
        }
        return result
    }

    private func bold(_ face: ReadingFace, _ size: CGFloat) -> UIFont {
        if face == .newsreader { return Face.serif(size, weight: 700) }
        let font = Face.reading(face, size)
        return font.fontDescriptor.withSymbolicTraits(.traitBold).map { UIFont(descriptor: $0, size: size) } ?? font
    }

    /// A two-line opening capital. The real letter stays in the text, invisible, so the first word can still be selected.
    private func placeCapital(_ page: ArticlePage) {
        guard let first = page.paragraphs.first, let letter = first.first, letter.isLetter, first.count > 1, !ArticleText.isSubheading(first) else { capital.isHidden = true; textContainer.exclusionPaths = []; return }
        let font = Face.reading(page.style.face, page.style.size), step = max(font.lineHeight, page.style.size * page.style.lineHeight)
        let probe = Face.serif(100, weight: 500), size = (step + font.capHeight) / (probe.capHeight / 100), big = Face.serif(size, weight: 500)
        capital.isHidden = false; capital.font = big; capital.text = String(letter); capital.textColor = Ink.text; capital.sizeToFit()
        capital.frame.origin = CGPoint(x: -size * 0.03, y: font.ascender + step - big.ascender)
        textContainer.exclusionPaths = [UIBezierPath(rect: CGRect(x: 0, y: 0, width: capital.bounds.width + page.style.size * 0.22, height: step * 1.6))]
    }

    func height(for width: CGFloat) -> CGFloat {
        if let measured, abs(measured.width - width) < 0.5 { return measured.height }
        textContainer.size = CGSize(width: width, height: .greatestFiniteMagnitude)
        marks.ensureLayout(for: textContainer)
        let height = ceil(marks.usedRect(for: textContainer).height + 4)
        measured = (width, height)
        return height
    }

    // MARK: Picking words

    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool {
        let place = convert(point, to: nil)
        return super.point(inside: point, with: event) && !Shield.frames.values.contains { $0.contains(place) }
    }

    /// Read-only text views turn down taps they do not know; the word tap is ours.
    override func gestureRecognizerShouldBegin(_ gesture: UIGestureRecognizer) -> Bool { gesture === tap || super.gestureRecognizerShouldBegin(gesture) }
    private func trace(_ text: String) {
        #if DEBUG
        if ProcessInfo.processInfo.environment["GIST_BASE_URL"] != nil { accessibilityLabel = text }
        #endif
    }

    @objc private func tapped(_ gesture: UITapGestureRecognizer) {
        unselect()
        let point = gesture.location(in: self)
        guard store.length > 0, let line = row(at: point.y) else { onIdleTap(); return }
        if let paragraph = store.attribute(.chinese, at: line.location, effectiveRange: nil) as? Int {
            if case .failed = page?.translations?[paragraph] { onRetry(paragraph) } else { onIdleTap() }
            return
        }
        // Whole words of the paragraph, so one broken across two lines still counts as one.
        let text = store.string as NSString, area = text.paragraphRange(for: line)
        let words = ArticleText.words(in: text.substring(with: area)).map { NSRange(location: $0.location + area.location, length: $0.length) }.filter { NSIntersectionRange($0, line).length > 0 }
        guard let range = words.first(where: { hit($0, point) }) else { trace("tap \(point) line \(line) \(words.prefix(3).map { marks.lines(of: $0).map(\.rect) })"); onIdleTap(); return }
        Haptic.tap(.soft, 0.7)
        pick(range)
    }

    /// The characters on the line at height `y`, or on the nearest one.
    private func row(at y: CGFloat) -> NSRange? {
        var best: (distance: CGFloat, glyphs: NSRange)?
        marks.enumerateLineFragments(forGlyphRange: NSRange(location: 0, length: marks.numberOfGlyphs)) { rect, _, _, glyphs, stop in
            let distance = max(rect.minY - y, y - rect.maxY, 0)
            if distance < best?.distance ?? 30 { best = (distance, glyphs) }
            if rect.minY > y + 60 { stop.pointee = true }
        }
        return best.map { marks.characterRange(forGlyphRange: $0.glyphs, actualGlyphRange: nil) }
    }
    private func hit(_ range: NSRange, _ point: CGPoint) -> Bool {
        if !capital.isHidden, range.location == 0, capital.frame.contains(point) { return true }
        return marks.lines(of: range).contains { $0.rect.insetBy(dx: -3, dy: -9).contains(point) }
    }

    // A finished selection is looked up once the finger is off the glass and the handles have settled.
    func textViewDidChangeSelection(_ textView: UITextView) {
        pending?.cancel()
        guard selectedRange.length > 0 else { return }
        let job = DispatchWorkItem { [weak self] in self?.settle() }
        pending = job; DispatchQueue.main.asyncAfter(deadline: .now() + 0.5, execute: job)
    }
    private func settle() {
        guard selectedRange.length > 0 else { return }
        let handling = (gestureRecognizers ?? []).contains { $0 !== tap && ($0.state == .began || $0.state == .changed) }
        if TouchSpy.isTouching || handling { textViewDidChangeSelection(self); return }
        // The selection and its handles stay, so it can still be widened; every new range is looked up again.
        let range = whole(selectedRange)
        guard range != settled else { return }
        settled = range
        if range != selectedRange { selectedRange = range }
        pick(range)
    }
    func textView(_ textView: UITextView, editMenuForTextIn range: NSRange, suggestedActions: [UIMenuElement]) -> UIMenu? { UIMenu(children: []) }

    /// Grows a selection that starts or stops inside a word to take in the whole word.
    private func whole(_ range: NSRange) -> NSRange {
        let text = store.string as NSString, lines = text.paragraphRange(for: range)
        return ArticleText.words(in: text.substring(with: lines)).map { NSRange(location: $0.location + lines.location, length: $0.length) }
            .filter { NSIntersectionRange($0, range).length > 0 }.reduce(range) { NSUnionRange($0, $1) }
    }

    private func pick(_ raw: NSRange) {
        // Chinese lines are left out of a selection that runs across them.
        let plain = NSMutableString(), text = store.string as NSString
        store.enumerateAttribute(.chinese, in: raw) { value, range, _ in if value == nil { plain.append(text.substring(with: range)) } }
        let selected = ArticleText.collapse(plain as String)
        guard !selected.isEmpty, selected.count <= 700, ArticleText.trimToLetters(selected).count > 0 else { return }
        if last.text == selected, Date.now.timeIntervalSince(last.at) < 0.9 { return }
        last = (selected, .now)
        let line = text.paragraphRange(for: NSRange(location: raw.location, length: 0)), body = text.substring(with: line)
        let inside = NSIntersectionRange(raw, line), context = ArticleText.context(for: selected, at: NSRange(location: inside.location - line.location, length: inside.length), in: body)
        onPick(Pick(text: selected, kind: ArticleText.kind(of: selected), context: selected.count > context.count ? selected : context, range: raw))
    }

    private func unselect() { settled = NSRange(location: 0, length: 0); if selectedRange.length > 0 { selectedRange = NSRange(location: 0, length: 0) } }

    /// The looked-up words light up from left to right and stay lit while the card is open. A selection already shows itself.
    func light(_ range: NSRange?) {
        if range == nil { unselect() }
        let old = highlight
        CATransaction.begin(); CATransaction.setAnimationDuration(0.35); CATransaction.setCompletionBlock { old.removeFromSuperlayer() }; old.opacity = 0; CATransaction.commit()
        highlight = CALayer(); layer.insertSublayer(highlight, at: 0)
        guard let range, range.upperBound <= store.length, selectedRange.length == 0 else { return }
        var delay = 0.0
        for (rect, _) in marks.lines(of: range) {
            let box = rect.insetBy(dx: -marks.unit * 0.1, dy: -1), bar = CALayer()
            bar.anchorPoint = CGPoint(x: 0, y: 0.5); bar.position = CGPoint(x: box.minX, y: box.midY); bar.bounds = CGRect(origin: .zero, size: box.size)
            bar.cornerRadius = marks.unit * 0.22; bar.backgroundColor = Ink.text.withAlphaComponent(0.2).resolvedColor(with: traitCollection).cgColor
            highlight.addSublayer(bar)
            let sweep = CABasicAnimation(keyPath: "bounds.size.width"); sweep.fromValue = 0; sweep.duration = 0.32; sweep.beginTime = CACurrentMediaTime() + delay; sweep.fillMode = .backwards
            sweep.timingFunction = CAMediaTimingFunction(controlPoints: 0.22, 1, 0.36, 1)
            bar.add(sweep, forKey: nil); delay += 0.09
        }
    }

    /// Scrolls just enough to keep the looked-up line above the card.
    func lift(_ range: NSRange, above limit: CGFloat) {
        guard let scroller, let bottom = marks.lines(of: range).last?.rect.maxY else { return }
        let y = convert(CGPoint(x: 0, y: bottom), to: nil).y
        if y > limit { scroller.setContentOffset(CGPoint(x: 0, y: scroller.contentOffset.y + y - limit + 14), animated: true) }
    }

    // MARK: Position

    override func didMoveToWindow() {
        super.didMoveToWindow()
        guard let window else { watching = nil; return }
        TouchSpy.install(on: window)
        var view = superview
        while let current = view, !(current is UIScrollView) { view = current.superview }
        guard let found = view as? UIScrollView else { return }
        scroller = found
        watching = found.observe(\.contentOffset) { [weak self] scroll, _ in MainActor.assumeIsolated { self?.moved(scroll) } }
    }
    private func room(_ scroll: UIScrollView) -> CGFloat { scroll.contentSize.height + scroll.adjustedContentInset.top + scroll.adjustedContentInset.bottom - scroll.bounds.height }
    private func moved(_ scroll: UIScrollView) {
        guard restored else { return }
        TouchSpy.lastActivity = .now
        let room = room(scroll)
        onScroll(room > 8 ? min(1, max(0, (scroll.contentOffset.y + scroll.adjustedContentInset.top) / room)) : 0)
    }
    override func layoutSubviews() {
        super.layoutSubviews()
        guard !restored, bounds.height > 10, scroller != nil else { return }
        DispatchQueue.main.async { [weak self] in
            guard let self, !self.restored, let scroll = self.scroller, scroll.contentSize.height > 10 else { return }
            self.restored = true
            if self.startAt > 0.01, self.startAt < 0.98 { scroll.contentOffset.y = self.startAt * self.room(scroll) - scroll.adjustedContentInset.top }
            self.moved(scroll)
        }
    }

    /// The first paragraph on screen and how far it is from the top, so the page does not jump when text above it changes.
    private func topAnchor() -> (paragraph: Int, y: CGFloat)? {
        guard let scroller, store.length > 0 else { return nil }
        let top = convert(CGPoint(x: 0, y: scroller.contentOffset.y + scroller.adjustedContentInset.top), from: scroller).y
        guard top > 0 else { return nil }
        let index = min(store.length - 1, marks.characterIndex(for: CGPoint(x: 4, y: top), in: textContainer, fractionOfDistanceBetweenInsertionPoints: nil))
        guard let paragraph = (store.attribute(.paragraph, at: index, effectiveRange: nil) ?? store.attribute(.chinese, at: index, effectiveRange: nil)) as? Int, let y = start(of: paragraph) else { return nil }
        return (paragraph, y - top)
    }
    private func start(of paragraph: Int) -> CGFloat? {
        var found: CGFloat?
        store.enumerateAttribute(.paragraph, in: NSRange(location: 0, length: store.length)) { value, range, stop in
            if value as? Int == paragraph { found = marks.lineFragmentRect(forGlyphAt: marks.glyphIndexForCharacter(at: range.location), effectiveRange: nil).minY; stop.pointee = true }
        }
        return found
    }
    private func keep(_ anchor: (paragraph: Int, y: CGFloat)) {
        guard let scroller, let y = start(of: anchor.paragraph) else { return }
        let top = convert(CGPoint(x: 0, y: scroller.contentOffset.y + scroller.adjustedContentInset.top), from: scroller).y, shift = (y - top) - anchor.y
        if abs(shift) > 1 { scroller.contentOffset.y += shift }
    }
    /// Index of the first paragraph on screen, so translations fill in where the reader is looking.
    var visibleParagraph: Int { topAnchor()?.paragraph ?? 0 }

    override func traitCollectionDidChange(_ previous: UITraitCollection?) { super.traitCollectionDidChange(previous); setNeedsDisplay(); marks.invalidateDisplay(forCharacterRange: NSRange(location: 0, length: store.length)) }
}

struct ArticleTextView: UIViewRepresentable {
    var page: ArticlePage
    var startAt: CGFloat
    var link: ArticleLink
    var onPick: (ArticleUIView.Pick) -> Void
    var onIdleTap: () -> Void
    var onRetry: (Int) -> Void
    var onScroll: (CGFloat) -> Void

    func makeUIView(context: Context) -> ArticleUIView { let view = ArticleUIView(); view.startAt = startAt; link.view = view; return view }
    func updateUIView(_ view: ArticleUIView, context: Context) {
        view.onPick = onPick; view.onIdleTap = onIdleTap; view.onRetry = onRetry; view.onScroll = onScroll
        view.show(page)
    }
    func sizeThatFits(_ proposal: ProposedViewSize, uiView: ArticleUIView, context: Context) -> CGSize? {
        guard let width = proposal.width, width > 20, width < 4000 else { return nil }
        return CGSize(width: width, height: uiView.height(for: width))
    }
}
/// Lets the screen talk to the text view.
final class ArticleLink { weak var view: ArticleUIView? }
