package world.datom.earthmoon

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Launcher activity for the Earth/Moon demo.
 *
 * Launching it starts the animation: the jolt child process runs the portable
 * earth-moon program, which presents every frame to this activity's surface
 * through wgpu. A drag gesture turns the orbit camera.
 *
 * Kotlin in this file is the host boundary only (see Native.kt). There is no
 * scene here, no camera math and no drawing: the SurfaceView is an empty
 * surface the program renders into.
 */
class MainActivity : Activity() {
    private lateinit var surfaceView: EarthMoonSurfaceView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val home = installProgram()
        val started = Native.start(
            home = home.absolutePath,
            libDir = applicationInfo.nativeLibraryDir,
            dpiMilli = Math.round(resources.displayMetrics.density * 1000.0).toInt(),
        )
        check(started == 0) { "Earth/Moon: the host shim refused to start ($started); see logcat tag EarthMoon" }

        surfaceView = EarthMoonSurfaceView(this)
        setContentView(surfaceView)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
    }

    override fun onDestroy() {
        // The surface is torn down after this; Native.surfaceDestroyed handles
        // the window whether or not the render thread is still alive.
        Native.stop()
        super.onDestroy()
    }

    /**
     * Extracts the program shipped in assets/program.zip into files/home unless
     * the version recorded there already matches. The APK is self-contained:
     * nothing is downloaded or staged outside the app's own storage.
     */
    private fun installProgram(): File {
        val home = File(filesDir, "home")
        val version = assets.open(PROGRAM_VERSION).bufferedReader().use { it.readText().trim() }
        val marker = File(home, ".program-version")
        if (marker.isFile && marker.readText() == version) return home

        home.deleteRecursively()
        check(home.isDirectory || home.mkdirs()) { "Earth/Moon: cannot create ${home.absolutePath}" }
        val root = home.canonicalPath
        ZipInputStream(assets.open(PROGRAM_ZIP)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val target = File(home, entry.name)
                require(target.canonicalPath.startsWith(root + File.separator)) { "Earth/Moon: bad zip entry ${entry.name}" }
                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { zip.copyTo(it) }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        marker.writeText(version)
        return home
    }

    private companion object {
        const val PROGRAM_ZIP = "program.zip"
        const val PROGRAM_VERSION = "program.version"
    }
}

/**
 * A fullscreen surface plus the raw pointer facts gathered from it.
 *
 * Each MotionEvent is forwarded as it arrives: one packet per pointer, in
 * phase (down/move/up/cancel), with the pointer id, its view-pixel position,
 * pressure and event time. No gesture is recognized here; dao.gui.event, in
 * the program, does that from these facts.
 */
class EarthMoonSurfaceView(context: Context) : SurfaceView(context), SurfaceHolder.Callback {
    init {
        holder.addCallback(this)
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Native.surfaceCreated(holder.surface)

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) = Native.surfaceDestroyed()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> report(event, event.actionIndex, Native.PHASE_DOWN)
            MotionEvent.ACTION_POINTER_DOWN -> report(event, event.actionIndex, Native.PHASE_DOWN)
            MotionEvent.ACTION_MOVE -> {
                // Batches may hold samples between two delivered events; each is a fact too.
                for (position in 0 until event.historySize) {
                    for (pointer in 0 until event.pointerCount) {
                        report(event, pointer, Native.PHASE_MOVE, position)
                    }
                }
                for (pointer in 0 until event.pointerCount) {
                    report(event, pointer, Native.PHASE_MOVE)
                }
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP ->
                report(event, event.actionIndex, Native.PHASE_UP)
            MotionEvent.ACTION_CANCEL ->
                for (pointer in 0 until event.pointerCount) {
                    report(event, pointer, Native.PHASE_CANCEL)
                }
        }
        return true
    }

    private fun report(event: MotionEvent, pointer: Int, phase: Int, history: Int = -1) {
        if (history < 0) {
            Native.pointer(
                phase,
                event.getPointerId(pointer),
                event.getX(pointer),
                event.getY(pointer),
                event.getPressure(pointer),
                event.eventTime * 1000L,
            )
        } else {
            Native.pointer(
                phase,
                event.getPointerId(pointer),
                event.getHistoricalX(pointer, history),
                event.getHistoricalY(pointer, history),
                event.getHistoricalPressure(pointer, history),
                event.getHistoricalEventTime(history) * 1000L,
            )
        }
    }
}
