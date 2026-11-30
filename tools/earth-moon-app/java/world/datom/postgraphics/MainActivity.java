package world.datom.postgraphics;

import org.libsdl.app.SDLActivity;

public final class MainActivity extends SDLActivity {
    @Override public void onBackPressed() {
        finish(); // SDLActivity.onDestroy emits quit and joins the native loop.
    }

    @Override protected String[] getLibraries() {
        return new String[] {"SDL3", "jolt_wgpu", "main"};
    }
}
