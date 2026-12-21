import Foundation

/// The render status line, also written to a file by the host.
///
/// The app's non-visual accessibility element carries the same line, but an
/// accessibility query cannot be served while the main thread is inside the
/// portable program's boot, which takes minutes on the simulator: XCUITest
/// fails a query after about 90 s of an unresponsive main thread. This file
/// can be read without the app's help. It is written from the status clock,
/// which fires only while the main thread is back in UIKit between two render
/// ticks, so a line that says frames have presented was written after exactly
/// that happened.
///
/// Simulator only, by construction: the app and its UI test runner are two
/// processes of one simulator device, which shares the host's filesystem, so
/// an absolute /tmp path is the same file for both. Observation only: nothing
/// in the render path reads it.
enum RenderStatusFile {
    static let bundleIdentifier = "world.datom.earthmoon.ios"

    /// /tmp/<bundle id>/render-status.txt
    static func url(bundleIdentifier: String = bundleIdentifier) -> URL {
        URL(fileURLWithPath: "/tmp", isDirectory: true)
            .appendingPathComponent(bundleIdentifier, isDirectory: true)
            .appendingPathComponent("render-status.txt", isDirectory: false)
    }

    private static var lastWritten: String?

    /// Replaces the file's content when it differs from the last line written.
    static func write(_ line: String, to url: URL = url()) {
        guard line != lastWritten else { return }
        do {
            try FileManager.default.createDirectory(at: url.deletingLastPathComponent(),
                                                    withIntermediateDirectories: true)
            try line.write(to: url, atomically: true, encoding: .utf8)
            lastWritten = line
        } catch {
            // Evidence only; never a reason to disturb the render loop.
            print("DAO_IOS_STATUS_FILE write failed: \(error)")
        }
    }

    static func read(from url: URL = url()) -> String? {
        try? String(contentsOf: url, encoding: .utf8)
    }

    /// Removes a line left by an earlier run, so nothing stale can read as
    /// "frames presented" before this launch has presented any.
    static func clear(_ url: URL = url()) {
        try? FileManager.default.removeItem(at: url)
    }
}
