/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud;

import com.airhud.bridge.LandmarkBridgeClient;
import com.airhud.input.DryRunInputInjector;
import com.airhud.input.SystemInputInjector;
import com.airhud.input.YdotoolInputInjector;
import com.airhud.telemetry.TelemetryLogger;
import com.airhud.ui.AirHudFrame;
import javax.swing.SwingUtilities;

/**
 * Application entry point for the Java Swing AirHUD Virtual OS.
 */
public final class AirHudApp {
    private AirHudApp() {
    }

    public static void main(String[] args) {
        if (System.getProperty("sun.java2d.opengl") == null) {
            System.setProperty("sun.java2d.opengl", "true");
        }
        if (System.getProperty("sun.java2d.noddraw") == null) {
            System.setProperty("sun.java2d.noddraw", "true");
        }

        System.out.println("==================================================");
        System.out.println("AirHUD - Touchless Virtual Touchscreen");
        System.out.println("Student: Tom Sebastian | Reg No: 2117250020487");
        System.out.println("Running on Java Swing (Fedora Linux / Cross-Platform)");
        System.out.println("Java2D OpenGL=" + System.getProperty("sun.java2d.opengl")
                + " | NoDDraw=" + System.getProperty("sun.java2d.noddraw"));
        System.out.println("==================================================");

        LandmarkBridgeClient bridgeClient = new LandmarkBridgeClient("127.0.0.1", 8765);
        bridgeClient.start();
        TelemetryLogger telemetry = new TelemetryLogger();
        SystemInputInjector systemInjector = new YdotoolInputInjector(new DryRunInputInjector(telemetry));
        System.out.println("[Input] OS Backend: " + systemInjector.getBackendName());

        SwingUtilities.invokeLater(() -> {
            AirHudFrame frame = new AirHudFrame(bridgeClient, telemetry, systemInjector);
            frame.setVisible(true);
        });
    }
}
