import XCTest

/// The launcher round as the owner sees it, on the simulator: the icon on the
/// home screen, a tap, a fullscreen live animation, then a one-finger drag.
///
/// Every status number below is read from the app's non-visual accessibility
/// element, which the host updates from counters the portable program relays
/// (presented frames, queued pointer facts, simulated seconds). The test never
/// inspects pixels: the screenshots are evidence for a human, the counters are
/// what the assertions are about. PNGs go to DAO_EVIDENCE_DIR when set, and to
/// the result bundle as attachments either way.
final class LauncherUITests: XCTestCase {
    private struct Status {
        var presented: Int64
        var seconds: Double
        var pushed: Int64
        static let missing = Status(presented: 0, seconds: -1, pushed: 0)

        init(presented: Int64, seconds: Double, pushed: Int64) {
            self.presented = presented
            self.seconds = seconds
            self.pushed = pushed
        }

        init?(_ raw: String) {
            var fields: [String: String] = [:]
            for pair in raw.split(separator: ";") {
                let kv = pair.split(separator: "=", maxSplits: 1).map(String.init)
                if kv.count == 2 { fields[kv[0]] = kv[1] }
            }
            guard let p = fields["presented"].flatMap(Int64.init),
                  let s = fields["seconds"].flatMap(Double.init),
                  let u = fields["pushed"].flatMap(Int64.init) else { return nil }
            presented = p
            seconds = s
            pushed = u
        }
    }

    private var evidenceDir: URL? {
        ProcessInfo.processInfo.environment["DAO_EVIDENCE_DIR"]
            .flatMap { $0.isEmpty ? nil : URL(fileURLWithPath: $0, isDirectory: true) }
    }

    private func capture(_ name: String) {
        let screenshot = XCUIScreen.main.screenshot()
        let attachment = XCTAttachment(screenshot: screenshot)
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
        if let dir = evidenceDir {
            try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            do {
                try screenshot.pngRepresentation.write(to: dir.appendingPathComponent("\(name).png"))
            } catch {
                print("EVIDENCE write failed for \(name): \(error)")
            }
        }
    }

    private func status(_ app: XCUIApplication) -> Status {
        let element = app.otherElements.matching(identifier: "dao-render-status").firstMatch
        guard element.exists, let raw = element.value as? String, let parsed = Status(raw) else {
            return .missing
        }
        return parsed
    }

    private func wait(timeout: TimeInterval, _ condition: @escaping () -> Bool) -> Bool {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if condition() { return true }
            Thread.sleep(forTimeInterval: 0.25)
        }
        return condition()
    }

    private func findIcon(on springboard: XCUIApplication) -> XCUIElement? {
        let icon = springboard.icons["Earth Moon"]
        if icon.waitForExistence(timeout: 10) { return icon }
        // A fresh install may land on a later home-screen page.
        for _ in 0..<3 {
            springboard.swipeLeft()
            if icon.waitForExistence(timeout: 3) { return icon }
        }
        return nil
    }

    func testLauncherTapThenDragDrivesThePortableProgram() {
        let app = XCUIApplication()
        app.terminate()

        // 1. The launcher icon, on the home screen.
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        springboard.activate()
        let icon = findIcon(on: springboard)
        XCTAssertNotNil(icon, "the Earth Moon icon is not on the home screen")
        capture("01-launcher-home-screen-icon")

        // 2. Tap it: the app opens fullscreen and the portable program boots.
        icon?.tap()
        let booted = wait(timeout: 420) { self.status(app).presented >= 40 }
        let before = status(app)
        print("EVIDENCE before drag: presented=\(before.presented) seconds=\(before.seconds) pushed=\(before.pushed)")
        XCTAssertTrue(booted, "the portable program never presented frames: \(before)")
        capture("02-live-animation-before-drag")

        // 3. A one-finger horizontal drag, held at its end so the mid-drag
        //    state is on screen for the capture. Raw touch facts only; what the
        //    drag does is dao.gui.event's and the portable controller's decision.
        let width = app.frame.width, height = app.frame.height
        let origin = app.coordinate(withNormalizedOffset: .zero)
        let start = origin.withOffset(CGVector(dx: width * 0.2, dy: height * 0.5))
        let end = origin.withOffset(CGVector(dx: width * 0.9, dy: height * 0.5))
        let dragFinished = expectation(description: "drag")
        DispatchQueue.global(qos: .userInitiated).async {
            start.press(forDuration: 0.1, thenDragTo: end, withVelocity: .slow, thenHoldForDuration: 2.0)
            dragFinished.fulfill()
        }
        Thread.sleep(forTimeInterval: 1.5)
        let mid = status(app)
        print("EVIDENCE mid drag: presented=\(mid.presented) seconds=\(mid.seconds) pushed=\(mid.pushed)")
        capture("03-mid-drag")
        wait(for: [dragFinished], timeout: 40)
        Thread.sleep(forTimeInterval: 0.6)
        let after = status(app)
        print("EVIDENCE after drag: presented=\(after.presented) seconds=\(after.seconds) pushed=\(after.pushed)")
        capture("04-after-drag")

        // The touches reached the portable program as facts...
        XCTAssertGreaterThanOrEqual(after.pushed - before.pushed, 3,
                                    "fewer raw facts than a drag has phases: before=\(before) after=\(after)")
        // ...and simulated time moved by more than playback alone would have
        // covered between those two reads: a 0.7-width drag scrubs ~8 s.
        let scrubbed = max(mid.seconds - before.seconds, after.seconds - before.seconds)
        XCTAssertGreaterThan(scrubbed, 4.0,
                             "the drag did not drive the portable program: before=\(before) mid=\(mid) after=\(after)")
        XCTAssertGreaterThan(after.presented, before.presented, "frames stopped presenting")
    }
}
