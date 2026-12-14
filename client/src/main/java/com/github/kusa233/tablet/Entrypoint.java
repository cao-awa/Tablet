package com.github.kusa233.tablet;

import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Window;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3WindowListener;
import com.github.kusa233.tablet.core.TabletApplication;

/**
 * Game entry point (launches the libGDX desktop application).
 * Plain Java so the launcher never depends on Kotlin/Scala classes and
 * remains a stable launch surface.
 */
public class Entrypoint {
    static void main() {
        Lwjgl3ApplicationConfiguration config = new Lwjgl3ApplicationConfiguration();
        config.setTitle("Tablet — Acute & Critical Care Simulator");
        config.setWindowedMode(1600, 900);
        // Minimum window size: the HUD and menus lay out for at least this.
        config.setWindowSizeLimits(1600, 900, -1, -1); // -1 = no maximum
        config.setIdleFPS(60);
        config.useVsync(true);
        config.setForegroundFPS(60);
        config.setBackBufferConfig(8, 8, 8, 8, 16, 0, 4); // 16-bit depth, 4x MSAA
        config.setWindowListener(new Lwjgl3WindowListener() {
            @Override public void created(Lwjgl3Window window) {}
            @Override public void iconified(boolean isIconified) {}
            @Override public void maximized(boolean isMaximized) {}
            @Override public void focusLost() {}
            @Override public void focusGained() {}
            @Override public void filesDropped(String[] files) {}
            @Override public void refreshRequested() {}
            @Override public boolean closeRequested() {
                // Graceful shutdown: stop the tick loop and flush persistence.
                TabletApplication.shutdown();
                return true;
            }
        });
        new Lwjgl3Application(new TabletApplication(), config);
    }
}
