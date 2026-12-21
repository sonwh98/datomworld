/// Swift's view of the native host boundary: thin wrappers so the app and the
/// tests call the same C entry points without repeating C names. Nothing here
/// decides anything about rendering; each call passes a host effect through.
import UIKit

enum HostBoundary {
    static var presented: Int64 { dao_ios_presented_count() }
    static var pushed: Int64 { dao_ios_pointer_pushed_count() }
    static var dropped: Int64 { dao_ios_pointer_dropped_count() }
    static var lastSeconds: Double { dao_ios_last_seconds() }
    static var lastTickMs: Double { dao_ios_last_tick_ms() }
    static var surfaceState: Int32 { dao_ios_surface_state() }
    static var activity: Int32 { dao_ios_activity_state() }
    /// -1 until the loop has ended.
    static var exitCode: Int64 { dao_ios_exit_code() }

    @discardableResult
    static func push(_ fact: PointerFact) -> Bool {
        var native = fact.native
        return dao_ios_pointer_push(&native)
    }

    static func setSurface(view: UIView, width: UInt32, height: UInt32, scale: Double) {
        dao_ios_set_surface(Unmanaged.passUnretained(view).toOpaque(), width, height, scale)
    }

    static func clearSurface() { dao_ios_clear_surface() }
    static func setActivity(_ state: Int32) { dao_ios_set_activity(state) }

    /// Observation of the recognizer's output, relayed by the portable program.
    static var gestureCount: Int64 { dao_ios_gesture_count() }
    static var gestureDelta: (x: Double, y: Double) { (dao_ios_gesture_dx(), dao_ios_gesture_dy()) }
    /// The controller's orbit camera (radians), as the portable program last relayed it.
    static var camera: (yaw: Double, pitch: Double) {
        var yaw = 0.0, pitch = 0.0
        dao_ios_camera(&yaw, &pitch)
        return (yaw, pitch)
    }
    static var gestureName: String {
        var buf = [CChar](repeating: 0, count: 48)
        dao_ios_gesture_name(&buf, buf.count)
        return String(cString: buf)
    }

    /// Pops one queued raw fact (tests drain stale facts with this).
    static func pop() -> PointerFact? {
        var fact = dao_ios_pointer_fact()
        guard dao_ios_pop_fact(&fact) else { return nil }
        return PointerFact(id: fact.id, timeUs: fact.time_us, x: fact.x, y: fact.y,
                           pressure: fact.pressure, majorRadius: fact.major_radius,
                           phase: PointerFact.Phase(rawValue: fact.phase) ?? .cancel,
                           buttons: fact.buttons)
    }

    static func drain() -> [PointerFact] {
        var facts: [PointerFact] = []
        while let fact = pop() { facts.append(fact) }
        return facts
    }

    static let active: Int32 = Int32(DAO_IOS_ACTIVE)
    static let background: Int32 = Int32(DAO_IOS_BACKGROUND)

    /// Enter the portable program's render loop on the calling (main) thread.
    /// Returns after a fault or a --frames budget; never returns in normal use.
    static func run(passthrough: [String]) -> Int32 {
        // Copied, never freed: the C side keeps the strings for the loop's life.
        var argv: [UnsafePointer<CChar>?] = RenderLoopArguments.argv(passthrough).map {
            UnsafePointer(strdup($0))
        }
        return dao_ios_run(Int32(argv.count), &argv)
    }
}
