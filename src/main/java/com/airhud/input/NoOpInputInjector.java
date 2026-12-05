/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.input;

/**
 * Silent no-op injector used when OS forwarding is disabled or paused.
 */
public final class NoOpInputInjector implements SystemInputInjector {
    @Override
    public void movePointer(int x, int y) {
    }

    @Override
    public void mouseDown(int button) {
    }

    @Override
    public void mouseUp(int button) {
    }

    @Override
    public void click(int button) {
    }

    @Override
    public void scrollVertical(int wheelClicks) {
    }

    @Override
    public void zoom(int deltaSteps) {
    }

    @Override
    public void switchDesktop(int direction) {
    }

    @Override
    public void switchToWorkspace(int targetIndex, int currentIndex) {
    }

    @Override
    public void focusApplication(String appId, String windowTitle, String launchCmd) {
    }

    @Override
    public void mediaPlayPause() {
    }

    @Override
    public void volumeStep(int deltaSteps) {
    }

    @Override
    public void pageTurn(int direction) {
    }

    @Override
    public void snapWindow(int side) {
    }

    @Override
    public void focusDesktop() {
    }

    @Override
    public void browserNav(int direction) {
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public String getBackendName() {
        return "NoOp";
    }
}
