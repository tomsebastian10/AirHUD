/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.engine;

import com.airhud.model.SmoothedHand;

/**
 * Horizontal palm/wrist velocity detector (dx/dt) for desktop switching with 450ms cooldown
 * and drag-lockout protection so active scrolls or sliders do not trigger accidental swipes.
 */
public final class SwipeDetector {
    private static final long COOLDOWN_MS = 450;
    private static final double SINGLE_HAND_VX_THRESHOLD = 920.0;
    private static final double DUAL_HAND_VX_THRESHOLD = 620.0;
    private static final double MIN_SWEEP_DX = 88.0;

    private long lastSwipeMs = Long.MIN_VALUE / 2;
    private long windowStartMs = 0;
    private double anchorX = Double.NaN;

    public boolean isInCooldown(long nowMs) {
        return (nowMs - lastSwipeMs) < COOLDOWN_MS;
    }

    public int detectDesktopSwipe(SmoothedHand primary, SmoothedHand secondary, boolean lockedByDrag, long nowMs) {
        if (lockedByDrag || isInCooldown(nowMs)) {
            anchorX = primary.middleMcp().x();
            windowStartMs = nowMs;
            return 0;
        }

        if (secondary != null) {
            double vx1 = primary.palmVelocityX();
            double vx2 = secondary.palmVelocityX();
            if (Math.abs(vx1) > DUAL_HAND_VX_THRESHOLD
                    && Math.abs(vx2) > DUAL_HAND_VX_THRESHOLD
                    && Math.signum(vx1) == Math.signum(vx2)) {
                lastSwipeMs = nowMs;
                anchorX = Double.NaN;
                return vx1 < 0 ? 1 : -1;
            }
        }

        double palmX = primary.middleMcp().x();
        double vx = primary.palmVelocityX();
        double vy = primary.palmVelocityY();

        if (Double.isNaN(anchorX) || (nowMs - windowStartMs) > 280) {
            anchorX = palmX;
            windowStartMs = nowMs;
        }

        double dx = palmX - anchorX;
        boolean horizontalDominant = Math.abs(vx) > Math.abs(vy) * 1.65;
        if (horizontalDominant && Math.abs(vx) > SINGLE_HAND_VX_THRESHOLD && Math.abs(dx) > MIN_SWEEP_DX) {
            lastSwipeMs = nowMs;
            anchorX = Double.NaN;
            return vx < 0 ? 1 : -1;
        }

        return 0;
    }
}

