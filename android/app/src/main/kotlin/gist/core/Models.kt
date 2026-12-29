package gist.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true; encodeDefaults = true }

@Serializable data class Account(val username: String, val isAdmin: Boolean = false, val shared: Boolean = false, val login: String? = null, val fixedPassword: Boolean = false)
@Serializable data class Article(val id: Int, val title: String, val shortTitle: String? = null, val content: String, val createdAt: String = "") {
    val label get() = shortTitle?.trim().orEmpty().ifEmpty { title }
    companion object {
        val sample = Article(0, "A Small Habit That Changes How We Learn", "示例文章", """
            Learning a language is rarely the result of one dramatic breakthrough. More often, it grows from small moments of attention repeated every day.

            When you pause at an unfamiliar word, notice how it works inside a sentence, and return to it later, you are building a durable memory. The goal is not to collect as many words as possible, but to understand them in living contexts.

            A good reading habit turns curiosity into progress. Each sentence becomes a place to observe rhythm, meaning, and structure. Over time, what once felt difficult begins to feel familiar.
        """.trimIndent())
    }
}
@Serializable data class Related(val word: String, val translation: String = "")
@Serializable data class Word(
    val id: Int, val articleId: Int? = null, val text: String, val translation: String = "", val context: String? = null, val articleTitle: String? = null, val createdAt: String? = null,
    val syncStatus: String? = null, val syncError: String? = null, val similarJson: String? = null, val lookalikeJson: String? = null,
    val reviewedAt: String? = null, val reviewCount: Int? = null, val srsStability: Double? = null, val srsDifficulty: Double? = null,
) {
    val isPhrase get() = ' ' in text
    val isSynced get() = syncStatus == "synced"
    val similar get() = parse(similarJson)
    val lookalike get() = parse(lookalikeJson)
    val recall get() = Memory.recall(srsStability, Stamp.parse(reviewedAt))
    private fun parse(value: String?) = value?.let { runCatching { json.decodeFromString<List<Related>>(it).take(5) }.getOrNull() }
}
@Serializable data class Sentence(val id: Int, val articleId: Int? = null, val text: String, val translation: String = "", val articleTitle: String? = null, val createdAt: String? = null)
@Serializable data class Library(val articles: List<Article> = emptyList(), val words: List<Word> = emptyList(), val sentences: List<Sentence> = emptyList())
@Serializable data class Pick(val id: Int, val title: String, val shortTitle: String = "", val publisher: String = "", val publishedDate: String = "", val words: Int = 0, val kaoyan: Int = 0, val excerpt: String = "", val articleId: Int? = null)
@Serializable data class PickList(val date: String? = null, val isToday: Boolean = false, val canManage: Boolean = false, val picks: List<Pick> = emptyList())

@Serializable data class Review(
    val days: List<Day> = emptyList(), val today: Today = Today(), val weekRecall: Double? = null, val weekTotal: Int = 0, val streak: Int = 0, val due: Int = 0, val cards: Int = 0, val totalTurns: Int = 0,
    val memory: Stages = Stages(), val hardest: List<Hard> = emptyList(),
) {
    @Serializable data class Day(val day: String, val good: Int = 0, val again: Int = 0)
    @Serializable data class Today(val good: Int = 0, val again: Int = 0)
    @Serializable data class Stages(val fresh: Int = 0, val learning: Int = 0, val familiar: Int = 0, val mastered: Int = 0)
    @Serializable data class Hard(val id: Int, val text: String, val translation: String = "", val lapses: Int = 0, val recall: Double? = null)
}
@Serializable data class Stats(
    val review: Review? = null, val phraseReview: Review? = null, val today: String = "", val days: List<Day> = emptyList(), val streak: Int = 0,
    val todaySeconds: Int = 0, val weekSeconds: Int = 0, val totalSeconds: Int = 0, val totalDays: Int = 0, val topArticles: List<Top> = emptyList(),
) {
    @Serializable data class Day(val day: String, val seconds: Int = 0, val articlesRead: Int = 0, val words: Int = 0, val sentences: Int = 0, val imported: Int = 0)
    @Serializable data class Top(val id: Int, val title: String, val shortTitle: String? = null, val seconds: Int = 0)
}
@Serializable data class AI(val connected: Boolean = false, val shared: Boolean = false, val endpoint: String? = null, val model: String? = null, val thinkingMode: String? = null)
@Serializable data class SharedKey(val configured: Boolean = false, val last4: String? = null, val setAt: String? = null)
@Serializable data class Friend(val username: String, val createdAt: String = "")
@Serializable data class Credentials(val username: String, val password: String, val importToken: String = "")
@Serializable data class Draft(val title: String = "", val shortTitle: String = "", val publisher: String = "", val date: String = "", val url: String = "", val content: String = "")

class Provider(val id: String, val name: String, val endpoint: String, val models: List<String>, val keyURL: String, val thinking: Boolean) {
    companion object {
        val all = listOf(
            Provider("deepseek", "DeepSeek", "https://api.deepseek.com/chat/completions", listOf("deepseek-flash", "deepseek-v4-pro"), "https://platform.deepseek.com/api_keys", true),
            Provider("qwen", "通义千问", "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions", listOf("qwen-plus", "qwen-flash", "qwen-max"), "https://bailian.console.aliyun.com/", true),
            Provider("kimi", "Kimi", "https://api.moonshot.cn/v1/chat/completions", listOf("kimi-k2.6", "kimi-k3"), "https://platform.moonshot.cn/console/api-keys", false),
            Provider("glm", "智谱 GLM", "https://open.bigmodel.cn/api/paas/v4/chat/completions", listOf("glm-5.1", "glm-4-flash"), "https://bigmodel.cn/usercenter/proj-mgmt/apikeys", true),
            Provider("openai", "OpenAI", "https://api.openai.com/v1/chat/completions", listOf("gpt-5-mini", "gpt-5.5"), "https://platform.openai.com/api-keys", false),
            Provider("custom", "自定义", "", emptyList(), "", false),
        )
        fun of(endpoint: String) = all.firstOrNull { it.endpoint.isNotEmpty() && it.endpoint == endpoint } ?: all.last()
    }
}

/** Dates come from the server in UTC; days are counted in Taipei time, like the site. */
object Stamp {
    private val zone = ZoneId.of("Asia/Taipei")
    fun parse(value: String?): Long? {
        if (value == null || value.length < 10) return null
        val text = if ('T' in value) value else value.replace(' ', 'T') + (if (value.length == 10) "T00:00:00Z" else "Z")
        return runCatching { Instant.parse(text).toEpochMilli() }.getOrNull()
    }
    fun now(): String = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString()
    fun short(value: String?) = parse(value)?.let { Instant.ofEpochMilli(it).atZone(zone).run { "${monthValue}月${dayOfMonth}日" } } ?: ""
    /** "2026-12-23" → "12月23日" */
    fun day(day: String, today: String? = null) = if (day == today) "今天" else day.split("-").mapNotNull { it.toIntOrNull() }.let { if (it.size == 3) "${it[1]}月${it[2]}日" else day }
    fun weekday(day: String) = runCatching { "周" + "一二三四五六日"[LocalDate.parse(day).dayOfWeek.value - 1] }.getOrDefault("")
}

object Duration {
    fun short(seconds: Int): Pair<String, String> { val m = seconds / 60; return when { seconds > 0 && m == 0 -> "<1" to "分钟"; m < 60 -> "$m" to "分钟"; m % 60 == 0 -> "${m / 60}" to "小时"; else -> "${m / 60}:${"%02d".format(m % 60)}" to "小时" } }
    fun text(seconds: Int): String { val m = seconds / 60; return when { seconds > 0 && m == 0 -> "不到 1 分钟"; m < 60 -> "$m 分钟"; else -> "${m / 60} 小时" + if (m % 60 > 0) " ${m % 60} 分钟" else "" } }
    fun compact(seconds: Int): String { val m = seconds / 60; return when { m == 0 -> "<1 分"; m < 60 -> "$m 分"; else -> "${m / 60}时${m % 60}分" } }
}
