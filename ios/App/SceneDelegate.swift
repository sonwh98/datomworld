import UIKit

/// Render-loop arguments taken from the process command line, after a `--`
/// marker (launch arguments do not reach here without it): e.g.
/// `-- --frames 120` runs a bounded loop. Nothing else is interpreted.
enum RenderLoopArguments {
    static let driver = "earth_moon_ios.jolt"

    static func afterMarker(_ arguments: [String]) -> [String] {
        guard let marker = arguments.firstIndex(of: "--") else { return [] }
        return Array(arguments[(marker + 1)...])
    }

    /// The Jolt CLI argument vector, as bin/jolt would receive it for a script.
    static func argv(_ passthrough: [String]) -> [String] {
        ["jolt", "-Srepro", "-M:jolt", driver] + passthrough
    }
}

/// The status string the non-visual accessibility element carries (read by UI
/// tests to wait for real presented frames). Purely observational.
enum RenderStatus {
    static func encode(presented: Int64, seconds: Double, activity: Int32, surface: Int32,
                       pushed: Int64, exitCode: Int64, yaw: Double, pitch: Double) -> String {
        func n(_ v: Double) -> String { String(format: "%.3f", v) }
        return "presented=\(presented);seconds=\(n(seconds));activity=\(activity);surface=\(surface);pushed=\(pushed);exit=\(exitCode);yaw=\(n(yaw));pitch=\(n(pitch))"
    }
}

/// Owns the window and the fullscreen render view, reports lifecycle to the
/// native side, and starts the portable program's render loop. That is the
/// whole of its job: this is the host-effects column of the law table, and no
/// rendering, camera, or gesture decision is made here.
final class SceneDelegate: UIResponder, UIWindowSceneDelegate {
    var window: UIWindow?
    private var controller: RenderViewController?
    private var statusClock: Timer?
    private static var loopStarted = false

    func scene(_ scene: UIScene, willConnectTo session: UISceneSession,
               options connectionOptions: UIScene.ConnectionOptions) {
        guard let windowScene = scene as? UIWindowScene else { return }
        let controller = RenderViewController()
        let window = UIWindow(windowScene: windowScene)
        window.rootViewController = controller
        self.controller = controller
        self.window = window
        window.makeKeyAndVisible()
        dao_ios_set_activity(Int32(DAO_IOS_ACTIVE))
        startStatusClock()
        scheduleRenderLoop()
    }

    // MARK: Lifecycle -> the native render loop

    func sceneDidBecomeActive(_ scene: UIScene) {
        dao_ios_set_activity(Int32(DAO_IOS_ACTIVE))
        controller?.handOffSurface()
    }

    func sceneWillEnterForeground(_ scene: UIScene) {
        dao_ios_set_activity(Int32(DAO_IOS_ACTIVE))
        controller?.handOffSurface()
    }

    func sceneDidEnterBackground(_ scene: UIScene) {
        // The surface is gone while backgrounded: the portable program detaches
        // on its next tick and reattaches from the handoff above on return.
        dao_ios_set_activity(Int32(DAO_IOS_BACKGROUND))
        dao_ios_clear_surface()
    }

    func sceneDidDisconnect(_ scene: UIScene) {
        dao_ios_clear_surface()
    }

    // MARK: Render loop

    private func scheduleRenderLoop() {
        // Hosted by XCTest, the live test starts the loop itself with a frame
        // budget, so the host application does not also start an endless one.
        if NSClassFromString("XCTestCase") != nil { return }
        guard !SceneDelegate.loopStarted else { return }
        SceneDelegate.loopStarted = true
        DispatchQueue.main.async { [weak self] in self?.runRenderLoop() }
    }

    private func runRenderLoop() {
        let code = HostBoundary.run(
            passthrough: RenderLoopArguments.afterMarker(ProcessInfo.processInfo.arguments))
        if code != 0 {
            // A bounded --frames run ends here with 0; anything else is a fault.
            controller?.showLoopExit(Int(code))
        }
        tickStatus()
    }

    // MARK: Status clock

    private func startStatusClock() {
        let timer = Timer(timeInterval: 0.1, repeats: true) { [weak self] _ in self?.tickStatus() }
        RunLoop.main.add(timer, forMode: .common)
        statusClock = timer
    }

    @objc func tickStatus() {
        let presented = dao_ios_presented_count()
        controller?.setBootLabelHidden(presented > 0 || dao_ios_exit_code() >= 0)
        let line = RenderStatus.encode(
            presented: presented,
            seconds: dao_ios_last_seconds(),
            activity: HostBoundary.activity,
            surface: dao_ios_surface_state(),
            pushed: dao_ios_pointer_pushed_count(),
            exitCode: dao_ios_exit_code(),
            yaw: HostBoundary.camera.yaw,
            pitch: HostBoundary.camera.pitch)
        controller?.renderView.statusElement.accessibilityValue = line
        // The same line as a file: readable while the accessibility element is
        // not (RenderStatusFile).
        RenderStatusFile.write(line)
    }

}
