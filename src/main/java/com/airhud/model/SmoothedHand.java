/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.model;

import java.util.List;

public record SmoothedHand(
        String handedness,
        Point3D wrist,
        Point3D thumbTip,
        Point3D indexTip,
        Point3D middleMcp,
        Point3D middleTip,
        List<Point3D> rawCanvasPoints,
        double handSizePx,
        double pushDepthRatio,
        double palmVelocityX,
        double palmVelocityY,
        double indexVelocityX,
        double indexVelocityY
) {
}

