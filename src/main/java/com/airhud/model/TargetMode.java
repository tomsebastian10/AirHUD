/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.model;

public enum TargetMode {
    VIRTUAL_OS("Virtual OS"),
    REAL_DESKTOP("Real Desktop");

    private final String label;

    TargetMode(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}

