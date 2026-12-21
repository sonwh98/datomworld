import UIKit

/// Hosts the fullscreen render view and reports its pixel extent to the native
/// render path whenever it changes. The view is handed off, not drawn into.
final class RenderViewController: UIViewController {
    let renderView = RenderView(frame: .zero)

    /// A transient, non-scene label shown while the portable program boots.
    /// Hidden as soon as the first frame has presented; it never covers the
    /// scene afterwards. It is app chrome (text), not rendered scene content.
    private let bootLabel = UILabel()

    override func loadView() {
        view = renderView
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        bootLabel.text = "Starting the portable program…"
        bootLabel.textColor = .white
        bootLabel.font = .preferredFont(forTextStyle: .footnote)
        bootLabel.translatesAutoresizingMaskIntoConstraints = false
        bootLabel.accessibilityIdentifier = "dao-boot-label"
        renderView.addSubview(bootLabel)
        NSLayoutConstraint.activate([
            bootLabel.centerXAnchor.constraint(equalTo: renderView.centerXAnchor),
            bootLabel.bottomAnchor.constraint(equalTo: renderView.safeAreaLayoutGuide.bottomAnchor, constant: -24),
        ])
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        handOffSurface()
    }

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        dao_ios_clear_surface()
    }

    /// The handoff row of the law table: Swift created the view (and its
    /// CAMetalLayer); this gives the view pointer and pixel extent to the native
    /// path. WGPU then owns the layer's contents.
    func handOffSurface() {
        let extent = renderView.pixelExtent
        guard extent.width > 0, extent.height > 0, isViewLoaded, renderView.window != nil else { return }
        dao_ios_set_surface(Unmanaged.passUnretained(renderView).toOpaque(),
                            extent.width, extent.height, extent.scale)
    }

    func setBootLabelHidden(_ hidden: Bool) {
        guard bootLabel.isHidden != hidden else { return }
        bootLabel.isHidden = hidden
    }

    /// The render loop ended with a non-zero status (a fault, never a normal
    /// exit): say so in plain text. Nothing about the scene is drawn here.
    func showLoopExit(_ code: Int) {
        bootLabel.text = "The portable program stopped (status \(code))."
        bootLabel.textColor = .systemRed
        bootLabel.isHidden = false
    }
}
