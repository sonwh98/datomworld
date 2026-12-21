import XCTest
@testable import DatomWorld

/// The on-screen gate, hosted in the app: the portable program presents real
/// frames to the view the host hands off, and drags delivered as raw facts turn
/// the orbit camera that the shared controller owns. One bounded run per
/// process.
///
/// The expected camera values are the shared core's, which this host consumes
/// and does not redefine (src/cljc/datomworld/demo/earth_moon_input.cljc
/// apply-orbit-delta; earth_moon_scene.cljc orbit-pitch-limit and
/// animation-seconds-per-second): a drag across the viewport width turns pi
/// radians, dragging right decreases yaw, dragging up decreases pitch, pitch is
/// clamped to +/- 1.2 radians, and under :orbit a drag never touches simulated
/// time, which keeps running at 1.134375 seconds per wall second.
///
/// Every number asserted here is read back from the portable program through
/// the host's observation accessors (the controller's camera and the gestures
/// it relayed), never inferred from pixels.
final class LiveRenderTests: XCTestCase {
    private static let pitchLimit = 1.2
    private static let radiansPerWidth = Double.pi
    /// earth_moon_scene.cljc animation-seconds-per-second: the scene's fixed
    /// step (frame-step-seconds 0.01815 per frame-interval-ms 16) is not 1x.
    private static let secondsPerSecond = 1.134375

    private struct Camera {
        var yaw: Double
        var pitch: Double
        var seconds: Double
        var wall: Date

        static let unread = Camera(yaw: .nan, pitch: .nan, seconds: .nan, wall: .distantPast)

        static func read() -> Camera {
            let (yaw, pitch) = HostBoundary.camera
            return Camera(yaw: yaw, pitch: pitch, seconds: HostBoundary.lastSeconds, wall: Date())
        }
    }

    /// State shared with the main-queue blocks below. They all run on the main
    /// thread, inside the loop's pumps; no other thread touches it.
    private final class Trace {
        var before = Camera.unread
        var afterHorizontal = Camera.unread
        var afterUp = Camera.unread
        var afterUpAgain = Camera.unread
        var afterDown = Camera.unread
        var injected = 0
    }

    /// A one-finger drag as raw facts: down, moves, up. Pixels at the device
    /// scale, exactly what RenderView would queue for a real touch.
    private func dragFacts(from: CGPoint, to: CGPoint, steps: Int, scale: Double, startUs: Int64) -> [PointerFact] {
        var facts: [PointerFact] = []
        for i in 0...steps {
            let t = Double(i) / Double(steps)
            let phase: PointerFact.Phase = i == 0 ? .down : (i == steps ? .up : .move)
            let point = CGPoint(x: from.x + (to.x - from.x) * t, y: from.y + (to.y - from.y) * t)
            facts.append(PointerFact(id: 9001, timeUs: startUs + Int64(i) * 8_000,
                                     x: point.x * scale, y: point.y * scale, pressure: 0,
                                     majorRadius: 0, phase: phase,
                                     buttons: phase == .up ? 0 : 1))
        }
        return facts
    }

    func testPresentsToHandedOffViewAndDragsTurnTheOrbitCamera() throws {
        // The scene delegate already built the window and handed the view off;
        // under XCTest it deliberately did not start the loop.
        let controller = UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .flatMap(\.windows)
            .compactMap(\.rootViewController)
            .compactMap { $0 as? RenderViewController }
            .first
        let view = try XCTUnwrap(controller?.renderView)
        controller?.view.setNeedsLayout()
        controller?.view.layoutIfNeeded()
        controller?.handOffSurface()
        XCTAssertEqual(HostBoundary.surfaceState, 1, "the view was not handed off")
        HostBoundary.setActivity(HostBoundary.active)
        _ = HostBoundary.drain()
        // The queue's counters are cumulative for the process, and the queue
        // tests may have run first in it: assert on what this run added.
        let pushed0 = HostBoundary.pushed, dropped0 = HostBoundary.dropped, presented0 = HostBoundary.presented

        // Logical points. dragFacts multiplies by the scale into pixels, as
        // RenderView does; the controller owns the y-up transform.
        let scale = view.pixelExtent.scale
        let width = Double(view.pixelExtent.width) / scale
        let height = Double(view.pixelExtent.height) / scale
        XCTAssertGreaterThan(width, 0)
        XCTAssertGreaterThan(height, width, "expected a portrait view")
        let midX = width * 0.5
        // Rightwards across 0.6 of the width: -0.6 pi, no pitch.
        let horizontal = dragFacts(from: CGPoint(x: width * 0.25, y: height * 0.5),
                                   to: CGPoint(x: width * 0.85, y: height * 0.5),
                                   steps: 24, scale: scale, startUs: 1_000_000)
        // Upwards across 0.8 of the height: far past -pitchLimit, so it clamps.
        let upLong = dragFacts(from: CGPoint(x: midX, y: height * 0.9),
                               to: CGPoint(x: midX, y: height * 0.1),
                               steps: 24, scale: scale, startUs: 10_000_000)
        // Upwards again, past where the clamp already is.
        let upAgain = dragFacts(from: CGPoint(x: midX, y: height * 0.7),
                                to: CGPoint(x: midX, y: height * 0.3),
                                steps: 24, scale: scale, startUs: 20_000_000)
        // Downwards across 0.8 of the height: from one clamp to the other.
        let downLong = dragFacts(from: CGPoint(x: midX, y: height * 0.1),
                                 to: CGPoint(x: midX, y: height * 0.9),
                                 steps: 24, scale: scale, startUs: 30_000_000)
        let drags = [horizontal, upLong, upAgain, downLong]
        for drag in drags {
            XCTAssertEqual(drag.count, 25)
            XCTAssertEqual(drag.first?.phase, PointerFact.Phase.down)
            XCTAssertEqual(drag.last?.phase, PointerFact.Phase.up)
        }

        let trace = Trace()
        func inject(_ drag: [PointerFact]) {
            for fact in drag where HostBoundary.push(fact) { trace.injected += 1 }
        }
        // Main-queue timers fire only inside the loop's pumps (between them the
        // main thread is inside the portable program), so each block is
        // scheduled from the previous one: the sequence is relative to the
        // block that takes the baseline, whatever the boot took. The baseline
        // itself waits for presented frames: until one is noted, lastSeconds
        // is still its initial zero, and the first frame carries seconds of
        // setup latency (measured in the scene's own clock: the first 30 frames
        // take about 14.6 s where 30 steady ones take 9), so it is not a valid
        // read of the clock.
        // Each drag is injected on its own and left a few ticks to be drained
        // before the next one, so the reads are between gestures.
        func begin() {
            trace.before = .read()
            DispatchQueue.main.asyncAfter(deadline: .now() + 1.0) { inject(horizontal) }
            DispatchQueue.main.asyncAfter(deadline: .now() + 3.5) {
                trace.afterHorizontal = .read()
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { inject(upLong) }
                DispatchQueue.main.asyncAfter(deadline: .now() + 3.0) {
                    trace.afterUp = .read()
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { inject(upAgain) }
                    DispatchQueue.main.asyncAfter(deadline: .now() + 2.5) {
                        trace.afterUpAgain = .read()
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { inject(downLong) }
                        DispatchQueue.main.asyncAfter(deadline: .now() + 3.0) {
                            trace.afterDown = .read()
                            // Everything observed. Keep presenting until the
                            // run has shown a sustained stream (100 frames),
                            // then end the loop from the next tick; the
                            // --frames budget is only the hard bound.
                            func finish() {
                                if HostBoundary.presented - presented0 >= 100 {
                                    dao_ios_request_stop()
                                } else {
                                    DispatchQueue.main.asyncAfter(deadline: .now() + 1.0, execute: finish)
                                }
                            }
                            finish()
                        }
                    }
                }
            }
        }
        func awaitFrames() {
            if HostBoundary.presented - presented0 >= 3 {
                begin()
            } else {
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.1, execute: awaitFrames)
            }
        }
        awaitFrames()

        let started = Date()
        let status = HostBoundary.run(passthrough: ["--frames", "5000"])
        let elapsed = Date().timeIntervalSince(started)

        func line(_ label: String, _ c: Camera) -> String {
            "yaw=\(String(format: "%.6f", c.yaw)) pitch=\(String(format: "%.6f", c.pitch)) " +
            "seconds=\(String(format: "%.3f", c.seconds)) wall=\(String(format: "%.2f", c.wall.timeIntervalSince1970))"
        }
        print("LIVE_RENDER status=\(status) presented=\(HostBoundary.presented) elapsed=\(elapsed)s " +
              "pushed=\(HostBoundary.pushed) dropped=\(HostBoundary.dropped) " +
              "gestures=\(HostBoundary.gestureCount) last='\(HostBoundary.gestureName)' " +
              "logical=\(Int(width))x\(Int(height)) scale=\(scale)")
        print("LIVE_CAMERA before          \(line("before", trace.before))")
        print("LIVE_CAMERA afterHorizontal \(line("afterHorizontal", trace.afterHorizontal))")
        print("LIVE_CAMERA afterUp         \(line("afterUp", trace.afterUp))")
        print("LIVE_CAMERA afterUpAgain    \(line("afterUpAgain", trace.afterUpAgain))")
        print("LIVE_CAMERA afterDown       \(line("afterDown", trace.afterDown))")

        XCTAssertEqual(status, 0, "the portable program did not end its bounded run cleanly")
        XCTAssertEqual(dao_ios_stop_requested(), 1, "the loop ended before the host asked it to")
        XCTAssertGreaterThanOrEqual(HostBoundary.presented - presented0, 100, "not a sustained stream of frames")
        XCTAssertEqual(trace.injected, drags.reduce(0) { $0 + $1.count })
        XCTAssertGreaterThanOrEqual(HostBoundary.pushed - pushed0, Int64(trace.injected),
                                    "an injected fact never reached the queue")
        XCTAssertEqual(HostBoundary.dropped - dropped0, 0, "raw facts were dropped")

        // The facts came back out of dao.gui.event as pans.
        XCTAssertGreaterThanOrEqual(HostBoundary.gestureCount, 4, "dao.gui.event relayed too few gestures")
        XCTAssertTrue(HostBoundary.gestureName.hasPrefix("pan"), HostBoundary.gestureName)

        // Before any drag: the controller's zero orbit.
        XCTAssertEqual(trace.before.yaw, 0, accuracy: 1e-9)
        XCTAssertEqual(trace.before.pitch, 0, accuracy: 1e-9)

        // Horizontal drag: yaw turned the shared core's way and amount (right
        // decreases it; 0.6 width is 1.88 rad, less up to the 10 pt slop), and
        // pitch stayed at zero.
        XCTAssertLessThan(trace.afterHorizontal.yaw, -1.6, line("afterHorizontal", trace.afterHorizontal))
        XCTAssertGreaterThan(trace.afterHorizontal.yaw, -2.0, line("afterHorizontal", trace.afterHorizontal))
        XCTAssertEqual(trace.afterHorizontal.pitch, 0, accuracy: 0.02)

        // Up past the limit: clamped exactly at -limit; a further upward drag
        // leaves it there (it would be far below the limit unclamped).
        XCTAssertEqual(trace.afterUp.pitch, -Self.pitchLimit, accuracy: 1e-6, line("afterUp", trace.afterUp))
        XCTAssertEqual(trace.afterUp.yaw, trace.afterHorizontal.yaw, accuracy: 1e-9,
                       "a vertical drag turned yaw")
        XCTAssertEqual(trace.afterUpAgain.pitch, -Self.pitchLimit, accuracy: 1e-6, line("afterUpAgain", trace.afterUpAgain))

        // Down from one clamp to the other: clamped exactly at +limit.
        XCTAssertEqual(trace.afterDown.pitch, Self.pitchLimit, accuracy: 1e-6, line("afterDown", trace.afterDown))
        XCTAssertEqual(trace.afterDown.yaw, trace.afterHorizontal.yaw, accuracy: 1e-9)

        // Simulated time kept running at the scene's animation rate through
        // every drag: orbit never scrubs it and never pauses it. A read is up
        // to one tick (about 0.5 s) behind the last presented frame, on both
        // ends of an interval.
        let snapshots = [trace.before, trace.afterHorizontal, trace.afterUp, trace.afterUpAgain, trace.afterDown]
        for (index, pair) in zip(snapshots, snapshots.dropFirst()).enumerated() {
            let (a, b) = pair
            let wall = b.wall.timeIntervalSince(a.wall)
            XCTAssertGreaterThan(wall, 0.5, "reads \(index) and \(index + 1) were not separated by a drag interval")
            XCTAssertGreaterThan(b.seconds - a.seconds, wall * Self.secondsPerSecond - 1.0,
                                 "simulated time lagged between reads \(index) and \(index + 1)")
            XCTAssertLessThan(b.seconds - a.seconds, wall * Self.secondsPerSecond + 1.0,
                              "simulated time jumped between reads \(index) and \(index + 1): scrubbed?")
        }
    }
}
