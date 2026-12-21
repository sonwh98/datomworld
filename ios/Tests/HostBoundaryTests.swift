import XCTest
@testable import DatomWorld

/// The native fact queue: raw facts cross it unchanged and in order. The
/// byte layout the Jolt driver reads is locked by _Static_assert in
/// ios/Native/dao_ios.c; this pins the behavior on top of it.
final class HostBoundaryTests: XCTestCase {
    override func setUp() {
        super.setUp()
        _ = HostBoundary.drain()
    }

    private func fact(_ id: Int64, _ phase: PointerFact.Phase, x: Double, y: Double) -> PointerFact {
        PointerFact(id: id, timeUs: 1_000 + id, x: x, y: y, pressure: 0.5, majorRadius: 2.25,
                    phase: phase, buttons: phase == .up ? 0 : 1)
    }

    func testFactsRoundTripUnchangedAndInFifoOrder() {
        let facts = [fact(1, .down, x: 12.25, y: 80.5), fact(1, .move, x: 48, y: 80.5),
                     fact(2, .down, x: 300, y: 400), fact(1, .up, x: 60, y: 81)]
        for f in facts { XCTAssertTrue(HostBoundary.push(f)) }
        XCTAssertEqual(HostBoundary.drain(), facts)
        XCTAssertNil(HostBoundary.pop())
    }

    func testAnOverfullQueueRefusesTheFactAndCountsTheDrop() {
        _ = HostBoundary.drain()
        let before = HostBoundary.dropped
        var accepted = 0
        for i in 0...1024 {
            if HostBoundary.push(fact(Int64(i), .move, x: 1, y: 2)) { accepted += 1 }
        }
        XCTAssertEqual(accepted, 1024)
        XCTAssertEqual(HostBoundary.dropped - before, 1)
        _ = HostBoundary.drain()
    }

    func testActivityRoundTrips() {
        HostBoundary.setActivity(HostBoundary.background)
        XCTAssertEqual(HostBoundary.activity, HostBoundary.background)
        HostBoundary.setActivity(HostBoundary.active)
        XCTAssertEqual(HostBoundary.activity, HostBoundary.active)
    }
}
