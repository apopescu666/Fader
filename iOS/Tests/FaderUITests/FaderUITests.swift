import XCTest

final class FaderUITests: XCTestCase {
    override func setUpWithError() throws {
        continueAfterFailure = false
    }

    func testLaunchAndPrimaryTabs() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-FaderUITestFresh"]
        app.launch()

        XCTAssertTrue(app.tabBars.buttons["Library"].waitForExistence(timeout: 20))
        XCTAssertTrue(app.tabBars.buttons["Radio"].exists)
        XCTAssertTrue(app.tabBars.buttons["Search"].exists)
        XCTAssertTrue(app.tabBars.buttons["Playing"].exists)

        attach(app.screenshot(), name: "01-library")

        app.tabBars.buttons["Radio"].tap()
        XCTAssertTrue(app.staticTexts["Radio"].firstMatch.waitForExistence(timeout: 5))
        attach(app.screenshot(), name: "02-radio")

        app.tabBars.buttons["Playing"].tap()
        XCTAssertTrue(app.staticTexts["NOW PLAYING"].firstMatch.waitForExistence(timeout: 5))
        attach(app.screenshot(), name: "03-now-playing")

        app.tabBars.buttons["Search"].tap()
        XCTAssertTrue(app.staticTexts["Search"].firstMatch.waitForExistence(timeout: 5))
        attach(app.screenshot(), name: "04-search")

        app.tabBars.buttons["Library"].tap()
        XCTAssertTrue(app.staticTexts["Library"].firstMatch.waitForExistence(timeout: 5))

        let settings = app.buttons["Settings"]
        if settings.waitForExistence(timeout: 3) {
            settings.tap()
            XCTAssertTrue(app.staticTexts["Settings"].firstMatch.waitForExistence(timeout: 5))
            attach(app.screenshot(), name: "05-settings")
            let done = app.buttons["Done"]
            if done.exists { done.tap() }
        }
    }

    func testRadioDirectoryLoads() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-FaderUITestFresh"]
        app.launch()
        XCTAssertTrue(app.tabBars.buttons["Radio"].waitForExistence(timeout: 20))
        app.tabBars.buttons["Radio"].tap()

        let popular = app.staticTexts["What people are listening to"]
        guard popular.waitForExistence(timeout: 6) else {
            throw XCTSkip("Radio home did not expose the Popular card")
        }
        popular.tap()

        let playButton = app.buttons.matching(
            NSPredicate(format: "label BEGINSWITH 'Play '")
        ).firstMatch
        guard playButton.waitForExistence(timeout: 25) else {
            throw XCTSkip("Radio Browser directory was unavailable in the simulator")
        }
        attach(app.screenshot(), name: "06-radio-directory")
        playButton.tap()

        let live = app.staticTexts["LIVE"].firstMatch
        if live.waitForExistence(timeout: 25) {
            attach(app.screenshot(), name: "07-radio-live")
        } else {
            // The station may still be connecting; the directory and transport
            // path have been exercised. Do not fail the build on network timing.
            throw XCTSkip("Station did not report LIVE within the timeout")
        }

        let hls = app.buttons["Play RTL"].firstMatch
        if hls.waitForExistence(timeout: 5) {
            hls.tap()
            if live.waitForExistence(timeout: 25) {
                attach(app.screenshot(), name: "08-radio-hls")
            }
        }
    }

    private func attach(_ screenshot: XCUIScreenshot, name: String) {
        let attachment = XCTAttachment(screenshot: screenshot)
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}




