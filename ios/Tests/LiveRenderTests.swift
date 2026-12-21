import XCTest
@testable import DatomWorld

/// The on-screen gate, hosted in the app: the portable program presents real
/// frames to the view the host hands off, and a drag delivered as raw facts is
/// interpreted by the portable recognizer. One bounded run per process.
///
/// What this asserts, and only this:
///   - WGPU presented >= 100 frames to the handed-off view (counted from the
///     presentation facts the driver relays);
///   - synthetic raw facts pushed through the same queue touches use came back
///     out of dao.gui.event as a recognized pan with a nonzero recognizer delta;
///   - the controller's simulated time moved by far more than natural playback
///     would in the same wall time, i.e. the drag did something (under master's
///     shared core the drag action is :scrub).
final class LiveRenderTests: XCTestCase {
    /// A one-finger horizontal drag as raw facts: down, moves, up. Pixels at
    /// the device scale, exactly what RenderView would queue for a real touch.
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

    func testPresentsToHandedOffViewAndPortableRecognizerInterpretsADrag() throws {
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

        let scale = view.pixelExtent.scale
        let width = Double(view.pixelExtent.width) / scale
        let drag = dragFacts(from: CGPoint(x: width * 0.25, y: 200),
                             to: CGPoint(x: width * 0.85, y: 200), steps: 24, scale: scale,
                             startUs: Int64(HostBoundary.lastTickMs) * 1000 + 1_000_000)
        XCTAssertEqual(drag.first?.phase, PointerFact.Phase.down)
        XCTAssertEqual(drag.last?.phase, PointerFact.Phase.up)

        // Injected from the main queue while the loop is pumping the run loop,
        // i.e. exactly how touches arrive. `before`/`after` bracket the drag.
        var before = -1.0
        var after = -1.0
        var injected = 0
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) {
            before = HostBoundary.lastSeconds
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.0) {
            for fact in drag where HostBoundary.push(fact) { injected += 1 }
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.5) {
            after = HostBoundary.lastSeconds
        }

        let started = Date()
        let status = HostBoundary.run(passthrough: ["--frames", "300"])
        let elapsed = Date().timeIntervalSince(started)
        print("LIVE_RENDER status=\(status) presented=\(HostBoundary.presented) elapsed=\(elapsed)s " +
              "pushed=\(HostBoundary.pushed) gestures=\(HostBoundary.gestureCount) " +
              "last='\(HostBoundary.gestureName)' delta=\(HostBoundary.gestureDelta) " +
              "seconds before=\(before) after=\(after) now=\(HostBoundary.lastSeconds)")

        XCTAssertEqual(status, 0, "the portable program did not end its bounded run cleanly")
        XCTAssertGreaterThanOrEqual(HostBoundary.presented, 100)
        XCTAssertEqual(drag.count, 25)
        XCTAssertEqual(injected, drag.count)
        XCTAssertGreaterThanOrEqual(HostBoundary.gestureCount, 1, "dao.gui.event relayed no gesture")
        XCTAssertTrue(HostBoundary.gestureName.hasPrefix("pan"), HostBoundary.gestureName)
        XCTAssertGreaterThan(abs(HostBoundary.gestureDelta.x), 0.0)
        XCTAssertTrue(after - before > 2.0 || HostBoundary.lastSeconds - before > 2.0,
                      "the drag did not move simulated time: before=\(before) after=\(after)")
    }
}
