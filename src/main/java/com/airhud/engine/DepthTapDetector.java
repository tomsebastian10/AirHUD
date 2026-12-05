/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.engine;

import com.airhud.model.DepthTapState;

/**
 * Virtual touch-plane detector based on normalized Z-axis forward protrusion of index tip (8)
 * with 2-frame debouncing, release hysteresis, and post-tap cooldown.
 */
public final class DepthTapDetector {
    private double touchPlaneThreshold = 0.78;
    private double releaseHysteresis = 0.14;
    private double hoverBaseline = 0.34;
    private int debounceFrames = 2;
    private long cooldownMs = 360;

    private boolean isTouching = false;
    private int engageStreak = 0;
    private int releaseStreak = 0;
    private long lastTriggerMs = Long.MIN_VALUE / 2;

    public void reset() {
        isTouching = false;
        engageStreak = 0;
        releaseStreak = 0;
        lastTriggerMs = Long.MIN_VALUE / 2;
    }

    public void recordCooldown(long nowMs) {
        lastTriggerMs = nowMs;
    }

    public double getTouchPlaneThreshold() {
        return touchPlaneThreshold;
    }

    public double calibrateFromHover(double currentPushDepthRatio) {
        touchPlaneThreshold = Math.max(0.45, Math.min(1.45, currentPushDepthRatio + 0.24));
        hoverBaseline = Math.max(0.10, touchPlaneThreshold - 0.44);
        reset();
        return touchPlaneThreshold;
    }

    public DepthTapState update(double pushDepthRatio, long nowMs) {
        double releaseThreshold = touchPlaneThreshold - releaseHysteresis;
        boolean prev = isTouching;

        if (!isTouching) {
            releaseStreak = 0;
            if (pushDepthRatio >= touchPlaneThreshold) {
                engageStreak++;
                if (engageStreak >= debounceFrames) {
                    isTouching = true;
                    engageStreak = 0;
                }
            } else {
                engageStreak = 0;
            }
        } else {
            engageStreak = 0;
            if (pushDepthRatio <= releaseThreshold) {
                releaseStreak++;
                if (releaseStreak >= debounceFrames) {
                    isTouching = false;
                    releaseStreak = 0;
                }
            } else {
                releaseStreak = 0;
            }
        }

        boolean inCooldown = (nowMs - lastTriggerMs) < cooldownMs;
        double span = Math.max(touchPlaneThreshold - hoverBaseline, 0.12);
        double proximity = Math.max(0.0, Math.min(1.25, (pushDepthRatio - hoverBaseline) / span));

        DepthTapState.Phase phase;
        if (inCooldown) {
            phase = DepthTapState.Phase.COOLDOWN;
        } else if (isTouching) {
            phase = DepthTapState.Phase.TOUCHDOWN;
        } else if (proximity >= 0.45) {
            phase = DepthTapState.Phase.APPROACHING;
        } else {
            phase = DepthTapState.Phase.HOVER;
        }

        return new DepthTapState(
                isTouching,
                !prev && isTouching,
                prev && !isTouching,
                pushDepthRatio,
                proximity,
                inCooldown,
                phase
        );
    }
}

