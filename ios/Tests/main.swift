// Checks the core logic without a simulator: swiftc -O ios/Gist/Core/{Lemma,Memory,ArticleText,Coverage}.swift ios/Tests/main.swift
import Foundation
let root = CommandLine.arguments[1]
func load(_ name: String) -> String { try! String(contentsOfFile: "\(root)/ios/Gist/Resources/\(name).txt", encoding: .utf8) }
var failures = 0
func check(_ ok: Bool, _ label: String) { if !ok { failures += 1; print("FAIL", label) } }

let start = Date()
let lemmas = Lemmatizer(lexicon: load("lexicon"), exceptions: load("exceptions"))
print("lexicon loaded in", Date().timeIntervalSince(start))
let expected = try! String(contentsOfFile: CommandLine.arguments[2], encoding: .utf8)
var compared = 0, wrong = 0
for line in expected.split(separator: "\n") {
    let parts = line.split(separator: "\t", omittingEmptySubsequences: false).map(String.init)
    let mine = lemmas.candidates(parts[0]).joined(separator: ",")
    compared += 1
    if mine != parts[1] { wrong += 1; if wrong < 10 { print("lemma", parts[0], "site:", parts[1], "app:", mine) } }
}
print("lemmas compared", compared, "different", wrong); check(wrong == 0, "lemmas")

let split = ArticleText.split("One.\n\nTwo words here.\n\nThe Guardian | 2026-12-01\nhttps://example.com/a")
check(split.body == "One.\n\nTwo words here." && split.source?.publisher == "The Guardian" && split.source?.url?.absoluteString == "https://example.com/a", "source line")
check(ArticleText.split("No source").source == nil, "no source")
check(ArticleText.paragraphs(split.body) == ["One.", "Two words here."], "paragraphs")
for (text, kind) in [("unfamiliar", SelectionKind.word), ("well-known", .word), ("take over", .phrase), ("take over,", .phrase), ("on the other hand", .phrase), ("this is a longer one", .sentence), ("in 1990 they", .sentence)] { check(ArticleText.kind(of: text) == kind, "kind \(text)") }
check(ArticleText.isSubheading("Outsourcing cognition") && !ArticleText.isSubheading("It ended.") && !ArticleText.isSubheading("lowercase start"), "subheading")
let text = "They take over. Taking over is hard; they’ll Take  Over again."
check(ArticleText.matches(of: ["take over", "over"], in: text, wholeWords: true).map { (text as NSString).substring(with: $0) } == ["take over", "over", "Take  Over"], "phrases")
check(ArticleText.matches(of: ["they'll"], in: text, wholeWords: true).count == 1, "curly quotes")
check(ArticleText.normalizePhrase("“Take  Over,”") == "take over", "normalize")
let first = Memory.next(stability: nil, difficulty: nil, reviewedAt: nil, grade: .good)
check(abs(first.stability - 3.7145) < 1e-9, "first review")
let again = Memory.next(stability: 10, difficulty: 5, reviewedAt: Date(timeIntervalSinceNow: -10 * 86_400), grade: .good)
print("10-day card kept after 10 days →", again); check(again.stability > 25 && again.stability < 40, "growth")
let deck = Memory.deck([("known", 0.97), ("new", nil), ("due", 0.7), ("later", 0.88)] as [(String, Double?)], skip: { _ in false }, recall: { $0.1 }).map(\.0)
check(deck == ["due", "later", "new", "known"], "deck \(deck)")
let coverage = Coverage(entries: Coverage.parse(load("exam-entries")), articles: [("a", "The author argued about memory."), ("b", "Authors influence culture.")], savedWords: ["culture", "take over"], lemmas: lemmas)
print("coverage", coverage.met, coverage.saved, coverage.latest!.fresh, coverage.unseen.prefix(3)); check(coverage.saved.value == 1, "coverage")
print(failures == 0 ? "ALL PASS" : "\(failures) FAILED"); exit(failures == 0 ? 0 : 1)
