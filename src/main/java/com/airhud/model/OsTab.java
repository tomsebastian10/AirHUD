/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.model;

public final class OsTab {
    public enum Kind {
        TERMINAL, NOTES, GALLERY, SCRATCH
    }

    private final String id;
    private final String title;
    private final Kind kind;
    private double closingProgress = -1.0;

    public OsTab(String id, String title, Kind kind) {
        this.id = id;
        this.title = title;
        this.kind = kind;
    }

    public String getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public Kind getKind() {
        return kind;
    }

    public boolean isClosing() {
        return closingProgress >= 0.0;
    }

    public double getClosingProgress() {
        return closingProgress;
    }

    public void startClosing() {
        this.closingProgress = 1.0;
    }

    public void resetClosing() {
        this.closingProgress = -1.0;
    }

    public void stepClosing(double dt) {
        if (closingProgress >= 0.0) {
            closingProgress -= dt * 4.8;
        }
    }
}

