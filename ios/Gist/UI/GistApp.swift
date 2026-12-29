import SwiftUI

@main
struct GistApp: App {
    @State private var store = Store()
    init() {
        let bar = UINavigationBar.appearance()
        bar.largeTitleTextAttributes = [.font: Face.headline(34), .foregroundColor: Ink.text]
        bar.titleTextAttributes = [.font: Face.headline(18), .foregroundColor: Ink.text]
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
                    if let undo = toast.undo { Button("撤销") { undo(); withAnimation(.snappy) { store.toast = nil } }.font(.system(size: 14, weight: .semibold)).buttonStyle(PressStyle()).padding(.leading, 4) }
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
    @State private var again = ""
    @State private var code = ""
    @State private var joining = false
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
                    TextField(joining ? "给自己起个账号名" : "账号", text: $username).textContentType(.username).textInputAutocapitalization(.never).autocorrectionDisabled().focused($focus, equals: 0).submitLabel(.next).onSubmit { focus = 1 }.field().accessibilityIdentifier("username")
                    SecureField(joining ? "密码，至少 8 位" : "密码", text: $password).textContentType(joining ? .newPassword : .password).focused($focus, equals: 1).submitLabel(joining ? .next : .go).onSubmit { if joining { focus = 2 } else { signIn() } }.field().accessibilityIdentifier("password")
                    if joining {
                        SecureField("再输一遍密码", text: $again).textContentType(.newPassword).focused($focus, equals: 2).submitLabel(.next).onSubmit { focus = 3 }.field().accessibilityIdentifier("again")
                        TextField("邀请码", text: $code).textInputAutocapitalization(.never).autocorrectionDisabled().focused($focus, equals: 3).submitLabel(.go).onSubmit(signIn).field().accessibilityIdentifier("code")
                    }
                    Text(error).font(.system(size: 13)).foregroundStyle(Color.alarm).frame(minHeight: 20)
                    Button(action: signIn) { if busy { ProgressView().tint(Color.paper) } else { Text(joining ? "注册" : "登录") } }.buttonStyle(SolidButton()).disabled(!ready || busy).accessibilityIdentifier("signin")
                    Button(joining ? "已有账号？去登录" : "没有账号？用邀请码注册") { withAnimation(.snappy(duration: 0.3)) { joining.toggle(); error = "" } }
                        .font(.system(size: 15)).foregroundStyle(Color.soft).frame(minHeight: 44).accessibilityIdentifier("turn")
                }
                .modifier(Shake(turns: CGFloat(shake)))
                .offset(y: shown ? 0 : 18).opacity(shown ? 1 : 0)
                Text("手迹、Gist、词典是同一个账号").font(.system(size: 12)).foregroundStyle(Color.soft).padding(.top, 14)
            }
            .foregroundStyle(Color.ink).frame(maxWidth: 360).padding(.horizontal, 28).padding(.top, 96).frame(maxWidth: .infinity)
        }
        .scrollDismissesKeyboard(.interactively).page()
        .onAppear { withAnimation(.spring(duration: 0.9, bounce: 0.22)) { shown = true } }
    }
    private var ready: Bool { !username.isEmpty && !password.isEmpty && (!joining || !again.isEmpty && !code.isEmpty) }
    private func signIn() {
        guard ready, !busy else { return }
        if joining, password.count < 8 { error = "密码至少 8 位"; return }
        if joining, password != again { error = "两次密码不一样"; return }
        busy = true; error = ""; focus = nil
        Task {
            do { try await store.signIn(username.trimmingCharacters(in: .whitespaces).lowercased(), password, code: joining ? code : nil); Haptic.done() }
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
