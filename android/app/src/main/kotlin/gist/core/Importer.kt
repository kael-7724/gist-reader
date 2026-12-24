package gist.core

import android.content.Context
import android.graphics.RectF
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Xml
import io.legere.pdfiumandroid.PdfiumCore
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Reads an article out of a file on the device. Nothing is uploaded until the reader presses 开始阅读. */
object Importer {
    fun read(context: Context, uri: Uri): Draft {
        val name = runCatching { context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: uri.lastPathSegment ?: "文章"
        val bytes = runCatching { context.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }.getOrElse { throw ApiError("打不开这个文件", 1) }
        return read(context, bytes, name)
    }
    fun read(context: Context, bytes: ByteArray, file: String): Draft {
        val name = file.substringAfterLast('/').substringBeforeLast('.')
        return when {
            bytes.startsWith("%PDF") -> pdf(context, bytes, name)
            file.endsWith(".docx", true) || bytes.startsWith("PK") -> Draft(title = name, content = docx(bytes))
            else -> Draft(title = name, content = text(bytes).replace("\r\n", "\n").trim())
        }
    }
    private fun ByteArray.startsWith(text: String) = size > text.length && text.indices.all { this[it] == text[it].code.toByte() }
    private fun text(bytes: ByteArray): String {
        if (bytes.size > 2 && (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() || bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte())) return String(bytes, Charsets.UTF_16)
        for (charset in listOf(Charsets.UTF_8, Charset.forName("GB18030"))) runCatching { return charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF") }
        return String(bytes, Charset.forName("windows-1252"))
    }

    fun docx(bytes: ByteArray): String {
        val zip = ZipInputStream(ByteArrayInputStream(bytes))
        val xml = runCatching { generateSequence { zip.nextEntry }.firstOrNull { it.name == "word/document.xml" }?.let { zip.readBytes() } }.getOrNull() ?: throw ApiError("这不是 Word 文档（.docx）", 1)
        val parser = Xml.newPullParser().apply { setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false); setInput(ByteArrayInputStream(xml), null) }
        val result = ArrayList<String>(); val line = StringBuilder(); var inside = false
        while (true) when (parser.next()) {
            XmlPullParser.END_DOCUMENT -> break
            XmlPullParser.START_TAG -> if (parser.name == "w:t") inside = true else if (parser.name == "w:tab" || parser.name == "w:br") line.append(' ')
            XmlPullParser.TEXT -> if (inside) line.append(parser.text)
            XmlPullParser.END_TAG -> if (parser.name == "w:t") inside = false else if (parser.name == "w:p") { ArticleText.collapse(line.toString()).let { if (it.isNotEmpty()) result += it }; line.clear() }
        }
        if (result.isEmpty()) throw ApiError("这个文档里没有文字", 1)
        return result.joinToString("\n\n")
    }

    private class Line(val text: String, val x: Float, val y: Float, val right: Float, val size: Float, val page: Int, val edge: Boolean)

    /** Same idea as the site: drop running headers and page numbers, find the title by size, and join lines back into paragraphs. */
    fun pdf(context: Context, bytes: ByteArray, name: String): Draft {
        val lines = ArrayList<Line>(); val named: String; val created: String; val pages: Int
        try {
            PdfiumCore(context).newDocument(bytes).use { doc ->
                pages = doc.getPageCount()
                val meta = runCatching { doc.getDocumentMeta() }.getOrNull(); named = meta?.title.orEmpty().trim(); created = meta?.creationDate.orEmpty()
                for (number in 0 until min(pages, 80)) doc.openPage(number)?.use { page -> page.openTextPage()?.use { text ->
                    val height = max(1, page.getPageHeightPoint()).toFloat()
                    val count = text.textPageCountChars(); val all = if (count > 0) text.textPageGetText(0, count) ?: "" else ""
                    var box: RectF? = null; var size = 0f; val words = StringBuilder()
                    fun end() {
                        val clean = ArticleText.collapse(words.toString().replace("\u00AD", "").replace("\u0002", "-").replace("\uFFFE", "-")); val at = box
                        if (clean.isNotEmpty() && at != null) { val y = (at.top + at.bottom) / 2; val place = y / height; lines += Line(clean, at.left, y, at.right, size, number, place > 0.93f || place < 0.07f) }
                        words.clear(); box = null; size = 0f
                    }
                    for (i in 0 until min(count, all.length)) {
                        val c = all[i]
                        if (c == '\n' || c == '\r') { end(); continue }
                        words.append(c)
                        if (c.isWhitespace()) continue
                        val r = text.textPageGetCharBox(i) ?: continue; val norm = RectF(min(r.left, r.right), min(r.top, r.bottom), max(r.left, r.right), max(r.top, r.bottom))
                        box = box?.apply { union(norm) } ?: norm
                        size = max(size, text.getFontSize(i).toFloat())
                    }
                    end()
                } }
            }
        } catch (e: Exception) { throw e as? ApiError ?: ApiError("打不开这个 PDF", 1) }
        if (lines.none { ArticleText.trimToLetters(it.text).length > 2 }) throw ApiError("这个 PDF 里没有可以提取的文字，可能是扫描图片", 1)
        val shape = { text: String -> text.replace(Regex("\\d+"), "#").lowercase() }
        val repeated = HashMap<String, HashSet<Int>>(); lines.filter { it.edge }.forEach { repeated.getOrPut(shape(it.text)) { HashSet() } += it.page }
        var source = ""
        val numbers = Regex("^(?i)(page\\s*)?\\d{1,3}(\\s*(/|of)\\s*\\d{1,3})?$")
        val body = lines.filter { line ->
            val furniture = numbers.matches(line.text) || line.edge && pages > 1 && (repeated[shape(line.text)]?.size ?: 0) >= max(2, pages / 2)
            if (furniture && source.isEmpty()) source = Regex("https?://\\S+").find(line.text)?.value ?: ""
            !furniture
        }
        val median = { list: List<Float> -> if (list.isEmpty()) 0f else list.sorted()[list.size / 2] }
        val long = body.filter { it.text.length > 40 }; val size = median(long.ifEmpty { body }.map { it.size })
        val plain = body.filter { abs(it.size - size) < 0.6f }; val left = median(plain.map { it.x }); val width = median(plain.filter { it.text.length > 40 }.map { it.right - it.x })
        val gap = max(size, median(body.zipWithNext().filter { (a, b) -> a.page == b.page && a.y > b.y && abs(a.size - size) < 0.6f && abs(b.size - size) < 0.6f }.map { (a, b) -> a.y - b.y }))
        val first = body.filter { it.page == 0 }; val biggest = first.maxOfOrNull { it.size } ?: 0f
        val titles = if (biggest >= size * 1.35f) first.filter { it.size >= biggest - 0.6f }.take(4) else emptyList()
        val ends = { text: String -> text.isNotEmpty() && text.last() in ".!?:\"”’)]" }
        class Block(var text: String, val heading: Boolean)
        val blocks = ArrayList<Block>(); var previous: Line? = null
        for (line in body) {
            if (line in titles) { previous = null; continue }
            val heading = line.text.length <= 120 && !ends(line.text) && line.size >= size * 1.15f
            var starts = blocks.isEmpty() || heading || blocks.last().heading
            val last = previous
            if (!starts && last != null) {
                val short = last.right - last.x < width * 0.78f
                starts = if (last.page != line.page) ends(last.text) && short else {
                    val drop = last.y - line.y
                    drop > gap * 1.45f || drop < 0 && ends(last.text) || line.x > left + size * 0.8f && line.x - last.x > size * 0.5f || ends(last.text) && short || abs(line.size - last.size) > 1.2f
                }
            }
            when {
                starts -> blocks += Block(line.text, heading)
                blocks.last().text.endsWith("-") && line.text.first().isLowerCase() -> blocks.last().run { text = text.dropLast(1) + line.text }
                else -> blocks.last().run { text += " " + line.text }
            }
            previous = line
        }
        val kept = ArrayList<String>()
        for (block in blocks) {
            if (block.heading && Regex("^(?i)(references|bibliography|works cited|notes|acknowledge?ments|about the authors?|related (stories|articles)|more from|read more)$").matches(block.text)) break
            if (!block.heading && block.text.length < 25 && !ends(block.text) || Regex("^(?i)(advertisement|sign up|subscribe).*").matches(block.text)) continue
            kept += block.text
        }
        val content = kept.joinToString("\n\n")
        if (ArticleText.words(content).size < 30) throw ApiError("PDF 里几乎没有英文正文，可能是扫描图片", 1)
        val title = if (titles.isNotEmpty()) titles.joinToString(" ") { it.text } else named.takeIf { it.isNotEmpty() && !it.lowercase().startsWith("untitled") } ?: name
        val day = Regex("(\\d{4})(\\d{2})(\\d{2})").find(created)?.destructured?.let { (y, m, d) -> "$y-$m-$d" } ?: ""
        return Draft(title.take(180), publisher = runCatching { Uri.parse(source).host.orEmpty().removePrefix("www.") }.getOrDefault(""), date = day, url = source, content = content)
    }
}
