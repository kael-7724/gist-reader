import Foundation

/// English lemmas, a port of wink-lemmatizer (WordNet's Morphy) so the app marks and files words exactly as the website does.
/// The data files are exported from the same lexicon; `ios/Tests` compares both on every word.
final class Lemmatizer: @unchecked Sendable {
    private struct Kind: OptionSet { let rawValue: UInt8; static let adjective = Kind(rawValue: 1), verb = Kind(rawValue: 2), noun = Kind(rawValue: 4) }
    private var lexicon: [String: Kind] = [:]
    private var exceptions: [Character: [String: String]] = ["a": [:], "v": [:], "n": [:]]
    private var cache: [String: [String]] = [:]
    private let lock = NSLock()

    init(lexicon text: String, exceptions list: String) {
        lexicon.reserveCapacity(76_000)
        for line in text.split(separator: "\n") {
            guard let flag = line.last?.wholeNumberValue else { continue }
            lexicon[String(line.dropLast())] = Kind(rawValue: UInt8(flag))
        }
        for line in list.split(separator: "\n") {
            let parts = line.split(separator: " ", maxSplits: 2)
            if parts.count == 3, let kind = parts[0].first { exceptions[kind]?[String(parts[1])] = String(parts[2]) }
        }
    }

    private func has(_ word: String, _ kind: Kind) -> Bool { lexicon[word]?.contains(kind) ?? false }

    private func adjective(_ word: String) -> String {
        if let found = exceptions["a"]?[word] { return found }
        guard let stem = word.trimming("est") ?? word.trimming("er") else { return word }
        if has(stem, .adjective) { return stem }
        return has(stem + "e", .adjective) ? stem + "e" : word
    }

    private func verb(_ word: String) -> String {
        if let found = exceptions["v"]?[word] { return found }
        if let stem = word.trimming("s"), has(stem, .verb) { return stem }
        if let stem = word.trimming("ies"), has(stem + "y", .verb) { return stem + "y" }
        if let stem = word.trimming("es") ?? word.trimming("ed") ?? word.trimming("ing") {
            if has(stem, .verb) { return stem }
            if has(stem + "e", .verb) { return stem + "e" }
        }
        return word
    }

    private static let nounEndings = [("s", ""), ("ses", "s"), ("xes", "x"), ("zes", "s"), ("ves", "f"), ("ches", "ch"), ("shes", "sh"), ("men", "man"), ("ies", "y")]
    private func noun(_ word: String) -> String {
        if let found = exceptions["n"]?[word] { return found }
        for (ending, replacement) in Self.nounEndings {
            // The original skips replacements that keep the length, such as "women" → "woman".
            if ending.count != replacement.count, let stem = word.trimming(ending), has(stem + replacement, .noun) { return stem + replacement }
        }
        return word
    }

    static func normalize(_ value: String) -> String {
        let lower = value.precomposedStringWithCompatibilityMapping.lowercased().replacingOccurrences(of: "’", with: "'")
        let isLetter: (Character) -> Bool = { ("a"..."z").contains($0) }
        guard let start = lower.firstIndex(where: isLetter), let end = lower.lastIndex(where: { isLetter($0) || $0 == "'" }), start <= end else { return "" }
        return String(lower[start...end])
    }

    /// Possible base forms, best guess first; the word itself comes last.
    func candidates(_ value: String) -> [String] {
        lock.lock(); defer { lock.unlock() }
        if let hit = cache[value] { return hit }
        let word = Self.normalize(value)
        var result: [String] = []
        if !word.isEmpty {
            for lemma in [verb(word), noun(word), adjective(word)].map(Self.normalize) where !lemma.isEmpty && lemma != word && !result.contains(lemma) { result.append(lemma) }
            result.append(word)
        }
        cache[value] = result
        return result
    }

    func isKnown(_ word: String, in set: Set<String>) -> Bool { candidates(word).contains(where: set.contains) }
}

private extension String {
    func trimming(_ suffix: String) -> String? { hasSuffix(suffix) ? String(dropLast(suffix.count)) : nil }
}
