/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.engine;

import com.airhud.model.DepthTapState;
import com.airhud.model.HandPacket;
import com.airhud.model.PinchState;
import com.airhud.model.Point3D;
import com.airhud.model.SmoothedHand;
import java.util.ArrayList;
import java.util.List;

/**
 * Per-hand coordinate projection (with horizontal mirroring), One-Euro smoothing,
 * velocity estimation, and pinch/depth-tap detector updates.
 */
public final class HandPipeline {
    private final Point3DSmoother wristSmoother = new Point3DSmoother(1.4, 0.014);
    private final Point3DSmoother thumbSmoother = new Point3DSmoother(1.8, 0.02);
    private final Point3DSmoother indexSmoother = new Point3DSmoother(1.8, 0.024);
    private final Point3DSmoother middleMcpSmoother = new Point3DSmoother(1.4, 0.014);
    private final Point3DSmoother middleTipSmoother = new Point3DSmoother(1.8, 0.022);
    private final OneEuroFilter pushDepthFilter = new OneEuroFilter(2.2, 0.025);

    private final PinchDetector pinchDetector = new PinchDetector();
    private final DepthTapDetector depthTapDetector = new DepthTapDetector();

    private Point3D prevPalm = null;
    private Point3D prevIndex = null;
    private long prevTimeMs = -1;
    private double palmVx = 0;
    private double palmVy = 0;
    private double indexVx = 0;
    private double indexVy = 0;

    public record ProcessedHand(
            SmoothedHand hand,
            PinchState pinch,
            DepthTapState depthTap,
            boolean isFist,
            int extendedFingerCount
    ) {
        public ProcessedHand(SmoothedHand hand, PinchState pinch, DepthTapState depthTap) {
            this(hand, pinch, depthTap, false, 0);
        }
    }

    public PinchDetector getPinchDetector() {
        return pinchDetector;
    }

    public DepthTapDetector getDepthTapDetector() {
        return depthTapDetector;
    }

    public void resetFilters() {
        wristSmoother.reset();
        thumbSmoother.reset();
        indexSmoother.reset();
        middleMcpSmoother.reset();
        middleTipSmoother.reset();
        pushDepthFilter.reset();
        prevPalm = null;
        prevIndex = null;
        prevTimeMs = -1;
        palmVx = 0;
        palmVy = 0;
        indexVx = 0;
        indexVy = 0;
    }

    public void resetDetectors() {
        pinchDetector.reset();
        depthTapDetector.reset();
    }

    public ProcessedHand process(HandPacket packet, int width, int height, long nowMs) {
        List<Point3D> raw = packet.landmarks();
        List<Point3D> mirrored = new ArrayList<>(raw.size());
        for (Point3D lm : raw) {
            mirrored.add(projectMirrored(lm, width, height));
        }

        Point3D wrist = wristSmoother.filter(mirrored.get(0), nowMs);
        Point3D thumbTip = thumbSmoother.filter(mirrored.get(4), nowMs);
        Point3D indexTip = indexSmoother.filter(mirrored.get(8), nowMs);
        Point3D middleMcp = middleMcpSmoother.filter(mirrored.get(9), nowMs);
        Point3D middleTip = middleTipSmoother.filter(mirrored.get(12), nowMs);

        if (prevPalm != null && prevIndex != null && prevTimeMs > 0) {
            double dt = Math.max((nowMs - prevTimeMs) / 1000.0, 1.0 / 180.0);
            double rawPalmVx = (middleMcp.x() - prevPalm.x()) / dt;
            double rawPalmVy = (middleMcp.y() - prevPalm.y()) / dt;
            double rawIdxVx = (indexTip.x() - prevIndex.x()) / dt;
            double rawIdxVy = (indexTip.y() - prevIndex.y()) / dt;
            double alpha = 0.38;
            palmVx += alpha * (rawPalmVx - palmVx);
            palmVy += alpha * (rawPalmVy - palmVy);
            indexVx += alpha * (rawIdxVx - indexVx);
            indexVy += alpha * (rawIdxVy - indexVy);
        }
        prevPalm = middleMcp;
        prevIndex = indexTip;
        prevTimeMs = nowMs;

        Point3D raw0 = raw.get(0);
        Point3D raw8 = raw.get(8);
        Point3D raw9 = raw.get(9);
        double palmLenNorm = Math.max(Math.hypot(raw0.x() - raw9.x(), raw0.y() - raw9.y()), 0.05);
        double rawPushDepth = -(raw8.z() - raw0.z()) / palmLenNorm;
        double pushDepthRatio = pushDepthFilter.filter(rawPushDepth, nowMs);

        double handSizePx = wrist.distance2D(middleMcp);
        SmoothedHand hand = new SmoothedHand(
                packet.handedness(),
                wrist,
                thumbTip,
                indexTip,
                middleMcp,
                middleTip,
                mirrored,
                handSizePx,
                pushDepthRatio,
                palmVx,
                palmVy,
                indexVx,
                indexVy
        );

        PinchState pinch = pinchDetector.update(mirrored, packet.isFist(), thumbTip, indexTip, wrist, middleMcp, nowMs);
        DepthTapState depthTap = depthTapDetector.update(pushDepthRatio, nowMs);

        return new ProcessedHand(hand, pinch, depthTap, packet.isFist(), packet.extendedFingerCount());
    }

    private static Point3D projectMirrored(Point3D norm, int width, int height) {
        return new Point3D(
                (1.0 - norm.x()) * width,
                norm.y() * height,
                norm.z() * width
        );
    }
}

