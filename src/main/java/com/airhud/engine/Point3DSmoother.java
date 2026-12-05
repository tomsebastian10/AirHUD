/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.engine;

import com.airhud.model.Point3D;

public final class Point3DSmoother {
    private final OneEuroFilter filterX;
    private final OneEuroFilter filterY;
    private final OneEuroFilter filterZ;

    public Point3DSmoother(double minCutoff, double beta) {
        this.filterX = new OneEuroFilter(minCutoff, beta);
        this.filterY = new OneEuroFilter(minCutoff, beta);
        this.filterZ = new OneEuroFilter(minCutoff * 0.85, beta * 0.8);
    }

    public void reset() {
        filterX.reset();
        filterY.reset();
        filterZ.reset();
    }

    public Point3D filter(Point3D point, long timestampMs) {
        return new Point3D(
                filterX.filter(point.x(), timestampMs),
                filterY.filter(point.y(), timestampMs),
                filterZ.filter(point.z(), timestampMs)
        );
    }
}

