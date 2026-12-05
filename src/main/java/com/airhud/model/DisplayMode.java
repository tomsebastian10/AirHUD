/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.model;

public enum DisplayMode {
    SPATIAL_VR("Spatial Fish-Tank VR"),
    PALM_AR("Palm AR 3D"),
    SCREEN_SPACE("Screen Space");

    private final String label;

    DisplayMode(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    public DisplayMode next() {
        DisplayMode[] vals = values();
        return vals[(ordinal() + 1) % vals.length];
    }
}
