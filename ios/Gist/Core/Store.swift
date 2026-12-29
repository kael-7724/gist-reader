import AVFoundation
import SwiftUI

enum Tab: Hashable { case read, words, phrases, sentences, stats }
enum Sheet: Identifiable, Equatable { case library, add, picks, settings; var id: Self { self } }
struct Toast: Identifiable, Equatable { let id = UUID(); var text: String; var symbol: String?; var undo: (() -> Void)?; static func == (a: Toast, b: Toast) -> Bool { a.id == b.id } }

/// Reference data that never changes while the app runs.
struct Reference {
    let lemmas: Lemmatizer, marks: Set<String>, cards: Set<String>, entries: [Coverage.Entry]
    static let shared: Reference = {
        func text(_ name: String) -> String { Bundle.main.url(forResource: name, withExtension: "txt").flatMap { try? String(contentsOf: $0, encoding: .utf8) } ?? "" }
        func set(_ name: String) -> Set<String> { Set(text(name).split(separator: "\n").map(String.init)) }
        return Reference(lemmas: Lemmatizer(lexicon: text("lexicon"), exceptions: text("exceptions")), marks: set("exam-marks"), cards: set("exam-cards"), entries: Coverage.parse(text("exam-entries")))
    }()
}

/// The account's library, kept on the phone so it opens at once and can be read offline.
@MainActor @Observable
final class Store {
    enum Phase { case starting, signedOut, ready }
    var phase = Phase.starting
    var account: Account?
    var articles: [Article] = []
    var words: [Word] = []
    var sentences: [Sentence] = []
    var ai = AIConnection(connected: false)
    var maimemo = false
    var picks: PickList?
    var stats: Stats?
    var offline = false
    var loaded = false

    var tab = Tab.read
    var sheet: Sheet?
    var toast: Toast?
    var articleID = 0 { didSet { UserDefaults.standard.set(articleID, forKey: "article") } }
    var enriching: Set<Int> = []
    var syncing: Set<Int> = []
    var retranslation: (done: Int, total: Int, failed: Int)?

    let api = API.shared
    let ref = Reference.shared
    private var outbox = Outbox()
    private var temporaryID = -1
    private let voice = AVSpeechSynthesizer()

    var article: Article { articles.first { $0.id == articleID } ?? articles.first ?? .sample }
    var singles: [Word] { words.filter { !$0.isPhrase } }
    var phrases: [Word] { words.filter(\.isPhrase) }

    init() {
        articleID = UserDefaults.standard.integer(forKey: "article")
        NotificationCenter.default.addObserver(forName: API.signedOut, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { if self?.phase == .ready { self?.forget(); self?.say("请重新登录") } }
        }
    }

    // MARK: Session

    func start() async {
        #if DEBUG
        if ProcessInfo.processInfo.environment["GIST_RESET"] == "1" { api.clearCookie(); Cache.clear(); UserDefaults.standard.removePersistentDomain(forName: Bundle.main.bundleIdentifier!) }
        #endif
        guard api.hasCookie else { phase = .signedOut; return }
        if let saved = Cache.load() { account = saved.account; apply(saved.library); phase = .ready }
        await refresh()
        if phase == .starting { phase = account == nil ? .signedOut : .ready }
    }

    /// With an invite code this makes the account first.
    func signIn(_ username: String, _ password: String, code: String? = nil) async throws {
        if let code { try await api.register(username: username, password: password, code: code) } else { try await api.login(username: username, password: password) }
        account = try await api.get("/account")
        phase = .ready
        await refresh()
    }

    func signOut() { api.clearCookie(); forget() }

    private func forget() {
        Cache.clear(); outbox.clear()
        account = nil; articles = []; words = []; sentences = []; picks = nil; stats = nil
        ai = AIConnection(connected: false); maimemo = false; loaded = false; sheet = nil; tab = .read; articleID = 0
        phase = .signedOut
    }

    func refresh() async {
        await flush()
        do {
            async let me: Account = api.get("/account")
            async let library: Library = api.get("/api/library")
            let (account, data) = try await (me, library)
            self.account = account
            apply(data); offline = false; phase = .ready; persist()
        } catch let error as APIError { offline = error.isOffline; if phase == .ready, !error.isOffline, error.status != 401 { say(error.message) }; if phase == .starting, error.isOffline { say(error.message) } }
        catch {}
        guard phase == .ready, !offline else { return }
        async let connection: AIConnection? = try? api.get("/api/ai/connection")
        struct Link: Decodable { var connected: Bool }
        async let link: Link? = try? api.get("/api/maimemo/connection")
        async let list: PickList? = try? api.get("/api/picks")
        let (a, b, c) = await (connection, link, list)
        if let a { ai = a }
        if let b { maimemo = b.connected }
        if let c { picks = c }
    }

    private func apply(_ library: Library) {
        articles = library.articles; words = library.words; sentences = library.sentences; loaded = true
        if !articles.contains(where: { $0.id == articleID }) { articleID = articles.first?.id ?? 0 }
    }
    private func persist() { if let account { Cache.save(.init(account: account, library: Library(articles: articles, words: words.filter { $0.id > 0 }, sentences: sentences.filter { $0.id > 0 }))) } }

    func say(_ text: String, symbol: String? = nil, undo: (() -> Void)? = nil) { withAnimation(.snappy) { toast = Toast(text: text, symbol: symbol, undo: undo) } }
    private func report(_ error: Error) {
        guard let error = error as? APIError, error.status != 401 else { return }
        say(error.message, symbol: "exclamationmark.circle")
        if error.needsAI { sheet = .settings }
    }

    // MARK: Articles

    func open(_ id: Int) { articleID = id; tab = .read; sheet = nil }

    func importURL(_ url: String) async throws {
        struct Answer: Decodable { var article: Article; var duplicate: Bool?; var words: Int? }
        let answer: Answer = try await api.send("POST", "/api/import-url", ["url": url])
        add(answer.article)
        say(answer.duplicate == true ? "这篇已经在文章库里了" : "已导入 · \((answer.words ?? 0).formatted()) 词", symbol: "checkmark")
    }

    func create(_ draft: Draft) async throws {
        struct Payload: Encodable { var action = "create-article"; var title, shortTitle, content, publisher, publishedDate, sourceUrl: String }
        struct Answer: Decodable { var article: Article }
        let answer: Answer = try await api.send("POST", "/api/library", Payload(title: draft.title, shortTitle: draft.shortTitle, content: draft.content, publisher: draft.publisher, publishedDate: draft.date, sourceUrl: draft.url))
        add(answer.article)
        say("已加入文章库", symbol: "checkmark")
    }

    func add(_ article: Article) { articles.removeAll { $0.id == article.id }; articles.insert(article, at: 0); open(article.id); persist() }

    func rename(_ id: Int, to short: String) async {
        struct Payload: Encodable { var id: Int; var action = "short-title"; var shortTitle: String }
        struct Answer: Decodable { var shortTitle: String }
        do {
            let answer: Answer = try await api.send("PATCH", "/api/library", Payload(id: id, shortTitle: String(short.filter { !$0.isWhitespace }.prefix(5))))
            if let i = articles.firstIndex(where: { $0.id == id }) { articles[i].shortTitle = answer.shortTitle; persist() }
        } catch { report(error) }
    }

    func deleteArticle(_ id: Int) async {
        do {
            try await api.delete("/api/library?kind=article&id=\(id)")
            withAnimation { articles.removeAll { $0.id == id } }
            if articleID == id { articleID = articles.first?.id ?? 0 }
            persist()
        } catch { report(error) }
    }

    func addPick(_ pick: Pick) async {
        if let id = pick.articleId, articles.contains(where: { $0.id == id }) { open(id); return }
        struct Answer: Decodable { var article: Article }
        do {
            let answer: Answer = try await api.send("POST", "/api/picks", ["id": pick.id])
            if let i = picks?.picks.firstIndex(where: { $0.id == pick.id }) { picks?.picks[i].articleId = answer.article.id }
            if !articles.contains(where: { $0.id == answer.article.id }) { articles.insert(answer.article, at: 0); persist() }
            say("已加入文章库", symbol: "checkmark")
        } catch { report(error) }
    }

    func deletePicks(_ ids: [Int]) async {
        do { _ = try await api.request("DELETE", "/api/picks", body: JSONEncoder().encode(["ids": ids])); withAnimation { picks?.picks.removeAll { ids.contains($0.id) } } } catch { report(error) }
    }

    // MARK: Translating and saving

    struct Lookup: Decodable, Equatable { var translation: String?; var phrase: String?; var phraseTranslation: String? }

    func translate(_ text: String, kind: SelectionKind, context: String, articleID: Int) async throws -> Lookup {
        guard articleID > 0 else { throw APIError(message: "请先添加自己的文章", status: 400) }
        struct Payload: Encodable { var text: String; var type: SelectionKind; var context: String; var articleId: Int; var mode = "realtime" }
        return try await api.send("POST", "/api/translate", Payload(text: text, type: kind, context: context, articleId: articleID))
    }

    func define(_ word: String) async throws -> String {
        struct Answer: Decodable { var translation: String }
        let clean = Lemmatizer.normalize(word)
        if let known = words.first(where: { $0.text == clean }) { return known.translation }
        let answer: Answer = try await api.get("/api/define?mode=realtime&word=\(clean.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? "")")
        return answer.translation
    }

    func isSaved(_ text: String, _ kind: SelectionKind) -> Bool {
        switch kind {
        case .sentence: sentences.contains { ArticleText.collapse($0.text) == text }
        case .phrase: words.contains { $0.text.lowercased() == ArticleText.normalizePhrase(text) }
        case .word: { let forms = ref.lemmas.candidates(text); return words.contains { forms.contains($0.text.lowercased()) } }()
        }
    }

    private struct SavePayload: Encodable { var action = "save-selection"; var type: SelectionKind; var text, translation, context: String; var articleId: Int; var articleTitle: String }

    @discardableResult
    func save(_ text: String, kind: SelectionKind, translation: String, context: String, article: Article) async throws -> Int {
        let payload = SavePayload(type: kind, text: text, translation: translation, context: context, articleId: article.id, articleTitle: article.title)
        if kind == .sentence {
            struct Answer: Decodable { var item: Sentence }
            let item = (try await api.send("POST", "/api/library", payload) as Answer).item
            sentences.removeAll { $0.id == item.id }; sentences.insert(item, at: 0); persist()
            return item.id
        }
        struct Answer: Decodable { var item: Word }
        var item = (try await api.send("POST", "/api/library", payload) as Answer).item
        if let old = words.first(where: { $0.id == item.id }) { // Saved before: keep what the answer leaves out.
            let translation = item.translation
            item = old; item.translation = translation; item.articleId = article.id; item.articleTitle = article.title
        }
        words.removeAll { $0.id == item.id }; words.insert(item, at: 0); persist()
        if kind == .word, item.text != text.lowercased() { say("已还原为 \(item.text)") }
        if ai.connected { Task { await enrich(item.id, quietly: true) } }
        return item.id
    }

    /// 标记模式: the word is marked on the page at once, then translated and filed in the background.
    func mark(_ text: String, kind: SelectionKind, context: String, article: Article) {
        guard article.id > 0 else { say("请先添加自己的文章"); return }
        guard !isSaved(text, kind) else { say(kind == .sentence ? "句子本里已经有了" : "已经收藏过了"); return }
        let id = temporaryID; temporaryID -= 1
        if kind == .sentence { sentences.insert(Sentence(id: id, articleId: article.id, text: text, translation: ""), at: 0) }
        else { words.insert(Word(id: id, articleId: article.id, text: kind == .phrase ? ArticleText.normalizePhrase(text) : text.lowercased(), translation: ""), at: 0) }
        let drop = { [weak self] in self?.words.removeAll { $0.id == id }; self?.sentences.removeAll { $0.id == id } }
        let job = Task {
            do {
                let found = try await translate(text, kind: kind, context: context, articleID: article.id)
                try Task.checkCancellation()
                guard let translation = found.translation, !translation.isEmpty else { throw APIError(message: "暂时没有获取到翻译", status: 200) }
                let saved = try await save(text, kind: kind, translation: translation, context: context, article: article)
                drop()
                if Task.isCancelled { await remove(saved, sentence: kind == .sentence) }
            } catch is CancellationError { drop() } catch { drop(); report(error) }
        }
        say("已标记 \(text.count > 18 ? text.prefix(16) + "…" : text)", symbol: "bookmark.fill") { job.cancel(); drop() }
    }

    func remove(_ id: Int, sentence: Bool) async {
        do {
            try await api.delete("/api/library?kind=\(sentence ? "sentence" : "word")&id=\(id)")
            withAnimation(.snappy) { if sentence { sentences.removeAll { $0.id == id } } else { words.removeAll { $0.id == id } } }
            persist()
        } catch { report(error) }
    }

    func removeWords(_ ids: Set<Int>) async -> Bool {
        do {
            _ = try await api.request("DELETE", "/api/library?kind=words", body: JSONEncoder().encode(["ids": Array(ids)]))
            withAnimation(.snappy) { words.removeAll { ids.contains($0.id) } }
            persist(); say("已删除 \(ids.count) 个"); return true
        } catch { report(error); return false }
    }

    func moveFirst(_ id: Int) async {
        guard let i = words.firstIndex(where: { $0.id == id }), i > 0 else { return }
        let before = words
        withAnimation(.snappy) { let word = words.remove(at: i); words.insert(word, at: 0) }
        do { let _: Empty = try await api.send("PATCH", "/api/library", ["id": id]); persist() } catch { withAnimation { words = before }; report(error) }
    }

    // MARK: Word tools

    @discardableResult
    func enrich(_ id: Int, refresh: Bool = false, quietly: Bool = false) async -> Bool {
        struct Payload: Encodable { var id: Int; var refresh: Bool }
        struct Answer: Decodable { var similar: [Related]; var lookalike: [Related] }
        guard ai.connected else { if !quietly { say("先在设置里连接 AI 模型"); sheet = .settings }; return false }
        enriching.insert(id); defer { enriching.remove(id) }
        do {
            let answer: Answer = try await api.send("POST", "/api/ai/enrich", Payload(id: id, refresh: refresh))
            let encode: ([Related]) -> String? = { (try? JSONEncoder().encode($0)).flatMap { String(data: $0, encoding: .utf8) } }
            if let i = words.firstIndex(where: { $0.id == id }) { withAnimation(.snappy) { words[i].similarJson = encode(answer.similar); words[i].lookalikeJson = encode(answer.lookalike) }; persist() }
            return true
        } catch { if !quietly { report(error) }; return false }
    }

    func enrichMissing(in book: [Word]) async {
        var done = 0
        for word in book.filter({ $0.similarJson == nil }).prefix(10) { if await enrich(word.id) { done += 1 } else { break } }
        if done > 0 { say("已生成 \(done) 个联想", symbol: "checkmark") }
    }

    func sync(_ ids: [Int]) async {
        guard maimemo else { say("先在设置里连接墨墨背单词"); sheet = .settings; return }
        let batch = ids.filter { !syncing.contains($0) }.prefix(30)
        guard !batch.isEmpty else { return }
        syncing.formUnion(batch); defer { syncing.subtract(batch) }
        struct Result: Decodable { var id: Int; var status: String; var error: String? }
        struct Answer: Decodable { var results: [Result]; var synced: Int?; var failed: Int? }
        do {
            let answer: Answer = try await api.send("POST", "/api/maimemo/sync", ["ids": Array(batch)])
            for result in answer.results { if let i = words.firstIndex(where: { $0.id == result.id }) { words[i].syncStatus = result.status; words[i].syncError = result.error } }
            persist()
            let failed = answer.failed ?? 0
            say("已同步 \(answer.synced ?? 0) 个到墨墨" + (failed > 0 ? "，\(failed) 个失败" : ""), symbol: failed > 0 ? "exclamationmark.circle" : "checkmark")
        } catch { report(error) }
    }

    /// Every saved word again, each in its own sentence: single words 20 at a time, phrases 4 at a time.
    func retranslateAll() async {
        struct Payload: Encodable { var action: String; var ids: [Int] }
        struct Item: Decodable { var id: Int; var translation: String }
        struct Answer: Decodable { var updated: [Item] }
        let chunks = singles.map(\.id).chunked(20).map { Payload(action: "retranslate-words", ids: $0) } + phrases.map(\.id).chunked(4).map { Payload(action: "retranslate-phrases", ids: $0) }
        let total = words.count
        var done = 0, failed = 0
        retranslation = (0, total, 0)
        for chunk in chunks {
            for attempt in 0..<2 {
                do {
                    let answer: Answer = try await api.send("POST", "/api/library", chunk)
                    for item in answer.updated { if let i = words.firstIndex(where: { $0.id == item.id }) { words[i].translation = item.translation } }
                    failed += chunk.ids.count - answer.updated.count
                    break
                } catch {
                    if let error = error as? APIError, error.needsAI || error.status == 401 { retranslation = nil; report(error); return }
                    if attempt == 1 { failed += chunk.ids.count }
                }
            }
            done += chunk.ids.count
            retranslation = (done, total, failed)
        }
        persist(); retranslation = nil
        say(failed > 0 ? "已更新 \(total - failed) 条，\(failed) 条失败" : "已更新 \(total) 条", symbol: "checkmark")
    }

    // MARK: Flashcards

    func isCard(_ word: Word) -> Bool { word.id > 0 && (word.isPhrase || ref.lemmas.isKnown(word.text, in: ref.cards)) }

    func review(_ id: Int, _ grade: Memory.Grade) {
        guard let i = words.firstIndex(where: { $0.id == id }) else { return }
        let word = words[i], next = Memory.next(stability: word.srsStability, difficulty: word.srsDifficulty, reviewedAt: Stamp.parse(word.reviewedAt), grade: grade)
        words[i].srsStability = next.stability; words[i].srsDifficulty = next.difficulty
        words[i].reviewedAt = Stamp.now(); words[i].reviewCount = (word.reviewCount ?? 0) + 1
        struct Payload: Encodable { var action = "review"; var id: Int; var grade: Memory.Grade }
        post("PATCH", "/api/library", Payload(id: id, grade: grade))
        persist()
    }

    func addReading(_ seconds: Int, article: Int) { if seconds > 0, article > 0 { post("POST", "/api/stats", ["articleId": article, "seconds": min(120, seconds)]) } }

    /// Turns and reading time are queued on the phone, so nothing is lost without a connection.
    private func post(_ method: String, _ path: String, _ body: some Encodable) {
        guard let data = try? JSONEncoder().encode(body) else { return }
        outbox.add(.init(method: method, path: path, body: data))
        Task { await flush() }
    }
    private var flushing = false
    func flush() async {
        guard !flushing, api.hasCookie else { return }
        flushing = true; defer { flushing = false }
        while let item = outbox.first {
            do { _ = try await api.request(item.method, item.path, body: item.body) }
            catch let error as APIError where error.isOffline || error.status == 401 { return }
            catch let error as APIError where error.status >= 500 && item.tries < 5 { outbox.retryLater(); return }
            catch is CancellationError { return }
            catch {} // The server refused it for good, for example because the word is gone.
            outbox.removeFirst()
        }
    }

    func loadStats() async {
        do { stats = try await api.get("/api/stats") } catch { if stats == nil { report(error) } }
    }
    func loadPicks() async { if let list: PickList = try? await api.get("/api/picks") { picks = list } }

    func speak(_ text: String) {
        voice.stopSpeaking(at: .immediate)
        try? AVAudioSession.sharedInstance().setCategory(.playback, options: .duckOthers)
        let line = AVSpeechUtterance(string: text)
        line.voice = AVSpeechSynthesisVoice.speechVoices().filter { $0.language == "en-US" }.max { $0.quality.rawValue < $1.quality.rawValue } ?? AVSpeechSynthesisVoice(language: "en-US")
        line.rate = 0.46
        voice.speak(line)
    }
}

struct Draft: Equatable { var title = "", shortTitle = "", publisher = "", date = "", url = "", content = "" }

struct Cache: Codable {
    var account: Account, library: Library
    private static let url = URL.applicationSupportDirectory.appending(path: "library.json")
    private static let queue = DispatchQueue(label: "gist.cache", qos: .utility)
    static func load() -> Cache? { (try? Data(contentsOf: url)).flatMap { try? JSONDecoder().decode(Cache.self, from: $0) } }
    static func save(_ cache: Cache) {
        queue.async {
            try? FileManager.default.createDirectory(at: .applicationSupportDirectory, withIntermediateDirectories: true)
            try? JSONEncoder().encode(cache).write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        }
    }
    static func clear() { queue.async { try? FileManager.default.removeItem(at: url) } }
}

struct Outbox {
    struct Item: Codable { var method: String, path: String, body: Data; var tries = 0 }
    private var items: [Item] = UserDefaults.standard.data(forKey: "outbox").flatMap { try? JSONDecoder().decode([Item].self, from: $0) } ?? []
    var first: Item? { items.first }
    mutating func add(_ item: Item) { items.append(item); if items.count > 2000 { items.removeFirst() }; save() }
    mutating func removeFirst() { if !items.isEmpty { items.removeFirst(); save() } }
    mutating func retryLater() { if !items.isEmpty { items[0].tries += 1; save() } }
    mutating func clear() { items = []; save() }
    private func save() { UserDefaults.standard.set(try? JSONEncoder().encode(items), forKey: "outbox") }
}

extension Array {
    func chunked(_ size: Int) -> [[Element]] { stride(from: 0, to: count, by: size).map { Array(self[$0..<Swift.min($0 + size, count)]) } }
}
