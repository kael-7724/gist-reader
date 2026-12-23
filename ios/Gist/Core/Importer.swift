import Compression
import PDFKit

/// Reads an article out of a file on the phone. Nothing is uploaded until the reader presses 开始阅读.
enum Importer {
    static func read(_ url: URL) throws -> Draft {
        let access = url.startAccessingSecurityScopedResource(); defer { if access { url.stopAccessingSecurityScopedResource() } }
        let name = url.deletingPathExtension().lastPathComponent
        switch url.pathExtension.lowercased() {
        case "pdf":
            guard let pdf = PDFDocument(url: url) else { throw APIError(message: "打不开这个 PDF") }
            return try article(pdf, name: name)
        case "docx": return Draft(title: name, content: try docx(Data(contentsOf: url)))
        default:
            let data = try Data(contentsOf: url)
            guard let text = String(data: data, encoding: .utf8) ?? String(data: data, encoding: .utf16) ?? String(data: data, encoding: .windowsCP1252) else { throw APIError(message: "读不出这个文件的文字") }
            return Draft(title: name, content: text.replacingOccurrences(of: "\r\n", with: "\n").trimmingCharacters(in: .whitespacesAndNewlines))
        }
    }

    // MARK: PDF

    private struct Line { var text: String, x: CGFloat, y: CGFloat, right: CGFloat, size: CGFloat, bold: Bool, page: Int, edge: Bool }

    /// Same idea as the site: drop running headers and page numbers, find the title by size, and join lines back into paragraphs.
    static func article(_ pdf: PDFDocument, name: String) throws -> Draft {
        var lines: [Line] = []
        for number in 0..<min(pdf.pageCount, 80) {
            guard let page = pdf.page(at: number), let all = page.selection(for: page.bounds(for: .cropBox)) else { continue }
            let box = page.bounds(for: .cropBox)
            for part in all.selectionsByLine() {
                let text = ArticleText.collapse((part.string ?? "").replacingOccurrences(of: "\u{00AD}", with: ""))
                guard !text.isEmpty else { continue }
                let rect = part.bounds(for: page), font = part.attributedString?.attribute(.font, at: 0, effectiveRange: nil) as? UIFont
                let place = (rect.midY - box.minY) / box.height
                lines.append(Line(text: text, x: rect.minX, y: rect.midY, right: rect.maxX, size: font?.pointSize ?? rect.height, bold: font?.fontDescriptor.symbolicTraits.contains(.traitBold) ?? false, page: number, edge: place > 0.93 || place < 0.07))
            }
        }
        guard lines.contains(where: { ArticleText.trimToLetters($0.text).count > 2 }) else { throw APIError(message: "这个 PDF 里没有可以提取的文字，可能是扫描图片") }
        let shape: (String) -> String = { $0.replacingOccurrences(of: #"\d+"#, with: "#", options: .regularExpression).lowercased() }
        var repeated: [String: Set<Int>] = [:]
        for line in lines where line.edge { repeated[shape(line.text), default: []].insert(line.page) }
        var source = ""
        let body = lines.filter { line in
            let isNumber = line.text.range(of: #"^(?i)(page\s*)?\d{1,3}(\s*(/|of)\s*\d{1,3})?$"#, options: .regularExpression) != nil
            let isRunning = line.edge && pdf.pageCount > 1 && (repeated[shape(line.text)]?.count ?? 0) >= max(2, pdf.pageCount / 2)
            if (isNumber || isRunning), source.isEmpty, let link = line.text.range(of: #"https?://\S+"#, options: .regularExpression) { source = String(line.text[link]) }
            return !(isNumber || isRunning)
        }
        let median: ([CGFloat]) -> CGFloat = { $0.isEmpty ? 0 : $0.sorted()[$0.count / 2] }
        let long = body.filter { $0.text.count > 40 }, size = median((long.isEmpty ? body : long).map(\.size))
        let plain = body.filter { abs($0.size - size) < 0.6 }, left = median(plain.map(\.x)), width = median(plain.filter { $0.text.count > 40 }.map { $0.right - $0.x })
        let gap = max(size, median(zip(body, body.dropFirst()).compactMap { a, b in a.page == b.page && a.y > b.y && abs(a.size - size) < 0.6 && abs(b.size - size) < 0.6 ? a.y - b.y : nil }))
        let first = body.filter { $0.page == 0 }, biggest = first.map(\.size).max() ?? 0
        let titles = biggest >= size * 1.35 ? Array(first.filter { $0.size >= biggest - 0.6 }.prefix(4)) : []
        let ends: (String) -> Bool = { $0.last.map { ".!?:\"”’)]".contains($0) } ?? false }
        var blocks: [(text: String, heading: Bool)] = [], previous: Line?
        for line in body {
            if titles.contains(where: { $0.page == line.page && $0.y == line.y && $0.text == line.text }) { previous = nil; continue }
            let heading = line.text.count <= 120 && !ends(line.text) && (line.size >= size * 1.15 || (line.bold && line.text.count < 90))
            var starts = blocks.isEmpty || heading || blocks.last!.heading
            if !starts, let last = previous {
                let short = last.right - last.x < width * 0.78
                if last.page != line.page { starts = ends(last.text) && short }
                else { let drop = last.y - line.y; starts = drop > gap * 1.45 || drop < 0 && ends(last.text) || (line.x > left + size * 0.8 && line.x - last.x > size * 0.5) || (ends(last.text) && short) || abs(line.size - last.size) > 1.2 }
            }
            if starts { blocks.append((line.text, heading)) }
            else if blocks[blocks.count - 1].text.hasSuffix("-"), line.text.first?.isLowercase == true { blocks[blocks.count - 1].text = blocks.last!.text.dropLast() + line.text }
            else { blocks[blocks.count - 1].text += " " + line.text }
            previous = line
        }
        var kept: [String] = []
        for block in blocks {
            if block.heading, block.text.range(of: #"^(?i)(references|bibliography|works cited|notes|acknowledge?ments|about the authors?|related (stories|articles)|more from|read more)$"#, options: .regularExpression) != nil { break }
            if !block.heading, block.text.count < 25, !ends(block.text) { continue }
            if block.text.range(of: #"^(?i)(advertisement|sign up|subscribe)"#, options: .regularExpression) != nil { continue }
            kept.append(block.text)
        }
        let content = kept.joined(separator: "\n\n")
        guard ArticleText.words(in: content).count >= 30 else { throw APIError(message: "PDF 里几乎没有英文正文，可能是扫描图片") }
        let info = pdf.documentAttributes ?? [:], named = (info[PDFDocumentAttribute.titleAttribute] as? String ?? "").trimmingCharacters(in: .whitespaces)
        let title = !titles.isEmpty ? titles.map(\.text).joined(separator: " ") : named.isEmpty || named.lowercased().hasPrefix("untitled") ? name : named
        let day = (info[PDFDocumentAttribute.creationDateAttribute] as? Date).map { String(ISO8601DateFormatter().string(from: $0).prefix(10)) } ?? ""
        return Draft(title: String(title.prefix(180)), publisher: URL(string: source)?.host()?.replacingOccurrences(of: "www.", with: "") ?? "", date: day, url: source, content: content)
    }

    // MARK: Word

    static func docx(_ data: Data) throws -> String {
        guard let xml = try unzip(data, "word/document.xml") else { throw APIError(message: "这个 Word 文件打不开") }
        let reader = Paragraphs(), parser = XMLParser(data: xml); parser.delegate = reader
        guard parser.parse(), !reader.result.isEmpty else { throw APIError(message: "这个 Word 文件里没有文字") }
        return reader.result.joined(separator: "\n\n")
    }
    private final class Paragraphs: NSObject, XMLParserDelegate {
        var result: [String] = []; private var text = "", inside = false
        func parser(_ p: XMLParser, didStartElement name: String, namespaceURI: String?, qualifiedName: String?, attributes: [String: String]) { if name == "w:t" { inside = true } else if name == "w:tab" || name == "w:br" { text += " " } }
        func parser(_ p: XMLParser, foundCharacters string: String) { if inside { text += string } }
        func parser(_ p: XMLParser, didEndElement name: String, namespaceURI: String?, qualifiedName: String?) {
            if name == "w:t" { inside = false } else if name == "w:p" { let line = ArticleText.collapse(text); if !line.isEmpty { result.append(line) }; text = "" }
        }
    }
    /// Pulls one file out of a zip through its central directory.
    static func unzip(_ data: Data, _ wanted: String) throws -> Data? {
        let bytes = [UInt8](data)
        func number(_ at: Int, _ size: Int) -> Int { at + size <= bytes.count ? (0..<size).reduce(0) { $0 | Int(bytes[at + $1]) << (8 * $1) } : 0 }
        guard bytes.count > 22, let end = stride(from: bytes.count - 22, through: max(0, bytes.count - 66_000), by: -1).first(where: { number($0, 4) == 0x06054b50 }) else { return nil }
        var at = number(end + 16, 4)
        for _ in 0..<number(end + 10, 2) {
            guard number(at, 4) == 0x02014b50 else { return nil }
            let method = number(at + 10, 2), packed = number(at + 20, 4), size = number(at + 24, 4), nameSize = number(at + 28, 2)
            guard at + 46 + nameSize <= bytes.count else { return nil }
            if String(decoding: bytes[(at + 46)..<(at + 46 + nameSize)], as: UTF8.self) == wanted {
                let local = number(at + 42, 4), start = local + 30 + number(local + 26, 2) + number(local + 28, 2)
                guard start + packed <= bytes.count, size < 60_000_000 else { return nil }
                let part = Array(bytes[start..<(start + packed)])
                if method == 0 { return Data(part) }
                var out = [UInt8](repeating: 0, count: size)
                let written = compression_decode_buffer(&out, size, part, packed, nil, COMPRESSION_ZLIB)
                return written == size ? Data(out) : nil
            }
            at += 46 + nameSize + number(at + 30, 2) + number(at + 32, 2)
        }
        return nil
    }
}
