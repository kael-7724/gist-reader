import XCTest

/// Walks through the whole app against the real website code (see ios/Tests/proxy.mjs) and keeps a screenshot of every screen.
final class JourneyTests: XCTestCase {
    private var app: XCUIApplication!
    override func setUp() { continueAfterFailure = true; app = XCUIApplication(); app.launchEnvironment["GIST_BASE_URL"] = "http://localhost:8800" }

    private func shot(_ name: String) { let picture = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); picture.name = name; picture.lifetime = .keepAlways; add(picture) }
    private func pause(_ seconds: Double) { RunLoop.current.run(until: Date(timeIntervalSinceNow: seconds)) }
    private func wait(_ element: XCUIElement, _ what: String, _ seconds: Double = 12) { XCTAssertTrue(element.waitForExistence(timeout: seconds), "没有出现：\(what)") }
    private func tab(_ name: String) { if !app.tabBars.buttons[name].exists { app.swipeDown(); app.swipeDown(); pause(0.8) }; app.tabBars.buttons[name].tap(); pause(1.2) }
    private func closeSheet() { app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.13)).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.98))); pause(1) }
    private func signIn() {
        let name = app.textFields["username"]; wait(name, "登录页", 25); name.tap(); name.typeText("kael")
        let password = app.secureTextFields["password"]; password.tap(); password.typeText("localtest1")
        app.buttons["signin"].tap()
        // iOS may offer to save the password.
        let later = XCUIApplication(bundleIdentifier: "com.apple.springboard").buttons["Not Now"]
        if later.waitForExistence(timeout: 3) { later.tap() }
        if app.buttons["Not Now"].exists { app.buttons["Not Now"].tap() }
        wait(app.textViews["article"], "文章", 20)
    }

    func test1Journey() {
        app.launchEnvironment["GIST_RESET"] = "1"
        app.launch()
        wait(app.textFields["username"], "登录页", 25); pause(1.2); shot("01-login")
        app.textFields["username"].tap(); app.textFields["username"].typeText("kael")
        app.secureTextFields["password"].tap(); app.secureTextFields["password"].typeText("wrong-one"); app.buttons["signin"].tap()
        wait(app.staticTexts["用户名或密码不正确"], "密码错误提示"); 
        app.terminate(); app.launch(); signIn(); pause(1.5); shot("02-reader")

        // Tap a word, then save it.
        let text = app.textViews["article"], card = app.otherElements["lookup"]
        text.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: 130, dy: 14)).tap()
        pause(0.4); print("TRACE", text.label); wait(card, "查词卡片"); wait(app.staticTexts["translation"], "释义"); pause(0.6); shot("03-lookup")
        let save = app.buttons["收藏"]; wait(save, "收藏按钮", 3); save.tap(); shot("04-saved"); XCTAssertTrue(card.waitForNonExistence(timeout: 8), "收藏后卡片应该收起")
        pause(1.5)
        // Drag across a few words.
        // A busy machine can swallow the drag itself, so it gets three tries.
        let several = card.staticTexts.matching(NSPredicate(format: "label CONTAINS 'pause'")).firstMatch
        for _ in 0..<3 where !several.exists {
            text.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: 60, dy: 190)).press(forDuration: 0.9, thenDragTo: text.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: 250, dy: 190)), withVelocity: .slow, thenHoldForDuration: 0.3)
            pause(2); print("TRACE selected", card.staticTexts.firstMatch.label)
            if !several.exists { text.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: 250, dy: 132)).tap(); pause(1) }
        }
        shot("05-selection"); XCTAssertTrue(several.exists, "拖选没有选到多个词")
        app.navigationBars.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.4, dy: 0.5)).tap()
        app.swipeUp(); pause(1); shot("06-scrolled")
        app.swipeDown(); app.swipeDown(); pause(0.6)
        app.buttons["全文对照"].firstMatch.tap(); pause(2.5); shot("07-bilingual"); app.buttons["关闭对照"].firstMatch.tap(); pause(0.5)

        // 标记模式: one tap files the word without showing its meaning.
        app.navigationBars.buttons["查词模式"].tap(); pause(2.6)
        text.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: 336, dy: 14)).tap(); pause(0.5); shot("07-marked"); XCTAssertFalse(card.exists, "标记模式不该弹出卡片")
        app.navigationBars.buttons["标记模式"].tap(); pause(2)
        app.navigationBars.buttons["阅读设置"].tap(); pause(1); shot("08-style")
        app.buttons["黑夜"].tap(); pause(1.4); shot("08-style-dark"); app.buttons["跟随系统"].tap(); pause(1); closeSheet()
        app.navigationBars.buttons["文章库"].tap(); pause(1.2); shot("09-library")
        app.navigationBars.buttons["添加文章"].tap(); pause(1.2); shot("10-add"); app.buttons["粘贴正文"].firstMatch.tap(); pause(1.2); shot("10-add-text"); closeSheet()
        app.navigationBars.buttons["今日精选"].tap(); pause(1.8); shot("11-picks")
        app.buttons["加入文章库"].firstMatch.tap(); wait(app.buttons["阅读"].firstMatch, "精选加入文章库"); closeSheet()

        tab("单词"); shot("12-words"); XCTAssertTrue(app.buttons["language，语言"].exists, "刚收藏的词不在单词本里"); XCTAssertTrue(app.buttons["result，结果"].exists, "标记的词不在单词本里")
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'complaint'")).firstMatch.tap(); pause(1.2); shot("13-word"); closeSheet()
        app.navigationBars.buttons["隐藏释义"].tap(); pause(0.7); shot("14-hidden"); app.navigationBars.buttons["显示释义"].tap(); pause(0.5)
        cards(prefix: "15-cards"); 
        tab("词组"); shot("20-phrases"); cards(prefix: "21-phrase-cards", finish: true); app.swipeUp(); pause(1); shot("22-phrases-scrolled"); app.swipeDown(); pause(1)
        app.navigationBars.buttons["更多"].tap(); pause(1); app.buttons["批量删除"].firstMatch.tap(); pause(1); shot("23-choosing"); app.navigationBars.buttons["取消"].tap(); pause(1)
        tab("句子"); shot("26-sentences"); app.swipeUp(); pause(1); shot("26-sentences-scrolled")
        tab("统计"); pause(2); shot("27-stats"); app.swipeUp(); pause(1); shot("28-stats"); app.swipeUp(); pause(1); shot("29-stats"); app.swipeUp(); pause(1); shot("30-stats"); app.swipeUp(); pause(1); shot("31-stats")
        XCTAssertTrue(app.staticTexts["词组翻卡"].exists || app.staticTexts["最常忘的词组"].exists || app.staticTexts["每日记录"].exists)
        app.navigationBars.buttons["设置"].tap(); pause(1.2); shot("32-settings")
        for (i, name) in ["AI 模型", "墨墨背单词", "修改密码"].enumerated() { app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", name)).firstMatch.tap(); pause(1.3); shot("32-settings-\(i + 1)"); app.navigationBars.buttons.firstMatch.tap(); pause(1) }
        app.buttons["账号管理"].firstMatch.tap(); pause(1.6)
        let field = app.textFields["用户名"]; if field.waitForExistence(timeout: 4) { field.tap(); field.typeText("lin-\(Int.random(in: 1000...9999))"); app.buttons["创建"].tap(); pause(2) }
        shot("33-admin")
    }

    /// Lays out the cards, remembers one, forgets one, blows on the table and tidies up.
    private func cards(prefix: String, finish: Bool = false) {
        app.navigationBars.buttons["翻卡"].tap(); pause(0.45); shot("\(prefix)-a-wave"); pause(0.9); shot("\(prefix)-b-wind"); pause(3); shot("\(prefix)-c-table")
        let score = app.otherElements["score"].firstMatch, deck = app.buttons.matching(identifier: "card")
        wait(deck.firstMatch, "牌"); let middle = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.49)), edge = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.9))
        deck.element(boundBy: 0).tap(); pause(1); shot("\(prefix)-d-english"); middle.tap(); pause(0.8); shot("\(prefix)-e-chinese"); middle.tap(); pause(1.3)
        XCTAssertTrue(app.descendants(matching: .any)["score"].label.contains("已过关 1"), "过关数不对：\(score.exists ? score.label : "没有计数")")
        deck.element(boundBy: 0).tap(); pause(1); middle.tap(); pause(0.7); edge.tap(); pause(1.2)
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).press(forDuration: 1.4); shot("\(prefix)-f-blown")
        if finish {
            for _ in 0..<16 where !app.staticTexts["全部过关"].exists && deck.firstMatch.exists { deck.element(boundBy: 0).tap(); pause(0.9); middle.tap(); pause(0.7); middle.tap(); pause(1.1) }
            wait(app.staticTexts["全部过关"], "全部过关", 5); pause(1); shot("\(prefix)-g-finished")
            app.buttons["收起"].allElementsBoundByIndex.last?.tap(); pause(2.2); return
        }
        app.buttons["收起"].firstMatch.tap(); pause(2.2)
    }

    func test2Dark() {
        app.launchArguments += ["-appearance", "dark"]
        app.launch(); wait(app.textViews["article"], "登录状态没有保留", 25); pause(1.5); shot("40-dark-reader")
        app.textViews["article"].coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: 130, dy: 14)).tap(); pause(1.5); shot("41-dark-lookup")
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.02, dy: 0.5)).tap()
        app.navigationBars.buttons["文章库"].tap(); pause(1.2); shot("42-dark-library"); closeSheet()
        tab("单词"); shot("43-dark-words"); app.navigationBars.buttons["翻卡"].tap(); pause(4.4); shot("44-dark-table"); app.buttons.matching(identifier: "card").firstMatch.tap(); pause(1.2); shot("45-dark-card")
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.9)).tap(); pause(1); app.buttons["收起"].firstMatch.tap(); pause(2.2)
        tab("统计"); pause(2); shot("46-dark-stats"); app.swipeUp(); app.swipeUp(); pause(1); shot("47-dark-stats")
    }
}
