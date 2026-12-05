/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.model;

public enum TouchMode {
    AIR_PINCH("Air Pinch"),
    DEPTH_TAP("Depth Tap");

    private final String label;

    TouchMode(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}

