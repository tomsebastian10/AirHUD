/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.input;

/**
 * Abstraction for injecting pointer, click, scroll, zoom, workspace-switch,
 * media, volume, presentation/PDF paging, window snap, and browser navigation events
 * into the host OS (or a safe dry-run/no-op logger).
 */
public interface SystemInputInjector {
    void movePointer(int x, int y);

    void mouseDown(int button);

    void mouseUp(int button);

    void click(int button);

    void scrollVertical(int wheelClicks);

    /**
     * Adjusts zoom level (+1 zoom in, -1 zoom out).
     */
    void zoom(int deltaSteps);

    /**
     * Switches OS desktop/workspace (-1 previous, +1 next).
     */
    void switchDesktop(int direction);

    /**
     * Switches directly to target workspace index relative to currentIndex.
     */
    default void switchToWorkspace(int targetIndex, int currentIndex) {
        int delta = targetIndex - currentIndex;
        int steps = Math.min(Math.abs(delta), 7);
        int dir = delta < 0 ? -1 : 1;
        for (int i = 0; i < steps; i++) {
            switchDesktop(dir);
        }
    }

    /**
     * Raises/focuses an active desktop application window (or launches it if not running).
     */
    default void focusApplication(String appId, String windowTitle, String launchCmd) {
    }

    void mediaPlayPause();

    void volumeStep(int deltaSteps);

    /**
     * Turns document/presentation page (-1 PageUp, +1 PageDown).
     */
    void pageTurn(int direction);

    /**
     * Tiles active window (-1 Super+Left, +1 Super+Right).
     */
    void snapWindow(int side);

    /**
     * Minimizes active window / shows desktop (Super+D).
     */
    void focusDesktop();

    /**
     * Browser/tab history navigation (-1 Alt+Left Back, +1 Alt+Right Forward).
     */
    void browserNav(int direction);

    boolean isAvailable();

    String getBackendName();

    default void shutdown() {
    }
}
