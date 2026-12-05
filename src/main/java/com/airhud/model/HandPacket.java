/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.model;

import java.util.List;

/**
 * Per-hand landmark packet streamed from the Python MediaPipe bridge, including
 * 2D normalized landmarks, 3D world landmarks, handedness, 3D palm coordinate frame,
 * and debounced gesture classification (clenched fist and 0..5 extended fingers).
 */
public record HandPacket(
        List<Point3D> landmarks,
        List<Point3D> worldLandmarks,
        String handedness,
        PalmFrame palmFrame,
        boolean isFist,
        int extendedFingerCount
) {
    public HandPacket(List<Point3D> landmarks, String handedness) {
        this(landmarks, List.of(), handedness, null, false, 0);
    }

    public HandPacket(List<Point3D> landmarks, List<Point3D> worldLandmarks, String handedness, PalmFrame palmFrame) {
        this(landmarks, worldLandmarks, handedness, palmFrame, false, 0);
    }
}
