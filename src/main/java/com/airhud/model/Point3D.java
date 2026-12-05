/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.model;

public record Point3D(double x, double y, double z) {
    public Point3D(double x, double y) {
        this(x, y, 0.0);
    }

    public double distance2D(Point3D other) {
        return Math.hypot(x - other.x, y - other.y);
    }

    public double distance3D(Point3D other, double zWeight) {
        double dx = x - other.x;
        double dy = y - other.y;
        double dz = (z - other.z) * zWeight;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}

