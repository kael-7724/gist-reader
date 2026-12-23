import SwiftUI
import UniformTypeIdentifiers

struct LibrarySheet: View {
    @Environment(Store.self) private var store
    @State private var query = ""
    @State private var doomed: Article?
    @State private var renaming: Article?
    @State private var draft = ""
    private var shown: [Article] { query.isEmpty ? store.articles : store.articles.filter { $0.title.localizedCaseInsensitiveContains(query) || $0.label.localizedCaseInsensitiveContains(query) } }

    var body: some View {
        NavigationStack {
            List {
                ForEach(shown) { article in
                    item(article)
                        .listRowBackground(Color.clear).listRowSeparatorTint(Color.hair).listRowInsets(EdgeInsets(top: 13, leading: 22, bottom: 13, trailing: 22))
                }
            }
            .listStyle(.plain).page()
            .overlay { if store.articles.isEmpty { Nothing(symbol: "square.stack.3d.up", text: "还没有文章\n去今日精选挑一篇，或者自己加一篇") } else if shown.isEmpty { Nothing(symbol: "magnifyingglass", text: "没有结果") } }
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: "搜索文章")
            .refreshable { await store.refresh() }
            .navigationTitle("文章库").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button { store.sheet = .settings } label: { Image(systemName: "gearshape") }.accessibilityLabel("设置") }
                ToolbarItemGroup(placement: .topBarTrailing) {
                    Button { store.sheet = .picks } label: { Image(systemName: "newspaper") }.accessibilityLabel("精选")
                    Button { store.sheet = .add } label: { Image(systemName: "plus") }.accessibilityLabel("添加文章")
                }
            }
            .confirmationDialog("删除《\(doomed?.label ?? "")》？", isPresented: Binding { doomed != nil } set: { if !$0 { doomed = nil } }, titleVisibility: .visible) {
                Button("删除", role: .destructive) { if let id = doomed?.id { Task { await store.deleteArticle(id) } } }
            } message: { Text("收藏的单词和句子会保留") }
            .alert("文章简称", isPresented: Binding { renaming != nil } set: { if !$0 { renaming = nil } }) { TextField("最多 5 个字", text: $draft); Button("取消", role: .cancel) {}; Button("保存") { if let id = renaming?.id { let text = draft; Task { await store.rename(id, to: text) } } } }
        }
    }
    private func item(_ article: Article) -> some View {
        Button { store.open(article.id) } label: { row(article) }
            .swipeActions {
                Button("删除", role: .destructive) { doomed = article }
                Button("简称") { rename(article) }.tint(Color.bar)
            }
            .contextMenu {
                Button("改简称", systemImage: "pencil") { rename(article) }
                if let url = ArticleText.split(article.content).source?.url { Link(destination: url) { Label("打开原文", systemImage: "safari") } }
                Button("删除", systemImage: "trash", role: .destructive) { doomed = article }
            }
    }
    private func rename(_ article: Article) { draft = article.shortTitle ?? ""; renaming = article }
    private func row(_ article: Article) -> some View {
        let source = ArticleText.split(article.content).source
        return HStack(spacing: 14) {
            VStack(alignment: .leading, spacing: 5) {
                Text(article.title).font(.serif(18, 500)).lineLimit(2).multilineTextAlignment(.leading)
                Text([article.shortTitle ?? "", source?.publisher ?? "", Stamp.short(article.createdAt)].filter { !$0.isEmpty }.joined(separator: " · ")).font(.system(size: 12)).foregroundStyle(Color.soft)
            }
            Spacer(minLength: 0)
            Dial(value: Position.read(article.id), current: store.article.id == article.id)
        }.foregroundStyle(Color.ink).contentShape(Rectangle())
    }
}

/// How far an article has been read.
struct Dial: View {
    var value: CGFloat, current: Bool
    var body: some View {
        ZStack {
            Circle().stroke(Color.line, lineWidth: 2)
            Circle().trim(from: 0, to: value).stroke(Color.ink, style: StrokeStyle(lineWidth: 2, lineCap: .round)).rotationEffect(.degrees(-90))
            if current { Circle().fill(Color.ink).frame(width: 6, height: 6) }
        }.frame(width: 20, height: 20).accessibilityLabel("读到 \(Int(value * 100))%")
    }
}

struct PicksSheet: View {
    @Environment(Store.self) private var store
    @State private var busy: Int?
    @State private var clearing = false
    @State private var loaded = false
    var body: some View {
        NavigationStack {
            ScrollView {
                LazyVStack(spacing: 12) {
                    if let list = store.picks, !list.picks.isEmpty {
                        ForEach(list.picks) { pick in card(pick, manage: list.canManage == true) }
                    } else if loaded { Nothing(symbol: "newspaper", text: "今天的还没到") } else { ForEach(0..<4) { _ in RoundedRectangle(cornerRadius: 20).fill(Color.tile).frame(height: 130) } }
                }.padding(.horizontal, 18).padding(.vertical, 12).frame(maxWidth: 680).frame(maxWidth: .infinity)
            }
            .page().refreshable { await store.loadPicks() }
            .navigationTitle("今日精选" + (store.picks?.date.map { " · " + Stamp.day($0) } ?? "")).navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if store.picks?.canManage == true, store.picks?.picks.isEmpty == false { ToolbarItem(placement: .topBarTrailing) { Button { clearing = true } label: { Image(systemName: "trash") }.accessibilityLabel("清空今日精选") } }
            }
            .confirmationDialog("清空今日精选？", isPresented: $clearing, titleVisibility: .visible) { Button("清空", role: .destructive) { let ids = store.picks?.picks.map(\.id) ?? []; Task { await store.deletePicks(ids) } } } message: { Text("大家都看不到了；已经加进文章库的不受影响") }
            .task { await store.loadPicks(); loaded = true }
        }
    }
    private func card(_ pick: Pick, manage: Bool) -> some View {
        let owned = pick.articleId != nil
        return VStack(alignment: .leading, spacing: 9) {
            HStack(spacing: 8) {
                if !pick.shortTitle.isEmpty { Text(pick.shortTitle).font(.system(size: 12, weight: .medium)).foregroundStyle(Color.ink).padding(.horizontal, 9).padding(.vertical, 2).overlay(Capsule().strokeBorder(Color.line)) }
                Text("\(pick.publisher.isEmpty ? "" : pick.publisher + " · ")\(pick.words.formatted()) 词 · 考研词 \(pick.kaoyan)").lineLimit(1)
                Spacer(minLength: 0)
            }.font(.system(size: 12)).foregroundStyle(Color.soft)
            Text(pick.title).font(.serif(21, 600)).fixedSize(horizontal: false, vertical: true)
            Text(pick.excerpt).font(.serif(15, 400)).lineSpacing(3).foregroundStyle(Color.soft).lineLimit(3)
            Button { busy = pick.id; Haptic.tap(); Task { if owned, let id = pick.articleId { if !store.articles.contains(where: { $0.id == id }) { await store.refresh() }; if store.articles.contains(where: { $0.id == id }) { store.open(id) } } else { await store.addPick(pick) }; busy = nil } } label: {
                HStack(spacing: 6) { if busy == pick.id { ProgressView().controlSize(.small) } else { Image(systemName: owned ? "book" : "plus") }; Text(owned ? "阅读" : "加入文章库") }.font(.system(size: 14, weight: .semibold)).padding(.horizontal, 14).frame(height: 36)
                    .foregroundStyle(owned ? Color.paper : Color.ink).background(owned ? Color.ink : .clear, in: Capsule()).overlay(Capsule().strokeBorder(owned ? .clear : Color.line))
            }.buttonStyle(PressStyle()).padding(.top, 2)
        }
        .foregroundStyle(Color.ink).panel()
        .contextMenu { if manage { Button("从今日精选删除", systemImage: "trash", role: .destructive) { Task { await store.deletePicks([pick.id]) } } } }
    }
}

struct AddArticle: View {
    @Environment(Store.self) private var store
    @State private var url = ""
    @State private var draft = Draft()
    @State private var choosing = false
    @State private var busy = false
    @State private var error = ""
    @State private var manual = false
    private var words: Int { ArticleText.words(in: draft.content).count }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    HStack(spacing: 8) {
                        TextField("粘贴文章网址", text: $url).keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled().submitLabel(.go).onSubmit(importURL).field()
                        Button { if url.isEmpty, let text = UIPasteboard.general.string { url = text.trimmingCharacters(in: .whitespacesAndNewlines) }; importURL() } label: { Group { if busy, !manual { ProgressView().tint(Color.paper) } else { Image(systemName: url.isEmpty ? "doc.on.clipboard" : "arrow.right").font(.system(size: 17, weight: .semibold)) } }.frame(width: 48, height: 48).foregroundStyle(Color.paper).background(Color.ink, in: RoundedRectangle(cornerRadius: 13, style: .continuous)) }
                            .buttonStyle(PressStyle()).disabled(busy).accessibilityLabel(url.isEmpty ? "粘贴并导入" : "导入")
                    }
                    Text(error.isEmpty ? "自动提取标题、正文和出处，去掉广告" : error).font(.system(size: 13)).foregroundStyle(error.isEmpty ? Color.soft : Color.alarm)
                    HStack(spacing: 8) { tile("PDF / DOCX / TXT", "doc.badge.plus") { choosing = true }; tile("粘贴正文", "text.append") { withAnimation(.snappy) { manual = true } } }.padding(.top, 10)
                    if manual { form.transition(.opacity.combined(with: .offset(y: 14))) }
                }.padding(.horizontal, 20).padding(.vertical, 16).frame(maxWidth: 680).frame(maxWidth: .infinity)
            }
            .foregroundStyle(Color.ink).scrollDismissesKeyboard(.interactively).page()
            .navigationTitle("添加文章").navigationBarTitleDisplayMode(.inline)
            .fileImporter(isPresented: $choosing, allowedContentTypes: [.pdf, .plainText, UTType(filenameExtension: "docx") ?? .data]) { result in if case .success(let file) = result { read(file) } }
        }
    }
    private func tile(_ name: String, _ symbol: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) { VStack(spacing: 8) { Image(systemName: symbol).font(.system(size: 21, weight: .light)); Text(name).font(.system(size: 13, weight: .medium)) }.frame(maxWidth: .infinity, minHeight: 88).overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(Color.line, style: StrokeStyle(lineWidth: 1.2, dash: [5, 4]))) }.buttonStyle(PressStyle())
    }
    private var form: some View {
        VStack(spacing: 10) {
            TextField("标题", text: $draft.title, axis: .vertical).field()
            HStack(spacing: 8) { TextField("简称（留空自动起）", text: $draft.shortTitle).field(); TextField("出处", text: $draft.publisher).field() }
            HStack(spacing: 8) { TextField("日期 2026-12-01", text: $draft.date).keyboardType(.numbersAndPunctuation).field(); TextField("原文链接", text: $draft.url).keyboardType(.URL).textInputAutocapitalization(.never).field() }
            TextField("正文，段落之间空一行", text: $draft.content, axis: .vertical).font(Font(Face.headline(16, weight: 400))).lineLimit(8...16).padding(14).overlay(RoundedRectangle(cornerRadius: 13, style: .continuous).strokeBorder(Color.line)).accessibilityIdentifier("content")
            Button(action: create) { if busy { ProgressView().tint(Color.paper) } else { Text(words > 0 ? "开始阅读 · \(words.formatted()) 词" : "开始阅读") } }.buttonStyle(SolidButton()).disabled(busy || draft.title.trimmingCharacters(in: .whitespaces).isEmpty || words == 0)
        }.padding(.top, 8)
    }
    private func importURL() {
        guard !url.isEmpty, !busy else { return }
        busy = true; error = ""
        Task { do { try await store.importURL(url) } catch { self.error = error.localizedDescription }; busy = false }
    }
    private func create() { busy = true; error = ""; Task { do { try await store.create(draft) } catch { self.error = error.localizedDescription }; busy = false } }
    private func read(_ file: URL) {
        busy = true; error = ""
        Task {
            do { let found = try await Task.detached { try Importer.read(file) }.value; withAnimation(.snappy) { draft = found; manual = true } }
            catch { self.error = error.localizedDescription }
            busy = false
        }
    }
}
