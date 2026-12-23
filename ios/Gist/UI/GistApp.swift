import SwiftUI

@main
struct GistApp: App {
    @State private var store = Store()
    init() {
        let bar = UINavigationBar.appearance()
        bar.largeTitleTextAttributes = [.font: Face.serif(34, weight: 500), .foregroundColor: Ink.text]
        bar.titleTextAttributes = [.font: Face.serif(18, weight: 500), .foregroundColor: Ink.text]
    }
    var body: some Scene { WindowGroup { Root().environment(store).tint(.ink) } }
}

struct Root: View {
    @Environment(Store.self) private var store
    @Environment(\.scenePhase) private var scene
    @AppStorage("appearance") private var appearance = Appearance.system
    @State private var table: CardSession?

    var body: some View {
        ZStack {
            Color.paper.ignoresSafeArea()
            switch store.phase {
            case .starting: Image("Mark").resizable().frame(width: 64, height: 64).foregroundStyle(Color.ink)
            case .signedOut: LoginView().transition(.opacity)
            case .ready: Tabs(table: $table).transition(.opacity)
            }
            if let session = table { CardTableScreen(session: session) { table = nil }.id(session.id) }
        }
        .animation(.easeInOut(duration: 0.35), value: store.phase)
        .overlay(alignment: .top) { ToastView() }
        .task { appearance.apply(); TouchSpy.install(); await store.start() }
        .onChange(of: scene) { _, now in if now == .active { appearance.apply(); TouchSpy.install(); if store.phase == .ready, store.loaded { Task { await store.refresh() } } } }
    }
}

struct Tabs: View {
    @Environment(Store.self) private var store
    @Binding var table: CardSession?
    var body: some View {
        @Bindable var store = store
        TabView(selection: $store.tab) {
            ReaderScreen().tabItem { Label("阅读", systemImage: "book") }.tag(Tab.read)
            WordBook(phrases: false, table: $table).tabItem { Label("单词", systemImage: "bookmark") }.tag(Tab.words)
            WordBook(phrases: true, table: $table).tabItem { Label("词组", systemImage: "square.stack") }.tag(Tab.phrases)
            SentenceBook().tabItem { Label("句子", systemImage: "text.quote") }.tag(Tab.sentences)
            StatsScreen().tabItem { Label("统计", systemImage: "chart.bar") }.tag(Tab.stats)
        }
        .shrinkingTabBar()
        .sheet(item: $store.sheet) { sheet in
            Group {
                switch sheet {
                case .library: LibrarySheet()
                case .add: AddArticle()
                case .picks: PicksSheet()
                case .settings: SettingsScreen()
                }
            }
            .environment(store).tint(.ink).presentationBackground(Color.paper).presentationDragIndicator(.visible)
            .overlay(alignment: .top) { ToastView() }
        }
    }
}

struct ToastView: View {
    @Environment(Store.self) private var store
    var body: some View {
        ZStack {
            if let toast = store.toast {
                HStack(spacing: 9) {
                    if let symbol = toast.symbol { Image(systemName: symbol).font(.system(size: 13, weight: .semibold)) }
                    Text(toast.text).font(.system(size: 14, weight: .medium)).lineLimit(3)
                    if let undo = toast.undo { Button("撤销") { undo(); withAnimation(.snappy) { store.toast = nil } }.font(.system(size: 14, weight: .semibold)).padding(.leading, 4) }
                }
                .foregroundStyle(Color.ink).padding(.horizontal, 17).padding(.vertical, 11).glass(Capsule()).shield("toast").padding(.horizontal, 24).padding(.top, 6)
                .transition(.move(edge: .top).combined(with: .opacity).combined(with: .scale(scale: 0.92)))
                .id(toast.id).accessibilityIdentifier("toast")
                .task(id: toast.id) { try? await Task.sleep(for: .seconds(toast.undo == nil ? 2.2 : 3.2)); if store.toast?.id == toast.id { withAnimation(.snappy) { store.toast = nil } } }
            }
        }
    }
}

struct LoginView: View {
    @Environment(Store.self) private var store
    @State private var username = ""
    @State private var password = ""
    @State private var error = ""
    @State private var busy = false
    @State private var shown = false
    @State private var shake = 0
    @FocusState private var focus: Int?
    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                Image("Mark").resizable().frame(width: 76, height: 76).foregroundStyle(Color.ink)
                    .scaleEffect(shown ? 1 : 1.5).opacity(shown ? 1 : 0).padding(.bottom, 14)
                Text("Gist").font(.serif(34)).padding(.bottom, 44)
                VStack(spacing: 12) {
                    TextField("用户名", text: $username).textContentType(.username).textInputAutocapitalization(.never).autocorrectionDisabled().focused($focus, equals: 0).submitLabel(.next).onSubmit { focus = 1 }.field().accessibilityIdentifier("username")
                    SecureField("密码", text: $password).textContentType(.password).focused($focus, equals: 1).submitLabel(.go).onSubmit(signIn).field().accessibilityIdentifier("password")
                    Text(error).font(.system(size: 13)).foregroundStyle(Color.alarm).frame(minHeight: 20)
                    Button(action: signIn) { if busy { ProgressView().tint(Color.paper) } else { Text("登录") } }.buttonStyle(SolidButton()).disabled(username.isEmpty || password.isEmpty || busy).accessibilityIdentifier("signin")
                }
                .modifier(Shake(turns: CGFloat(shake)))
                .offset(y: shown ? 0 : 18).opacity(shown ? 1 : 0)
                Text("没有账号？找管理员要一个").font(.system(size: 12)).foregroundStyle(Color.soft).padding(.top, 34)
            }
            .foregroundStyle(Color.ink).frame(maxWidth: 360).padding(.horizontal, 28).padding(.top, 96).frame(maxWidth: .infinity)
        }
        .scrollDismissesKeyboard(.interactively).page()
        .onAppear { withAnimation(.spring(duration: 0.9, bounce: 0.22)) { shown = true } }
    }
    private func signIn() {
        guard !username.isEmpty, !password.isEmpty, !busy else { return }
        busy = true; error = ""; focus = nil
        Task {
            do { try await store.signIn(username.trimmingCharacters(in: .whitespaces).lowercased(), password); Haptic.done() }
            catch { self.error = error.localizedDescription; withAnimation(.linear(duration: 0.4)) { shake += 1 }; UINotificationFeedbackGenerator().notificationOccurred(.error) }
            busy = false
        }
    }
}
struct Shake: GeometryEffect {
    var turns: CGFloat
    var animatableData: CGFloat { get { turns } set { turns = newValue } }
    func effectValue(size: CGSize) -> ProjectionTransform { ProjectionTransform(CGAffineTransform(translationX: 9 * sin(turns * .pi * 6), y: 0)) }
}
