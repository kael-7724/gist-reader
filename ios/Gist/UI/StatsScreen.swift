import Charts
import SwiftUI

struct StatsScreen: View {
    @Environment(Store.self) private var store
    @State private var coverage: Coverage?
    private struct Key: Equatable { var articles: Int, words: Int, visible: Bool }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 14) {
                    if let stats = store.stats {
                        tiles(stats)
                        ReadingChart(stats: stats)
                        if let coverage { CoveragePanel(coverage: coverage) }
                        if let review = stats.review { ReviewPanel(title: "单词翻卡", review: review, today: stats.today, phrases: false) }
                        if let review = stats.phraseReview { ReviewPanel(title: "词组翻卡", review: review, today: stats.today, phrases: true) }
                        top(stats)
                        log(stats)
                    } else { ForEach(0..<4) { i in RoundedRectangle(cornerRadius: 20).fill(Color.tile).frame(height: i == 0 ? 160 : 230) } }
                }.padding(.horizontal, 16).padding(.top, 4).padding(.bottom, 34).frame(maxWidth: 720).frame(maxWidth: .infinity)
            }
            .page().refreshable { await store.loadStats() }
            .navigationTitle("统计")
            .toolbar { ToolbarItem(placement: .topBarTrailing) { Button { store.sheet = .settings } label: { Image(systemName: "gearshape") }.accessibilityLabel("设置") } }
            .task(id: store.tab) { if store.tab == .stats { await store.flush(); await store.loadStats() } }
            .task(id: Key(articles: store.articles.count, words: store.words.count, visible: store.tab == .stats)) { await measure() }
        }
    }

    private func measure() async {
        guard store.tab == .stats else { return }
        let articles = store.articles.sorted { ($0.createdAt, $0.id) < ($1.createdAt, $1.id) }.map { (title: $0.label, content: $0.content) }, words = store.words.map(\.text), ref = store.ref
        let result = await Task.detached(priority: .userInitiated) { Coverage(entries: ref.entries, articles: articles, savedWords: words, lemmas: ref.lemmas) }.value
        withAnimation(.snappy) { coverage = result }
    }

    private func tiles(_ stats: Stats) -> some View {
        LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible())], spacing: 10) {
            BigNumber("今天", Duration.short(stats.todaySeconds)); BigNumber("最近 7 天", Duration.short(stats.weekSeconds))
            BigNumber("连续阅读", ("\(stats.streak)", "天")); BigNumber("累计 · \(stats.totalDays) 天", Duration.short(stats.totalSeconds))
        }
    }
    @ViewBuilder private func top(_ stats: Stats) -> some View {
        if !stats.topArticles.isEmpty {
            VStack(alignment: .leading, spacing: 4) {
                Heading("读得最久的文章", "最近 30 天")
                ForEach(Array(stats.topArticles.enumerated()), id: \.element.id) { i, article in
                    Button { if store.articles.contains(where: { $0.id == article.id }) { store.open(article.id) } } label: { HStack(spacing: 12) { Text("\(i + 1)").foregroundStyle(Color.soft).frame(width: 14); Text((article.shortTitle ?? "").isEmpty ? article.title : article.shortTitle!).lineLimit(1); Spacer(); Text(Duration.text(article.seconds)).font(.system(size: 13)).foregroundStyle(Color.soft) }.font(.serif(17)).padding(.vertical, 9) }.buttonStyle(PressStyle())
                }
            }.foregroundStyle(Color.ink).panel()
        }
    }
    private func log(_ stats: Stats) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Heading("每日记录", "最近 14 天").padding(.bottom, 10)
            Grid(alignment: .leading, horizontalSpacing: 10, verticalSpacing: 11) {
                GridRow { ForEach(["日期", "阅读", "文章", "单词", "句子"], id: \.self) { Text($0) } }.font(.system(size: 12)).foregroundStyle(Color.soft)
                ForEach(stats.days.reversed().prefix(14)) { day in
                    Divider().overlay(Color.hair)
                    GridRow {
                        HStack(spacing: 5) { Text(Stamp.day(day.day, today: stats.today)); Text(Stamp.weekday(day.day)).font(.system(size: 11)).foregroundStyle(Color.soft) }.fixedSize()
                        Text(day.seconds > 0 ? Duration.compact(day.seconds) : "—").fixedSize(); cell(day.articlesRead); cell(day.words); cell(day.sentences)
                    }.fontWeight(day.day == stats.today ? .semibold : .regular)
                }
            }.font(.system(size: 14)).monospacedDigit()
        }.foregroundStyle(Color.ink).panel()
    }
    private func cell(_ n: Int) -> some View { Text(n > 0 ? "\(n)" : "—").frame(maxWidth: .infinity, alignment: .leading) }
}

enum Duration {
    static func short(_ seconds: Int) -> (String, String) {
        let minutes = seconds / 60
        if seconds > 0, minutes == 0 { return ("<1", "分钟") }
        if minutes < 60 { return ("\(minutes)", "分钟") }
        return minutes % 60 == 0 ? ("\(minutes / 60)", "小时") : (String(format: "%d:%02d", minutes / 60, minutes % 60), "小时")
    }
    static func text(_ seconds: Int) -> String {
        let minutes = seconds / 60
        if seconds > 0, minutes == 0 { return "不到 1 分钟" }
        return minutes < 60 ? "\(minutes) 分钟" : "\(minutes / 60) 小时" + (minutes % 60 > 0 ? " \(minutes % 60) 分钟" : "")
    }
    static func compact(_ seconds: Int) -> String { let m = seconds / 60; return m == 0 ? "<1 分" : m < 60 ? "\(m) 分" : "\(m / 60)时\(m % 60)分" }
}

struct Heading: View {
    var title: String, note: String
    init(_ title: String, _ note: String = "") { self.title = title; self.note = note }
    var body: some View { HStack(alignment: .firstTextBaseline) { Text(title).font(.system(size: 15, weight: .bold)); Spacer(); Text(note).font(.system(size: 12)).foregroundStyle(Color.soft) } }
}
struct BigNumber: View {
    var label: String, value: (String, String), note: String?, filled: Bool
    init(_ label: String, _ value: (String, String), note: String? = nil, filled: Bool = false) { self.label = label; self.value = value; self.note = note; self.filled = filled }
    var body: some View {
        VStack(alignment: .leading, spacing: 7) {
            Text(label).font(.system(size: 12)).foregroundStyle(Color.soft)
            HStack(alignment: .firstTextBaseline, spacing: 5) { Text(value.0).font(.serif(filled ? 29 : 36, 400)).contentTransition(.numericText()); Text(value.1).font(.system(size: 13)).foregroundStyle(Color.soft) }
            if let note { Text(note).font(.system(size: 12)).foregroundStyle(Color.soft).lineLimit(1).minimumScaleFactor(0.8) }
        }
        .foregroundStyle(Color.ink).padding(filled ? 14 : 16).frame(maxWidth: .infinity, alignment: .leading)
        .background(filled ? Color.tile : .clear, in: RoundedRectangle(cornerRadius: 17, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 17, style: .continuous).strokeBorder(filled ? .clear : Color.line))
    }
}

private func daysAxis(_ days: [String], today: String) -> some AxisContent {
    AxisMarks(values: days.enumerated().filter { $0.offset % 7 == 1 }.map(\.element)) { mark in AxisValueLabel { if let day = mark.as(String.self) { Text(Stamp.day(day, today: today).replacingOccurrences(of: "月", with: "/").replacingOccurrences(of: "日", with: "")).font(.system(size: 11)).foregroundStyle(Color.soft) } } }
}
/// A round top for the scale, so the tallest bar nearly fills the chart.
private func ceiling(_ value: Double) -> Double { [4, 10, 20, 30, 40, 60, 80, 100, 120, 160, 200, 240, 300].first { value <= $0 } ?? (value / 60).rounded(.up) * 60 }
private func quietGrid(_ top: Double) -> some AxisContent {
    AxisMarks(position: .leading, values: [0, top / 2, top]) { mark in
        AxisGridLine(stroke: StrokeStyle(lineWidth: 1, dash: [3, 4])).foregroundStyle(Color.line)
        AxisValueLabel { if let n = mark.as(Double.self), n == n.rounded() { Text("\(Int(n))").font(.system(size: 11)).foregroundStyle(Color.soft) } }
    }
}

struct ReadingChart: View {
    var stats: Stats
    @State private var picked: String?
    private var top: Double { ceiling(Double(stats.days.map(\.seconds).max() ?? 0) / 60) }
    private var day: Stats.Day? { stats.days.first { $0.day == picked } }
    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Heading("近 30 天", day.map { "\(Stamp.day($0.day, today: stats.today)) · \($0.seconds > 0 ? Duration.text($0.seconds) : "没有读")" + ($0.words > 0 ? " · 收藏 \($0.words) 词" : "") } ?? "分钟")
            Chart(stats.days) { day in
                BarMark(x: .value("日期", day.day), y: .value("分钟", Double(day.seconds) / 60), width: .ratio(0.72)).cornerRadius(3)
                    .foregroundStyle(day.day == stats.today || day.day == picked ? Color.ink : Color.bar.opacity(picked == nil ? 0.85 : 0.35))
            }
            .chartXSelection(value: $picked).chartXAxis { daysAxis(stats.days.map(\.day), today: stats.today) }.chartYScale(domain: 0...top).chartYAxis { quietGrid(top) }.frame(height: 170)
        }.foregroundStyle(Color.ink).panel()
    }
}

struct ReviewPanel: View {
    var title: String, review: Review, today: String, phrases: Bool
    @State private var picked: String?
    private var top: Double { ceiling(Double(review.days.map { $0.good + $0.again }.max() ?? 0)) }
    private var day: Review.Day? { review.days.first { $0.day == picked } }
    private var stages: [(String, Int, Double)] { [("没翻过", review.memory.fresh, 0.16), ("学习中", review.memory.learning, 0.38), ("熟悉", review.memory.familiar, 0.62), ("已掌握", review.memory.mastered, 1)] }

    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            Heading(title, review.cards > 0 ? "\(review.cards) 张卡" : "")
            if review.cards == 0 { Text(phrases ? "收藏词组之后就能翻卡，这里会记录复习情况" : "收藏考研词之后就能翻卡，这里会记录复习情况").font(.system(size: 14)).foregroundStyle(Color.soft) } else {
                let turns = review.today.good + review.today.again
                LazyVGrid(columns: [GridItem(.flexible(), spacing: 8), GridItem(.flexible())], spacing: 8) {
                    BigNumber("今天翻了", ("\(turns)", "张"), note: turns > 0 ? "记得 \(review.today.good) · 忘了 \(review.today.again)" : "今天还没翻", filled: true)
                    BigNumber("近 7 天记住率", review.weekRecall.map { ("\(Int(($0 * 100).rounded()))", "%") } ?? ("—", ""), note: review.weekTotal > 0 ? "共 \(review.weekTotal) 次" : "最近没有翻卡", filled: true)
                    BigNumber("该复习了", ("\(review.due)", "个"), note: "把握低于 90%", filled: true)
                    BigNumber("连续翻卡", ("\(review.streak)", "天"), note: "累计 \(review.totalTurns) 次", filled: true)
                }
                VStack(alignment: .leading, spacing: 10) {
                    Heading("记忆分布")
                    GeometryReader { box in
                        let live = stages.filter { $0.1 > 0 }, room = box.size.width - CGFloat(max(0, live.count - 1)) * 3
                        HStack(spacing: 3) { ForEach(live, id: \.0) { stage in Rectangle().fill(Color.ink.opacity(stage.2)).frame(width: room * CGFloat(stage.1) / CGFloat(max(1, review.cards))) } }.clipShape(Capsule())
                    }.frame(height: 13)
                    HStack(spacing: 12) { ForEach(stages, id: \.0) { stage in HStack(spacing: 5) { RoundedRectangle(cornerRadius: 3).fill(Color.ink.opacity(stage.2)).frame(width: 9, height: 9); Text(stage.0).foregroundStyle(Color.soft); Text("\(stage.1)").fontWeight(.semibold) } } }.font(.system(size: 12)).lineLimit(1).minimumScaleFactor(0.7)
                }
                if review.days.contains(where: { $0.good + $0.again > 0 }) {
                    VStack(alignment: .leading, spacing: 12) {
                        Heading("近 30 天", day.map { "\(Stamp.day($0.day, today: today)) · 记得 \($0.good) · 忘了 \($0.again)" } ?? "记得 / 忘了")
                        Chart(review.days) { day in
                            BarMark(x: .value("日期", day.day), y: .value("记得", day.good), width: .ratio(0.72)).foregroundStyle(Color.bar)
                            BarMark(x: .value("日期", day.day), y: .value("忘了", day.again), width: .ratio(0.72)).foregroundStyle(Color.ink.opacity(0.28))
                        }.chartXSelection(value: $picked).chartXAxis { daysAxis(review.days.map(\.day), today: today) }.chartYScale(domain: 0...top).chartYAxis { quietGrid(top) }.frame(height: 140)
                    }
                }
                if !review.hardest.isEmpty {
                    VStack(alignment: .leading, spacing: 11) {
                        Heading(phrases ? "最常忘的词组" : "最常忘的词", "忘的次数")
                        ForEach(review.hardest) { word in
                            HStack(spacing: 12) { Text(word.text).font(.serif(17, 600)); Text(word.translation).font(.song(13)).foregroundStyle(Color.soft).lineLimit(1); Spacer(minLength: 4); HStack(spacing: 3) { ForEach(0..<min(word.lapses, 6), id: \.self) { _ in Circle().fill(Color.ink.opacity(0.5)).frame(width: 4, height: 4) } }; Text("\(word.lapses)").font(.system(size: 13, weight: .semibold)).monospacedDigit() }
                        }
                    }
                }
            }
        }.foregroundStyle(Color.ink).panel().accessibilityElement(children: .contain).accessibilityIdentifier(phrases ? "phrase-review" : "word-review")
    }
}

struct CoveragePanel: View {
    var coverage: Coverage
    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            Heading("考研词覆盖", coverage.met.total.formatted())
            VStack(spacing: 14) { meter("遇到过", coverage.met); meter("已收藏", coverage.saved); meter("必考词 · 遇到", coverage.metCore); meter("基础词 · 遇到", coverage.metBasic) }
            if let latest = coverage.latest {
                VStack(alignment: .leading, spacing: 10) {
                    Text("《\(latest.title)》新遇到 \(latest.fresh.count) 个").font(.system(size: 13, weight: .semibold)).lineLimit(1)
                    if !latest.fresh.isEmpty { Flow { ForEach(latest.fresh.prefix(24), id: \.word) { chip($0.word, filled: $0.saved) }; if latest.fresh.count > 24 { Text("+\(latest.fresh.count - 24)").font(.system(size: 12)).foregroundStyle(Color.soft).padding(.vertical, 6) } } }
                }
            }
            VStack(alignment: .leading, spacing: 10) { Text("常考但还没遇到").font(.system(size: 13, weight: .semibold)); Flow { ForEach(coverage.unseen, id: \.word) { chip($0.word, note: "\($0.exams)") } } }
        }.foregroundStyle(Color.ink).panel()
    }
    private func meter(_ name: String, _ meter: Coverage.Meter) -> some View {
        let share = Double(meter.value) / Double(max(1, meter.total))
        return VStack(spacing: 7) {
            HStack { Text(name).foregroundStyle(Color.soft); Spacer(); Text(meter.value.formatted()).fontWeight(.semibold); Text(share < 0.1 ? String(format: "%.1f%%", share * 100) : "\(Int((share * 100).rounded()))%").foregroundStyle(Color.soft) }.font(.system(size: 13)).monospacedDigit()
            GeometryReader { box in ZStack(alignment: .leading) { Capsule().fill(Color.track); Capsule().fill(Color.ink).frame(width: max(meter.value > 0 ? 3 : 0, box.size.width * share)) } }.frame(height: 5)
        }
    }
    private func chip(_ word: String, note: String? = nil, filled: Bool = false) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 5) { Text(word).font(.serif(15)); if let note { Text(note).font(.system(size: 11)).foregroundStyle(Color.soft) } }.padding(.horizontal, 11).padding(.vertical, 4)
            .foregroundStyle(filled ? Color.paper : Color.ink).background(filled ? Color.ink : .clear, in: Capsule()).overlay(Capsule().strokeBorder(filled ? .clear : Color.line))
    }
}
