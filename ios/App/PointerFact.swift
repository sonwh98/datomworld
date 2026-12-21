import UIKit

/// One raw touch fact, in the exact shape the native host boundary takes.
///
/// This is the whole of the Swift side's involvement in gestures: identity,
/// phase, position, time and pressure are copied from the UITouch (times the
/// display scale, to pixels). No delta, velocity, slop, direction or gesture is
/// computed here; the portable dao.gui.event pan recognizer, inside the
/// portable program, interprets these facts. Fields mirror dao_ios_pointer_fact.
struct PointerFact: Equatable {
    enum Phase: Int32 {
        case down = 0
        case move = 1
        case up = 2
        case cancel = 3
    }

    var id: Int64          // unique among live pointers
    var timeUs: Int64      // monotonic microseconds
    var x: Double          // pixels, origin at the render view's top-left
    var y: Double
    var pressure: Double   // [0, 1]; 0 when the hardware reports none
    var majorRadius: Double // logical points; 0 when unknown
    var phase: Phase
    var buttons: Int32     // 1 while in contact, 0 for up/cancel

    /// - Parameters:
    ///   - location: the touch location in the render view, in points
    ///   - scale: pixels per point (the display scale)
    ///   - timestamp: the UITouch timestamp, seconds
    ///   - force, maximumForce: the UITouch's raw force readings (0 on hardware
    ///     without pressure sensing)
    static func make(id: Int64, phase: Phase, location: CGPoint, scale: CGFloat,
                     timestamp: TimeInterval, force: CGFloat, maximumForce: CGFloat,
                     majorRadius: CGFloat) -> PointerFact {
        let s = Double(scale > 0 ? scale : 1)
        let pressure: Double
        if maximumForce > 0 {
            pressure = min(1, max(0, Double(force / maximumForce)))
        } else {
            pressure = 0
        }
        return PointerFact(
            id: id,
            timeUs: Int64((timestamp * 1_000_000).rounded()),
            x: Double(location.x) * s,
            y: Double(location.y) * s,
            pressure: pressure,
            majorRadius: Double(majorRadius),
            phase: phase,
            buttons: (phase == .up || phase == .cancel) ? 0 : 1)
    }
}

/// Assigns pointer ids to live UITouches.
///
/// dao.gui.event requires ids that are unique among active pointers and are
/// reused only after an up or cancel; a monotonically increasing id per new
/// touch satisfies both. This bookkeeping is identity only, not recognition.
struct PointerIdentity {
    private var ids: [ObjectIdentifier: Int64] = [:]
    private var next: Int64 = 1

    /// The id for a touch that is already down, or a fresh one for a new touch.
    mutating func id(for touch: UITouch) -> Int64 {
        let key = ObjectIdentifier(touch)
        if let existing = ids[key] { return existing }
        let fresh = next
        next += 1
        ids[key] = fresh
        return fresh
    }

    /// Forget a touch once it has ended; its id is never reused.
    mutating func retire(_ touch: UITouch) {
        ids[ObjectIdentifier(touch)] = nil
    }

    var liveCount: Int { ids.count }
}
