import Foundation

/// How much of the exam word list the reader has met and saved.
struct Coverage {
    struct Entry { let spellings: [String]; let isCore: Bool; let exams: Int }
    struct Meter: Equatable { var value = 0, total = 0 }
    var met = Meter(), saved = Meter(), metCore = Meter(), metBasic = Meter()
    var latest: (title: String, fresh: [(word: String, saved: Bool)])?
    var unseen: [(word: String, exams: Int)] = []

    static func parse(_ text: String) -> [Entry] {
        text.split(separator: "\n").compactMap { line in
            let parts = line.split(separator: " ")
            guard parts.count >= 3, let exams = Int(parts[1]) else { return nil }
            return Entry(spellings: parts.dropFirst(2).map(String.init), isCore: parts[0] == "1", exams: exams)
        }
    }

    /// `articles` run oldest first, so each word is credited to the article where it first appeared.
    init(entries: [Entry], articles: [(title: String, content: String)], savedWords: [String], lemmas: Lemmatizer) {
        var index: [String: Int] = [:]
        for (i, entry) in entries.enumerated() { for spelling in entry.spellings { index[spelling] = i } }
        var memo: [String: Set<Int>] = [:]
        let lookup: (String) -> Set<Int> = { word in
            let key = word.lowercased()
            if let hit = memo[key] { return hit }
            let result = Set(lemmas.candidates(key).compactMap { index[$0] })
            memo[key] = result
            return result
        }
        var metSet = Set<Int>(), fresh: [Int] = []
        for article in articles {
            fresh = []
            let body = ArticleText.split(article.content).body, text = body as NSString
            for range in ArticleText.words(in: body) { for i in lookup(text.substring(with: range)) where metSet.insert(i).inserted { fresh.append(i) } }
        }
        var savedSet = Set<Int>()
        for word in savedWords where !word.contains(" ") { savedSet.formUnion(lookup(word)) }
        let core = entries.filter(\.isCore).count, metCoreCount = metSet.filter { entries[$0].isCore }.count
        met = Meter(value: metSet.count, total: entries.count)
        saved = Meter(value: savedSet.count, total: entries.count)
        metCore = Meter(value: metCoreCount, total: core)
        metBasic = Meter(value: metSet.count - metCoreCount, total: entries.count - core)
        if let last = articles.last { latest = (last.title, fresh.sorted { (entries[$0].exams, $1) > (entries[$1].exams, $0) }.map { (entries[$0].spellings[0], savedSet.contains($0)) }) }
        unseen = entries.indices.lazy.filter { !metSet.contains($0) }.prefix(14).map { (entries[$0].spellings[0], entries[$0].exams) }
    }
}
