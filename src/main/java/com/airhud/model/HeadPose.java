/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.model;

/**
 * 6-DoF smoothed head pose relative to the webcam/monitor center in meters & radians.
 */
public record HeadPose(
        double x,
        double y,
        double z,
        double pitch,
        double yaw
) {
    public static final HeadPose DEFAULT = new HeadPose(0.0, 0.0, 0.55, 0.0, 0.0);
}

