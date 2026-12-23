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
    func testFontsAreInstalled() {
        XCTAssertEqual(Face.song(20).familyName, "Noto Serif SC"); XCTAssertTrue(Face.serif(20).familyName.hasPrefix("Newsreader"))
        XCTAssertNotEqual(NSAttributedString(string: "Reading", attributes: [.font: Face.serif(40, weight: 700)]).size().width, NSAttributedString(string: "Reading", attributes: [.font: Face.serif(40, weight: 400)]).size().width)
    }
}
