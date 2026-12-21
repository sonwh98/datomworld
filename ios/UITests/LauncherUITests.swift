import XCTest

/// The launcher round as the owner sees it, on the simulator: the icon on the
/// home screen, a tap, a fullscreen live animation, then one-finger drags that
/// turn the orbit camera.
///
/// The expected camera values are the shared core's, which this host consumes
/// and does not redefine (src/cljc/datomworld/demo/earth_moon_input.cljc
/// apply-orbit-delta; earth_moon_scene.cljc orbit-pitch-limit and
/// animation-seconds-per-second): a drag across the viewport width turns pi
/// radians, dragging right decreases yaw, dragging up decreases pitch, and
/// pitch is clamped to +/- 1.2 radians. Under :orbit a drag never touches
/// simulated time, so the animation must keep advancing before, during and
/// after every drag, at 1.134375 simulated seconds per wall second.
///
/// Every status number is the line the host writes from what the portable
/// program relays (presented frames, queued pointer facts, simulated seconds,
/// the controller's camera). It is read from the status file (RenderStatusFile)
/// rather than from the accessibility element that carries the same line: the
/// portable program's boot keeps the app's main thread busy for minutes, during
/// which XCUITest fails any accessibility query, so the first query is made
/// only after the file says frames are presenting.
///
/// The test never inspects pixels: the screenshots are evidence for a human,
/// the counters are what the assertions are about. They are attachments of the
/// result bundle; build.sh exports them to DAO_EVIDENCE_DIR, with the EVIDENCE
/// lines printed here.
final class LauncherUITests: XCTestCase {
    private static let pitchLimit = 1.2
    private static let secondsPerSecond = 1.134375
    /// Both ends of an interval are read from a status line that is up to one
    /// tick old (about 0.4 s here, more under load), so the interval's
    /// simulated time is known to within about a second either way.
    private static let rateTolerance: TimeInterval = 1.5

    private struct Status {
        var presented: Int64
        var seconds: Double
        var pushed: Int64
        var yaw: Double
        var pitch: Double
        var wall: Date

        static let missing = Status(presented: 0, seconds: -1, pushed: 0, yaw: .nan, pitch: .nan)

        init(presented: Int64, seconds: Double, pushed: Int64, yaw: Double, pitch: Double) {
            self.presented = presented
            self.seconds = seconds
            self.pushed = pushed
            self.yaw = yaw
            self.pitch = pitch
            self.wall = Date()
        }

        init?(_ raw: String) {
            var fields: [String: String] = [:]
            for pair in raw.split(separator: ";") {
                let kv = pair.split(separator: "=", maxSplits: 1).map(String.init)
                if kv.count == 2 { fields[kv[0]] = kv[1] }
            }
            guard let p = fields["presented"].flatMap(Int64.init),
                  let s = fields["seconds"].flatMap(Double.init),
                  let u = fields["pushed"].flatMap(Int64.init),
                  let y = fields["yaw"].flatMap(Double.init),
                  let t = fields["pitch"].flatMap(Double.init) else { return nil }
            self.init(presented: p, seconds: s, pushed: u, yaw: y, pitch: t)
        }

        var text: String {
            "presented=\(presented) seconds=\(String(format: "%.3f", seconds)) pushed=\(pushed) " +
            "yaw=\(String(format: "%.3f", yaw)) pitch=\(String(format: "%.3f", pitch))"
        }
    }

    /// One line of evidence, stamped with the runner's clock.
    private func note(_ text: String) {
        print("EVIDENCE \(ISO8601DateFormatter().string(from: Date())) \(text)")
    }

    private struct Shot {
        let name: String
        let png: Data
    }

    /// Takes a screenshot. Callable from any thread (unlike event synthesis).
    private func shoot(_ name: String) -> Shot {
        let shot = Shot(name: name, png: XCUIScreen.main.screenshot().pngRepresentation)
        note("capture \(name).png bytes=\(shot.png.count)")
        return shot
    }

    /// Adds a screenshot to the result bundle. Test thread only.
    private func attach(_ shot: Shot) {
        let attachment = XCTAttachment(uniformTypeIdentifier: "public.png", name: "\(shot.name).png",
                                       payload: shot.png, userInfo: nil)
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    private func capture(_ name: String) {
        attach(shoot(name))
    }

    private var statusFile: URL { RenderStatusFile.url() }

    /// The host's last status line, as written; `.missing` until the host has
    /// written one in this launch.
    private func status() -> Status {
        guard let raw = RenderStatusFile.read(from: statusFile), let parsed = Status(raw) else {
            return .missing
        }
        return parsed
    }

    private func wait(timeout: TimeInterval, _ condition: () -> Bool) -> Bool {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if condition() { return true }
            Thread.sleep(forTimeInterval: 0.25)
        }
        return condition()
    }

    /// Waits until the frame loop has run `ticks` more ticks after the last raw
    /// fact arrived: everything a finished drag queued has been consumed.
    private func settle(ticks: Int64 = 3, timeout: TimeInterval = 40) -> Status {
        var quiet = status()
        var quietSince = Date()
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            Thread.sleep(forTimeInterval: 0.25)
            let current = status()
            if current.pushed != quiet.pushed {
                quiet = current
                quietSince = Date()
            } else if current.presented >= quiet.presented + ticks,
                      Date().timeIntervalSince(quietSince) >= 0.8 {
                return current
            }
        }
        return status()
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

    /// One-finger drag from `from` to `to` (normalized offsets in the app's
    /// frame) at `velocity`, synthesized on the main thread, where XCUITest
    /// requires it and where it blocks for the whole gesture. Raw touch facts
    /// only: what the drag does is dao.gui.event's and the portable
    /// controller's decision.
    ///
    /// When a mid capture is asked for, it is taken on another thread: a
    /// screenshot may be taken from any thread, and the status is a file. It is
    /// timed from the moment this drag's first raw facts reach the host,
    /// `midAfter` seconds after it: XCUITest waits for the app to idle before
    /// it synthesizes anything, and this app is never idle for more than a
    /// moment between two render ticks, so the call is not a usable time
    /// origin.
    ///
    /// Returns the mid-drag status (nil unless a mid capture was asked for)
    /// and how long the synthesis took.
    private func drag(_ app: XCUIApplication, from: CGVector, to: CGVector, velocity: Double,
                      midCapture: String?, midAfter: TimeInterval, midNote: String)
        -> (mid: Status?, movingFor: TimeInterval) {
        let size = app.frame.size
        let origin = app.coordinate(withNormalizedOffset: .zero)
        let start = origin.withOffset(CGVector(dx: from.dx * size.width, dy: from.dy * size.height))
        let end = origin.withOffset(CGVector(dx: to.dx * size.width, dy: to.dy * size.height))
        let factsBefore = status().pushed

        final class Mid {
            var status: Status?
            var shot: Shot?
        }
        let mid = Mid()
        // Created only for a drag that gets a mid capture: an expectation
        // nobody fulfills fails the test.
        var captured: XCTestExpectation?
        if let name = midCapture {
            let pending = expectation(description: "mid capture")
            captured = pending
            DispatchQueue.global(qos: .userInitiated).async {
                // Until the drag's first facts reach the host.
                let deadline = Date().addingTimeInterval(120)
                while Date() < deadline {
                    if let s = RenderStatusFile.read(from: self.statusFile).flatMap(Status.init),
                       s.pushed > factsBefore { break }
                    Thread.sleep(forTimeInterval: 0.05)
                }
                Thread.sleep(forTimeInterval: midAfter)
                mid.status = self.status()
                mid.shot = self.shoot(name)
                pending.fulfill()
            }
        }

        let began = Date()
        start.press(forDuration: 0.1, thenDragTo: end,
                    withVelocity: XCUIGestureVelocity(rawValue: CGFloat(velocity)),
                    thenHoldForDuration: 0.3)
        let movingFor = Date().timeIntervalSince(began)
        if let pending = captured {
            wait(for: [pending], timeout: 150)
            note("mid \(midNote) \(mid.status?.text ?? "missing")")
            if let shot = mid.shot { attach(shot) }
        }
        return (mid.status, movingFor)
    }

    /// Seconds must advance at the scene's animation rate between two reads:
    /// not paused (which would give about zero) and not scrubbed (which would
    /// add 12 s per viewport width), within the read tolerance.
    private func assertTimeAdvanced(from a: Status, to b: Status, _ what: String,
                                    file: StaticString = #filePath, line: UInt = #line) {
        let wall = b.wall.timeIntervalSince(a.wall)
        let expected = wall * Self.secondsPerSecond
        XCTAssertGreaterThan(b.seconds - a.seconds, expected - Self.rateTolerance,
                             "\(what): simulated time lagged (\(a.text) -> \(b.text), wall \(wall)s)",
                             file: file, line: line)
        XCTAssertLessThan(b.seconds - a.seconds, expected + Self.rateTolerance,
                          "\(what): simulated time jumped (\(a.text) -> \(b.text), wall \(wall)s)",
                          file: file, line: line)
        XCTAssertGreaterThan(b.presented, a.presented, "\(what): frames stopped presenting", file: file, line: line)
    }

    func testLauncherTapThenDragsTurnTheOrbitCamera() {
        let app = XCUIApplication()
        app.terminate()

        // 1. The launcher icon, on the home screen.
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        springboard.activate()
        let icon = findIcon(on: springboard)
        XCTAssertNotNil(icon, "the Earth Moon icon is not on the home screen")
        capture("01-launcher-home-screen-icon")

        // 2. Tap it: the app opens fullscreen and the portable program boots.
        //    The boot is slow, and no accessibility query may be made until it
        //    is over; readiness is read from the status file. A line left by an
        //    earlier run is removed first.
        RenderStatusFile.clear(statusFile)
        let launched = Date()
        icon?.tap()
        let booted = wait(timeout: 600) { self.status().presented >= 40 }
        let bootSeconds = Date().timeIntervalSince(launched)
        note(String(format: "icon tap to 40 presented frames: %.1fs (poll granularity 0.25s)", bootSeconds))
        let zeroBefore = settle()
        XCTAssertTrue(booted, "the portable program never presented frames: \(zeroBefore.text)")
        // The accessibility element carries the same line; it can be queried
        // now that the main thread returns to UIKit between ticks.
        let element = app.otherElements.matching(identifier: "dao-render-status").firstMatch
        let accessible = element.exists ? (element.value as? String).flatMap(Status.init) : nil
        XCTAssertNotNil(accessible, "the render status is not readable through accessibility")
        XCTAssertGreaterThanOrEqual(accessible?.presented ?? 0, 40, "accessibility: \(accessible?.text ?? "missing")")
        capture("02-zero-drag-before")
        note("zero-drag before \(zeroBefore.text)")

        // 3. No drag: the animation advances and the camera is the zero orbit.
        Thread.sleep(forTimeInterval: 3.0)
        let zeroAfter = settle()
        capture("03-zero-drag-after")
        note("zero-drag after \(zeroAfter.text)")
        XCTAssertEqual(zeroBefore.yaw, 0, accuracy: 1e-9, zeroBefore.text)
        XCTAssertEqual(zeroBefore.pitch, 0, accuracy: 1e-9, zeroBefore.text)
        XCTAssertEqual(zeroAfter.yaw, 0, accuracy: 1e-9, zeroAfter.text)
        XCTAssertEqual(zeroAfter.pitch, 0, accuracy: 1e-9, zeroAfter.text)
        assertTimeAdvanced(from: zeroBefore, to: zeroAfter, "zero drag")

        // 4. A horizontal drag, rightwards across 0.7 of the width: yaw turns
        //    by 2.2 rad (less the recognizer's slop and end packets), pitch
        //    stays at zero. Captured before, while the finger is down and
        //    moving, and after release.
        let yawDrag = drag(app, from: CGVector(dx: 0.2, dy: 0.5), to: CGVector(dx: 0.9, dy: 0.5),
                           velocity: 100, midCapture: "04-yaw-drag-mid", midAfter: 1.0,
                           midNote: "yaw drag")
        note(String(format: "yaw drag synthesis %.2fs", yawDrag.movingFor))
        let yawAfter = settle()
        capture("05-yaw-drag-after")
        note("yaw drag after \(yawAfter.text)")
        XCTAssertGreaterThanOrEqual(yawAfter.pushed - zeroAfter.pushed, 3,
                                    "fewer raw facts than a drag has phases: \(zeroAfter.text) -> \(yawAfter.text)")
        if let mid = yawDrag.mid {
            XCTAssertLessThan(mid.yaw, zeroBefore.yaw - 0.05, "no yaw while the finger was down: \(mid.text)")
            XCTAssertGreaterThan(mid.yaw, yawAfter.yaw + 0.05, "mid-drag read is not before the end: \(mid.text)")
        } else {
            XCTFail("no mid-drag status")
        }
        XCTAssertLessThan(yawAfter.yaw, -1.95, "dragging right must decrease yaw: \(yawAfter.text)")
        XCTAssertGreaterThan(yawAfter.yaw, -2.35, "0.7 width is 2.2 rad: \(yawAfter.text)")
        XCTAssertEqual(yawAfter.pitch, 0, accuracy: 0.03, "a horizontal drag moved pitch: \(yawAfter.text)")
        assertTimeAdvanced(from: zeroAfter, to: yawAfter, "yaw drag")

        // 5. A vertical drag, upwards across 0.3 of the height (2.05 rad): the
        //    pitch passes unclamped values on its way and ends clamped at the
        //    lower limit. Yaw is untouched.
        let upDrag = drag(app, from: CGVector(dx: 0.5, dy: 0.65), to: CGVector(dx: 0.5, dy: 0.35),
                          velocity: 100, midCapture: "06-pitch-drag-up-mid", midAfter: 0.9,
                          midNote: "pitch drag up")
        note(String(format: "pitch drag up synthesis %.2fs", upDrag.movingFor))
        let upAfter = settle()
        capture("07-pitch-drag-up-after")
        note("pitch drag up after \(upAfter.text)")
        if let mid = upDrag.mid {
            XCTAssertLessThan(mid.pitch, -0.05, "no pitch while the finger was down: \(mid.text)")
            XCTAssertGreaterThan(mid.pitch, -Self.pitchLimit + 0.05, "mid-drag pitch was already clamped: \(mid.text)")
        } else {
            XCTFail("no mid-drag status")
        }
        XCTAssertEqual(upAfter.pitch, -Self.pitchLimit, accuracy: 0.002, "lower clamp: \(upAfter.text)")
        XCTAssertEqual(upAfter.yaw, yawAfter.yaw, accuracy: 0.002, "a vertical drag moved yaw: \(upAfter.text)")
        assertTimeAdvanced(from: yawAfter, to: upAfter, "pitch drag up")

        // 6. A further upward drag (another 1.37 rad): the clamp holds.
        let heldBefore = upAfter
        _ = drag(app, from: CGVector(dx: 0.5, dy: 0.6), to: CGVector(dx: 0.5, dy: 0.4),
                 velocity: 100, midCapture: nil, midAfter: 0, midNote: "")
        let heldAfter = settle()
        capture("08-pitch-drag-up-further-held")
        note("pitch drag further up \(heldAfter.text)")
        XCTAssertGreaterThanOrEqual(heldAfter.pushed - heldBefore.pushed, 3,
                                    "the further drag produced no raw facts: \(heldBefore.text) -> \(heldAfter.text)")
        XCTAssertEqual(heldAfter.pitch, -Self.pitchLimit, accuracy: 0.002,
                       "the lower clamp did not hold: \(heldAfter.text)")

        // 7. A long downward drag (3.4 rad): from the lower clamp to the upper.
        let downDrag = drag(app, from: CGVector(dx: 0.5, dy: 0.25), to: CGVector(dx: 0.5, dy: 0.75),
                            velocity: 120, midCapture: "09-pitch-drag-down-mid", midAfter: 1.2,
                            midNote: "pitch drag down")
        note(String(format: "pitch drag down synthesis %.2fs", downDrag.movingFor))
        let downAfter = settle()
        capture("10-pitch-drag-down-after")
        note("pitch drag down after \(downAfter.text)")
        if let mid = downDrag.mid {
            XCTAssertGreaterThan(mid.pitch, -Self.pitchLimit + 0.05, "no pitch while the finger was down: \(mid.text)")
            XCTAssertLessThan(mid.pitch, Self.pitchLimit - 0.05, "mid-drag pitch was already clamped: \(mid.text)")
        } else {
            XCTFail("no mid-drag status")
        }
        XCTAssertEqual(downAfter.pitch, Self.pitchLimit, accuracy: 0.002, "upper clamp: \(downAfter.text)")
        XCTAssertEqual(downAfter.yaw, yawAfter.yaw, accuracy: 0.002, "a vertical drag moved yaw: \(downAfter.text)")
        assertTimeAdvanced(from: heldAfter, to: downAfter, "pitch drag down")

        // 8. And with no finger down, the animation still advances, with the
        //    camera where the drags left it.
        Thread.sleep(forTimeInterval: 3.0)
        let final = settle()
        capture("11-zero-drag-after")
        note("zero-drag final \(final.text)")
        XCTAssertEqual(final.yaw, downAfter.yaw, accuracy: 0.002)
        XCTAssertEqual(final.pitch, Self.pitchLimit, accuracy: 0.002)
        assertTimeAdvanced(from: downAfter, to: final, "final zero drag")
    }
}
