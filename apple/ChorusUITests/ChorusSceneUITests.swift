import XCTest

@MainActor
final class ChorusSceneUITests: XCTestCase {
    func testAboutShowsBuildVersion() {
        let app = launch()
        showAbout(in: app)
        XCTAssertTrue(app.staticTexts["about.version"].waitForExistence(timeout: 5))
    }

    #if os(macOS)
    func testNewWindowKeepsItsOwnNavigationAndClosingItLeavesTheFirstWindow() {
        let app = launch()
        let version = app.staticTexts["about.version"]
        showAbout(in: app)
        XCTAssertTrue(version.waitForExistence(timeout: 5))

        app.typeKey("n", modifierFlags: .command)
        let secondWindow = app.windows.element(boundBy: 1)
        XCTAssertTrue(secondWindow.waitForExistence(timeout: 5))
        XCTAssertEqual(app.windows.count, 2)
        XCTAssertEqual(app.staticTexts.matching(identifier: "about.version").count, 1)

        app.typeKey("w", modifierFlags: .command)
        XCTAssertTrue(secondWindow.waitForNonExistence(timeout: 5))
        XCTAssertTrue(version.exists)
    }
    #endif

    private func launch() -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication()
        #if os(macOS)
        app.launchArguments += ["-ApplePersistenceIgnoreState", "YES"]
        #endif
        app.launch()
        let skip = app.buttons["identity.dismiss"]
        if skip.waitForExistence(timeout: 2) {
            #if os(macOS)
            skip.click()
            #else
            skip.tap()
            #endif
        }
        return app
    }

    private func showAbout(in app: XCUIApplication) {
        #if os(macOS)
        let about = app.descendants(matching: .any)["navigation.about"].firstMatch
        XCTAssertTrue(about.waitForExistence(timeout: 5))
        about.click()
        #else
        let aboutTab = app.tabBars.buttons["About Chorus"]
        if aboutTab.exists {
            aboutTab.tap()
        } else {
            let about = app.descendants(matching: .any)["navigation.about"].firstMatch
            XCTAssertTrue(about.waitForExistence(timeout: 5))
            about.tap()
        }
        #endif
    }
}
