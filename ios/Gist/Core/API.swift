import CommonCrypto
import Foundation

struct APIError: LocalizedError {
    var message: String, status = 0
    var errorDescription: String? { message }
    var isOffline: Bool { status == 0 }
    /// The server says the account needs a model or a key before it can translate.
    var needsAI: Bool { ["API Key", "连接 AI", "余额", "模型"].contains(where: message.contains) }
}

/// Talks to the same endpoints as the website. The session is the site's own year-long cookie.
final class API: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    static let shared = API()
    static let signedOut = Notification.Name("GistSignedOut")
    let base: URL
    private var session: URLSession!

    override init() {
        var address = "https://gist.kkpcenluv.fun"
        #if DEBUG
        if let test = ProcessInfo.processInfo.environment["GIST_BASE_URL"] { address = test }
        #endif
        base = URL(string: address)!
        super.init()
        let config = URLSessionConfiguration.default
        config.timeoutIntervalForRequest = 60
        config.httpCookieStorage = .shared
        config.urlCache = nil
        config.httpAdditionalHeaders = ["Accept": "application/json", "User-Agent": "GistApp/2.0 (iOS)"]
        session = URLSession(configuration: config, delegate: self, delegateQueue: nil)
    }

    var hasCookie: Bool { HTTPCookieStorage.shared.cookies(for: base)?.contains { $0.name == "gist_session" } ?? false }
    func clearCookie() { HTTPCookieStorage.shared.cookies(for: base)?.forEach(HTTPCookieStorage.shared.deleteCookie) }

    // Sign-in answers with a redirect; the status alone says whether it worked, so it is never followed.
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest) async -> URLRequest? { nil }

    private func send(_ request: URLRequest) async throws -> (Data, Int) {
        do {
            let (data, response) = try await session.data(for: request)
            return (data, (response as? HTTPURLResponse)?.statusCode ?? 0)
        } catch is CancellationError { throw CancellationError() }
        catch let error as URLError where error.code == .cancelled { throw CancellationError() }
        catch let error as URLError where error.code == .timedOut { throw APIError(message: "等太久了，稍后再试") }
        catch { throw APIError(message: "网络连不上") }
    }

    func request(_ method: String, _ path: String, body: Data? = nil) async throws -> Data {
        var request = URLRequest(url: URL(string: path, relativeTo: base)!)
        request.httpMethod = method
        if let body { request.httpBody = body; request.setValue("application/json", forHTTPHeaderField: "Content-Type") }
        let (data, status) = try await send(request)
        if status == 401 { await MainActor.run { NotificationCenter.default.post(name: Self.signedOut, object: nil) }; throw APIError(message: "请重新登录", status: 401) }
        guard (200..<300).contains(status) else {
            struct Failure: Decodable { var error: String? }
            throw APIError(message: (try? JSONDecoder().decode(Failure.self, from: data))?.error ?? "服务器出错了（\(status)）", status: status)
        }
        return data
    }

    func get<T: Decodable>(_ path: String, as type: T.Type = T.self) async throws -> T { try decode(try await request("GET", path)) }

    @discardableResult
    func send<T: Decodable>(_ method: String, _ path: String, _ body: some Encodable, as type: T.Type = T.self) async throws -> T {
        try decode(try await request(method, path, body: JSONEncoder().encode(body)))
    }
    func delete(_ path: String) async throws { _ = try await request("DELETE", path) }

    private func decode<T: Decodable>(_ data: Data) throws -> T {
        do { return try JSONDecoder().decode(T.self, from: data) }
        catch { throw APIError(message: "服务器返回的内容看不懂", status: 200) }
    }

    /// Shared accounts are the ones from 手迹: the password goes through 600,000 rounds here and only the result is sent.
    static func derive(_ name: String, _ password: String) -> String {
        let plain = password.precomposedStringWithCompatibilityMapping
        let salt = Array("shouji|\(name.precomposedStringWithCompatibilityMapping.trimmingCharacters(in: .whitespacesAndNewlines).lowercased())".utf8)
        var out = [UInt8](repeating: 0, count: 32)
        CCKeyDerivationPBKDF(CCPBKDFAlgorithm(kCCPBKDF2), plain, plain.utf8.count, salt, salt.count, CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256), 600_000, &out, out.count)
        return out.map { String(format: "%02x", $0) }.joined()
    }

    func login(username: String, password: String) async throws {
        let key = await Task.detached { Self.derive(username, password) }.value
        // The plain password is only sent when the name is not a shared account: Gist's own older accounts need it.
        do { try await login(["username": username, "key": key].merging(username == "admin" ? ["password": password] : [:]) { a, _ in a }) }
        catch let error as APIError where error.status == 401 { try await login(["username": username, "key": key, "password": password, "act": "old"]) }
    }

    /// The invite code is all it takes. The new account works on 手迹 as well.
    func register(username: String, password: String, code: String) async throws {
        let key = await Task.detached { Self.derive(username, password) }.value
        try await login(["act": "join", "username": username, "key": key, "code": code])
    }

    private func login(_ fields: [String: String]) async throws {
        var request = URLRequest(url: base.appending(path: "login"))
        request.httpMethod = "POST"
        request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        var allowed = CharacterSet.alphanumerics; allowed.insert(charactersIn: "-._~")
        let encode: (String) -> String = { $0.addingPercentEncoding(withAllowedCharacters: allowed) ?? "" }
        request.httpBody = Data((fields.map { "\($0.key)=\(encode($0.value))" } + ["next=%2F"]).joined(separator: "&").utf8)
        let (data, status) = try await send(request)
        switch status {
        case 303 where hasCookie: return
        case 401: throw APIError(message: "账号或密码不对", status: 401)
        default:
            struct Failure: Decodable { var error: String? }
            throw APIError(message: (try? JSONDecoder().decode(Failure.self, from: data))?.error ?? (status == 429 ? "登录失败次数太多，请 15 分钟后再试" : "登录没有成功，稍后再试"), status: status)
        }
    }
}

struct Empty: Codable {}
