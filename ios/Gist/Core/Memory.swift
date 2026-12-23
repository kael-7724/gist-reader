import Foundation

/// The FSRS-4.5 memory model. The server owns the schedule; the app uses the same maths to order the deck and to update a card at once.
enum Memory {
    static let w = [0.4872, 1.4003, 3.7145, 13.8206, 5.1618, 1.2298, 0.8975, 0.031, 1.6474, 0.1367, 1.0461, 2.1072, 0.0793, 0.3246, 1.587, 0.2272, 2.8755]
    static let target = 0.9, deckSize = 30
    enum Grade: String, Codable { case again, good }

    static func retrievability(days: Double, stability: Double) -> Double { pow(1 + 19 / 81 * max(0, days) / stability, -0.5) }

    static func recall(stability: Double?, reviewedAt: Date?, now: Date = .now) -> Double? {
        guard let stability, stability > 0, let reviewedAt else { return nil }
        return retrievability(days: now.timeIntervalSince(reviewedAt) / 86_400, stability: stability)
    }

    static func next(stability: Double?, difficulty: Double?, reviewedAt: Date?, grade: Grade, now: Date = .now) -> (stability: Double, difficulty: Double) {
        let g = grade == .good ? 3.0 : 1.0
        let clamp: (Double) -> Double = { min(10, max(1, $0)) }
        guard let s = stability, s > 0, let d = difficulty, d > 0 else { return (w[Int(g) - 1], clamp(w[4] - (g - 3) * w[5])) }
        let r = recall(stability: s, reviewedAt: reviewedAt, now: now) ?? 1
        let difficulty = clamp(w[7] * w[4] + (1 - w[7]) * (d - w[6] * (g - 3)))
        let stability = grade == .again
            ? min(s, w[11] * pow(d, -w[12]) * (pow(s + 1, w[13]) - 1) * exp(w[14] * (1 - r)))
            : s * (exp(w[8]) * (11 - d) * pow(s, -w[9]) * (exp(w[10] * (1 - r)) - 1) + 1)
        return (max(0.1, stability), difficulty)
    }

    /// Words most likely being forgotten first, then words never turned over, then the rest by recall.
    static func deck<Card>(_ pool: [Card], skip: (Card) -> Bool, recall: (Card) -> Double?) -> [Card] {
        let fresh = pool.filter { !skip($0) }
        let scored = (fresh.isEmpty ? pool : fresh).map { ($0, recall($0)) }
        let due = scored.filter { ($0.1 ?? 1) < target }.sorted { $0.1! < $1.1! }
        let unseen = scored.filter { $0.1 == nil }
        let known = scored.filter { ($0.1 ?? 0) >= target }.sorted { $0.1! < $1.1! }
        return (due + unseen + known).prefix(deckSize).map(\.0)
    }
}
