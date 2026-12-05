/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.input;

import com.airhud.telemetry.TelemetryLogger;

/**
 * Safe dry-run OS input injector that logs intended OS actions to stdout and TelemetryLogger
 * without dispatching real OS events.
 */
public final class DryRunInputInjector implements SystemInputInjector {
    private final TelemetryLogger telemetry;
    private long lastMoveLogMs = 0L;

    public DryRunInputInjector(TelemetryLogger telemetry) {
        this.telemetry = telemetry;
    }

    @Override
    public void movePointer(int x, int y) {
        long now = System.currentTimeMillis();
        if (now - lastMoveLogMs > 900) {
            lastMoveLogMs = now;
            System.out.println("[DryRunOS] movePointer(" + x + ", " + y + ")");
        }
    }

    @Override
    public void mouseDown(int button) {
        System.out.println("[DryRunOS] mouseDown(" + button + ")");
    }

    @Override
    public void mouseUp(int button) {
        System.out.println("[DryRunOS] mouseUp(" + button + ")");
    }

    @Override
    public void click(int button) {
        System.out.println("[DryRunOS] click(" + button + ")");
        if (telemetry != null) {
            telemetry.recordTouchSuccess("real-os:click", 0, "DryRun OS click button=" + button);
        }
    }

    @Override
    public void scrollVertical(int wheelClicks) {
        System.out.println("[DryRunOS] scrollVertical(" + wheelClicks + ")");
        if (telemetry != null) {
            telemetry.recordScrollEvent("real-os:scroll", "DryRun OS scroll=" + wheelClicks);
        }
    }

    @Override
    public void zoom(int deltaSteps) {
        System.out.println("[DryRunOS] zoom(" + deltaSteps + ")");
        if (telemetry != null) {
            telemetry.recordZoomAction(deltaSteps > 0 ? 1.1 : 0.9, "dry-run-os");
        }
    }

    @Override
    public void switchDesktop(int direction) {
        System.out.println("[DryRunOS] switchDesktop(" + direction + ")");
        if (telemetry != null) {
            telemetry.recordDesktopSwitch(0, direction > 0 ? 1 : -1, "dry-run-os");
        }
    }

    @Override
    public void switchToWorkspace(int targetIndex, int currentIndex) {
        System.out.println("[DryRunOS] switchToWorkspace(" + currentIndex + " -> " + targetIndex + ")");
        if (telemetry != null) {
            telemetry.recordDesktopSwitch(currentIndex, targetIndex, "dry-run-workspace-index");
        }
    }

    @Override
    public void focusApplication(String appId, String windowTitle, String launchCmd) {
        System.out.println("[DryRunOS] focusApplication(appId=" + appId + ", title=" + windowTitle + ")");
        if (telemetry != null) {
            telemetry.recordTouchSuccess("app:" + appId, 0, "DryRun focus app " + windowTitle);
        }
    }

    @Override
    public void mediaPlayPause() {
        System.out.println("[DryRunOS] mediaPlayPause()");
    }

    @Override
    public void volumeStep(int deltaSteps) {
        System.out.println("[DryRunOS] volumeStep(" + deltaSteps + ")");
    }

    @Override
    public void pageTurn(int direction) {
        System.out.println("[DryRunOS] pageTurn(" + (direction > 0 ? "PageDown" : "PageUp") + ")");
    }

    @Override
    public void snapWindow(int side) {
        System.out.println("[DryRunOS] snapWindow(" + (side < 0 ? "Left" : "Right") + ")");
    }

    @Override
    public void focusDesktop() {
        System.out.println("[DryRunOS] focusDesktop()");
    }

    @Override
    public void browserNav(int direction) {
        System.out.println("[DryRunOS] browserNav(" + (direction < 0 ? "Back" : "Forward") + ")");
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public String getBackendName() {
        return "DryRun";
    }
}
