import Foundation

/// `shared` accounts are the same as on 手迹; `login` is the name their password was made with.
struct Account: Codable, Equatable { var username: String; var isAdmin: Bool; var shared: Bool?; var login: String?; var fixedPassword: Bool? }

struct Article: Codable, Identifiable, Equatable, Hashable {
    var id: Int
    var title: String
    var shortTitle: String?
    var content: String
    var createdAt: String
    var label: String { let short = (shortTitle ?? "").trimmingCharacters(in: .whitespaces); return short.isEmpty ? title : short }

    static let sample = Article(id: 0, title: "A Small Habit That Changes How We Learn", shortTitle: "示例文章", content: """
    Learning a language is rarely the result of one dramatic breakthrough. More often, it grows from small moments of attention repeated every day.

    When you pause at an unfamiliar word, notice how it works inside a sentence, and return to it later, you are building a durable memory. The goal is not to collect as many words as possible, but to understand them in living contexts.

    A good reading habit turns curiosity into progress. Each sentence becomes a place to observe rhythm, meaning, and structure. Over time, what once felt difficult begins to feel familiar.
    """, createdAt: "")
}

struct Related: Codable, Hashable { var word: String; var translation: String }

struct Word: Codable, Identifiable, Equatable, Hashable {
    var id: Int
    var articleId: Int?
    var text: String
    var translation: String
    var context: String?
    var articleTitle: String?
    var createdAt: String?
    var syncStatus: String?
    var syncError: String?
    var similarJson: String?
    var lookalikeJson: String?
    var reviewedAt: String?
    var reviewCount: Int?
    var srsStability: Double?
    var srsDifficulty: Double?

    var isPhrase: Bool { text.contains(" ") }
    var isSynced: Bool { syncStatus == "synced" }
    var similar: [Related]? { Self.parse(similarJson) }
    var lookalike: [Related]? { Self.parse(lookalikeJson) }
    var recall: Double? { Memory.recall(stability: srsStability, reviewedAt: Stamp.parse(reviewedAt)) }
    private static func parse(_ json: String?) -> [Related]? { json.flatMap { try? JSONDecoder().decode([Related].self, from: Data($0.utf8)) }.map { Array($0.prefix(5)) } }
}

struct Sentence: Codable, Identifiable, Equatable, Hashable {
    var id: Int
    var articleId: Int?
    var text: String
    var translation: String
    var articleTitle: String?
    var createdAt: String?
}

struct Library: Codable { var articles: [Article]; var words: [Word]; var sentences: [Sentence] }

struct Pick: Codable, Identifiable, Equatable {
    var id: Int
    var title: String
    var shortTitle: String
    var publisher: String
    var publishedDate: String
    var words: Int
    var kaoyan: Int
    var excerpt: String
    var articleId: Int?
}
struct PickList: Codable, Equatable { var date: String?; var isToday: Bool; var canManage: Bool?; var picks: [Pick] }

struct Review: Codable, Equatable {
    struct Day: Codable, Equatable, Identifiable { var day: String; var good: Int; var again: Int; var id: String { day } }
    struct Stages: Codable, Equatable { var fresh: Int; var learning: Int; var familiar: Int; var mastered: Int }
    struct Hard: Codable, Equatable, Identifiable { var id: Int; var text: String; var translation: String; var lapses: Int; var recall: Double? }
    struct Today: Codable, Equatable { var good: Int; var again: Int }
    var days: [Day]
    var today: Today
    var weekRecall: Double?
    var weekTotal: Int
    var streak: Int
    var due: Int
    var cards: Int
    var totalTurns: Int
    var memory: Stages
    var hardest: [Hard]
}
struct Stats: Codable, Equatable {
    struct Day: Codable, Equatable, Identifiable { var day: String; var seconds: Int; var articlesRead: Int; var words: Int; var sentences: Int; var imported: Int; var id: String { day } }
    struct Top: Codable, Equatable, Identifiable { var id: Int; var title: String; var shortTitle: String?; var seconds: Int }
    var review: Review?
    var phraseReview: Review?
    var today: String
    var days: [Day]
    var streak: Int
    var todaySeconds: Int
    var weekSeconds: Int
    var totalSeconds: Int
    var totalDays: Int
    var topArticles: [Top]
}

struct AIConnection: Codable, Equatable { var connected: Bool; var shared: Bool?; var endpoint: String?; var model: String?; var thinkingMode: String? }
struct SharedKey: Codable, Equatable { var configured: Bool; var last4: String?; var setAt: String? }
struct Friend: Codable, Identifiable, Equatable { var username: String; var createdAt: String; var id: String { username } }
struct Credentials: Codable, Equatable { var username: String; var password: String; var importToken: String }

struct Provider: Identifiable, Hashable {
    var id: String, name: String, endpoint: String, models: [String], keyURL: String, thinking: Bool
    static let all = [
        Provider(id: "deepseek", name: "DeepSeek", endpoint: "https://api.deepseek.com/chat/completions", models: ["deepseek-flash", "deepseek-v4-pro"], keyURL: "https://platform.deepseek.com/api_keys", thinking: true),
        Provider(id: "qwen", name: "通义千问", endpoint: "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions", models: ["qwen-plus", "qwen-flash", "qwen-max"], keyURL: "https://bailian.console.aliyun.com/", thinking: true),
        Provider(id: "kimi", name: "Kimi", endpoint: "https://api.moonshot.cn/v1/chat/completions", models: ["kimi-k2.6", "kimi-k3"], keyURL: "https://platform.moonshot.cn/console/api-keys", thinking: false),
        Provider(id: "glm", name: "智谱 GLM", endpoint: "https://open.bigmodel.cn/api/paas/v4/chat/completions", models: ["glm-5.1", "glm-4-flash"], keyURL: "https://bigmodel.cn/usercenter/proj-mgmt/apikeys", thinking: true),
        Provider(id: "openai", name: "OpenAI", endpoint: "https://api.openai.com/v1/chat/completions", models: ["gpt-5-mini", "gpt-5.5"], keyURL: "https://platform.openai.com/api-keys", thinking: false),
        Provider(id: "custom", name: "自定义", endpoint: "", models: [], keyURL: "", thinking: false),
    ]
    static func of(_ endpoint: String) -> Provider { all.first { !$0.endpoint.isEmpty && $0.endpoint == endpoint } ?? all.last! }
}

/// Dates come from the server in UTC; days are counted in Taipei time, like the site.
enum Stamp {
    static let zone = TimeZone(identifier: "Asia/Taipei")!
    static func parse(_ value: String?) -> Date? {
        guard let value, value.count >= 10 else { return nil }
        let text = value.contains("T") ? value : value.replacingOccurrences(of: " ", with: "T") + "Z"
        if let date = ISO8601DateFormatter().date(from: text) { return date }
        let precise = ISO8601DateFormatter(); precise.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return precise.date(from: text)
    }
    static func now() -> String { ISO8601DateFormatter().string(from: .now) }
    static func short(_ value: String?) -> String {
        guard let date = parse(value) else { return "" }
        var calendar = Calendar(identifier: .gregorian); calendar.timeZone = zone
        let parts = calendar.dateComponents([.month, .day], from: date)
        return "\(parts.month!)月\(parts.day!)日"
    }
    /// "2026-12-23" → "12月23日"
    static func day(_ day: String, today: String? = nil) -> String {
        if day == today { return "今天" }
        let parts = day.split(separator: "-").compactMap { Int($0) }
        return parts.count == 3 ? "\(parts[1])月\(parts[2])日" : day
    }
    static func weekday(_ day: String) -> String {
        guard let date = parse(day + "T00:00:00Z") else { return "" }
        var calendar = Calendar(identifier: .gregorian); calendar.timeZone = TimeZone(identifier: "UTC")!
        return ["周日", "周一", "周二", "周三", "周四", "周五", "周六"][calendar.component(.weekday, from: date) - 1]
    }
}
