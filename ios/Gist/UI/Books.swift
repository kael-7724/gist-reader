import SwiftUI

struct WordBook: View {
    @Environment(Store.self) private var store
    let phrases: Bool
    @Binding var table: CardSession?
    @State private var query = ""
    @State private var hidden = false
    @State private var revealed: Set<Int> = []
    @State private var open: Word?
    @State private var chosen: Set<Int>?
    @State private var asking = false
    @State private var retranslating = false
    @State private var frames = Frames()

    private var book: [Word] { phrases ? store.phrases : store.singles }
    private var shown: [Word] { query.isEmpty ? book : book.filter { $0.text.localizedCaseInsensitiveContains(query) || $0.translation.localizedCaseInsensitiveContains(query) } }
    private var unit: String { phrases ? "词组" : "单词" }

    var body: some View {
        let shown = shown, cards = shown.filter(store.isCard)
        NavigationStack {
            ScrollView {
                if let job = store.retranslation { progress(job.done, job.total) }
                if !book.isEmpty {
                    HStack { Text(summary(cards)).font(.system(size: 13)).foregroundStyle(Color.soft).contentTransition(.numericText()); Spacer() }.padding(.horizontal, 20).padding(.bottom, 10)
                }
                if shown.isEmpty { Nothing(symbol: phrases ? "square.stack" : "bookmark", text: book.isEmpty ? "还没有\(unit)\n读文章时点一下词就能收藏" : "没有结果") }
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 158, maximum: 260), spacing: 8)], spacing: 8) {
                    ForEach(shown) { word in tile(word) }
                }.padding(.horizontal, 16).padding(.bottom, 30)
            }
            .page().refreshable { await store.refresh() }
            .searchable(text: $query, prompt: "搜索\(unit)或释义")
            .navigationTitle(chosen.map { "已选 \($0.count)" } ?? "\(unit)本")
            .toolbar { toolbar(cards) }
            .sheet(item: $open) { word in WordCard(id: word.id).environment(store).tint(.ink).presentationDetents([.fraction(0.64), .large]).presentationBackground(Color.paper).presentationDragIndicator(.visible) }
            .confirmationDialog("删除选中的 \(chosen?.count ?? 0) 个\(unit)？", isPresented: $asking, titleVisibility: .visible) { Button("删除", role: .destructive) { if let ids = chosen { Task { if await store.removeWords(ids) { withAnimation { chosen = nil } } } } } } message: { Text("删除后不能恢复") }
            .confirmationDialog("重新翻译全部 \(store.words.count) 条？", isPresented: $retranslating, titleVisibility: .visible) { Button("开始") { Task { await store.retranslateAll() } } } message: { Text("单词和词组都按收藏时的那句话再翻一次。已经同步到墨墨的不会跟着改。") }
        }
    }

    private func progress(_ done: Int, _ total: Int) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            ProgressView(value: Double(done), total: Double(max(1, total))).tint(Color.ink)
            Text("正在重新翻译 \(done) / \(total)").font(.system(size: 12)).foregroundStyle(Color.soft)
        }.padding(.horizontal, 20).padding(.bottom, 12)
    }
    private func summary(_ cards: [Word]) -> String {
        let due = cards.filter { ($0.recall ?? 1) < Memory.target }.count
        return "\(book.count) 个" + (due > 0 ? " · \(due) 个该复习" : "")
    }

    @ToolbarContentBuilder private func toolbar(_ cards: [Word]) -> some ToolbarContent {
        if let picked = chosen {
            ToolbarItem(placement: .topBarLeading) { Button("取消") { withAnimation { chosen = nil } } }
            ToolbarItemGroup(placement: .topBarTrailing) {
                Button(picked.count == shown.count ? "全不选" : "全选") { chosen = picked.count == shown.count ? [] : Set(shown.map(\.id)) }
                Button { asking = true } label: { Image(systemName: "trash") }.disabled(picked.isEmpty).accessibilityLabel("删除")
            }
        } else {
            ToolbarItemGroup(placement: .topBarTrailing) {
                Button { deal(cards) } label: { Image(systemName: "rectangle.on.rectangle.angled") }.disabled(cards.isEmpty).accessibilityLabel("翻卡")
                Button { withAnimation(.snappy) { hidden.toggle(); revealed = [] }; Haptic.tap() } label: { Image(systemName: hidden ? "eye.slash" : "eye").contentTransition(.symbolEffect(.replace)) }.accessibilityLabel(hidden ? "显示释义" : "隐藏释义")
                Menu {
                    Button("生成联想", systemImage: "sparkles") { Task { await store.enrichMissing(in: book) } }.disabled(!book.contains { $0.similarJson == nil } || !store.enriching.isEmpty)
                    Button("重新翻译", systemImage: "arrow.clockwise") { retranslating = true }.disabled(store.retranslation != nil || store.words.isEmpty)
                    if !phrases { Button("同步到墨墨", systemImage: "icloud.and.arrow.up") { Task { await store.sync(book.filter { !$0.isSynced }.map(\.id)) } }.disabled(!book.contains { !$0.isSynced } || !store.syncing.isEmpty) }
                    Button("批量删除", systemImage: "checkmark.circle") { withAnimation { chosen = [] } }.disabled(book.isEmpty)
                } label: { Image(systemName: "ellipsis") }.accessibilityLabel("更多")
            }
        }
    }

    private func tile(_ word: Word) -> some View {
        let covered = hidden && !revealed.contains(word.id), picked = chosen?.contains(word.id) == true
        return Button {
            if chosen != nil { if picked { chosen?.remove(word.id) } else { chosen?.insert(word.id) }; Haptic.tap() }
            else if hidden { withAnimation(.easeOut(duration: 0.25)) { if covered { revealed.insert(word.id) } else { revealed.remove(word.id) } }; Haptic.tap(.soft) }
            else { open = word }
        } label: { WordTile(word: word, covered: covered, picked: picked) }
        .buttonStyle(PressStyle())
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { frames.map[word.id] = $0 }
        .onDisappear { frames.map[word.id] = nil }
        .contextMenu {
            if chosen == nil {
                Button("朗读", systemImage: "speaker.wave.2") { store.speak(word.text) }
                Button("置顶", systemImage: "arrow.up.to.line") { Task { await store.moveFirst(word.id) } }
                if !phrases, !word.isSynced { Button("同步到墨墨", systemImage: "icloud.and.arrow.up") { Task { await store.sync([word.id]) } } }
                Button("删除", systemImage: "trash", role: .destructive) { Task { await store.remove(word.id, sentence: false) } }
            }
        }
    }

    private func deal(_ cards: [Word]) {
        Haptic.tap(.medium)
        table = CardSession(pool: cards, wall: shown, frames: frames.map, phrases: phrases)
    }
}
/// Where the visible tiles are, for the flashcards to start from. Not observed: it changes on every scroll.
final class Frames { var map: [Int: CGRect] = [:] }

struct WordTile: View {
    var word: Word, covered = false, picked = false
    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(word.text).font(.serif(18, 600)).lineLimit(2).minimumScaleFactor(0.8)
            if word.translation.isEmpty { Shimmer(width: 50, height: 8).padding(.vertical, 3) } else { Text(word.translation).font(.song(13)).foregroundStyle(Color.soft).lineLimit(1).blur(radius: covered ? 6 : 0).opacity(covered ? 0.35 : 1) }
        }
        .foregroundStyle(Color.ink).multilineTextAlignment(.leading).padding(.horizontal, 13).padding(.vertical, 10).frame(maxWidth: .infinity, minHeight: 60, alignment: .leading)
        .background(Color.tile, in: RoundedRectangle(cornerRadius: 15, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 15, style: .continuous).strokeBorder(picked ? Color.ink : .clear, lineWidth: 1.5))
        .overlay(alignment: .topTrailing) { if picked { Image(systemName: "checkmark.circle.fill").font(.system(size: 15)).foregroundStyle(Color.ink).padding(8) } }
        .contentShape(RoundedRectangle(cornerRadius: 15, style: .continuous)).accessibilityElement(children: .ignore).accessibilityLabel(covered ? word.text : "\(word.text)，\(word.translation)")
    }
}

struct WordCard: View {
    @Environment(Store.self) private var store
    @Environment(\.dismiss) private var dismiss
    let id: Int
    @State private var asking = false
    private var word: Word? { store.words.first { $0.id == id } }

    var body: some View {
        ScrollView {
            if let word {
                VStack(alignment: .leading, spacing: 22) {
                    HStack(alignment: .firstTextBaseline) {
                        VStack(alignment: .leading, spacing: 6) { Text(word.text).font(.serif(32, 600)); Text(word.translation).font(.song(18)) }
                        Spacer()
                        Button { store.speak(word.text) } label: { Image(systemName: "speaker.wave.2").font(.system(size: 18)).frame(width: 46, height: 46).background(Color.tile, in: Circle()) }.buttonStyle(PressStyle()).accessibilityLabel("朗读")
                    }
                    if let context = word.context, !context.isEmpty { Text(sentence(context, word.text)).font(.serif(17, 400)).lineSpacing(6) }
                    if let similar = word.similar, let lookalike = word.lookalike { related("近义", similar); related("形近", lookalike) }
                    else { Button { Task { await store.enrich(id) } } label: { HStack { if store.enriching.contains(id) { ProgressView().controlSize(.small) } else { Image(systemName: "sparkles") }; Text("生成近义和形近") }.font(.system(size: 14, weight: .medium)).padding(.horizontal, 14).frame(height: 40).overlay(Capsule().strokeBorder(Color.line)) }.buttonStyle(PressStyle()).disabled(store.enriching.contains(id)) }
                    if let recall = word.recall { HStack(spacing: 10) { Text("记住的把握"); GeometryReader { box in ZStack(alignment: .leading) { Capsule().fill(Color.track); Capsule().fill(Color.ink).frame(width: box.size.width * recall) } }.frame(height: 5); Text("\(Int(recall * 100))%").monospacedDigit() }.font(.system(size: 13)).foregroundStyle(Color.soft) }
                    if let error = word.syncError, word.syncStatus == "failed" { Text("同步失败：\(error)").font(.system(size: 13)).foregroundStyle(Color.alarm) }
                    HStack(spacing: 0) {
                        tool("置顶", "arrow.up.to.line") { Task { await store.moveFirst(id) }; dismiss() }
                        if word.similarJson != nil { tool("重新联想", "sparkles", busy: store.enriching.contains(id)) { Task { await store.enrich(id, refresh: true) } } }
                        if !word.isPhrase { tool(word.isSynced ? "已同步" : "墨墨", word.isSynced ? "checkmark.icloud" : "icloud.and.arrow.up", busy: store.syncing.contains(id), off: word.isSynced) { Task { await store.sync([id]) } } }
                        if let article = word.articleId, store.articles.contains(where: { $0.id == article }) { tool("原文", "book") { dismiss(); store.open(article) } }
                        tool("删除", "trash") { asking = true }
                    }.padding(.top, 4)
                }
                .foregroundStyle(Color.ink).padding(.horizontal, 24).padding(.top, 34).padding(.bottom, 24)
            }
        }
        .scrollBounceBehavior(.basedOnSize)
        .confirmationDialog("删除 \(word?.text ?? "")？", isPresented: $asking, titleVisibility: .visible) { Button("删除", role: .destructive) { dismiss(); Task { await store.remove(id, sentence: false) } } }
    }

    private func sentence(_ context: String, _ word: String) -> AttributedString {
        var text = AttributedString(context); text.foregroundColor = .soft
        let ranges = word.contains(" ") ? ArticleText.matches(of: [word], in: context, wholeWords: true) : ArticleText.words(in: context).filter { store.ref.lemmas.candidates((context as NSString).substring(with: $0)).contains(word) }
        for range in ranges { if let r = Range(range, in: text) { text[r].foregroundColor = .ink; text[r].font = .serif(17, 700) } }
        return text
    }
    @ViewBuilder private func related(_ title: String, _ items: [Related]) -> some View {
        if !items.isEmpty {
            VStack(alignment: .leading, spacing: 9) {
                Text(title).font(.system(size: 13)).foregroundStyle(Color.soft)
                Flow { ForEach(items, id: \.self) { item in HStack(spacing: 6) { Text(item.word).font(.serif(16, 600)); Text(item.translation).font(.song(13)).foregroundStyle(Color.soft) }.padding(.horizontal, 11).padding(.vertical, 6).overlay(RoundedRectangle(cornerRadius: 11, style: .continuous).strokeBorder(Color.line)).onTapGesture { store.speak(item.word) } } }
            }
        }
    }
    private func tool(_ name: String, _ symbol: String, busy: Bool = false, off: Bool = false, _ action: @escaping () -> Void) -> some View {
        Button(action: action) { VStack(spacing: 7) { ZStack { if busy { ProgressView().controlSize(.small) } else { Image(systemName: symbol).font(.system(size: 18)) } }.frame(height: 24); Text(name).font(.system(size: 11)) }.frame(maxWidth: .infinity, minHeight: 56).contentShape(Rectangle()) }
            .buttonStyle(PressStyle()).disabled(busy || off).opacity(off ? 0.45 : 1).foregroundStyle(Color.soft)
    }
}

struct SentenceBook: View {
    @Environment(Store.self) private var store
    @State private var query = ""
    private var shown: [Sentence] { query.isEmpty ? store.sentences : store.sentences.filter { $0.text.localizedCaseInsensitiveContains(query) || $0.translation.localizedCaseInsensitiveContains(query) } }
    var body: some View {
        NavigationStack {
            List {
                ForEach(shown) { sentence in
                    row(sentence).listRowBackground(Color.clear).listRowSeparator(.hidden).listRowInsets(EdgeInsets(top: 5, leading: 16, bottom: 5, trailing: 16))
                        .swipeActions { Button("删除", role: .destructive) { Task { await store.remove(sentence.id, sentence: true) } } }
                        .contextMenu {
                            Button("朗读", systemImage: "speaker.wave.2") { store.speak(sentence.text) }
                            Button("复制", systemImage: "doc.on.doc") { UIPasteboard.general.string = sentence.text + "\n" + sentence.translation }
                            if let id = sentence.articleId, store.articles.contains(where: { $0.id == id }) { Button("打开原文", systemImage: "book") { store.open(id) } }
                            Button("删除", systemImage: "trash", role: .destructive) { Task { await store.remove(sentence.id, sentence: true) } }
                        }
                }
            }
            .listStyle(.plain).page().refreshable { await store.refresh() }
            .overlay { if shown.isEmpty { Nothing(symbol: "text.quote", text: store.sentences.isEmpty ? "还没有句子\n读文章时长按拖选一整句" : "没有结果") } }
            .searchable(text: $query, prompt: "搜索句子").navigationTitle("句子本")
            .environment(\.openURL, OpenURLAction { url in
                guard url.scheme == "gist-word", let word = url.host() else { return .systemAction }
                Haptic.tap(.soft)
                Task { do { let meaning = try await store.define(word); store.say("\(word)  \(meaning)") } catch { store.say(error.localizedDescription) } }
                return .handled
            })
        }
    }
    private func row(_ sentence: Sentence) -> some View {
        VStack(alignment: .leading, spacing: 11) {
            Text(tappable(sentence.text)).font(.serif(18, 400)).lineSpacing(5)
            if sentence.translation.isEmpty { Shimmer(width: 200) } else { Text(sentence.translation).font(.song(15)).lineSpacing(5).foregroundStyle(Color.soft) }
            Text(store.articles.first { $0.id == sentence.articleId }?.label ?? sentence.articleTitle ?? "").font(.system(size: 12)).foregroundStyle(Color.soft.opacity(0.8)).lineLimit(1)
        }.foregroundStyle(Color.ink).padding(18).frame(maxWidth: .infinity, alignment: .leading).background(Color.tile, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
    }
    /// Tap any word for its meaning.
    private func tappable(_ text: String) -> AttributedString {
        var result = AttributedString(text)
        for range in ArticleText.words(in: text) {
            let word = Lemmatizer.normalize((text as NSString).substring(with: range)).replacingOccurrences(of: "'", with: "")
            if let r = Range(range, in: result), let url = URL(string: "gist-word://\(word)") { result[r].link = url; result[r].foregroundColor = .ink }
        }
        return result
    }
}
