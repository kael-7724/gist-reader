import SwiftUI

struct ReaderScreen: View {
    @Environment(Store.self) private var store
    @AppStorage("markMode") private var markMode = false
    @AppStorage("examMarks") private var examMarks = true
    @AppStorage("bilingual") private var bilingual = false
    @AppStorage("readingStyle") private var styleData = Data()
    @State private var look: Look?
    @State private var link = ArticleLink()
    @State private var progress = ProgressBox()
    @State private var titled = false
    @State private var translations: [String: ArticlePage.Translation] = [:]
    @State private var showStyle = false
    @State private var parts: (id: Int, body: String, source: ArticleSource?, paragraphs: [String], count: (words: Int, minutes: Int, exam: Int))?
    @State private var clock = ReadingClock()
    @Environment(\.scenePhase) private var scene

    struct Look: Equatable {
        enum State: Equatable { case loading, done(String), failed(String) }
        var pick: ArticleUIView.Pick, kind: SelectionKind, state = State.loading, saved = false, saving = false
        var phrase: (text: String, translation: String)?
        static func == (a: Look, b: Look) -> Bool { a.pick == b.pick && a.kind == b.kind && a.state == b.state && a.saved == b.saved && a.saving == b.saving && a.phrase?.text == b.phrase?.text }
    }

    private var style: ReadingStyle { (try? JSONDecoder().decode(ReadingStyle.self, from: styleData)) ?? ReadingStyle() }
    private var article: Article { store.article }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    if store.phase == .ready, !store.loaded { skeleton } else if let parts, parts.id == article.id {
                        header(parts.source, parts.count)
                        ArticleTextView(page: page(parts.paragraphs), startAt: Position.read(article.id), link: link, onPick: picked, onIdleTap: { close() }, onRetry: { retry($0) }, onScroll: scrolled)
                            .padding(.top, 24)
                    }
                }
                .frame(maxWidth: 680, alignment: .leading).padding(.horizontal, 22).padding(.top, 10).padding(.bottom, look == nil ? 60 : 260).frame(maxWidth: .infinity)
            }
            .id(article.id)
            .page()
            .refreshable { await store.refresh() }
            .overlay(alignment: .top) { ProgressLine(box: progress) }
            .overlay(alignment: .bottom) { if let look { LookupCard(look: look, onSave: save, onClose: { close() }, onKind: { self.look?.kind = $0 }, onPhrase: openPhrase).padding(.horizontal, 12).padding(.bottom, 10).transition(.move(edge: .bottom).combined(with: .opacity)) } }
            .navigationTitle(titled ? article.label : "").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button { store.sheet = .library } label: { Image(systemName: "square.stack.3d.up") }.accessibilityLabel("文章库") }
                ToolbarItemGroup(placement: .topBarTrailing) {
                    Button { store.sheet = .picks } label: { Image(systemName: "newspaper") }.accessibilityLabel("今日精选")
                    Button { withAnimation(.snappy) { markMode.toggle() }; Haptic.tap(); close(); store.say(markMode ? "标记模式：点一下就收藏" : "查词模式") } label: { Image(systemName: markMode ? "highlighter" : "text.magnifyingglass").contentTransition(.symbolEffect(.replace)) }.accessibilityLabel(markMode ? "标记模式" : "查词模式")
                    Button { showStyle = true } label: { Image(systemName: "textformat.size") }.accessibilityLabel("阅读设置")
                }
            }
        }
        .sheet(isPresented: $showStyle) { StyleSheet(styleData: $styleData, examMarks: $examMarks, bilingual: $bilingual).presentationDetents([.height(450)]).presentationBackground(Color.paper).presentationDragIndicator(.visible) }
        .task(id: article) { prepare() }
        .task(id: TranslationJob(article: article.id, on: bilingual, ready: store.ai.connected && parts?.id == article.id)) { await translateAll() }
        .onAppear { clock.start(store) }
        .onChange(of: store.tab) { _, tab in clock.reading = tab == .read; if tab != .read { close() } }
        .onChange(of: scene) { _, now in clock.active = now == .active }
        .onChange(of: article.id) { _, id in clock.article = id }
    }

    private struct TranslationJob: Hashable { var article: Int, on: Bool, ready: Bool }

    private func prepare() {
        look = nil; link.view?.light(nil); progress.value = 0; titled = false; clock.article = article.id
        let split = ArticleText.split(article.content), ref = store.ref
        parts = (article.id, split.body, split.source, ArticleText.paragraphs(split.body), ArticleText.count(split.body, exam: ref.marks, lemmas: ref.lemmas))
    }

    private func page(_ paragraphs: [String]) -> ArticlePage {
        ArticlePage(id: article.id, paragraphs: paragraphs, style: style, saved: Set(store.words.lazy.filter { !$0.isPhrase }.map { $0.text.lowercased() }), phrases: store.phrases.map(\.text), sentences: store.sentences.map(\.text), marksExam: examMarks,
                    translations: bilingual ? paragraphs.map { translations[key($0)] ?? (store.ai.connected ? .waiting : .failed("还没有连接 AI 模型")) } : nil)
    }

    private func header(_ source: ArticleSource?, _ count: (words: Int, minutes: Int, exam: Int)) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 9) {
                if article.id > 0 { Text(Stamp.short(article.createdAt)).font(.system(size: 12, weight: .semibold)); ShortTitleChip(article: article) } else { Text("示例文章").font(.system(size: 12, weight: .semibold)) }
            }
            Text(article.title).font(.serif(33)).tracking(-0.4).lineSpacing(1).fixedSize(horizontal: false, vertical: true).textSelection(.enabled).accessibilityAddTraits(.isHeader)
            HStack(alignment: .center) {
                Text("\(count.words.formatted()) 词 · 约 \(count.minutes) 分钟" + (examMarks && count.exam > 0 ? " · 考研词 \(count.exam)" : "")).foregroundStyle(Color.soft)
                Spacer(minLength: 8)
                Button { if !bilingual, !store.ai.connected { store.say("先在设置里连接 AI 模型"); store.sheet = .settings } else { close(); bilingual.toggle(); Haptic.tap() } } label: {
                    Label(bilingual ? "关闭对照" : "全文对照", systemImage: "text.alignleft").labelStyle(.titleAndIcon).padding(.horizontal, 11).padding(.vertical, 6).overlay(Capsule().strokeBorder(bilingual ? Color.ink : Color.line))
                }.buttonStyle(PressStyle())
            }.font(.system(size: 13))
            if let source { HStack(spacing: 0) { Text("\(source.publisher) · \(source.date)"); if let url = source.url { Text(" · "); Link("原文", destination: url).underline().foregroundStyle(Color.ink) } }.font(.system(size: 13)).foregroundStyle(Color.soft) }
            Rectangle().fill(Color.hair).frame(height: 1).padding(.top, 6)
        }.foregroundStyle(Color.ink)
    }

    private var skeleton: some View {
        VStack(alignment: .leading, spacing: 16) { Shimmer(width: 90, height: 16); Shimmer(height: 30); Shimmer(width: 200, height: 30); ForEach(0..<9) { i in Shimmer(width: i % 4 == 3 ? 190 : nil, height: 13).padding(.top, i % 4 == 0 ? 14 : 0) } }.padding(.top, 12)
    }

    private func scrolled(_ value: CGFloat) { if progress.value != value { progress.value = value }; if titled != (value > 0.03) { titled = value > 0.03 }; Position.write(article.id, value) }

    // MARK: Looking up

    private func picked(_ pick: ArticleUIView.Pick) {
        if markMode { link.view?.light(pick.range); store.mark(pick.text, kind: pick.kind, context: pick.context, article: article); Haptic.tap(.medium); let view = link.view; Task { try? await Task.sleep(for: .seconds(0.5)); view?.light(nil) }; return }
        link.view?.light(pick.range)
        withAnimation(.spring(duration: 0.5, bounce: 0.2)) { look = Look(pick: pick, kind: pick.kind, saved: store.isSaved(pick.text, pick.kind)) }
        if let height = Appearance.window?.bounds.height { link.view?.lift(pick.range, above: height - (pick.kind == .sentence ? 330 : 250)) }
        let article = article
        Task {
            let state: Look.State, phrase: (String, String)?
            do {
                let found = try await store.translate(pick.text, kind: pick.kind, context: pick.context, articleID: article.id)
                let text = found.translation ?? ""
                state = text.isEmpty ? .failed("暂时没有获取到翻译") : .done(text)
                phrase = found.phrase.flatMap { name in found.phraseTranslation.flatMap { name.isEmpty || $0.isEmpty ? nil : (name, $0) } }
            } catch {
                guard !(error is CancellationError) else { return }
                phrase = nil
                // Without a connection, a word saved earlier still shows its meaning.
                let forms = store.ref.lemmas.candidates(pick.text)
                if let known = store.words.first(where: { forms.contains($0.text) || $0.text == ArticleText.normalizePhrase(pick.text) }), !known.translation.isEmpty { state = .done(known.translation) } else { state = .failed(error.localizedDescription) }
            }
            guard look?.pick == pick else { return }
            withAnimation(.spring(duration: 0.4, bounce: 0.12)) { look?.state = state; look?.phrase = phrase }
        }
    }
    private func close() { link.view?.light(nil); if look != nil { withAnimation(.snappy(duration: 0.3)) { look = nil } } }

    private func save() {
        guard let current = look, case .done(let translation) = current.state, !current.saved, !current.saving else { return }
        look?.saving = true
        let article = article
        Task {
            do {
                try await store.save(current.pick.text, kind: current.kind, translation: translation, context: current.pick.context, article: article)
                Haptic.done()
                guard look?.pick == current.pick else { return }
                withAnimation(.spring(duration: 0.4, bounce: 0.4)) { look?.saving = false; look?.saved = true }
                try? await Task.sleep(for: .seconds(0.9))
                if look?.pick == current.pick, look?.saved == true { close() }
            } catch { look?.saving = false; store.say(error.localizedDescription) }
        }
    }
    private func openPhrase(_ phrase: (text: String, translation: String)) {
        guard var next = look else { return }
        next.pick = .init(text: phrase.text, kind: .phrase, context: next.pick.context, range: next.pick.range); next.kind = .phrase
        next.state = .done(phrase.translation); next.phrase = nil; next.saved = store.isSaved(phrase.text, .phrase)
        withAnimation(.snappy) { look = next }
    }

    // MARK: Side-by-side translation

    private func key(_ paragraph: String) -> String { "\(article.id)|\(paragraph)" }
    private func translateAll() async {
        guard bilingual, store.ai.connected, let parts, parts.id == article.id else { return }
        let first = link.view?.visibleParagraph ?? 0, all = Array(parts.paragraphs.indices)
        let order = all.filter { $0 >= first } + all.filter { $0 < first }
        let queue = order.filter { if case .ready = translations[key(parts.paragraphs[$0])] { false } else { true } }
        await withTaskGroup(of: Void.self) { group in
            for lane in 0..<3 { group.addTask { @MainActor in for (i, index) in queue.enumerated() where i % 3 == lane { if Task.isCancelled { return }; await translate(index, parts.paragraphs) } } }
        }
    }
    private func translate(_ index: Int, _ paragraphs: [String]) async {
        struct Payload: Encodable { var articleId: Int; var text: String; var previous: String }
        struct Answer: Decodable { var translation: String }
        let text = paragraphs[index], key = key(text)
        do { let answer: Answer = try await store.api.send("POST", "/api/translate/paragraph", Payload(articleId: article.id, text: text, previous: index > 0 ? paragraphs[index - 1] : "")); translations[key] = .ready(answer.translation) }
        catch is CancellationError {} catch { translations[key] = .failed(error.localizedDescription) }
    }
    private func retry(_ index: Int) {
        guard let parts else { return }
        guard store.ai.connected else { store.sheet = .settings; return }
        translations[key(parts.paragraphs[index])] = .waiting
        Task { await translate(index, parts.paragraphs) }
    }
}

/// Kept apart from the page, so scrolling redraws only the line and never the article.
@Observable final class ProgressBox { var value: CGFloat = 0 }
struct ProgressLine: View {
    let box: ProgressBox
    var body: some View { Rectangle().fill(Color.ink).frame(height: 1.5).scaleEffect(x: box.value, anchor: .leading).allowsHitTesting(false).accessibilityHidden(true) }
}

/// Where each article was left off.
enum Position {
    @MainActor private static var saved = UserDefaults.standard.dictionary(forKey: "positions") as? [String: Double] ?? [:]
    @MainActor private static var stamp = Date.distantPast
    @MainActor static func read(_ id: Int) -> CGFloat { CGFloat(saved["\(id)"] ?? 0) }
    @MainActor static func write(_ id: Int, _ value: CGFloat) {
        saved["\(id)"] = Double(value)
        if Date.now.timeIntervalSince(stamp) > 1.5 { stamp = .now; flush() }
    }
    @MainActor static func flush() { UserDefaults.standard.set(saved, forKey: "positions") }
}

/// Counts reading time only while the article is on screen and the reader has touched or scrolled in the last three minutes.
@MainActor final class ReadingClock {
    var reading = true { didSet { if !reading { flush() } } }
    var active = true { didSet { if !active { flush(); Position.flush() } } }
    var article = 0 { didSet { if article != oldValue { send(oldValue) } } }
    private var pending = 0
    private weak var store: Store?
    private var timer: Timer?
    func start(_ store: Store) {
        self.store = store
        guard timer == nil else { return }
        timer = Timer.scheduledTimer(withTimeInterval: 5, repeats: true) { [weak self] _ in MainActor.assumeIsolated { self?.tick() } }
    }
    private func tick() {
        guard reading, active, store?.phase == .ready, store?.sheet == nil, Date.now.timeIntervalSince(TouchSpy.lastActivity) < 180 else { return }
        pending += 5
        if pending >= 30 { flush() }
    }
    private func flush() { send(article) }
    private func send(_ id: Int) { let seconds = pending; pending = 0; store?.addReading(seconds, article: id) }
}

struct ShortTitleChip: View {
    @Environment(Store.self) private var store
    let article: Article
    @State private var editing = false
    @State private var draft = ""
    var body: some View {
        Button { draft = article.shortTitle ?? ""; editing = true } label: { Text((article.shortTitle ?? "").isEmpty ? "添加简称" : article.shortTitle!).font(.system(size: 12)).padding(.horizontal, 10).padding(.vertical, 3).overlay(Capsule().strokeBorder(Color.line)) }
            .buttonStyle(PressStyle())
            .alert("文章简称", isPresented: $editing) { TextField("最多 5 个字", text: $draft); Button("取消", role: .cancel) {}; Button("保存") { let text = draft; Task { await store.rename(article.id, to: text) } } }
    }
}

struct LookupCard: View {
    @Environment(Store.self) private var store
    let look: ReaderScreen.Look
    var onSave: () -> Void, onClose: () -> Void, onKind: (SelectionKind) -> Void, onPhrase: ((text: String, translation: String)) -> Void
    @State private var drag: CGFloat = 0
    private var long: Bool { look.pick.kind == .sentence }

    var body: some View {
        VStack(spacing: 0) {
            Capsule().fill(Color.ink.opacity(0.22)).frame(width: 36, height: 4).padding(.top, 8).padding(.bottom, 10)
            HStack(alignment: .top, spacing: 14) {
                VStack(alignment: .leading, spacing: 7) {
                    if long { ScrollView { words }.frame(maxHeight: 210).fixedSize(horizontal: false, vertical: true).scrollBounceBehavior(.basedOnSize) } else { words }
                }.frame(maxWidth: .infinity, alignment: .leading)
                Button(action: onSave) {
                    Group { if look.saving { ProgressView().tint(Color.ink) } else { Image(systemName: look.saved ? "bookmark.fill" : "bookmark").font(.system(size: 18, weight: .medium)) } }
                        .frame(width: 46, height: 46).foregroundStyle(look.saved ? Color.paper : Color.ink)
                        .background(look.saved ? Color.ink : .clear, in: RoundedRectangle(cornerRadius: 15, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 15, style: .continuous).strokeBorder(look.saved ? .clear : Color.ink.opacity(0.18)))
                }
                .buttonStyle(PressStyle()).disabled({ if case .done = look.state { return look.saved } else { return true } }()).accessibilityLabel(look.saved ? "已收藏" : "收藏")
            }
            HStack(spacing: 4) {
                Text(look.kind == .word ? "单词" : look.kind == .phrase ? "词组" : "句子")
                Spacer()
                if !look.saved {
                    if look.kind == .phrase { Button("改存句子本") { onKind(.sentence) }.padding(.horizontal, 8).frame(height: 34) }
                    else if look.kind == .sentence, look.pick.text.split(separator: " ").count <= 8 { Button("改存词组本") { onKind(.phrase) }.padding(.horizontal, 8).frame(height: 34) }
                }
                Button { UIPasteboard.general.string = look.pick.text; Haptic.tap(); store.say("已复制") } label: { Image(systemName: "doc.on.doc").frame(width: 34, height: 34) }.accessibilityLabel("复制")
                Button { store.speak(look.pick.text) } label: { Image(systemName: "speaker.wave.2").frame(width: 34, height: 34) }.accessibilityLabel("朗读")
            }
            .font(.system(size: 13)).foregroundStyle(Color.soft).buttonStyle(PressStyle()).padding(.top, 5)
        }
        .padding(.horizontal, 18).padding(.bottom, 8).foregroundStyle(Color.ink)
        .contentShape(RoundedRectangle(cornerRadius: 28, style: .continuous)).glass(RoundedRectangle(cornerRadius: 28, style: .continuous)).shield("lookup")
        .frame(maxWidth: 620)
        .offset(y: drag > 0 ? drag : drag * 0.15)
        .gesture(DragGesture(minimumDistance: 8).onChanged { drag = $0.translation.height }.onEnded { end in
            if end.translation.height > 64 || end.predictedEndTranslation.height > 170 { onClose() }
            withAnimation(.snappy) { drag = 0 }
        })
        .accessibilityElement(children: .contain).accessibilityIdentifier("lookup")
    }

    @ViewBuilder private var words: some View {
        VStack(alignment: .leading, spacing: 7) {
            Text(look.pick.text).font(.serif(long ? 16 : 25, long ? 400 : 600)).foregroundStyle(long ? Color.soft : Color.ink).lineSpacing(long ? 4 : 0).fixedSize(horizontal: false, vertical: true)
            switch look.state {
            case .loading: VStack(alignment: .leading, spacing: 9) { Shimmer(width: long ? 270 : 120); if long { Shimmer(width: 190) } }.padding(.vertical, 6)
            case .done(let text): Text(text).font(.song(long ? 17 : 18)).lineSpacing(5).fixedSize(horizontal: false, vertical: true).transition(.opacity.combined(with: .offset(y: 6))).accessibilityIdentifier("translation")
            case .failed(let why): Text(why).font(.system(size: 14)).foregroundStyle(Color.soft).fixedSize(horizontal: false, vertical: true)
            }
            if let phrase = look.phrase {
                Button { onPhrase(phrase) } label: {
                    HStack(spacing: 8) { Text("搭配").font(.system(size: 11, weight: .semibold)).padding(.horizontal, 6).padding(.vertical, 2).overlay(RoundedRectangle(cornerRadius: 6).strokeBorder(Color.ink.opacity(0.25))); Text(phrase.text).font(.serif(16, 600)); Text(phrase.translation).font(.song(14)).foregroundStyle(Color.soft) }.multilineTextAlignment(.leading)
                }.buttonStyle(PressStyle()).padding(.top, 3)
            }
        }
    }
}

struct StyleSheet: View {
    @Binding var styleData: Data
    @Binding var examMarks: Bool
    @Binding var bilingual: Bool
    @AppStorage("appearance") private var appearance = Appearance.system
    private var style: Binding<ReadingStyle> { Binding { (try? JSONDecoder().decode(ReadingStyle.self, from: styleData)) ?? ReadingStyle() } set: { styleData = (try? JSONEncoder().encode($0)) ?? Data() } }

    var body: some View {
        VStack(alignment: .leading, spacing: 20) {
            HStack(spacing: 8) {
                ForEach(Appearance.allCases) { item in
                    Button { appearance = item; item.apply(from: TouchSpy.last); Haptic.tap() } label: {
                        Label(item.name, systemImage: item == .system ? "circle.lefthalf.filled" : item == .light ? "sun.max" : "moon").font(.system(size: 14, weight: .medium)).frame(maxWidth: .infinity, minHeight: 44)
                            .foregroundStyle(appearance == item ? Color.paper : Color.ink).background(appearance == item ? Color.ink : Color.tile, in: RoundedRectangle(cornerRadius: 13, style: .continuous))
                    }.buttonStyle(PressStyle())
                }
            }
            VStack(spacing: 16) {
                dial("字号", style.size, 15...30, 1) { "\(Int($0))" }
                dial("行距", style.lineHeight, 1.3...2.4, 0.05) { String(format: "%.2f", $0) }
                dial("字距", style.spacing, 0...2, 0.1) { String(format: "%.1f", $0) }
            }
            HStack(spacing: 8) {
                ForEach(ReadingFace.allCases) { face in
                    Button { style.wrappedValue.face = face; Haptic.tap() } label: {
                        VStack(spacing: 3) { Text("Ag").font(Font(Face.reading(face, 22))); Text(face.name).font(.system(size: 11)).foregroundStyle(Color.soft) }.frame(maxWidth: .infinity, minHeight: 62)
                            .overlay(RoundedRectangle(cornerRadius: 13, style: .continuous).strokeBorder(style.wrappedValue.face == face ? Color.ink : Color.line))
                    }.buttonStyle(PressStyle())
                }
            }
            VStack(spacing: 6) { Toggle("考研词标记", isOn: $examMarks); Toggle("全文对照翻译", isOn: $bilingual) }.font(.system(size: 15)).tint(Color.bar)
        }
        .foregroundStyle(Color.ink).padding(.horizontal, 22).padding(.top, 30)
    }
    private func dial(_ name: String, _ value: Binding<Double>, _ range: ClosedRange<Double>, _ step: Double, _ text: @escaping (Double) -> String) -> some View {
        HStack(spacing: 14) { Text(name).foregroundStyle(Color.soft); Slider(value: value, in: range, step: step).tint(Color.ink); Text(text(value.wrappedValue)).monospacedDigit().frame(width: 40, alignment: .trailing) }.font(.system(size: 14))
    }
}
