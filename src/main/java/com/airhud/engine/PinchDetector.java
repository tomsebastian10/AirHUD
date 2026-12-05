/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.engine;

import com.airhud.model.PinchState;
import com.airhud.model.Point3D;
import java.util.List;

/**
 * Scale-invariant pinch detector computing distance(thumb 4, index 8) / palm(wrist 0, middle MCP 9)
 * with engage/release hysteresis (0.40 / 0.54), fist-vs-pinch disambiguation & lockout hysteresis,
 * 2-frame debounce, Z-depth weighting, and cooldown.
 */
public final class PinchDetector {
    private double engageRatio = 0.40;
    private double releaseRatio = 0.54;
    private double zWeight = 0.35;
    private int debounceFrames = 2;
    private long cooldownMs = 350;

    private boolean isPinching = false;
    private int engageStreak = 0;
    private int releaseStreak = 0;
    private boolean fistLockoutActive = false;
    private int fistReleaseStreak = 0;
    private long lastTriggerMs = Long.MIN_VALUE / 2;

    public void reset() {
        isPinching = false;
        engageStreak = 0;
        releaseStreak = 0;
        fistLockoutActive = false;
        fistReleaseStreak = 0;
        lastTriggerMs = Long.MIN_VALUE / 2;
    }

    public void recordCooldown(long nowMs) {
        lastTriggerMs = nowMs;
    }

    public double getEngageRatio() {
        return engageRatio;
    }

    public double getReleaseRatio() {
        return releaseRatio;
    }

    public boolean isFistLockoutActive() {
        return fistLockoutActive;
    }

    public void setThresholds(double engage, double release) {
        this.engageRatio = Math.max(0.18, Math.min(0.72, engage));
        this.releaseRatio = Math.max(this.engageRatio + 0.04, Math.min(0.92, release));
    }

    public PinchState update(Point3D thumbTip, Point3D indexTip, Point3D wrist, Point3D middleMcp, long nowMs) {
        return update(null, false, thumbTip, indexTip, wrist, middleMcp, nowMs);
    }

    public PinchState update(
            List<Point3D> landmarks,
            boolean isFistReported,
            Point3D thumbTip,
            Point3D indexTip,
            Point3D wrist,
            Point3D middleMcp,
            long nowMs
    ) {
        double palm2D = wrist.distance2D(middleMcp);
        double palmZ = (wrist.z() - middleMcp.z()) * zWeight;
        double safePalm = Math.max(Math.hypot(palm2D, palmZ), 16.0);

        double pinchDist = thumbTip.distance3D(indexTip, zWeight);
        double ratio = pinchDist / safePalm;

        boolean middleCurled = false;
        boolean ringCurled = false;
        boolean pinkyCurled = false;
        boolean indexTightlyCurled = false;

        if (landmarks != null && landmarks.size() >= 21) {
            Point3D w = landmarks.get(0);
            middleCurled = isCurled(landmarks.get(9), landmarks.get(10), landmarks.get(12), w, safePalm);
            ringCurled = isCurled(landmarks.get(13), landmarks.get(14), landmarks.get(16), w, safePalm);
            pinkyCurled = isCurled(landmarks.get(17), landmarks.get(18), landmarks.get(20), w, safePalm);

            Point3D idxMcp = landmarks.get(5);
            Point3D idxPip = landmarks.get(6);
            Point3D idxTip = landmarks.get(8);
            double idxFromMcp = idxTip.distance2D(idxMcp);
            double idxFromWrist = idxTip.distance2D(w);
            double idxPipFromWrist = idxPip.distance2D(w);
            indexTightlyCurled = idxFromMcp < safePalm * 0.42 && idxFromWrist < idxPipFromWrist * 0.96;
        }

        boolean threeOtherCurled = middleCurled && ringCurled && pinkyCurled;
        boolean fistDetected = isFistReported || (threeOtherCurled && indexTightlyCurled);

        if (fistDetected) {
            fistLockoutActive = true;
            fistReleaseStreak = 0;
        } else if (fistLockoutActive) {
            // Clear lockout promptly once the hand is no longer a fist and fingers are not curled into a fist
            if (!isFistReported && !threeOtherCurled && !indexTightlyCurled) {
                fistLockoutActive = false;
                fistReleaseStreak = 0;
            } else if (!isFistReported && !indexTightlyCurled && ratio >= releaseRatio * 0.85) {
                fistReleaseStreak++;
                if (fistReleaseStreak >= 2) {
                    fistLockoutActive = false;
                    fistReleaseStreak = 0;
                }
            } else {
                fistReleaseStreak = 0;
            }
        }

        boolean pinchBlocked = fistDetected || fistLockoutActive;
        boolean prev = isPinching;

        if (pinchBlocked) {
            isPinching = false;
            engageStreak = 0;
            releaseStreak = 0;
            boolean inCooldown = (nowMs - lastTriggerMs) < cooldownMs;
            return new PinchState(
                    false,
                    false,
                    false, // Never fire pinch release when suppressed by a fist clench
                    ratio,
                    inCooldown,
                    inCooldown ? PinchState.Phase.COOLDOWN : PinchState.Phase.IDLE
            );
        }

        if (!isPinching) {
            releaseStreak = 0;
            if (ratio <= engageRatio) {
                engageStreak++;
                if (engageStreak >= debounceFrames) {
                    isPinching = true;
                    engageStreak = 0;
                }
            } else {
                engageStreak = 0;
            }
        } else {
            engageStreak = 0;
            if (ratio >= releaseRatio) {
                releaseStreak++;
                if (releaseStreak >= debounceFrames) {
                    isPinching = false;
                    releaseStreak = 0;
                }
            } else {
                releaseStreak = 0;
            }
        }

        boolean inCooldown = (nowMs - lastTriggerMs) < cooldownMs;
        PinchState.Phase phase = inCooldown
                ? PinchState.Phase.COOLDOWN
                : (isPinching ? PinchState.Phase.PINCHING : PinchState.Phase.IDLE);

        return new PinchState(
                isPinching,
                !prev && isPinching,
                prev && !isPinching,
                ratio,
                inCooldown,
                phase
        );
    }

    private static boolean isCurled(Point3D mcp, Point3D pip, Point3D tip, Point3D wrist, double palmScale) {
        return (tip.distance2D(wrist) < pip.distance2D(wrist) * 0.98
                && tip.distance2D(mcp) < palmScale * 0.52)
                || tip.distance2D(mcp) < palmScale * 0.36;
    }
}
