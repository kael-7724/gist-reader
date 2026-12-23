import Foundation

struct ArticleSource: Equatable { var publisher: String, date: String, url: URL? }
enum SelectionKind: String, Codable { case word, phrase, sentence }

/// Everything that reads the plain text of an article: its source line, paragraphs, words and marks.
enum ArticleText {
    private static func regex(_ pattern: String, _ options: NSRegularExpression.Options = []) -> NSRegularExpression { try! NSRegularExpression(pattern: pattern, options: options) }
    private static let footer = regex(#"\n+\s*(?:Daily reading \| \d{4}-\d{2}-\d{2}\s*\n\s*)?([^\n|]{1,80}?) \| (\d{4}-\d{2}-\d{2})(?:\s*\n\s*(https?://\S+))?\s*$"#)
    static let wordPattern = regex(#"[A-Za-z]+(?:['’-][A-Za-z]+)*"#)
    private static let singleWord = regex(#"^[A-Za-z]+(?:['’-][A-Za-z]+)*$"#)

    /// Articles can end with "publisher | date" and the source link; that is shown under the title, not as text to read.
    static func split(_ content: String) -> (body: String, source: ArticleSource?) {
        let text = content as NSString
        guard let match = footer.firstMatch(in: content, range: NSRange(location: 0, length: text.length)) else { return (content, nil) }
        let part: (Int) -> String = { match.range(at: $0).location == NSNotFound ? "" : text.substring(with: match.range(at: $0)) }
        var body = text.substring(to: match.range.location)
        while let last = body.last, last.isWhitespace { body.removeLast() }
        return (body, ArticleSource(publisher: part(1).trimmingCharacters(in: .whitespaces), date: part(2), url: URL(string: part(3))))
    }

    static func paragraphs(_ body: String) -> [String] {
        let text = body as NSString
        var result: [String] = [], start = 0
        for gap in regex(#"\n{2,}"#).matches(in: body, range: NSRange(location: 0, length: text.length)) {
            result.append(text.substring(with: NSRange(location: start, length: gap.range.location - start)))
            start = gap.range.upperBound
        }
        result.append(text.substring(from: start))
        return result.filter { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    }

    static func words(in text: String) -> [NSRange] { wordPattern.matches(in: text, range: NSRange(location: 0, length: (text as NSString).length)).map(\.range) }

    static func count(_ body: String, exam: Set<String>, lemmas: Lemmatizer) -> (words: Int, minutes: Int, exam: Int) {
        let text = body as NSString, ranges = words(in: body)
        var found = Set<String>()
        for range in ranges { let word = text.substring(with: range).lowercased(); if !found.contains(word), lemmas.isKnown(word, in: exam) { found.insert(word) } }
        return (ranges.count, max(1, Int((Double(ranges.count) / 180).rounded())), found.count)
    }

    /// A short line with no closing punctuation, such as "Outsourcing cognition", is a subheading.
    static func isSubheading(_ text: String) -> Bool {
        let line = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !line.isEmpty, !line.contains("\n"), line.count <= 70, line.split(whereSeparator: \.isWhitespace).count <= 10,
              let first = line.first, first.isASCII && first.isUppercase || "“\"‘'".contains(first), let last = line.last else { return false }
        return !".,;:!?…”\"’)".contains(last)
    }

    /// Longest first and never overlapping, like the site.
    static func matches(of needles: [String], in text: String, wholeWords: Bool) -> [NSRange] {
        var found: [NSRange] = []
        let lower = text.lowercased()
        for needle in needles.sorted(by: { $0.count > $1.count }) {
            let parts = needle.split(whereSeparator: \.isWhitespace).map(String.init)
            guard let first = parts.first, needle.count <= 1200 else { continue }
            // A quick look before building a pattern: most saved phrases are not in this paragraph.
            guard lower.contains(first.lowercased().replacingOccurrences(of: "’", with: "'")) || first.contains("'") || first.contains("’") else { continue }
            let body = parts.map { NSRegularExpression.escapedPattern(for: $0).replacingOccurrences(of: "[’']", with: "['’]", options: .regularExpression) }.joined(separator: #"\s+"#)
            guard let pattern = try? NSRegularExpression(pattern: wholeWords ? "(?<![A-Za-z])\(body)(?![A-Za-z])" : body, options: .caseInsensitive) else { continue }
            for match in pattern.matches(in: text, range: NSRange(location: 0, length: (text as NSString).length)) where !found.contains(where: { NSIntersectionRange($0, match.range).length > 0 }) { found.append(match.range) }
        }
        return found.sorted { $0.location < $1.location }
    }

    static func trimToLetters(_ text: String) -> String {
        let letter: (Character) -> Bool = { $0.isASCII && $0.isLetter }
        guard let start = text.firstIndex(where: letter), let end = text.lastIndex(where: letter) else { return "" }
        return String(text[start...end])
    }

    /// One word goes to the word book, 2–4 plain words to the phrase book, anything longer to the sentence book.
    static func kind(of selected: String) -> SelectionKind {
        if singleWord.firstMatch(in: selected, range: NSRange(location: 0, length: (selected as NSString).length)) != nil { return .word }
        let core = trimToLetters(selected)
        let count = core.split(separator: " ").count
        let plain = core.allSatisfy { ($0.isASCII && $0.isLetter) || "'’ -".contains($0) }
        return (2...4).contains(count) && plain ? .phrase : .sentence
    }

    static func collapse(_ text: String) -> String { text.split(whereSeparator: \.isWhitespace).joined(separator: " ") }

    /// About 90 characters either side, so a word is translated in the sentence it came from.
    static func context(for selected: String, at range: NSRange, in body: String) -> String {
        let text = body as NSString
        let start = max(0, range.location - 90), end = min(text.length, range.upperBound + 90)
        guard start < end else { return selected }
        return collapse(text.substring(with: text.rangeOfComposedCharacterSequences(for: NSRange(location: start, length: end - start))))
    }

    static func normalizePhrase(_ text: String) -> String { trimToLetters(collapse(text.replacingOccurrences(of: "’", with: "'"))).lowercased() }
}
