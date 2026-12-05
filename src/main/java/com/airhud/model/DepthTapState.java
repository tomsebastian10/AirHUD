/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.model;

public record DepthTapState(
        boolean isTouching,
        boolean justTouched,
        boolean justReleased,
        double pushDepthRatio,
        double proximity,
        boolean inCooldown,
        Phase phase
) {
    public enum Phase {
        HOVER, APPROACHING, TOUCHDOWN, COOLDOWN
    }
}

