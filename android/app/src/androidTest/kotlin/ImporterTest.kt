package gist

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import gist.core.ApiError
import gist.core.ArticleText
import gist.core.Importer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Real files through the on-device importers. */
@RunWith(AndroidJUnit4::class)
class ImporterTest {
    private val device = InstrumentationRegistry.getInstrumentation()
    private fun read(name: String) = Importer.read(device.targetContext, device.context.assets.open(name).use { it.readBytes() }, name)
    @Test fun word() { val draft = read("sample.docx"); val p = ArticleText.paragraphs(draft.content); assertEquals("sample", draft.title); assertEquals(4, p.size); assertEquals("How Cities Cool", p[0]); assertTrue(p[3].endsWith("older textbooks.")) }
    @Test fun pdf() {
        val draft = read("sample.pdf"); val p = ArticleText.paragraphs(draft.content); println("PDF → ${draft.title} | ${draft.url} | ${draft.publisher} | ${draft.date} | $p")
        assertEquals("How Cities Learn to Cool Themselves", draft.title); assertEquals(6, p.size); assertFalse("Example Review" in draft.content); assertEquals("https://example.com/cities", draft.url); assertEquals("example.com", draft.publisher)
    }
    @Test fun text() { assertEquals("One.\n\nTwo.", Importer.read(device.targetContext, "\uFEFFOne.\r\n\r\nTwo.\r\n".toByteArray(), "a.txt").content); assertEquals("中文", Importer.read(device.targetContext, "中文".toByteArray(charset("GB18030")), "a.txt").content) }
    @Test fun notADocument() { assertThrows(ApiError::class.java) { Importer.read(device.targetContext, "hello".toByteArray(), "a.docx") } }
}
