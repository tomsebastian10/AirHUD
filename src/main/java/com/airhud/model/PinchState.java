/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.model;

public record PinchState(
        boolean isPinching,
        boolean justPressed,
        boolean justReleased,
        double pinchRatio,
        boolean inCooldown,
        Phase phase
) {
    public enum Phase {
        IDLE, PINCHING, COOLDOWN
    }
}

