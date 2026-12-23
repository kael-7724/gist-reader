import XCTest
@testable import Gist

/// Real files through the on-device importers.
final class ImporterTests: XCTestCase {
    private func file(_ name: String) -> URL { let parts = name.split(separator: "."); return Bundle(for: Self.self).url(forResource: String(parts[0]), withExtension: String(parts[1]))! }

    func testWord() throws {
        let draft = try Importer.read(file("sample.docx")), paragraphs = ArticleText.paragraphs(draft.content)
        XCTAssertEqual(draft.title, "sample"); XCTAssertEqual(paragraphs.count, 4); XCTAssertEqual(paragraphs[0], "How Cities Cool")
        XCTAssertTrue(paragraphs[3].hasSuffix("older textbooks."))
    }
    func testPDF() throws {
        let draft = try Importer.read(file("sample.pdf")), paragraphs = ArticleText.paragraphs(draft.content)
        print("PDF →", draft.title, "|", draft.url, "|", draft.publisher, "|", paragraphs)
        XCTAssertEqual(draft.title, "How Cities Learn to Cool Themselves")
        XCTAssertEqual(paragraphs.count, 6)
        XCTAssertFalse(draft.content.contains("Example Review")); XCTAssertEqual(draft.url, "https://example.com/cities"); XCTAssertEqual(draft.publisher, "example.com")
    }
    func testNotAWordFile() { XCTAssertThrowsError(try Importer.docx(Data("hello".utf8))) }
    /// A navigation title cuts off anything above the line, so every character must fit inside it.
    func testChineseFitsInTheHeadlineFont() {
        for size in [16, 18, 34, 42] as [CGFloat] {
            let font = Face.headline(size); XCTAssertEqual(font.familyName, "Gist Headline")
            for character in "单词组本句子统计文章库今日精选添加设置账号管理修改密码模型墨背已取消全部过关第习惯与学聪赢鹰霸ÉÀgjpq" {
                let line = CTLineCreateWithAttributedString(NSAttributedString(string: String(character), attributes: [.font: font])), ink = CTLineGetBoundsWithOptions(line, .useGlyphPathBounds)
                XCTAssertLessThanOrEqual(ink.maxY, font.ascender, "\(character) 上面会被切"); XCTAssertGreaterThanOrEqual(ink.minY, font.descender, "\(character) 下面会被切")
            }
        }
    }
    func testFontsAreInstalled() {
        XCTAssertEqual(Face.song(20).familyName, "Noto Serif SC"); XCTAssertTrue(Face.serif(20).familyName.hasPrefix("Newsreader"))
        XCTAssertNotEqual(NSAttributedString(string: "Reading", attributes: [.font: Face.serif(40, weight: 700)]).size().width, NSAttributedString(string: "Reading", attributes: [.font: Face.serif(40, weight: 400)]).size().width)
    }
}
