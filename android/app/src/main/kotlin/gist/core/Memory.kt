package gist.core

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

enum class Grade { again, good }

/** The FSRS-4.5 memory model. The server owns the schedule; the app uses the same maths to order the deck and to update a card at once. */
object Memory {
    private val w = doubleArrayOf(0.4872, 1.4003, 3.7145, 13.8206, 5.1618, 1.2298, 0.8975, 0.031, 1.6474, 0.1367, 1.0461, 2.1072, 0.0793, 0.3246, 1.587, 0.2272, 2.8755)
    const val TARGET = 0.9
    const val DECK = 30
    private const val DAY = 86_400_000.0

    private fun retrievability(days: Double, stability: Double) = (1 + 19.0 / 81 * max(0.0, days) / stability).pow(-0.5)
    fun recall(stability: Double?, reviewedAt: Long?, now: Long = System.currentTimeMillis()): Double? =
        if (stability == null || stability <= 0 || reviewedAt == null) null else retrievability((now - reviewedAt) / DAY, stability)

    /** Returns the new stability and difficulty. */
    fun next(s: Double?, d: Double?, reviewedAt: Long?, grade: Grade, now: Long = System.currentTimeMillis()): Pair<Double, Double> {
        val g = if (grade == Grade.good) 3.0 else 1.0
        val clamp = { x: Double -> min(10.0, max(1.0, x)) }
        if (s == null || s <= 0 || d == null || d <= 0) return w[g.toInt() - 1] to clamp(w[4] - (g - 3) * w[5])
        val r = recall(s, reviewedAt, now) ?: 1.0
        val difficulty = clamp(w[7] * w[4] + (1 - w[7]) * (d - w[6] * (g - 3)))
        val stability = if (grade == Grade.again) min(s, w[11] * d.pow(-w[12]) * ((s + 1).pow(w[13]) - 1) * exp(w[14] * (1 - r)))
        else s * (exp(w[8]) * (11 - d) * s.pow(-w[9]) * (exp(w[10] * (1 - r)) - 1) + 1)
        return max(0.1, stability) to difficulty
    }

    /** Words most likely being forgotten first, then words never turned over, then the rest by recall. */
    fun <T> deck(pool: List<T>, skip: (T) -> Boolean, recall: (T) -> Double?): List<T> {
        val fresh = pool.filterNot(skip)
        val scored = fresh.ifEmpty { pool }.map { it to recall(it) }
        val due = scored.filter { (it.second ?: 1.0) < TARGET }.sortedBy { it.second }
        val unseen = scored.filter { it.second == null }
        val known = scored.filter { (it.second ?: 0.0) >= TARGET }.sortedBy { it.second }
        return (due + unseen + known).take(DECK).map { it.first }
    }
}
