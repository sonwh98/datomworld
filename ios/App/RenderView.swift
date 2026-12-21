import UIKit
import QuartzCore

/// The fullscreen Metal view. Its layer is the CAMetalLayer; WGPU's Metal
/// backend presents every frame into it through the attached surface. Swift
/// never draws into this layer and never reads a pixel back from it.
///
/// The view also forwards touches as raw facts (see PointerFact). It installs
/// no gesture recognizers: dao.gui.event, inside the portable program, owns
/// recognition.
final class RenderView: UIView {
    override class var layerClass: AnyClass { CAMetalLayer.self }

    /// Non-visual: carries the render loop's status as an accessibility value,
    /// so UI tests can wait for real presented frames without any on-screen HUD.
    let statusElement = UIAccessibilityElement(accessibilityContainer: self as Any)

    private var identity = PointerIdentity()
    private var pushed = 0
    private var dropped = 0

    override init(frame: CGRect) {
        super.init(frame: frame)
        isMultipleTouchEnabled = true
        backgroundColor = .black
        if let layer = layer as? CAMetalLayer {
            layer.contentsScale = 0 // resolved to the display scale in didMoveToWindow
            layer.framebufferOnly = true
            layer.isOpaque = true
        }
        statusElement.accessibilityLabel = "dao-render-status"
        statusElement.accessibilityIdentifier = "dao-render-status"
        statusElement.accessibilityValue = "presented=0"
        statusElement.accessibilityTraits = .none
        statusElement.accessibilityFrameInContainerSpace = CGRect(origin: .zero, size: CGSize(width: 1, height: 1))
        accessibilityElements = [statusElement]
    }

    required init?(coder: NSCoder) {
        fatalError("RenderView is created in code")
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        // Pixels per point for the layer's drawables: the screen's scale, then
        // the trait's, then 1. The same number is handed to the portable program
        // as the surface's :dpi-scale, so pixels become logical points there.
        let resolved = window?.screen.scale ?? (traitCollection.displayScale > 0 ? traitCollection.displayScale : 1)
        contentScaleFactor = resolved
        if let layer = layer as? CAMetalLayer {
            layer.contentsScale = resolved
        }
    }

    /// The view's pixel extent: bounds in points times the content scale. This
    /// is the size handed to the native surface attach alongside the view.
    var pixelExtent: (width: UInt32, height: UInt32, scale: Double) {
        let scale = Double(contentScaleFactor > 0 ? contentScaleFactor : 1)
        let w = UInt32((Double(bounds.width) * scale).rounded(.down))
        let h = UInt32((Double(bounds.height) * scale).rounded(.down))
        return (w, h, scale)
    }

    // MARK: Touches -> raw facts

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        forward(touches, phase: .down, event: event)
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        forward(touches, phase: .move, event: event)
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        forward(touches, phase: .up, event: event)
        for touch in touches { identity.retire(touch) }
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        forward(touches, phase: .cancel, event: event)
        for touch in touches { identity.retire(touch) }
    }

    /// Every coalesced sample of every changed touch becomes one fact, each
    /// with its own position and timestamp, in event order.
    private func forward(_ touches: Set<UITouch>, phase: PointerFact.Phase, event: UIEvent?) {
        let ordered = touches.sorted { $0.timestamp < $1.timestamp }
        for touch in ordered {
            let samples = (phase == .move ? event?.coalescedTouches(for: touch) : nil) ?? [touch]
            let id = identity.id(for: touch)
            for sample in samples {
                let fact = PointerFact.make(
                    id: id,
                    phase: phase,
                    location: sample.location(in: self),
                    scale: contentScaleFactor,
                    timestamp: sample.timestamp,
                    force: sample.force,
                    maximumForce: sample.maximumPossibleForce,
                    majorRadius: sample.majorRadius)
                if HostBoundary.push(fact) {
                    pushed += 1
                } else {
                    dropped += 1
                }
            }
        }
    }

    var pushedCount: Int { pushed }
    var droppedCount: Int { dropped }
}

extension PointerFact {
    /// The C layout the native queue stores (byte-compatible by declaration).
    var native: dao_ios_pointer_fact {
        var fact = dao_ios_pointer_fact()
        fact.id = id
        fact.time_us = timeUs
        fact.x = x
        fact.y = y
        fact.pressure = pressure
        fact.major_radius = majorRadius
        fact.phase = phase.rawValue
        fact.buttons = buttons
        return fact
    }
}
