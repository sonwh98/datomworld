package world.datom.earthmoon

import android.view.Surface

/**
 * The host boundary into libearthmoon_host.so (tools/earth-moon-launcher-app/native).
 *
 * These entry points are host effects only: they start and stop the jolt child
 * process that runs the portable Earth/Moon program, hand the SurfaceView's
 * surface to it as an ANativeWindow, and queue raw pointer facts. Nothing here
 * draws, and nothing here computes a camera or a scene.
 */
object Native {
    /** Pointer packet phases, as the relay protocol defines them. */
    const val PHASE_DOWN = 1
    const val PHASE_MOVE = 2
    const val PHASE_UP = 3
    const val PHASE_CANCEL = 4

    init {
        System.loadLibrary("earthmoon_host")
    }

    /**
     * Starts the relay, the render thread and the program. [home] holds the
     * extracted program (sources, deps.edn, the driver, textures), [libDir] is
     * applicationInfo.nativeLibraryDir where jolt and its libraries live, and
     * [dpiMilli] is the display density times 1000.
     */
    @JvmStatic
    external fun start(home: String, libDir: String, dpiMilli: Int): Int

    /** Signals the program to stop. Returns at once; teardown runs off the UI thread. */
    @JvmStatic
    external fun stop()

    /** Publishes a newly created surface. The window is adopted on the render thread. */
    @JvmStatic
    external fun surfaceCreated(surface: Surface)

    /**
     * Must be called before the surface goes away: it returns once the window
     * is detached from the GPU and released.
     */
    @JvmStatic
    external fun surfaceDestroyed()

    /**
     * Queues one pointer fact. Coordinates are in view pixels, [pressure] is 0..1
     * and [timeUs] is the MotionEvent's eventTime in microseconds.
     */
    @JvmStatic
    external fun pointer(phase: Int, id: Int, x: Float, y: Float, pressure: Float, timeUs: Long)
}
