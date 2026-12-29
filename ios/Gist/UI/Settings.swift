import SwiftUI

struct SettingsScreen: View {
    @Environment(Store.self) private var store
    @AppStorage("appearance") private var appearance = Appearance.system
    @State private var leaving = false
    var body: some View {
        NavigationStack {
            Form { Group {
                Section {
                    NavigationLink { AISettings() } label: { row("AI 模型", "sparkles", store.ai.connected ? store.ai.shared == true ? "共享 Key" : store.ai.model ?? "" : "未连接") }
                    NavigationLink { MaimemoSettings() } label: { row("墨墨背单词", "icloud.and.arrow.up", store.maimemo ? "已连接" : "未连接") }
                }
                Section { Picker(selection: $appearance) { ForEach(Appearance.allCases) { Text($0.name).tag($0) } } label: { Label("外观", systemImage: "circle.lefthalf.filled") } }
                Section {
                    if store.account?.isAdmin == true { NavigationLink { AdminScreen() } label: { row("账号管理", "person.2", "") } }
                    if store.account?.fixedPassword != true { NavigationLink { PasswordScreen() } label: { row("修改密码", "key", "") } }
                    Button { leaving = true } label: { Label("退出登录", systemImage: "rectangle.portrait.and.arrow.right") }
                } header: { Text(store.account?.username ?? "") }
                Section {} footer: { Text("Gist \(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "")").frame(maxWidth: .infinity) }
            }.listRowBackground(Color.tile) }
            .plain().navigationTitle("设置").navigationBarTitleDisplayMode(.inline)
            .onChange(of: appearance) { _, now in now.apply(from: TouchSpy.last) }
            .confirmationDialog("退出登录？", isPresented: $leaving, titleVisibility: .visible) { Button("退出", role: .destructive) { store.signOut() } }
        }
    }
    private func row(_ name: String, _ symbol: String, _ value: String) -> some View { LabeledContent { Text(value).lineLimit(1) } label: { Label(name, systemImage: symbol) } }
}
extension View { func plain() -> some View { font(.system(size: 16)).foregroundStyle(Color.ink).scrollContentBackground(.hidden).background(Color.paper.ignoresSafeArea()) } }

struct AISettings: View {
    @Environment(Store.self) private var store
    @State private var provider = Provider.all[0]
    @State private var endpoint = ""
    @State private var model = ""
    @State private var key = ""
    @State private var thinking = false
    @State private var models: [String] = []
    @State private var busy = false
    @State private var listing = false
    @State private var message = ""
    private var address: String { provider.id == "custom" ? endpoint.trimmingCharacters(in: .whitespaces) : provider.endpoint }
    private var needsKey: Bool { !store.ai.connected || store.ai.shared == true || address != store.ai.endpoint }

    var body: some View {
        Form { Group {
            Section {
                Picker("服务商", selection: $provider) { ForEach(Provider.all) { Text($0.name).tag($0) } }
                if provider.id == "custom" { TextField("https://…/v1/chat/completions", text: $endpoint).keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled() }
                HStack {
                    TextField("模型名称", text: $model).textInputAutocapitalization(.never).autocorrectionDisabled()
                    Menu { ForEach(Array(NSOrderedSet(array: provider.models + models)) as? [String] ?? [], id: \.self) { name in Button(name) { model = name } }; Divider(); Button("获取完整列表", systemImage: "arrow.down.circle") { list() } } label: { if listing { ProgressView() } else { Image(systemName: "chevron.up.chevron.down") } }
                }
                if provider.thinking { Toggle("联想时深度思考", isOn: $thinking).tint(Color.bar) }
            } footer: { if store.ai.shared == true { Text("现在用的是管理员共享的 Key，可以直接翻译。填自己的 Key 之后就用自己的额度。") } }
            Section {
                SecureField(needsKey ? "粘贴 API Key" : "留空则不变", text: $key).textInputAutocapitalization(.never).autocorrectionDisabled()
                if needsKey, let url = URL(string: provider.keyURL), !provider.keyURL.isEmpty { Link("获取 \(provider.name) API Key", destination: url) }
            } footer: { Text(message).foregroundStyle(Color.alarm) }
            Section {
                Button(action: connect) { HStack { Text(busy ? "正在测试连接" : "保存"); if busy { Spacer(); ProgressView() } } }.disabled(busy || address.isEmpty || model.isEmpty || (needsKey && key.isEmpty))
                if store.ai.connected, store.ai.shared != true { Button("断开", role: .destructive, action: disconnect).foregroundStyle(Color.alarm) }
            }
        }.listRowBackground(Color.tile) }
        .plain().navigationTitle("AI 模型").navigationBarTitleDisplayMode(.inline)
        .onAppear { let now = store.ai; provider = now.endpoint.map(Provider.of) ?? Provider.all[0]; if provider.id == "custom" { endpoint = now.endpoint ?? "" }; model = now.model ?? provider.models.first ?? ""; thinking = now.thinkingMode == "enabled" }
        .onChange(of: provider) { _, next in models = []; if next.endpoint != store.ai.endpoint { model = next.models.first ?? "" } else { model = store.ai.model ?? model } }
    }
    private func connect() {
        busy = true; message = ""
        Task {
            do {
                store.ai = try await store.api.send("POST", "/api/ai/connection", ["endpoint": address, "model": model, "apiKey": key, "thinkingMode": provider.thinking && thinking ? "enabled" : "disabled"])
                key = ""; Haptic.done(); store.say("\(provider.id == "custom" ? "模型" : provider.name) 已连接", symbol: "checkmark")
            } catch { message = error.localizedDescription }
            busy = false
        }
    }
    private func disconnect() { Task { do { try await store.api.delete("/api/ai/connection"); store.ai = try await store.api.get("/api/ai/connection"); store.say(store.ai.shared == true ? "已改用共享 Key" : "已断开") } catch { message = error.localizedDescription } } }
    private func list() {
        struct Answer: Decodable { var models: [String] }
        listing = true; message = ""
        Task { do { let answer: Answer = try await store.api.send("POST", "/api/ai/models", ["endpoint": address, "apiKey": key]); models = answer.models; store.say("找到 \(answer.models.count) 个模型") } catch { message = error.localizedDescription }; listing = false }
    }
}

struct MaimemoSettings: View {
    @Environment(Store.self) private var store
    @State private var token = ""
    @State private var busy = false
    @State private var message = ""
    @State private var leaving = false
    var body: some View {
        Form { Group {
            if store.maimemo {
                Section { Label("已连接", systemImage: "checkmark.icloud"); Button("断开", role: .destructive) { leaving = true }.foregroundStyle(Color.alarm) } footer: { Text("在单词本里一键同步，单词带着释义过去。") }
            } else {
                Section { SecureField("粘贴凭证", text: $token).textInputAutocapitalization(.never).autocorrectionDisabled(); Link("获取凭证", destination: URL(string: "https://open.maimemo.com/open/api/v1/tokens/openapi")!) } footer: { Text(message).foregroundStyle(Color.alarm) }
                Section { Button { run { let _: Empty = try await store.api.send("POST", "/api/maimemo/connection", ["token": token]); token = ""; store.maimemo = true; store.say("墨墨已连接", symbol: "checkmark") } } label: { HStack { Text("连接"); if busy { Spacer(); ProgressView() } } }.disabled(busy || token.isEmpty) }
            }
        }.listRowBackground(Color.tile) }
        .plain().navigationTitle("墨墨背单词").navigationBarTitleDisplayMode(.inline)
        .confirmationDialog("断开墨墨？", isPresented: $leaving, titleVisibility: .visible) { Button("断开", role: .destructive) { run { try await store.api.delete("/api/maimemo/connection"); store.maimemo = false } } } message: { Text("已经同步的单词不受影响") }
    }
    private func run(_ work: @escaping () async throws -> Void) { busy = true; message = ""; Task { do { try await work() } catch { message = error.localizedDescription }; busy = false } }
}

struct PasswordScreen: View {
    @Environment(Store.self) private var store
    @Environment(\.dismiss) private var dismiss
    @State private var current = ""
    @State private var next = ""
    @State private var again = ""
    @State private var message = ""
    @State private var busy = false
    var body: some View {
        Form { Group {
            Section { SecureField("当前密码", text: $current).textContentType(.password); SecureField("新密码，至少 8 位", text: $next).textContentType(.newPassword); SecureField("再输一次", text: $again).textContentType(.newPassword) } footer: { Text(message).foregroundStyle(Color.alarm) }
            Section { Button { save() } label: { HStack { Text("保存"); if busy { Spacer(); ProgressView() } } }.disabled(busy || current.isEmpty || next.count < 8 || again.isEmpty) } footer: { Text("改完之后，其他设备需要重新登录。") }
        }.listRowBackground(Color.tile) }.plain().navigationTitle("修改密码").navigationBarTitleDisplayMode(.inline)
    }
    private func save() {
        guard next == again else { message = "两次输入的新密码不一样"; return }
        busy = true; message = ""
        Task { do {
            var body = ["current": current, "next": next]
            if let account = store.account, account.shared == true {
                let (name, old, new) = (account.login ?? account.username, current, next)
                body = await Task.detached { ["currentKey": API.derive(name, old), "nextKey": API.derive(name, new)] }.value
            }
            let _: Empty = try await store.api.send("POST", "/account/password", body); store.say(store.account?.shared == true ? "密码已修改，手迹也用新密码" : "密码已修改", symbol: "checkmark"); dismiss()
        } catch { message = error.localizedDescription }; busy = false }
    }
}

struct AdminScreen: View {
    @Environment(Store.self) private var store
    @State private var friends: [Friend] = []
    @State private var shared: SharedKey?
    @State private var name = ""
    @State private var key = ""
    @State private var message = ""
    @State private var keyMessage = ""
    @State private var ticket: (title: String, text: String)?
    @State private var resetting: Friend?
    @State private var removing: Friend?
    @State private var busy = false
    @State private var dropping = false
    private struct Order: Encodable { var action: String; var username: String? }
    private struct List_: Decodable { var users: [Friend] }

    var body: some View {
        Form { Group {
            if let ticket {
                Section { Text(ticket.text).font(.system(size: 14)).textSelection(.enabled); ShareLink(item: ticket.text) { Label("发给对方", systemImage: "square.and.arrow.up") }; Button("复制", systemImage: "doc.on.doc") { UIPasteboard.general.string = ticket.text; store.say("已复制") } } header: { Text(ticket.title) } footer: { Text("密码只显示这一次") }
            }
            Section {
                HStack { TextField("用户名", text: $name).textInputAutocapitalization(.never).autocorrectionDisabled(); Button("创建") { order("create", name.trimmingCharacters(in: .whitespaces).lowercased(), "账号已创建") }.disabled(busy || name.count < 2).fontWeight(.semibold) }
            } header: { Text("新建账号") } footer: { message.isEmpty ? Text("小写字母、数字、- 和 _，2–32 位。初始密码和用户名相同。") : Text(message).foregroundStyle(Color.alarm) }
            Section("朋友") {
                if friends.isEmpty { Text("还没有朋友的账号").foregroundStyle(Color.soft) }
                ForEach(friends) { friend in
                    LabeledContent { Menu { Button("重置密码", systemImage: "key") { resetting = friend }; Button("删除账号", systemImage: "trash", role: .destructive) { removing = friend } } label: { Image(systemName: "ellipsis").frame(width: 36, height: 30) } } label: { Text(friend.username).font(.serif(18, 600)); Text(friend.createdAt.prefix(10)).font(.system(size: 12)) }
                }
            }
            Section {
                HStack { SecureField(shared?.configured == true ? "sk-…\(shared?.last4 ?? "")" : "粘贴 API Key", text: $key).textInputAutocapitalization(.never).autocorrectionDisabled(); Button("保存") { saveKey() }.disabled(busy || key.isEmpty).fontWeight(.semibold) }
                if shared?.configured == true { Button("移除", role: .destructive) { dropping = true }.foregroundStyle(Color.alarm) }
            } header: { Text("共享 DeepSeek Key") } footer: { keyMessage.isEmpty ? Text("没填自己 Key 的账号都用这个，费用从它的余额里扣。") : Text(keyMessage).foregroundStyle(Color.alarm) }
        }.listRowBackground(Color.tile) }
        .plain().navigationTitle("账号管理").navigationBarTitleDisplayMode(.inline).task { await load() }
        .confirmationDialog("重置 \(resetting?.username ?? "") 的密码？", isPresented: Binding { resetting != nil } set: { if !$0 { resetting = nil } }, titleVisibility: .visible) { Button("重置") { if let name = resetting?.username { order("reset", name, "密码已重置") } } } message: { Text("旧密码和已登录的设备会立即失效") }
        .confirmationDialog("删除 \(removing?.username ?? "")？", isPresented: Binding { removing != nil } set: { if !$0 { removing = nil } }, titleVisibility: .visible) { Button("删除", role: .destructive) { if let name = removing?.username { order("delete", name, nil) } } } message: { Text("他的文章和单词会一起永久删除，无法恢复") }
        .confirmationDialog("移除共享 Key？", isPresented: $dropping, titleVisibility: .visible) { Button("移除", role: .destructive) { Task { do { let data = try await store.api.request("DELETE", "/api/ai/shared"); shared = try? JSONDecoder().decode(SharedKey.self, from: data) } catch { keyMessage = error.localizedDescription } } } } message: { Text("没有自己 Key 的账号将不能翻译") }
    }
    private func load() async {
        do { friends = (try await store.api.send("POST", "/admin/api", Order(action: "list")) as List_).users; shared = try await store.api.get("/api/ai/shared") } catch { message = error.localizedDescription }
    }
    private func order(_ action: String, _ username: String, _ title: String?) {
        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
        busy = true; message = ""
        Task {
            do {
                if let title {
                    let made: Credentials = try await store.api.send("POST", "/admin/api", Order(action: action, username: username))
                    let site = store.api.base.absoluteString
                    withAnimation { ticket = (title, "Gist 英语精读\n网址：\(site)\n用户名：\(made.username)\n密码：\(made.password)\(action == "create" ? "（第一次在网页登录会让你换一个）" : "")\n\n（可选）让 ChatGPT 每天自动导入文章用的连接地址，不要公开：\n\(site)/connector/\(made.importToken)/mcp") }
                    name = ""
                } else { let _: Empty = try await store.api.send("POST", "/admin/api", Order(action: action, username: username)) }
                await load()
            } catch { message = error.localizedDescription }
            busy = false
        }
    }
    private func saveKey() { busy = true; keyMessage = ""; Task { do { shared = try await store.api.send("PUT", "/api/ai/shared", ["apiKey": key]); key = ""; store.say("已保存", symbol: "checkmark") } catch { keyMessage = error.localizedDescription }; busy = false } }
}
