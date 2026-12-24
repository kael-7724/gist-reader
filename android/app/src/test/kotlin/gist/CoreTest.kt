package gist

import gist.core.ArticleText
import gist.core.Coverage
import gist.core.Grade
import gist.core.Kind
import gist.core.Lemmatizer
import gist.core.Memory
import gist.core.Stamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** The same checks as ios/Tests/main.swift. `node ios/Tests/parity.mjs > /tmp/expected.txt` writes the website's own answers. */
class CoreTest {
    private fun load(name: String) = File("../../ios/Gist/Resources/$name.txt").readText()
    private val lemmas by lazy { Lemmatizer(load("lexicon"), load("exceptions")) }

    @Test fun lemmasMatchTheWebsite() {
        val expected = File("/tmp/expected.txt"); assumeTrue(expected.exists())
        var compared = 0; val wrong = ArrayList<String>()
        expected.forEachLine { line -> val (word, forms) = line.split("\t"); compared++; val mine = lemmas.candidates(word).joinToString(","); if (mine != forms) wrong += "$word site: $forms app: $mine" }
        println("LEMMAS compared $compared different ${wrong.size}"); assertTrue(compared > 280_000); assertEquals(emptyList<String>(), wrong.take(10))
    }
    @Test fun text() {
        val (body, source) = ArticleText.split("One.\n\nTwo words here.\n\nThe Guardian | 2026-12-01\nhttps://example.com/a")
        assertEquals("One.\n\nTwo words here.", body); assertEquals("The Guardian", source?.publisher); assertEquals("https://example.com/a", source?.url); assertEquals(null, ArticleText.split("No source").second)
        assertEquals(listOf("One.", "Two words here."), ArticleText.paragraphs(body))
        for ((text, kind) in listOf("unfamiliar" to Kind.word, "well-known" to Kind.word, "take over" to Kind.phrase, "take over," to Kind.phrase, "on the other hand" to Kind.phrase, "this is a longer one" to Kind.sentence, "in 1990 they" to Kind.sentence)) assertEquals(text, kind, ArticleText.kind(text))
        assertTrue(ArticleText.isSubheading("Outsourcing cognition") && !ArticleText.isSubheading("It ended.") && !ArticleText.isSubheading("lowercase start"))
        val text = "They take over. Taking over is hard; they’ll Take  Over again."
        assertEquals(listOf("take over", "over", "Take  Over"), ArticleText.matches(listOf("take over", "over"), text, true).map { text.substring(it) }); assertEquals(1, ArticleText.matches(listOf("they'll"), text, true).size)
        assertEquals("take over", ArticleText.normalizePhrase("“Take  Over,”"))
        assertEquals("12月23日", Stamp.short("2026-12-22 17:30:00")); assertEquals("周三", Stamp.weekday("2026-12-23"))
    }
    @Test fun memory() {
        assertEquals(3.7145, Memory.next(null, null, null, Grade.good).first, 1e-9); val now = System.currentTimeMillis()
        assertEquals(true, Memory.next(10.0, 5.0, now - 10 * 86_400_000L, Grade.good, now).first in 25.0..40.0)
        assertEquals(listOf("due", "later", "new", "known"), Memory.deck(listOf("known" to 0.97, "new" to null, "due" to 0.7, "later" to 0.88), { false }, { it.second }).map { it.first })
    }
    @Test fun coverage() {
        val c = Coverage(Coverage.parse(load("exam-entries")), listOf("a" to "The author argued about memory.", "b" to "Authors influence culture."), listOf("culture", "take over"), lemmas)
        assertEquals(1, c.saved.value); println("COVERAGE ${c.met} ${c.latest?.fresh?.map { it.word }} ${c.unseen.take(3)}")
    }
}
