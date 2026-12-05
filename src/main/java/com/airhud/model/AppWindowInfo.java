/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.model;

/**
 * Snapshot of an active or configured desktop application window streamed from the Python bridge.
 */
public record AppWindowInfo(
        String appId,
        String displayName,
        String windowTitle,
        String iconGlyph,
        String accentHex,
        String launchCmd,
        boolean running,
        boolean active
) {
}

