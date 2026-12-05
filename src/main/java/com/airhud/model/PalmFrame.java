/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.model;

/**
 * 3D orthonormal coordinate frame anchored to an open palm in camera world space.
 */
public record PalmFrame(
        Point3D origin,
        Point3D normal,
        Point3D up,
        Point3D right,
        double palmScaleMeters
) {
}

