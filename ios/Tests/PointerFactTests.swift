import XCTest
@testable import DatomWorld

/// The host column's only touch logic: copying a UITouch into a raw fact.
/// Nothing here may compute a gesture, and these tests pin that boundary.
final class PointerFactTests: XCTestCase {
    private func make(phase: PointerFact.Phase, location: CGPoint = CGPoint(x: 10, y: 20),
                      scale: CGFloat = 3, timestamp: TimeInterval = 12.5,
                      force: CGFloat = 0, maximumForce: CGFloat = 0) -> PointerFact {
        PointerFact.make(id: 7, phase: phase, location: location, scale: scale, timestamp: timestamp,
                         force: force, maximumForce: maximumForce, majorRadius: 4.25)
    }

    func testPositionIsPixelsAtTopLeftOriginScaledByTheDisplayScale() {
        let fact = make(phase: .move, location: CGPoint(x: 1.5, y: 40), scale: 3)
        XCTAssertEqual(fact.x, 4.5)
        XCTAssertEqual(fact.y, 120)
        // Raw: no y-flip, no normalization, no delta. The portable program
        // owns the y-up logical transform through the surface's :dpi-scale.
        XCTAssertEqual(fact.majorRadius, 4.25)
    }

    func testButtonsFollowTheContactRule() {
        XCTAssertEqual(make(phase: .down).buttons, 1)
        XCTAssertEqual(make(phase: .move).buttons, 1)
        XCTAssertEqual(make(phase: .up).buttons, 0)
        XCTAssertEqual(make(phase: .cancel).buttons, 0)
    }

    func testPhaseCodesMatchTheNativeBoundary() {
        XCTAssertEqual(PointerFact.Phase.down.rawValue, 0)
        XCTAssertEqual(PointerFact.Phase.move.rawValue, 1)
        XCTAssertEqual(PointerFact.Phase.up.rawValue, 2)
        XCTAssertEqual(PointerFact.Phase.cancel.rawValue, 3)
    }

    func testTimeIsMonotonicMicroseconds() {
        XCTAssertEqual(make(phase: .down, timestamp: 12.5).timeUs, 12_500_000)
        XCTAssertEqual(make(phase: .down, timestamp: 0.000001).timeUs, 1)
    }

    func testPressureIsNormalizedAndZeroWithoutSensingHardware() {
        XCTAssertEqual(make(phase: .move, force: 1.5, maximumForce: 4).pressure, 0.375, accuracy: 1e-12)
        XCTAssertEqual(make(phase: .move, force: 9, maximumForce: 4).pressure, 1)
        XCTAssertEqual(make(phase: .move, force: 0, maximumForce: 0).pressure, 0)
    }

    func testAScaleOfZeroFallsBackToOne() {
        let fact = make(phase: .down, location: CGPoint(x: 2, y: 3), scale: 0)
        XCTAssertEqual(fact.x, 2)
        XCTAssertEqual(fact.y, 3)
    }

    func testRenderLoopArgumentsTakeOnlyWhatFollowsTheMarker() {
        XCTAssertEqual(RenderLoopArguments.afterMarker(["EarthMoon", "--frames", "3"]), [])
        XCTAssertEqual(RenderLoopArguments.afterMarker(["EarthMoon", "--", "--frames", "3", "x"]),
                       ["--frames", "3", "x"])
        XCTAssertEqual(RenderLoopArguments.afterMarker(["EarthMoon", "--"]), [])
        // The Jolt CLI's own arguments, the driver, then the passthrough intact.
        XCTAssertEqual(RenderLoopArguments.argv(["--frames", "30"]).prefix(4),
                       ["jolt", "-Srepro", "-M:jolt", "earth_moon_ios.jolt"])
        XCTAssertEqual(RenderLoopArguments.argv(["--frames", "30", "x"]).dropFirst(4), ["--frames", "30", "x"])
        XCTAssertEqual(RenderLoopArguments.argv([]), ["jolt", "-Srepro", "-M:jolt", "earth_moon_ios.jolt"])
    }

    func testStatusEncodingIsParseable() {
        let status = RenderStatus.encode(presented: 12, seconds: 3.25, activity: 1, surface: 1,
                                         pushed: 4, exitCode: -1, yaw: 0.5, pitch: -1.2)
        XCTAssertEqual(status, "presented=12;seconds=3.250;activity=1;surface=1;pushed=4;exit=-1;yaw=0.500;pitch=-1.200")
    }
}
