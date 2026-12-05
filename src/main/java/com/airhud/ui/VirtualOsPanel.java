/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.ui;

import com.airhud.ar.AppCardRegistry;
import com.airhud.ar.PalmArProjector;
import com.airhud.ar.PalmCommandDeck;
import com.airhud.ar.SpatialDocumentRenderer;
import com.airhud.ar.SpatialSceneRenderer;
import com.airhud.ar.VoiceNotesStore;
import com.airhud.audio.SpatialAudioController;
import com.airhud.bridge.LandmarkBridgeClient;
import com.airhud.engine.HandPipeline;
import com.airhud.engine.SwipeDetector;
import com.airhud.input.NoOpInputInjector;
import com.airhud.input.SystemInputInjector;
import com.airhud.model.DepthTapState;
import com.airhud.model.DisplayMode;
import com.airhud.model.HandPacket;
import com.airhud.model.HeadPose;
import com.airhud.model.OsTab;
import com.airhud.model.PinchState;
import com.airhud.model.Point3D;
import com.airhud.model.SmoothedHand;
import com.airhud.model.TargetMode;
import com.airhud.model.TouchMode;
import com.airhud.telemetry.TelemetryLogger;
import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.Toolkit;
import java.awt.image.BufferedImage;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import javax.swing.JPanel;
import javax.swing.Timer;

/**
 * Double-buffered dark-mode Swing panel implementing the 3-Desktop Virtual OS,
 * tactile reticle, shockwave ripples, inertial feed scrolling, pinch-to-zoom, and telemetry.
 */
public final class VirtualOsPanel extends JPanel {
    private static final long serialVersionUID = 1L;

    private static final Color BG_TOP = new Color(7, 11, 20);
    private static final Color BG_BOTTOM = new Color(13, 21, 36);
    private static final Color GLASS_DARK = new Color(11, 18, 32, 224);
    private static final Color CARD_BG = new Color(19, 30, 50, 228);
    private static final Color BORDER_SUBTLE = new Color(255, 255, 255, 28);
    private static final Color ACCENT_CYAN = new Color(56, 189, 248);
    private static final Color ACCENT_TEAL = new Color(34, 211, 238);
    private static final Color ACCENT_GREEN = new Color(52, 211, 153);
    private static final Color ACCENT_AMBER = new Color(245, 158, 11);
    private static final Color ACCENT_RED = new Color(248, 113, 113);
    private static final Color TEXT_PRIMARY = new Color(238, 246, 255);
    private static final Color TEXT_MUTED = new Color(147, 167, 194);

    private static final int[][] HAND_CONNECTIONS = {
            {0, 1}, {1, 2}, {2, 3}, {3, 4},
            {0, 5}, {5, 6}, {6, 7}, {7, 8},
            {5, 9}, {9, 10}, {10, 11}, {11, 12},
            {9, 13}, {13, 14}, {14, 15}, {15, 16},
            {13, 17}, {17, 18}, {18, 19}, {19, 20},
            {0, 17}
    };

    private static final String[][] TERMINAL_LOGS = {
            {"OK", "HandLandmarker Bridge Active", "Streaming 21-point 3D landmarks over localhost TCP"},
            {"INFO", "One-Euro Jitter Filter", "Adaptive velocity cutoff smoothing wrist, thumb, index, MCP"},
            {"OK", "Scale-Invariant PinchDetector", "Engage 0.40 / Release 0.54 with Z-weight 0.35 & 2-frame debounce"},
            {"INFO", "DepthTapDetector Virtual Plane", "Calibrated Z-protrusion threshold with hysteresis"},
            {"OK", "SwipeDetector Guard Armed", "450ms post-swipe cooldown & drag lockout enabled"},
            {"INFO", "Desktop 1 Inertial Scroll", "Supports Air-Pinch 1:1 drag and open-palm vertical flick"},
            {"OK", "Desktop 2 Vector Canvas", "Zoom 50%..300% via dual-hand span or single-hand Zoom Mode"},
            {"INFO", "Desktop 3 Control Deck", "Brightness, Volume, Wi-Fi, Bluetooth, Mute toggles active"},
            {"OK", "Tactile Feedback Engine", "Hover glow, -3px/inset depression, shockwave ripples"},
            {"INFO", "UX Telemetry Ready", "Press 'E' anytime to export telemetry_session.json & .csv"}
    };

    private static final String[][] RESEARCH_NOTES = {
            {"1. Anti-Midas-Touch Gating", "Hovering alone never activates buttons; explicit pinch or calibrated Z-plane push confirms intent."},
            {"2. Scale-Invariant Normalization", "Dividing thumb-index distance by wrist-to-MCP (0->9) keeps thresholds consistent across camera distances."},
            {"3. Gesture Disambiguation", "Horizontal workspace swipes lock out whenever pinching, scrolling, panning, or adjusting sliders."},
            {"4. Dual-Hand & Single-Hand Zoom", "Euclidean span between two hands scales the canvas smoothly; Zoom Mode enables one-hand spread scaling."},
            {"5. Tactile Compensation", "Hover rim highlights, depression offsets, and touchdown shockwave ripples substitute for physical glass."},
            {"6. Inertial Flick Physics", "Exponential velocity decay and boundary spring bounce reduce arm fatigue on long feeds."}
    };

    private static final String[][] GALLERY_CARDS = {
            {"Alpine Relay Station", "46.5N • 2400m • Vector Topomap"},
            {"Optics Calibration Mesh", "1280x720 • 60fps • One-Euro"},
            {"Orbital Ridge Horizon", "Telemetry Pass • Scale 1.0x"},
            {"Cleanroom Spatial HUD", "Zero-Contact OS • Fedora 45"},
            {"Subsea ROV Console", "Dual-Hand Pinch Zoom • Active"},
            {"Photonics Array Grid", "Z-Plane Calibrated • Nominal"}
    };

    private record HitRegion(String id, Rectangle2D.Double rect) {
    }

    private record Ripple(double x, double y, long startMs, long durationMs, Color color) {
    }

    private final transient LandmarkBridgeClient bridgeClient;
    private final transient TelemetryLogger telemetry;
    private final transient SystemInputInjector systemInjector;
    private final transient HandPipeline primaryPipeline = new HandPipeline();
    private final transient HandPipeline secondaryPipeline = new HandPipeline();
    private final transient SwipeDetector swipeDetector = new SwipeDetector();

    private transient Runnable onStatusChange = null;
    private transient Runnable onFrameTick = null;
    private TargetMode targetMode = TargetMode.VIRTUAL_OS;
    private DisplayMode displayMode = DisplayMode.SPATIAL_VR;
    private boolean clutchPaused = true;
    private TouchMode touchMode = TouchMode.AIR_PINCH;
    private int activeDesktop = 0;
    private double desktopSlideOffset = 0.0;

    // Fish-Tank VR / Spatial Computing state (renderable local PDFs & images + fist Palm AR)
    private final transient SpatialSceneRenderer spatialRenderer = new SpatialSceneRenderer();
    private final transient SpatialDocumentRenderer documentRenderer = new SpatialDocumentRenderer();
    private final transient SpatialAudioController audioController = new SpatialAudioController();
    private final transient VoiceNotesStore notesStore = new VoiceNotesStore();
    private transient SpatialSceneRenderer.RayHit latestSpatialHit = null;
    private transient AppCardRegistry.AppCard spatialGrabCard = null;
    private boolean spatialDualGrab = false;
    private transient Point2D.Double spatialGrabLastPt = null;
    private double spatialGrabMovedPx = 0.0;
    private boolean spatialPinchScrolling = false;
    private boolean spatialForegroundPressed = false;
    private double spatialDualAnchorSpan = -1.0;
    private double spatialDualAnchorAngle = 0.0;
    private double spatialDualAnchorScale = 1.0;
    private double spatialDualAnchorYaw = 0.0;
    private double spatialScrollAccum = 0.0;
    private boolean spatialTwoFingerScroll = false;
    private double spatialTwoFingerLastY = 0.0;
    private double spatialTwoFingerAccum = 0.0;
    private boolean spatialStackLocked = false;
    private long spatialHandsUpSinceMs = -1L;
    private long spatialHandsDownSinceMs = -1L;
    private long lastSpatialModeFlipMs = 0L;
    private double spatialSpiralLastMidX = Double.NaN;
    private double spatialSpiralLastAngle = Double.NaN;

    private boolean spatialFistArmed = true;
    private long spatialNonFistSinceMs = -1L;
    private long lastSpatialFistTriggerMs = 0L;
    private boolean spatialPalmMenuOpen = false;
    private boolean spatialAutoScrollActive = false;
    private long lastAutoScrollStepMs = 0L;
    private transient PalmCommandDeck.FiveOptionResult latestFiveOptionResult =
            new PalmCommandDeck.FiveOptionResult(null, null, 0, 0.0);
    private boolean voiceDictationActive = false;

    // Palm AR 3D projection & Command Deck state
    private final transient PalmArProjector palmArProjector = new PalmArProjector();
    private final transient PalmCommandDeck palmCommandDeck = new PalmCommandDeck();
    private transient BufferedImage arOffscreenBuffer = null;
    private transient PalmArProjector.ProjectedQuad latestArQuad = null;
    private transient PalmCommandDeck.DeckResult latestDeckResult =
            new PalmCommandDeck.DeckResult(null, null, null, 0.0);
    private transient Point2D.Double latestDeckLocalUV = null;
    private boolean arDualHandActive = false;
    private long arPalmVisibleSinceMs = -1L;
    private long lastArStabilityLogMs = 0L;

    // Real desktop gesture tracking & precision scrolling/navigation
    private double realPinchLastY = 0.0;
    private double realPinchMovedY = 0.0;
    private double realScrollAccum = 0.0;
    private boolean isRealPinchScrolling = false;
    private long realPinchStartMs = 0L;
    private double realZoomAnchorSpan = -1.0;
    private long lastRealZoomStepMs = 0L;
    private long lastRealFlickMs = 0L;
    private boolean twoFingerScrollActive = false;
    private double twoFingerLastY = 0.0;
    private double twoFingerScrollAccum = 0.0;
    private long lastWheelEmitMs = 0L;
    private long lastNavSwipeMs = 0L;
    private String lastMacroBanner = null;
    private long lastMacroBannerUntilMs = 0L;

    // Desktop 1: Tabs & Scroll
    private final transient List<OsTab> tabs = new ArrayList<>();
    private final transient Deque<OsTab> closedTabs = new ArrayDeque<>();
    private String activeTabId = "terminal";
    private int scratchCounter = 1;
    private final transient Map<String, Double> scrollOffsets = new HashMap<>();
    private final transient Map<String, Double> scrollVelocities = new HashMap<>();

    // Desktop 2: Zoom & Pan
    private double zoomScale = 1.0;
    private double panX = 0.0;
    private double panY = 0.0;
    private boolean zoomMode = false;
    private boolean zoomActive = false;
    private String zoomKind = null;
    private double zoomInitialSpan = 1.0;
    private double zoomInitialScale = 1.0;
    private long lastZoomTelemetryMs = 0L;

    // Desktop 3: Controls
    private double brightness = 0.88;
    private double volume = 0.72;
    private boolean wifiOn = true;
    private boolean bluetoothOn = true;
    private boolean muteOn = false;

    // Interaction & Feedback State
    private String hoveredId = null;
    private long hoverEnterMs = 0L;
    private String pressedId = null;
    private long pressStartMs = 0L;
    private boolean isPinchScrolling = false;
    private double scrollDragLastY = 0.0;
    private double scrollDragMovedPx = 0.0;
    private boolean isPanningCanvas = false;
    private transient Point3D panLastPt = null;
    private String draggingSliderId = null;
    private String depthDraggingSliderId = null;
    private long lastFlickMs = 0L;

    private String depressedFlashId = null;
    private long depressedFlashUntilMs = 0L;
    private String gestureBadge = "Hovering";
    private String toastText = null;
    private Color toastColor = ACCENT_CYAN;
    private long toastUntilMs = 0L;
    private final transient List<Ripple> ripples = new ArrayList<>();

    private double latestPushDepthRatio = Double.NaN;
    private long lastFrameMs = System.currentTimeMillis();
    private transient HandPipeline.ProcessedHand latestPrimary = null;
    private transient HandPipeline.ProcessedHand latestSecondary = null;
    private transient BufferedImage latestThumbnail = null;
    private int lastProjectWidth = 1280;
    private int lastProjectHeight = 720;
    private boolean bridgeConnected = false;
    private long lastBridgePacketMs = 0L;
    private long lastRenderedPacketMs = -1L;
    private long lastIdleRepaintMs = 0L;
    private volatile boolean forceNextRepaint = true;
    private double bridgeFps = 0.0;
    private Dimension cachedScreenSize = new Dimension(1920, 1080);
    private long lastScreenCheckMs = 0L;

    public VirtualOsPanel(LandmarkBridgeClient bridgeClient, TelemetryLogger telemetry) {
        this(bridgeClient, telemetry, new NoOpInputInjector());
    }

    public VirtualOsPanel(
            LandmarkBridgeClient bridgeClient,
            TelemetryLogger telemetry,
            SystemInputInjector systemInjector
    ) {
        this.bridgeClient = bridgeClient;
        this.telemetry = telemetry;
        this.systemInjector = systemInjector;
        setDoubleBuffered(true);
        setBackground(BG_TOP);
        setFocusable(true);

        tabs.add(new OsTab("terminal", "Terminal", OsTab.Kind.TERMINAL));
        tabs.add(new OsTab("notes", "Research Notes", OsTab.Kind.NOTES));
        tabs.add(new OsTab("gallery", "Gallery", OsTab.Kind.GALLERY));
        for (OsTab t : tabs) {
            scrollOffsets.put(t.getId(), 0.0);
            scrollVelocities.put(t.getId(), 0.0);
        }

        installMouseFallback();

        Timer renderTimer = new Timer(16, e -> {
            stepAndUpdate();
            if (targetMode == TargetMode.VIRTUAL_OS && shouldRepaintFrame()) {
                repaint();
            }
            if (onFrameTick != null) {
                onFrameTick.run();
            }
        });
        renderTimer.setCoalesce(true);
        renderTimer.start();
    }

    public void shutdown() {
        bridgeClient.setDictationListening(false);
        documentRenderer.shutdown();
        audioController.shutdown();
    }

    private boolean shouldRepaintFrame() {
        long now = System.currentTimeMillis();
        boolean newPacket = lastBridgePacketMs != lastRenderedPacketMs;
        if (newPacket) {
            lastRenderedPacketMs = lastBridgePacketMs;
        }
        boolean activeEffects = !ripples.isEmpty()
                || (toastText != null && now < toastUntilMs)
                || spatialPalmMenuOpen
                || spatialAutoScrollActive
                || notesStore.isDictationListening()
                || notesStore.consumeDirty()
                || audioController.getStatus(now).playing()
                || documentRenderer.consumeDirty()
                || forceNextRepaint;
        forceNextRepaint = false;

        boolean animating = activeEffects
                || Math.abs(activeDesktop - desktopSlideOffset) > 0.002
                || (displayMode == DisplayMode.SPATIAL_VR && spatialRenderer.isAnimating());

        if (newPacket || animating || (now - lastIdleRepaintMs) >= 220L) {
            lastIdleRepaintMs = now;
            return true;
        }
        return false;
    }

    public void setOnStatusChange(Runnable listener) {
        this.onStatusChange = listener;
    }

    public void setOnFrameTick(Runnable listener) {
        this.onFrameTick = listener;
    }

    public String getGestureBadge() {
        return gestureBadge;
    }

    public BufferedImage getLatestThumbnail() {
        return latestThumbnail;
    }

    public HandPipeline.ProcessedHand getLatestPrimary() {
        return latestPrimary;
    }

    public boolean isBridgeConnected() {
        return bridgeConnected;
    }

    public int getLastProjectWidth() {
        return lastProjectWidth;
    }

    public int getLastProjectHeight() {
        return lastProjectHeight;
    }

    public long getLastBridgePacketMs() {
        return lastBridgePacketMs;
    }

    public double getBridgeFps() {
        return bridgeFps;
    }

    public String getLastMacroBanner() {
        return lastMacroBanner;
    }

    public long getLastMacroBannerUntilMs() {
        return lastMacroBannerUntilMs;
    }

    private void recordMacroFeedback(String banner, long nowMs) {
        this.lastMacroBanner = banner;
        this.lastMacroBannerUntilMs = nowMs + 2200L;
        showToast(banner, ACCENT_GREEN, nowMs);
    }

    public TargetMode getTargetMode() {
        return targetMode;
    }

    public boolean isClutchPaused() {
        return clutchPaused;
    }

    public TouchMode getTouchMode() {
        return touchMode;
    }

    public DisplayMode getDisplayMode() {
        return displayMode;
    }

    public boolean isVoiceDictationActive() {
        return voiceDictationActive;
    }

    public String getVoiceDictationStatusLabel() {
        return notesStore.getDisplayStatus();
    }

    public boolean hasVoiceDictationProblem() {
        return !bridgeConnected || notesStore.hasSttProblem();
    }

    public void toggleVoiceDictation() {
        long nowMs = System.currentTimeMillis();
        boolean nextState = !notesStore.isDictationListening();
        notesStore.setDictationListening(nextState);
        voiceDictationActive = nextState;
        bridgeClient.setDictationListening(nextState);
        notifyStatusChange();
        if (!nextState) {
            showToast("VOICE DICTATION OFF", ACCENT_AMBER, nowMs);
        } else if (!bridgeConnected) {
            showToast("STT OFFLINE (BRIDGE DISCONNECTED)", ACCENT_RED, nowMs);
        } else if (notesStore.hasSttProblem()) {
            showToast("STT: " + notesStore.getDisplayStatus(), ACCENT_RED, nowMs);
        } else {
            showToast("VOICE DICTATION: LISTENING", ACCENT_GREEN, nowMs);
        }
        recordMacroFeedback(nextState ? ("Dictate: " + notesStore.getDisplayStatus()) : "Dictate OFF", nowMs);
        forceNextRepaint = true;
    }

    public void toggleDisplayMode() {
        long now = System.currentTimeMillis();
        displayMode = displayMode.next();
        palmArProjector.reset();
        palmCommandDeck.reset();
        latestArQuad = null;
        latestDeckLocalUV = null;
        latestSpatialHit = null;
        arPalmVisibleSinceMs = -1L;
        resetInteractionState();
        showToast("DISPLAY: " + displayMode.getLabel().toUpperCase(), ACCENT_TEAL, now);
        notifyStatusChange();
    }

    public SystemInputInjector getSystemInjector() {
        return systemInjector;
    }

    public void toggleTargetMode() {
        long now = System.currentTimeMillis();
        if (targetMode == TargetMode.VIRTUAL_OS) {
            targetMode = TargetMode.REAL_DESKTOP;
            // Always enter REAL_DESKTOP with safety clutch PAUSED so accidental motion cannot click OS icons
            clutchPaused = true;
            showToast("REAL DESKTOP ARMED (PAUSED) — PRESS SPACE/P TO GO LIVE", ACCENT_AMBER, now);
        } else {
            targetMode = TargetMode.VIRTUAL_OS;
            clutchPaused = true;
            showToast("TARGET: VIRTUAL OS", ACCENT_CYAN, now);
        }
        resetInteractionState();
        notifyStatusChange();
    }

    public void toggleClutchPaused() {
        long now = System.currentTimeMillis();
        if (targetMode != TargetMode.REAL_DESKTOP) {
            showToast("SWITCH TO REAL_DESKTOP (G) TO USE CLUTCH", ACCENT_MUTED_INFO(), now);
            return;
        }
        clutchPaused = !clutchPaused;
        resetInteractionState();
        showToast(
                clutchPaused ? "SAFETY CLUTCH: PAUSED" : "SAFETY CLUTCH: LIVE OS CONTROL",
                clutchPaused ? ACCENT_AMBER : ACCENT_RED,
                now
        );
        notifyStatusChange();
    }

    private static Color ACCENT_MUTED_INFO() {
        return ACCENT_CYAN;
    }

    private void notifyStatusChange() {
        if (onStatusChange != null) {
            onStatusChange.run();
        }
    }

    public void toggleTouchMode() {
        touchMode = (touchMode == TouchMode.AIR_PINCH) ? TouchMode.DEPTH_TAP : TouchMode.AIR_PINCH;
        telemetry.setMode(touchMode);
        primaryPipeline.resetDetectors();
        secondaryPipeline.resetDetectors();
        resetInteractionState();
        showToast("MODE: " + touchMode.getLabel().toUpperCase(), ACCENT_CYAN, System.currentTimeMillis());
        notifyStatusChange();
    }

    public void calibrateTouchPlane() {
        long now = System.currentTimeMillis();
        if (Double.isNaN(latestPushDepthRatio)) {
            showToast("SHOW HAND IN HOVER TO CALIBRATE Z", ACCENT_AMBER, now);
            return;
        }
        double threshold = primaryPipeline.getDepthTapDetector().calibrateFromHover(latestPushDepthRatio);
        showToast(String.format("Z PLANE CALIBRATED (%.2f)", threshold), ACCENT_GREEN, now);
    }

    public void switchDesktop(int index, String method) {
        int clamped = Math.max(0, Math.min(2, index));
        if (clamped != activeDesktop) {
            telemetry.recordDesktopSwitch(activeDesktop, clamped, method);
            activeDesktop = clamped;
            gestureBadge = "Swiping";
            showToast("DESKTOP " + (clamped + 1), ACCENT_CYAN, System.currentTimeMillis());
        }
    }

    public void exportTelemetry() {
        long now = System.currentTimeMillis();
        try {
            String path = telemetry.exportToFiles();
            System.out.println("[Telemetry] Exported JSON & CSV near: " + path);
            showToast("EXPORTED telemetry_session.json & .csv", ACCENT_GREEN, now);
        } catch (IOException ex) {
            showToast("EXPORT FAILED: " + ex.getMessage(), ACCENT_RED, now);
        }
    }

    private void resetInteractionState() {
        forceNextRepaint = true;
        pressedId = null;
        isPinchScrolling = false;
        isPanningCanvas = false;
        draggingSliderId = null;
        depthDraggingSliderId = null;
        zoomActive = false;
        isRealPinchScrolling = false;
        realScrollAccum = 0.0;
        realPinchMovedY = 0.0;
        realZoomAnchorSpan = -1.0;
        twoFingerScrollActive = false;
        twoFingerScrollAccum = 0.0;
        spatialGrabCard = null;
        spatialDualGrab = false;
        spatialGrabLastPt = null;
        spatialGrabMovedPx = 0.0;
        spatialPinchScrolling = false;
        spatialForegroundPressed = false;
        spatialDualAnchorSpan = -1.0;
        spatialScrollAccum = 0.0;
        spatialSpiralLastMidX = Double.NaN;
        spatialSpiralLastAngle = Double.NaN;
        spatialTwoFingerScroll = false;
        spatialTwoFingerAccum = 0.0;
        spatialFistArmed = false;
        spatialNonFistSinceMs = -1L;
        spatialPalmMenuOpen = false;
        palmCommandDeck.reset();
    }

    private void installMouseFallback() {
        MouseAdapter adapter = new MouseAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                if (!bridgeConnected) {
                    int w = Math.max(getWidth(), 800);
                    int h = Math.max(getHeight(), 600);
                    if (displayMode == DisplayMode.SPATIAL_VR && targetMode == TargetMode.VIRTUAL_OS) {
                        latestSpatialHit = spatialRenderer.hitTestPointer(e.getX(), e.getY(), w, h);
                        hoveredId = latestSpatialHit != null ? latestSpatialHit.targetId() : null;
                        gestureBadge = hoveredId != null ? "Ray: " + hoveredId : "Spatial Hover";
                        forceNextRepaint = true;
                        return;
                    }
                    Rectangle2D.Double osRect = computeOsRect(w, h);
                    Rectangle2D.Double dockRect = computeDockRect(osRect, w);
                    Rectangle2D.Double feedRect = computeFeedRect(osRect);
                    double maxScroll = getMaxScroll(feedRect);
                    List<HitRegion> regions = collectRegions(w, osRect, dockRect, feedRect, maxScroll);
                    hoveredId = resolveHitTarget(e.getX(), e.getY(), regions);
                    gestureBadge = hoveredId != null ? "Hovering" : "Hovering";
                    forceNextRepaint = true;
                }
            }

            @Override
            public void mousePressed(MouseEvent e) {
                requestFocusInWindow();
                int w = Math.max(getWidth(), 800);
                int h = Math.max(getHeight(), 600);
                long now = System.currentTimeMillis();
                if (displayMode == DisplayMode.SPATIAL_VR && targetMode == TargetMode.VIRTUAL_OS) {
                    SpatialSceneRenderer.RayHit hit = spatialRenderer.hitTestPointer(e.getX(), e.getY(), w, h);
                    if (hit != null && (!bridgeConnected || hit.isForegroundWidget())) {
                        triggerSpatialTarget(hit, "mouse", now);
                    }
                    forceNextRepaint = true;
                    return;
                }
                Rectangle2D.Double osRect = computeOsRect(w, h);
                Rectangle2D.Double dockRect = computeDockRect(osRect, w);
                Rectangle2D.Double feedRect = computeFeedRect(osRect);
                double maxScroll = getMaxScroll(feedRect);
                List<HitRegion> regions = collectRegions(w, osRect, dockRect, feedRect, maxScroll);
                String target = resolveHitTarget(e.getX(), e.getY(), regions);
                if (target != null) {
                    forceNextRepaint = true;
                    pressedId = target;
                    pressStartMs = now;
                    spawnRipple(e.getX(), e.getY(), ACCENT_CYAN, now);
                    if ("sys:brightness".equals(target) || "sys:volume".equals(target) || "scrollbar:feed".equals(target)) {
                        draggingSliderId = target;
                        updateDragFromPoint(target, e.getX(), e.getY(), regions, feedRect, maxScroll);
                    }
                }
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (draggingSliderId != null) {
                    int w = Math.max(getWidth(), 800);
                    int h = Math.max(getHeight(), 600);
                    Rectangle2D.Double osRect = computeOsRect(w, h);
                    Rectangle2D.Double dockRect = computeDockRect(osRect, w);
                    Rectangle2D.Double feedRect = computeFeedRect(osRect);
                    double maxScroll = getMaxScroll(feedRect);
                    List<HitRegion> regions = collectRegions(w, osRect, dockRect, feedRect, maxScroll);
                    updateDragFromPoint(draggingSliderId, e.getX(), e.getY(), regions, feedRect, maxScroll);
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                long now = System.currentTimeMillis();
                if (draggingSliderId != null) {
                    telemetry.recordTouchSuccess(draggingSliderId, now - pressStartMs, "Mouse slider " + draggingSliderId);
                    draggingSliderId = null;
                    pressedId = null;
                    return;
                }
                if (pressedId != null) {
                    int w = Math.max(getWidth(), 800);
                    int h = Math.max(getHeight(), 600);
                    Rectangle2D.Double osRect = computeOsRect(w, h);
                    Rectangle2D.Double dockRect = computeDockRect(osRect, w);
                    Rectangle2D.Double feedRect = computeFeedRect(osRect);
                    double maxScroll = getMaxScroll(feedRect);
                    List<HitRegion> regions = collectRegions(w, osRect, dockRect, feedRect, maxScroll);
                    String target = resolveHitTarget(e.getX(), e.getY(), regions);
                    if (pressedId.equals(target)) {
                        executeAction(pressedId, now);
                        spawnRipple(e.getX(), e.getY(), ACCENT_GREEN, now);
                        depressedFlashId = pressedId;
                        depressedFlashUntilMs = now + 150;
                        telemetry.recordTouchSuccess(pressedId, now - pressStartMs, "Mouse click " + pressedId);
                    }
                    pressedId = null;
                }
            }
        };
        addMouseListener(adapter);
        addMouseMotionListener(adapter);
        addKeyListener(new KeyAdapter() {
            @Override
            public void keyTyped(KeyEvent e) {
                if (displayMode != DisplayMode.SPATIAL_VR
                        || targetMode != TargetMode.VIRTUAL_OS
                        || spatialRenderer.getLayoutMode() != SpatialSceneRenderer.LayoutMode.FOCUSED
                        || !AppCardRegistry.NOTES_CARD_ID.equals(spatialRenderer.getFocusedItemId())) {
                    return;
                }
                char ch = e.getKeyChar();
                if (ch == '\b') {
                    notesStore.backspaceChar();
                    forceNextRepaint = true;
                } else if (ch == '\n' || ch == '\r') {
                    notesStore.appendNewLine();
                    forceNextRepaint = true;
                } else if (ch >= 32 && ch != 127) {
                    notesStore.appendText(String.valueOf(ch));
                    forceNextRepaint = true;
                }
            }
        });
    }

    private void stepAndUpdate() {
        long nowMs = System.currentTimeMillis();
        double dt = Math.max(0.001, Math.min(0.05, (nowMs - lastFrameMs) / 1000.0));
        lastFrameMs = nowMs;

        int w = getWidth() > 100 ? getWidth() : 1280;
        int h = getHeight() > 100 ? getHeight() : 720;
        lastProjectWidth = w;
        lastProjectHeight = h;

        Rectangle2D.Double osRect = null;
        Rectangle2D.Double feedRect = null;
        double maxScroll = 0.0;
        List<HitRegion> regions = List.of();

        if (targetMode == TargetMode.VIRTUAL_OS) {
            double slideDiff = activeDesktop - desktopSlideOffset;
            if (Math.abs(slideDiff) > 0.002) {
                desktopSlideOffset += slideDiff * Math.min(1.0, dt * 13.0);
            } else {
                desktopSlideOffset = activeDesktop;
            }

            stepClosingTabs(dt);

            if (displayMode == DisplayMode.PALM_AR) {
                osRect = new Rectangle2D.Double(10, 8, PalmArProjector.PANEL_WIDTH - 20, PalmArProjector.PANEL_HEIGHT - 74);
                Rectangle2D.Double dockRect = new Rectangle2D.Double(24, PalmArProjector.PANEL_HEIGHT - 58, PalmArProjector.PANEL_WIDTH - 48, 48);
                feedRect = computeFeedRect(osRect);
                maxScroll = getMaxScroll(feedRect);
                stepScrollPhysics(maxScroll, dt);
                regions = collectRegions(PalmArProjector.PANEL_WIDTH, osRect, dockRect, feedRect, maxScroll, false);
            } else {
                osRect = computeOsRect(w, h);
                Rectangle2D.Double dockRect = computeDockRect(osRect, w);
                feedRect = computeFeedRect(osRect);
                maxScroll = getMaxScroll(feedRect);
                stepScrollPhysics(maxScroll, dt);
                regions = collectRegions(w, osRect, dockRect, feedRect, maxScroll, true);
            }
        }

        LandmarkBridgeClient.BridgeSnapshot snap = bridgeClient.getLatestSnapshot();
        bridgeConnected = snap.connected();
        latestThumbnail = snap.thumbnail();
        lastBridgePacketMs = snap.receivedAtMs();
        bridgeFps = snap.fps();
        String prevSttStatus = notesStore.getDisplayStatus();
        notesStore.updateFromBridge(
                snap.dictationPartial(),
                snap.dictationFinal(),
                snap.dictationFinalSeq(),
                snap.connected() ? snap.dictationStatus() : "Offline"
        );
        if (!prevSttStatus.equals(notesStore.getDisplayStatus())) {
            notifyStatusChange();
        }
        List<HandPacket> packets = snap.hands();

        if (targetMode == TargetMode.VIRTUAL_OS && displayMode == DisplayMode.SPATIAL_VR) {
            stepSpatialVrMode(snap, w, h, nowMs);
            return;
        }

        if (targetMode == TargetMode.VIRTUAL_OS && displayMode == DisplayMode.PALM_AR) {
            stepPalmArMode(packets, w, h, nowMs);
            return;
        }

        latestSpatialHit = null;
        latestArQuad = null;
        latestDeckLocalUV = null;

        HandPipeline.ProcessedHand primary = null;
        HandPipeline.ProcessedHand secondary = null;

        if (!packets.isEmpty() && packets.get(0).landmarks().size() >= 21) {
            primary = primaryPipeline.process(packets.get(0), w, h, nowMs);
            latestPushDepthRatio = primary.hand().pushDepthRatio();
        } else {
            primaryPipeline.resetFilters();
            latestPushDepthRatio = Double.NaN;
        }

        if (packets.size() >= 2 && packets.get(1).landmarks().size() >= 21) {
            secondary = secondaryPipeline.process(packets.get(1), w, h, nowMs);
        } else {
            secondaryPipeline.resetFilters();
        }

        latestPrimary = primary;
        latestSecondary = secondary;

        if (primary != null) {
            if (targetMode == TargetMode.REAL_DESKTOP) {
                processRealDesktopInteractions(primary, secondary, w, h, nowMs);
            } else {
                processHandInteractions(primary, secondary, regions, osRect, feedRect, maxScroll, nowMs);
            }
        } else if (bridgeConnected) {
            hoveredId = null;
            resetInteractionState();
            gestureBadge = targetMode == TargetMode.REAL_DESKTOP && clutchPaused ? "Clutch Paused" : "Hovering";
        }
    }

    private void stepPalmArMode(
            List<HandPacket> packets,
            int w,
            int h,
            long nowMs
    ) {
        if (packets.isEmpty() || packets.get(0).landmarks().size() < 21) {
            if (arPalmVisibleSinceMs > 0L) {
                telemetry.recordArPalmLoss(nowMs - arPalmVisibleSinceMs);
                arPalmVisibleSinceMs = -1L;
            }
            primaryPipeline.resetFilters();
            secondaryPipeline.resetFilters();
            palmArProjector.reset();
            palmCommandDeck.reset();
            latestPrimary = null;
            latestSecondary = null;
            latestArQuad = null;
            latestDeckLocalUV = null;
            latestDeckResult = new PalmCommandDeck.DeckResult(null, null, null, 0.0);
            hoveredId = null;
            resetInteractionState();
            gestureBadge = "Searching Palm";
            return;
        }

        // Choose anchor hand (prefer Left palm if 2 hands are visible)
        int anchorIdx = 0;
        int interactIdx = -1;
        if (packets.size() >= 2 && packets.get(1).landmarks().size() >= 21) {
            if ("Left".equalsIgnoreCase(packets.get(1).handedness())
                    && !"Left".equalsIgnoreCase(packets.get(0).handedness())) {
                anchorIdx = 1;
                interactIdx = 0;
            } else {
                anchorIdx = 0;
                interactIdx = 1;
            }
        }

        HandPacket anchorPkt = packets.get(anchorIdx);
        HandPipeline.ProcessedHand anchorHand = primaryPipeline.process(anchorPkt, w, h, nowMs);
        latestPrimary = anchorHand;

        HandPipeline.ProcessedHand pointerHand = null;
        if (interactIdx >= 0) {
            pointerHand = secondaryPipeline.process(packets.get(interactIdx), w, h, nowMs);
            latestSecondary = pointerHand;
            arDualHandActive = true;
        } else {
            secondaryPipeline.resetFilters();
            latestSecondary = null;
            arDualHandActive = false;
        }

        if (arPalmVisibleSinceMs < 0L) {
            arPalmVisibleSinceMs = nowMs;
        }

        latestArQuad = palmArProjector.project(
                anchorHand.hand(),
                anchorPkt.palmFrame(),
                w,
                h,
                PalmCommandDeck.DECK_SIZE,
                PalmCommandDeck.DECK_SIZE
        );

        if (nowMs - lastArStabilityLogMs >= 2000L) {
            lastArStabilityLogMs = nowMs;
            telemetry.recordArTrackingStability(
                    latestArQuad.facingDot(),
                    latestArQuad.expansion(),
                    latestArQuad.jitterPx()
            );
        }

        HandPipeline.ProcessedHand activePointer = pointerHand != null ? pointerHand : anchorHand;
        latestPushDepthRatio = activePointer.hand().pushDepthRatio();
        Point3D screenTip = activePointer.hand().indexTip();
        Point2D.Double uv = palmArProjector.screenToPanelUV(screenTip.x(), screenTip.y(), latestArQuad);
        boolean insideQuad = uv != null && uv.x >= -0.05 && uv.x <= 1.05 && uv.y >= -0.05 && uv.y <= 1.05;
        latestDeckLocalUV = insideQuad ? new Point2D.Double(clamp(uv.x, 0.0, 1.0), clamp(uv.y, 0.0, 1.0)) : null;

        boolean pinchTrig = activePointer.pinch().justPressed();
        boolean depthTrig = activePointer.depthTap().justTouched();
        boolean immediateTrigger = pinchTrig || depthTrig;
        String immediateKind = pinchTrig ? "pinch" : "depth-tap";

        latestDeckResult = palmCommandDeck.update(latestDeckLocalUV, immediateTrigger, immediateKind, nowMs);

        if (latestDeckResult.firedCommand() != null) {
            executePalmDeckCommand(
                    latestDeckResult.firedCommand(),
                    latestDeckResult.triggerMethod(),
                    screenTip.x(),
                    screenTip.y(),
                    nowMs
            );
        }

        if (latestDeckResult.hoveredCommand() != null) {
            gestureBadge = "Deck: " + latestDeckResult.hoveredCommand().getLabel();
        } else {
            gestureBadge = String.format("Palm Deck (%.1fx)", latestArQuad.expansion());
        }
    }

    private void stepSpatialVrMode(
            LandmarkBridgeClient.BridgeSnapshot snap,
            int w,
            int h,
            long nowMs
    ) {
        spatialRenderer.syncMediaScene(documentRenderer, notesStore, latestThumbnail);
        spatialRenderer.updateHeadPose(snap.headPose());

        String focusedIdNow = spatialRenderer.getFocusedItemId();
        boolean focusIsPagedDoc = !AppCardRegistry.NOTES_CARD_ID.equals(focusedIdNow)
                && !AppCardRegistry.CAMERA_CARD_ID.equals(focusedIdNow);
        if (spatialAutoScrollActive
                && spatialRenderer.getLayoutMode() == SpatialSceneRenderer.LayoutMode.FOCUSED
                && !spatialPalmMenuOpen
                && focusIsPagedDoc
                && documentRenderer.hasDocuments()
                && (nowMs - lastAutoScrollStepMs) >= 2200L) {
            lastAutoScrollStepMs = nowMs;
            stepFocusedMediaPage(+1, "auto-scroll", true, nowMs);
        }

        List<HandPacket> packets = snap.hands();
        HandPipeline.ProcessedHand primary = null;
        HandPipeline.ProcessedHand secondary = null;
        if (!packets.isEmpty() && packets.get(0).landmarks().size() >= 21) {
            primary = primaryPipeline.process(packets.get(0), w, h, nowMs);
            latestPushDepthRatio = primary.hand().pushDepthRatio();
        } else {
            primaryPipeline.resetFilters();
            latestPushDepthRatio = Double.NaN;
        }
        if (packets.size() >= 2 && packets.get(1).landmarks().size() >= 21) {
            secondary = secondaryPipeline.process(packets.get(1), w, h, nowMs);
        } else {
            secondaryPipeline.resetFilters();
        }

        latestPrimary = primary;
        latestSecondary = secondary;

        if (primary == null) {
            latestSpatialHit = null;
            hoveredId = null;
            spatialGrabCard = null;
            spatialDualGrab = false;
            spatialDualAnchorSpan = -1.0;
            spatialSpiralLastMidX = Double.NaN;
            spatialSpiralLastAngle = Double.NaN;
            spatialTwoFingerScroll = false;
            spatialPinchScrolling = false;
            spatialHandsUpSinceMs = -1L;
            spatialFistArmed = false;
            spatialNonFistSinceMs = -1L;
            latestArQuad = null;
            gestureBadge = bridgeConnected ? "Spatial Media" : "Head Parallax";
            return;
        }

        SpatialSceneRenderer.LayoutMode layout = spatialRenderer.getLayoutMode();
        Point3D cursor = primary.hand().indexTip();

        // Clean transition edge (open/neutral hand -> fist) with >=140ms release & 550ms debounce gate
        boolean currFist = primary.isFist();
        if (!currFist && primary.extendedFingerCount() >= 1) {
            if (spatialNonFistSinceMs < 0L) {
                spatialNonFistSinceMs = nowMs;
            }
            if ((nowMs - spatialNonFistSinceMs) >= 140L) {
                spatialFistArmed = true;
            }
        } else if (!currFist) {
            // Intermediate curled pose without extended fingers does not re-arm fist toggle
            spatialNonFistSinceMs = -1L;
        } else {
            spatialNonFistSinceMs = -1L;
        }

        boolean justFisted = currFist && spatialFistArmed && !spatialPinchScrolling
                && (nowMs - lastSpatialFistTriggerMs) >= 550L;
        if (justFisted) {
            spatialFistArmed = false;
            lastSpatialFistTriggerMs = nowMs;
            primaryPipeline.getPinchDetector().recordCooldown(nowMs);
            spatialGrabCard = null;
            spatialGrabLastPt = null;
            spatialGrabMovedPx = 0.0;
            spatialScrollAccum = 0.0;

            if (layout != SpatialSceneRenderer.LayoutMode.FOCUSED) {
                SpatialSceneRenderer.RayHit fistHit = spatialRenderer.hitTestPointer(cursor.x(), cursor.y(), w, h);
                AppCardRegistry.AppCard target = (fistHit != null && fistHit.card() != null)
                        ? fistHit.card()
                        : spatialRenderer.getAppRegistry().findByAppId(spatialRenderer.getFrontItemId());
                if (target != null) {
                    focusMediaItem(target, "fist", nowMs);
                }
                return;
            } else if (!spatialPalmMenuOpen) {
                spatialPalmMenuOpen = true;
                latestSpatialHit = null;
                hoveredId = null;
                latestDeckLocalUV = null;
                palmArProjector.reset();
                palmCommandDeck.resetFiveOptionHold();
                showToast("✊ PALM AR MENU • HOLD 1–5 FINGERS", ACCENT_CYAN, nowMs);
                recordMacroFeedback("Fist -> Palm AR", nowMs);
                return;
            } else {
                spatialPalmMenuOpen = false;
                latestArQuad = null;
                palmCommandDeck.resetFiveOptionHold();
                showToast("PALM AR CLOSED", ACCENT_TEAL, nowMs);
                return;
            }
        }

        // Single-hand pinch-drag inside FOCUSED view relies on the active focused item ID
        String focusedId = spatialRenderer.getFocusedItemId();
        // Options commit ONLY via stable finger count (1..5) held for 420ms.
        if (layout == SpatialSceneRenderer.LayoutMode.FOCUSED && spatialPalmMenuOpen) {
            latestSpatialHit = null;
            hoveredId = null;
            latestDeckLocalUV = null;
            spatialGrabCard = null;
            spatialDualGrab = false;

            HandPacket anchorPkt = packets.get(0);
            HandPipeline.ProcessedHand anchorHand = primary;
            HandPipeline.ProcessedHand fingerHand = secondary != null ? secondary : primary;
            if (packets.size() >= 2 && "Left".equalsIgnoreCase(packets.get(1).handedness())
                    && !"Left".equalsIgnoreCase(packets.get(0).handedness())) {
                anchorPkt = packets.get(1);
                anchorHand = secondary;
                fingerHand = primary;
            }

            latestArQuad = palmArProjector.project(
                    anchorHand.hand(),
                    anchorPkt.palmFrame(),
                    w,
                    h,
                    PalmCommandDeck.DECK_SIZE,
                    PalmCommandDeck.DECK_SIZE
            );

            int fingers = (currFist || fingerHand.isFist()) ? 0 : fingerHand.extendedFingerCount();
            latestFiveOptionResult = palmCommandDeck.updateFiveOption(fingers, nowMs);
            if (latestFiveOptionResult.firedOption() != null) {
                executeSpatialFiveOption(
                        latestFiveOptionResult.firedOption(),
                        fingerHand.hand().indexTip().x(),
                        fingerHand.hand().indexTip().y(),
                        nowMs
                );
            }
            if (latestFiveOptionResult.activeOption() != null) {
                gestureBadge = String.format("Palm Opt [%d]: %s",
                        latestFiveOptionResult.activeOption().getFingerNumber(),
                        latestFiveOptionResult.activeOption().getTitle());
            } else {
                gestureBadge = "Palm AR: Show 1-5 Fingers";
            }
            return;
        }

        latestArQuad = null;
        latestDeckLocalUV = null;

        boolean pPinching = primary.pinch().isPinching();
        boolean sPinching = secondary != null && secondary.pinch().isPinching();

        // While a single-hand pinch-scroll session is active on FOCUSED media, lock out raycast selection,
        // both-hands-up exits, dual-hand grab hijacks, and Z-depth taps until the pinch releases.
        if (layout == SpatialSceneRenderer.LayoutMode.FOCUSED && spatialPinchScrolling) {
            latestSpatialHit = null;
            hoveredId = null;
            spatialHandsUpSinceMs = -1L;
            if (primary.pinch().justReleased() || !pPinching) {
                AppCardRegistry.AppCard fc = spatialRenderer.getFocusedCard();
                if (fc != null) {
                    fc.offsetY = 0.0;
                }
                spatialPinchScrolling = false;
                spatialGrabCard = null;
                spatialGrabLastPt = null;
                spatialGrabMovedPx = 0.0;
                spatialForegroundPressed = false;
                spatialScrollAccum = 0.0;
                primaryPipeline.getPinchDetector().recordCooldown(nowMs);
                return;
            }
            Point3D thumbTip = primary.hand().thumbTip();
            double pinchX = (thumbTip.x() + cursor.x()) * 0.5;
            double pinchY = (thumbTip.y() + cursor.y()) * 0.5;
            if (spatialGrabLastPt != null) {
                double dy = pinchY - spatialGrabLastPt.y;
                spatialGrabMovedPx += Math.hypot(pinchX - spatialGrabLastPt.x, dy);
                spatialScrollAccum += dy;
                AppCardRegistry.AppCard fc = spatialGrabCard != null ? spatialGrabCard : spatialRenderer.getFocusedCard();
                if (fc != null) {
                    fc.offsetY = clamp(fc.offsetY - dy * 0.00025, -0.020, 0.020);
                }
                if (Math.abs(spatialScrollAccum) >= 28.0) {
                    boolean next = spatialScrollAccum < 0;
                    spatialScrollAccum = 0.0;
                    stepFocusedMediaPage(next ? +1 : -1, "pinch-drag-scroll", false, nowMs);
                }
            }
            spatialGrabLastPt = new Point2D.Double(pinchX, pinchY);
            gestureBadge = "PDF Drag Scroll";
            return;
        }

        latestSpatialHit = spatialRenderer.hitTestPointer(cursor.x(), cursor.y(), w, h);
        hoveredId = latestSpatialHit != null ? latestSpatialHit.targetId() : null;

        // Both hands raised -> Stack mode or exit Focused view (blocked while pinch-scrolling)
        boolean bothHandsUp = secondary != null && isHandRaised(primary, h) && isHandRaised(secondary, h);
        if (bothHandsUp && !pPinching) {
            spatialHandsDownSinceMs = -1L;
            if (spatialHandsUpSinceMs < 0L) {
                spatialHandsUpSinceMs = nowMs;
            }
            if ((nowMs - spatialHandsUpSinceMs) >= 240L && (nowMs - lastSpatialModeFlipMs) > 650L) {
                if (layout == SpatialSceneRenderer.LayoutMode.FOCUSED) {
                    lastSpatialModeFlipMs = nowMs;
                    spatialAutoScrollActive = false;
                    spatialRenderer.exitFocusedView(true);
                    showToast("3D MEDIA STACK", ACCENT_TEAL, nowMs);
                    recordMacroFeedback("Exit Media (Hands Up)", nowMs);
                } else if (layout == SpatialSceneRenderer.LayoutMode.SPIRAL) {
                    lastSpatialModeFlipMs = nowMs;
                    spatialRenderer.setLayoutMode(SpatialSceneRenderer.LayoutMode.STACK);
                    showToast("3D MEDIA STACK", ACCENT_TEAL, nowMs);
                }
            }
        } else {
            spatialHandsUpSinceMs = -1L;
            if (spatialHandsDownSinceMs < 0L) {
                spatialHandsDownSinceMs = nowMs;
            }
            if (!spatialStackLocked
                    && layout == SpatialSceneRenderer.LayoutMode.STACK
                    && (nowMs - spatialHandsDownSinceMs) >= 280L
                    && (nowMs - lastSpatialModeFlipMs) > 650L) {
                lastSpatialModeFlipMs = nowMs;
                spatialRenderer.setLayoutMode(SpatialSceneRenderer.LayoutMode.SPIRAL);
            }
        }

        // 1. Both hands moving horizontally / circularly rotate the 3D Spiral smoothly
        if (layout == SpatialSceneRenderer.LayoutMode.SPIRAL
                && secondary != null
                && !bothHandsUp
                && !pPinching
                && !sPinching) {
            Point3D sTip = secondary.hand().indexTip();
            double midX = (cursor.x() + sTip.x()) * 0.5;
            double vecAngle = Math.atan2(sTip.y() - cursor.y(), sTip.x() - cursor.x());
            if (!Double.isNaN(spatialSpiralLastMidX)) {
                double dMidX = midX - spatialSpiralLastMidX;
                double dAng = vecAngle - spatialSpiralLastAngle;
                while (dAng > Math.PI) dAng -= 2.0 * Math.PI;
                while (dAng < -Math.PI) dAng += 2.0 * Math.PI;
                if (Math.abs(dMidX) > 2.2 || Math.abs(dAng) > 0.014) {
                    spatialRenderer.rotateSpiral(-dMidX * 0.0085 + dAng * 0.85);
                    gestureBadge = "Rotating Spiral";
                }
            }
            spatialSpiralLastMidX = midX;
            spatialSpiralLastAngle = vecAngle;
        } else {
            spatialSpiralLastMidX = Double.NaN;
            spatialSpiralLastAngle = Double.NaN;
        }

        // 2. Dual-hand pinch grab on Focused media (scale / tilt / depth)
        if (layout == SpatialSceneRenderer.LayoutMode.FOCUSED && pPinching && sPinching) {
            AppCardRegistry.AppCard focusedCard = spatialRenderer.getFocusedCard();
            if (focusedCard != null) {
                Point3D sTip = secondary.hand().indexTip();
                double span = Math.max(24.0, cursor.distance2D(sTip));
                double angle = Math.atan2(sTip.y() - cursor.y(), sTip.x() - cursor.x());
                if (!spatialDualGrab) {
                    spatialDualGrab = true;
                    spatialGrabCard = focusedCard;
                    spatialDualAnchorSpan = span;
                    spatialDualAnchorAngle = angle;
                    spatialDualAnchorScale = focusedCard.scale;
                    spatialDualAnchorYaw = focusedCard.yawDelta;
                    spatialGrabLastPt = new Point2D.Double((cursor.x() + sTip.x()) * 0.5, (cursor.y() + sTip.y()) * 0.5);
                } else {
                    double ratio = span / Math.max(spatialDualAnchorSpan, 24.0);
                    focusedCard.scale = clamp(spatialDualAnchorScale * ratio, 0.72, 1.45);
                    double dAng = angle - spatialDualAnchorAngle;
                    while (dAng > Math.PI) dAng -= 2.0 * Math.PI;
                    while (dAng < -Math.PI) dAng += 2.0 * Math.PI;
                    focusedCard.yawDelta = clamp(spatialDualAnchorYaw + dAng * 0.55, -0.45, 0.45);
                    focusedCard.offsetZ = clamp(focusedCard.offsetZ + (1.0 - ratio) * 0.015, -0.10, 0.09);
                    double midX = (cursor.x() + sTip.x()) * 0.5;
                    double midY = (cursor.y() + sTip.y()) * 0.5;
                    if (spatialGrabLastPt != null) {
                        focusedCard.offsetX = clamp(focusedCard.offsetX + (midX - spatialGrabLastPt.x) * 0.00035, -0.14, 0.14);
                        focusedCard.offsetY = clamp(focusedCard.offsetY - (midY - spatialGrabLastPt.y) * 0.00035, -0.10, 0.10);
                    }
                    spatialGrabLastPt = new Point2D.Double(midX, midY);
                }
                gestureBadge = "2-Hand Zoom/Tilt";
                return;
            }
        } else {
            spatialDualGrab = false;
            spatialDualAnchorSpan = -1.0;
        }

        // 3. Two-finger vertical swipe in Focused mode turns PDF/image pages cleanly
        double twoFingerGap = cursor.distance2D(primary.hand().middleTip())
                / Math.max(primary.hand().handSizePx(), 16.0);
        boolean twoFingersTogether = layout == SpatialSceneRenderer.LayoutMode.FOCUSED
                && twoFingerGap < 0.44
                && !pPinching;

        if (twoFingersTogether) {
            if (!spatialTwoFingerScroll) {
                spatialTwoFingerScroll = true;
                spatialTwoFingerLastY = cursor.y();
                spatialTwoFingerAccum = 0.0;
            } else {
                double dy = cursor.y() - spatialTwoFingerLastY;
                spatialTwoFingerLastY = cursor.y();
                spatialTwoFingerAccum += dy;
                if (Math.abs(spatialTwoFingerAccum) >= 34.0) {
                    boolean next = spatialTwoFingerAccum < 0;
                    spatialTwoFingerAccum = 0.0;
                    stepFocusedMediaPage(next ? +1 : -1, "2-finger-scroll", false, nowMs);
                }
            }
            gestureBadge = "2-Finger Page Scroll";
            return;
        } else {
            spatialTwoFingerScroll = false;
            spatialTwoFingerAccum = 0.0;
        }

        // 4. Pinch grab / vertical scroll / pinch tap & depth-tap fallback
        Point3D thumbTip = primary.hand().thumbTip();
        double pinchX = (thumbTip.x() + cursor.x()) * 0.5;
        double pinchY = (thumbTip.y() + cursor.y()) * 0.5;

        if (primary.pinch().justPressed() || (pPinching && spatialGrabLastPt == null)) {
            spatialForegroundPressed = latestSpatialHit != null && latestSpatialHit.isForegroundWidget();
            spatialGrabCard = !spatialForegroundPressed
                    ? (latestSpatialHit != null && latestSpatialHit.card() != null
                    ? latestSpatialHit.card()
                    : (layout == SpatialSceneRenderer.LayoutMode.FOCUSED ? spatialRenderer.getFocusedCard() : null))
                    : null;
            spatialGrabLastPt = new Point2D.Double(pinchX, pinchY);
            spatialGrabMovedPx = 0.0;
            spatialPinchScrolling = false;
            spatialScrollAccum = 0.0;
        }

        if (pPinching && spatialGrabLastPt != null) {
            double dx = pinchX - spatialGrabLastPt.x;
            double dy = pinchY - spatialGrabLastPt.y;
            spatialGrabMovedPx += Math.hypot(dx, dy);
            spatialGrabLastPt = new Point2D.Double(pinchX, pinchY);

            if (layout == SpatialSceneRenderer.LayoutMode.FOCUSED
                    && !spatialForegroundPressed
                    && spatialGrabCard != null
                    && !spatialGrabCard.emptyState
                    && spatialGrabCard.appId.equals(focusedId)
                    && (spatialPinchScrolling || spatialGrabMovedPx > 12.0)) {
                spatialPinchScrolling = true;
                spatialScrollAccum += dy;
                spatialGrabCard.offsetY = clamp(spatialGrabCard.offsetY - dy * 0.00025, -0.020, 0.020);
                if (Math.abs(spatialScrollAccum) >= 28.0) {
                    boolean next = spatialScrollAccum < 0;
                    spatialScrollAccum = 0.0;
                    stepFocusedMediaPage(next ? +1 : -1, "pinch-drag-scroll", false, nowMs);
                }
                gestureBadge = "PDF Drag Scroll";
                return;
            }
        }

        if (primary.pinch().justReleased()) {
            AppCardRegistry.AppCard fc = spatialRenderer.getFocusedCard();
            if (fc != null && spatialPinchScrolling) {
                fc.offsetY = 0.0;
            }
            if (!spatialPinchScrolling && spatialGrabMovedPx <= 16.0 && latestSpatialHit != null) {
                triggerSpatialTarget(latestSpatialHit, "pinch", nowMs);
            }
            spatialGrabCard = null;
            spatialGrabLastPt = null;
            spatialGrabMovedPx = 0.0;
            spatialPinchScrolling = false;
            spatialForegroundPressed = false;
            spatialScrollAccum = 0.0;
            return;
        }

        if (primary.depthTap().justTouched() && latestSpatialHit != null) {
            triggerSpatialTarget(latestSpatialHit, "depth-tap", nowMs);
            return;
        }

        if (bothHandsUp) {
            gestureBadge = "Both Hands Up: Stack";
        } else if (layout == SpatialSceneRenderer.LayoutMode.FOCUSED) {
            gestureBadge = "Fist: Open Palm AR";
        } else if (latestSpatialHit != null) {
            gestureBadge = "Fist to Select";
        } else {
            gestureBadge = layout.getLabel();
        }
    }

    private void executeSpatialFiveOption(
            PalmCommandDeck.FiveOption option,
            double rx,
            double ry,
            long nowMs
    ) {
        spawnRipple(rx, ry, ACCENT_GREEN, nowMs);
        String focusedId = spatialRenderer.getFocusedItemId();
        AppCardRegistry.AppCard card = spatialRenderer.getFocusedCard();

        switch (option) {
            case NEXT_PAGE -> stepFocusedMediaPage(+1, "palm-opt-1", true, nowMs);
            case PREV_PAGE -> stepFocusedMediaPage(-1, "palm-opt-2", true, nowMs);
            case TOGGLE_ZOOM -> {
                if (card != null) {
                    card.zoomExpanded = !card.zoomExpanded;
                    showToast(card.zoomExpanded ? "[3] ZOOM 1.6x ON" : "[3] ZOOM 1.0x RESET",
                            ACCENT_CYAN, nowMs);
                    telemetry.recordZoomAction(card.zoomExpanded ? 1.6 : 1.0, "palm-opt-3");
                    recordMacroFeedback(card.zoomExpanded ? "Zoom 1.6x" : "Zoom 1.0x", nowMs);
                }
            }
            case TOGGLE_AUTO_SCROLL -> {
                spatialAutoScrollActive = !spatialAutoScrollActive;
                clutchPaused = !spatialAutoScrollActive;
                lastAutoScrollStepMs = nowMs;
                notifyStatusChange();
                showToast(spatialAutoScrollActive ? "[4] AUTO-SCROLL LIVE" : "[4] AUTO-SCROLL PAUSED",
                        spatialAutoScrollActive ? ACCENT_GREEN : ACCENT_AMBER, nowMs);
                recordMacroFeedback(spatialAutoScrollActive ? "Auto-Scroll ON" : "Auto-Scroll OFF", nowMs);
            }
            case OVERVIEW_EXIT -> {
                spatialPalmMenuOpen = false;
                spatialAutoScrollActive = false;
                latestArQuad = null;
                palmCommandDeck.resetFiveOptionHold();
                spatialRenderer.exitFocusedView(false);
                showToast("[5] ⤢ OVERVIEW", ACCENT_TEAL, nowMs);
                recordMacroFeedback("Overview (Opt 5)", nowMs);
            }
        }
        telemetry.recordPalmDeckCommand("opt:" + option.getFingerNumber() + ":" + focusedId, "fingers");
    }

    private void stepFocusedMediaPage(int dir, String method, boolean allowCardSwitch, long nowMs) {
        String focusedId = spatialRenderer.getFocusedItemId();
        if (AppCardRegistry.NOTES_CARD_ID.equals(focusedId) || AppCardRegistry.CAMERA_CARD_ID.equals(focusedId)) {
            showToast(AppCardRegistry.NOTES_CARD_ID.equals(focusedId)
                    ? "VOICE NOTES • TAP DICTATE OR TYPE"
                    : "LIVE CAMERA BRIDGE FEED", ACCENT_CYAN, nowMs);
            return;
        }
        if (!documentRenderer.hasDocuments()) {
            showToast("No Local PDFs or Documents", ACCENT_AMBER, nowMs);
            return;
        }
        boolean moved = dir > 0 ? documentRenderer.nextPage(focusedId) : documentRenderer.prevPage(focusedId);
        int curPage = documentRenderer.getCurrentPageIndex(focusedId) + 1;
        int totalPages = Math.max(1, documentRenderer.getTotalPages(focusedId));
        if (moved) {
            AppCardRegistry.AppCard card = spatialRenderer.getFocusedCard();
            String docName = card != null ? card.displayName : focusedId;
            showToast(String.format("%s • PAGE %d / %d", docName, curPage, totalPages), ACCENT_CYAN, nowMs);
            recordMacroFeedback(String.format("Pg %d/%d", curPage, totalPages), nowMs);
        } else if (allowCardSwitch) {
            SpatialDocumentRenderer.ChainTarget chained = documentRenderer.chainToAdjacentMedia(focusedId, dir);
            if (chained != null) {
                spatialRenderer.syncMediaScene(documentRenderer, notesStore, latestThumbnail);
                spatialRenderer.focusItem(chained.itemId());
                String cue = chained.switchedDocument()
                        ? String.format("CHAINED: %s (PG %d/%d)",
                        chained.documentName(), chained.pageIndex() + 1, chained.totalPages())
                        : String.format("%s • PAGE %d / %d",
                        chained.documentName(), chained.pageIndex() + 1, chained.totalPages());
                showToast(cue, ACCENT_GREEN, nowMs);
                recordMacroFeedback(chained.documentName() + " Pg " + (chained.pageIndex() + 1), nowMs);
            }
        } else {
            showToast(dir > 0
                    ? String.format("END OF DOCUMENT (%d/%d)", curPage, totalPages)
                    : String.format("TOP OF DOCUMENT (%d/%d)", curPage, totalPages), ACCENT_CYAN, nowMs);
            recordMacroFeedback(dir > 0 ? "End of Doc" : "Top of Doc", nowMs);
        }
        telemetry.recordScrollEvent("doc:" + spatialRenderer.getFocusedItemId(), method + " dir=" + dir);
    }

    private static boolean isHandRaised(HandPipeline.ProcessedHand hand, int panelH) {
        double h = Math.max(panelH, 1);
        return hand.hand().middleMcp().y() < h * 0.44 && hand.hand().wrist().y() < h * 0.56;
    }

    private void focusMediaItem(AppCardRegistry.AppCard card, String method, long nowMs) {
        if (card == null) {
            return;
        }
        if (card.emptyState) {
            showToast("ADD .PDF OR IMAGES TO ./docs OR ~/Documents", ACCENT_AMBER, nowMs);
            return;
        }
        spatialStackLocked = false;
        spatialPalmMenuOpen = false;
        spatialPinchScrolling = false;
        latestArQuad = null;
        documentRenderer.setActiveItemId(card.appId);
        spatialRenderer.focusItem(card.appId);
        telemetry.recordTouchSuccess(card.cardId, 0, "Focus media " + card.displayName + " (" + method + ")");
        showToast("FOCUSED (" + method.toUpperCase() + "): " + card.displayName, ACCENT_GREEN, nowMs);
        recordMacroFeedback(card.displayName, nowMs);
    }

    private void triggerSpatialTarget(SpatialSceneRenderer.RayHit hit, String method, long nowMs) {
        String id = hit.targetId();
        double sx = hit.hitScreen().x;
        double sy = hit.hitScreen().y;
        spawnRipple(sx, sy, ACCENT_TEAL, nowMs);

        switch (id) {
            case "fg:clutch" -> {
                spatialAutoScrollActive = !spatialAutoScrollActive;
                clutchPaused = !spatialAutoScrollActive;
                lastAutoScrollStepMs = nowMs;
                notifyStatusChange();
                showToast(spatialAutoScrollActive ? "AUTO-SCROLL ON" : "AUTO-SCROLL PAUSED",
                        spatialAutoScrollActive ? ACCENT_GREEN : ACCENT_AMBER, nowMs);
                recordMacroFeedback("Auto-Scroll (" + method + ")", nowMs);
            }
            case "fg:rotleft" -> {
                spatialRenderer.stepSpiralSlot(-1);
                showToast("MEDIA SPIRAL ◀", ACCENT_CYAN, nowMs);
            }
            case "fg:rotright" -> {
                spatialRenderer.stepSpiralSlot(+1);
                showToast("MEDIA SPIRAL ▶", ACCENT_CYAN, nowMs);
            }
            case "fg:stack" -> {
                spatialStackLocked = !spatialStackLocked;
                spatialRenderer.setLayoutMode(spatialStackLocked
                        ? SpatialSceneRenderer.LayoutMode.STACK
                        : SpatialSceneRenderer.LayoutMode.SPIRAL);
                showToast(spatialStackLocked ? "3D STACK LOCKED" : "MEDIA SPIRAL", ACCENT_TEAL, nowMs);
            }
            case "fg:overview" -> {
                spatialStackLocked = false;
                spatialPalmMenuOpen = false;
                spatialAutoScrollActive = false;
                latestArQuad = null;
                spatialRenderer.exitFocusedView(false);
                showToast("⤢ MEDIA OVERVIEW", ACCENT_CYAN, nowMs);
                recordMacroFeedback("Overview (" + method + ")", nowMs);
            }
            case "fg:palmmenu" -> {
                spatialPalmMenuOpen = !spatialPalmMenuOpen;
                if (spatialPalmMenuOpen) {
                    palmArProjector.reset();
                    palmCommandDeck.resetFiveOptionHold();
                    showToast("PALM AR MENU • HOLD 1–5 FINGERS", ACCENT_CYAN, nowMs);
                } else {
                    latestArQuad = null;
                    showToast("PALM AR CLOSED", ACCENT_TEAL, nowMs);
                }
            }
            case "fg:prevpage" -> stepFocusedMediaPage(-1, method, true, nowMs);
            case "fg:nextpage" -> stepFocusedMediaPage(+1, method, true, nowMs);
            case "fg:dictate" -> toggleVoiceDictation();
            case "fg:newline" -> {
                notesStore.appendNewLine();
                showToast("↵ NEW LINE ADDED", ACCENT_TEAL, nowMs);
            }
            case "fg:clearnote" -> {
                notesStore.clearNotes();
                showToast("NOTES CLEARED", ACCENT_AMBER, nowMs);
            }
            case "audio:source" -> {
                SpatialAudioController.SourceMode mode = audioController.toggleSourceMode();
                SpatialAudioController.TrackStatus st = audioController.getStatus(nowMs);
                showToast("AUDIO SOURCE: " + mode.tag() + " (" + st.sourceLabel() + ")", ACCENT_TEAL, nowMs);
                recordMacroFeedback("Audio " + mode.tag(), nowMs);
            }
            case "audio:play" -> {
                audioController.togglePlayPause();
                SpatialAudioController.TrackStatus st = audioController.getStatus(nowMs);
                showToast(st.sourceLabel() + " • " + (st.playing() ? "PLAY: " : "PAUSED: ") + st.trackName(),
                        st.playing() ? ACCENT_GREEN : ACCENT_AMBER, nowMs);
                recordMacroFeedback(st.playing() ? "Play Audio" : "Pause Audio", nowMs);
            }
            case "audio:prev" -> {
                audioController.prevTrack();
                SpatialAudioController.TrackStatus st = audioController.getStatus(nowMs);
                showToast(st.sourceLabel() + " • PREV: " + st.trackName(), ACCENT_CYAN, nowMs);
                recordMacroFeedback("Prev Track", nowMs);
            }
            case "audio:next" -> {
                audioController.nextTrack();
                SpatialAudioController.TrackStatus st = audioController.getStatus(nowMs);
                showToast(st.sourceLabel() + " • NEXT: " + st.trackName(), ACCENT_CYAN, nowMs);
                recordMacroFeedback("Next Track", nowMs);
            }
            case "fg:reset" -> {
                spatialStackLocked = false;
                spatialPalmMenuOpen = false;
                spatialAutoScrollActive = false;
                latestArQuad = null;
                spatialRenderer.resetLayout();
                showToast("SPATIAL SCENE RESET", ACCENT_TEAL, nowMs);
                recordMacroFeedback("Reset 3D Layout", nowMs);
            }
            default -> {
                if (hit.card() != null) {
                    AppCardRegistry.AppCard card = hit.card();
                    if (spatialRenderer.getLayoutMode() == SpatialSceneRenderer.LayoutMode.FOCUSED
                            && card.appId.equals(spatialRenderer.getFocusedItemId())) {
                        stepFocusedMediaPage(hit.u() < 0.35 ? -1 : +1, method, false, nowMs);
                    } else {
                        focusMediaItem(card, method, nowMs);
                    }
                }
            }
        }
        telemetry.recordPalmDeckCommand(id, method);
    }

    private void executePalmDeckCommand(
            PalmCommandDeck.CommandId cmd,
            String triggerMethod,
            double screenX,
            double screenY,
            long nowMs
    ) {
        switch (cmd) {
            case PLAY_PAUSE -> systemInjector.mediaPlayPause();
            case VOL_UP -> systemInjector.volumeStep(+1);
            case VOL_DOWN -> systemInjector.volumeStep(-1);
            case PREV_SLIDE -> systemInjector.pageTurn(-1);
            case NEXT_SLIDE -> systemInjector.pageTurn(+1);
            case CLUTCH_TOGGLE -> {
                clutchPaused = !clutchPaused;
                notifyStatusChange();
            }
            case SNAP_LEFT -> systemInjector.snapWindow(-1);
            case SNAP_RIGHT -> systemInjector.snapWindow(+1);
            case FOCUS_DESKTOP -> systemInjector.focusDesktop();
        }

        spawnRipple(screenX, screenY, ACCENT_GREEN, nowMs);
        telemetry.recordPalmDeckCommand(cmd.getLabel(), triggerMethod);
        recordMacroFeedback(cmd.getLabel() + " (" + triggerMethod + ")", nowMs);
    }

    private void processRealDesktopInteractions(
            HandPipeline.ProcessedHand primary,
            HandPipeline.ProcessedHand secondary,
            int panelW,
            int panelH,
            long nowMs
    ) {
        hoveredId = null;
        if (clutchPaused) {
            realZoomAnchorSpan = -1.0;
            gestureBadge = "Clutch Paused";
            return;
        }

        Point3D cursor = primary.hand().indexTip();
        if (nowMs - lastScreenCheckMs > 2000L) {
            lastScreenCheckMs = nowMs;
            cachedScreenSize = Toolkit.getDefaultToolkit().getScreenSize();
        }
        Dimension screen = cachedScreenSize;
        int screenX = (int) clamp((cursor.x() / Math.max(panelW, 1)) * screen.width, 0, screen.width - 1);
        int screenY = (int) clamp((cursor.y() / Math.max(panelH, 1)) * screen.height, 0, screen.height - 1);
        systemInjector.movePointer(screenX, screenY);

        // 1. Dual-hand pinch/spread zoom in REAL_DESKTOP mode
        if (secondary != null) {
            double span = Math.max(24.0, cursor.distance2D(secondary.hand().indexTip()));
            if (realZoomAnchorSpan < 0.0) {
                realZoomAnchorSpan = span;
            } else if (nowMs - lastRealZoomStepMs > 320) {
                double ratio = span / realZoomAnchorSpan;
                if (ratio >= 1.16) {
                    systemInjector.zoom(+1);
                    telemetry.recordZoomAction(1.1, "real-os-dual-zoom-in");
                    realZoomAnchorSpan = span;
                    lastRealZoomStepMs = nowMs;
                    gestureBadge = "OS Zoom In";
                    return;
                } else if (ratio <= 0.86) {
                    systemInjector.zoom(-1);
                    telemetry.recordZoomAction(0.9, "real-os-dual-zoom-out");
                    realZoomAnchorSpan = span;
                    lastRealZoomStepMs = nowMs;
                    gestureBadge = "OS Zoom Out";
                    return;
                }
            }
        } else {
            realZoomAnchorSpan = -1.0;
        }

        // 2. Horizontal workspace swipe (locked out while pinching or two-finger scrolling)
        double twoFingerGap = cursor.distance2D(primary.hand().middleTip())
                / Math.max(primary.hand().handSizePx(), 16.0);
        boolean twoFingersTogether = twoFingerGap < 0.44 && !primary.pinch().isPinching();

        // 2a. Dual-finger horizontal swipe -> Browser / Tab Back & Forward (Alt+Left / Alt+Right)
        if (twoFingersTogether && (nowMs - lastNavSwipeMs) > 550L) {
            double vx = primary.hand().indexVelocityX();
            double vy = primary.hand().indexVelocityY();
            if (Math.abs(vx) > 820.0 && Math.abs(vx) > Math.abs(vy) * 1.75) {
                lastNavSwipeMs = nowMs;
                twoFingerScrollActive = false;
                int dir = vx < 0 ? 1 : -1;
                systemInjector.browserNav(dir);
                String msg = dir < 0 ? "ALT+LEFT (BACK)" : "ALT+RIGHT (FWD)";
                recordMacroFeedback(msg, nowMs);
                gestureBadge = "Browser Nav";
                return;
            }
        }

        // 2b. Two-finger continuous smooth PDF/document scroll
        if (twoFingersTogether && !isRealPinchScrolling) {
            if (!twoFingerScrollActive) {
                twoFingerScrollActive = true;
                twoFingerLastY = cursor.y();
                twoFingerScrollAccum = 0.0;
            } else {
                double dy = cursor.y() - twoFingerLastY;
                twoFingerLastY = cursor.y();
                if (Math.abs(dy) > 2.2) {
                    twoFingerScrollAccum += -dy;
                    if ((nowMs - lastWheelEmitMs) >= 45L) {
                        int rawClicks = (int) (twoFingerScrollAccum / 18.0);
                        int clicks = (int) clamp(rawClicks, -2.0, 2.0);
                        if (clicks != 0) {
                            twoFingerScrollAccum -= clicks * 18.0;
                            lastWheelEmitMs = nowMs;
                            systemInjector.scrollVertical(clicks);
                            telemetry.recordScrollEvent("real-os:pdf", "Smooth 2-finger scroll=" + clicks);
                        }
                    }
                }
            }
            gestureBadge = "Smooth Scroll";
            return;
        } else {
            twoFingerScrollActive = false;
        }

        // 2c. Open-palm fast page turn / slide flick (PageUp / PageDown)
        if (!twoFingersTogether && !primary.pinch().isPinching() && (nowMs - lastRealFlickMs) > 480L) {
            double pvy = primary.hand().palmVelocityY();
            double pvx = primary.hand().palmVelocityX();
            if (Math.abs(pvy) > 960.0 && Math.abs(pvy) > Math.abs(pvx) * 1.6) {
                lastRealFlickMs = nowMs;
                int dir = pvy > 0 ? 1 : -1;
                systemInjector.pageTurn(dir);
                recordMacroFeedback(dir > 0 ? "PAGE DOWN" : "PAGE UP", nowMs);
                gestureBadge = "Page Turn";
                return;
            }
        }

        boolean locked = isRealPinchScrolling || primary.pinch().isPinching() || twoFingerScrollActive;
        int swipeDir = swipeDetector.detectDesktopSwipe(
                primary.hand(),
                secondary != null ? secondary.hand() : null,
                locked,
                nowMs
        );
        if (swipeDir != 0) {
            systemInjector.switchDesktop(swipeDir);
            telemetry.recordDesktopSwitch(0, swipeDir > 0 ? 1 : -1, "real-os-swipe");
            gestureBadge = "OS Workspace Swipe";
            recordMacroFeedback(swipeDir > 0 ? "OS WORKSPACE NEXT" : "OS WORKSPACE PREV", nowMs);
            return;
        }

        // 3. Click & Vertical Scroll
        if (touchMode == TouchMode.AIR_PINCH) {
            PinchState pinch = primary.pinch();
            if (pinch.justPressed() && !pinch.inCooldown()) {
                realPinchLastY = cursor.y();
                realPinchMovedY = 0.0;
                realScrollAccum = 0.0;
                isRealPinchScrolling = false;
                realPinchStartMs = nowMs;
            }
            if (pinch.isPinching()) {
                double dy = cursor.y() - realPinchLastY;
                realPinchLastY = cursor.y();
                realPinchMovedY += Math.abs(dy);
                if (realPinchMovedY > 14.0) {
                    isRealPinchScrolling = true;
                    realScrollAccum += -dy;
                    if ((nowMs - lastWheelEmitMs) >= 45L) {
                        int clicks = (int) clamp(realScrollAccum / 18.0, -2.0, 2.0);
                        if (clicks != 0) {
                            realScrollAccum -= clicks * 18.0;
                            lastWheelEmitMs = nowMs;
                            systemInjector.scrollVertical(clicks);
                            telemetry.recordScrollEvent("real-os", "OS scroll clicks=" + clicks);
                        }
                    }
                    gestureBadge = "OS Scrolling";
                } else {
                    gestureBadge = "OS Pressing";
                }
            } else {
                gestureBadge = "OS Pointer Live";
            }
            if (pinch.justReleased()) {
                if (!isRealPinchScrolling && !pinch.inCooldown()) {
                    systemInjector.click(1);
                    spawnRipple(cursor.x(), cursor.y(), ACCENT_GREEN, nowMs);
                    primaryPipeline.getPinchDetector().recordCooldown(nowMs);
                    recordMacroFeedback("LEFT CLICK", nowMs);
                    telemetry.recordTouchSuccess("real-os:click", nowMs - realPinchStartMs,
                            "OS left click @ (" + screenX + "," + screenY + ")");
                }
                isRealPinchScrolling = false;
            }
        } else {
            DepthTapState depth = primary.depthTap();
            if (depth.justTouched() && !depth.inCooldown()) {
                systemInjector.click(1);
                spawnRipple(cursor.x(), cursor.y(), ACCENT_GREEN, nowMs);
                primaryPipeline.getDepthTapDetector().recordCooldown(nowMs);
                recordMacroFeedback("DEPTH CLICK", nowMs);
                telemetry.recordTouchSuccess("real-os:depth-click", 0,
                        "OS depth click @ (" + screenX + "," + screenY + ")");
                gestureBadge = "OS Click";
            } else {
                gestureBadge = "OS Pointer Live";
            }
        }
    }

    private void processHandInteractions(
            HandPipeline.ProcessedHand primary,
            HandPipeline.ProcessedHand secondary,
            List<HitRegion> regions,
            Rectangle2D.Double osRect,
            Rectangle2D.Double feedRect,
            double maxScroll,
            long nowMs
    ) {
        Point3D cursor = primary.hand().indexTip();
        String target = resolveHitTarget(cursor.x(), cursor.y(), regions);
        if (target != null && !target.equals(hoveredId)) {
            hoveredId = target;
            hoverEnterMs = nowMs;
        } else if (target == null) {
            hoveredId = null;
        }

        // Desktop 2 Zoom handling (Dual-hand span or Single-hand Zoom Mode)
        Rectangle2D.Double canvasView = computeCanvasViewRect(osRect);
        if (activeDesktop == 1 && Math.abs(activeDesktop - desktopSlideOffset) < 0.15) {
            if (handleDesktop2Zoom(primary, secondary, canvasView, nowMs)) {
                return;
            }
        } else {
            zoomActive = false;
            zoomKind = null;
        }

        boolean lockedByDrag = isPinchScrolling || isPanningCanvas || draggingSliderId != null
                || depthDraggingSliderId != null || pressedId != null || primary.pinch().isPinching();

        int swipeDir = swipeDetector.detectDesktopSwipe(
                primary.hand(),
                secondary != null ? secondary.hand() : null,
                lockedByDrag,
                nowMs
        );
        if (swipeDir != 0) {
            int next = Math.max(0, Math.min(2, activeDesktop + swipeDir));
            if (next != activeDesktop) {
                switchDesktop(next, secondary != null ? "two-hand-swipe" : "edge-swipe");
                return;
            }
        }

        if (touchMode == TouchMode.AIR_PINCH) {
            processAirPinch(primary, target, regions, feedRect, maxScroll, nowMs);
        } else {
            processDepthTap(primary, target, regions, feedRect, maxScroll, nowMs);
        }
    }

    private boolean handleDesktop2Zoom(
            HandPipeline.ProcessedHand primary,
            HandPipeline.ProcessedHand secondary,
            Rectangle2D.Double canvasView,
            long nowMs
    ) {
        if (secondary != null
                && canvasView.contains(primary.hand().indexTip().x(), primary.hand().indexTip().y())
                && canvasView.contains(secondary.hand().indexTip().x(), secondary.hand().indexTip().y())) {
            double span = Math.max(24.0, primary.hand().indexTip().distance2D(secondary.hand().indexTip()));
            if (!zoomActive || !"dual".equals(zoomKind)) {
                zoomActive = true;
                zoomKind = "dual";
                zoomInitialSpan = span;
                zoomInitialScale = zoomScale;
            }
            double target = clamp(zoomInitialScale * (span / zoomInitialSpan), 0.5, 3.0);
            double prev = zoomScale;
            zoomScale += 0.24 * (target - zoomScale);
            gestureBadge = String.format("Zooming (%.0f%%)", zoomScale * 100.0);
            if (nowMs - lastZoomTelemetryMs > 650 && Math.abs(zoomScale - prev) > 0.03) {
                lastZoomTelemetryMs = nowMs;
                telemetry.recordZoomAction(zoomScale, "dual-hand");
            }
            return true;
        }

        if (zoomMode && canvasView.contains(primary.hand().indexTip().x(), primary.hand().indexTip().y())) {
            double safePalm = Math.max(primary.hand().handSizePx(), 16.0);
            double thumbIndex = primary.hand().thumbTip().distance2D(primary.hand().indexTip()) / safePalm;
            double indexMiddle = primary.hand().indexTip().distance2D(primary.hand().middleTip()) / safePalm;
            double span = Math.max(0.14, (thumbIndex + indexMiddle) * 0.5);
            if (!zoomActive || !"single".equals(zoomKind)) {
                zoomActive = true;
                zoomKind = "single";
                zoomInitialSpan = span;
                zoomInitialScale = zoomScale;
            }
            double target = clamp(zoomInitialScale * Math.pow(span / zoomInitialSpan, 1.35), 0.5, 3.0);
            double prev = zoomScale;
            zoomScale += 0.2 * (target - zoomScale);
            gestureBadge = String.format("Zooming (%.0f%%)", zoomScale * 100.0);
            if (nowMs - lastZoomTelemetryMs > 650 && Math.abs(zoomScale - prev) > 0.03) {
                lastZoomTelemetryMs = nowMs;
                telemetry.recordZoomAction(zoomScale, "single-hand");
            }
            return true;
        }

        zoomActive = false;
        zoomKind = null;
        return false;
    }

    private void processAirPinch(
            HandPipeline.ProcessedHand primary,
            String activeTarget,
            List<HitRegion> regions,
            Rectangle2D.Double feedRect,
            double maxScroll,
            long nowMs
    ) {
        Point3D cursor = primary.hand().indexTip();
        PinchState pinch = primary.pinch();

        // Open-palm vertical flick on Desktop 1 feed
        if (activeDesktop == 0 && !pinch.isPinching() && feedRect.contains(cursor.x(), cursor.y())) {
            checkVerticalFlick(primary.hand(), nowMs);
        }

        if (pinch.justPressed() && !pinch.inCooldown()) {
            if (activeTarget == null) {
                spawnRipple(cursor.x(), cursor.y(), ACCENT_AMBER, nowMs);
                telemetry.recordAccidental("canvas", "Air-pinch outside controls");
                return;
            }
            pressedId = activeTarget;
            pressStartMs = nowMs;
            spawnRipple(cursor.x(), cursor.y(), ACCENT_CYAN, nowMs);

            if ("feed:scroll".equals(activeTarget)) {
                isPinchScrolling = true;
                scrollDragLastY = cursor.y();
                scrollDragMovedPx = 0.0;
                scrollVelocities.put(activeTabId, 0.0);
            } else if ("scrollbar:feed".equals(activeTarget)
                    || "sys:brightness".equals(activeTarget)
                    || "sys:volume".equals(activeTarget)) {
                draggingSliderId = activeTarget;
                updateDragFromPoint(activeTarget, cursor.x(), cursor.y(), regions, feedRect, maxScroll);
            } else if ("canvas:view".equals(activeTarget)) {
                isPanningCanvas = true;
                panLastPt = cursor;
            }
        }

        if (pinch.isPinching()) {
            if (isPinchScrolling && !activeTabId.isEmpty()) {
                double dy = cursor.y() - scrollDragLastY;
                scrollDragLastY = cursor.y();
                scrollDragMovedPx += Math.abs(dy);
                double cur = scrollOffsets.getOrDefault(activeTabId, 0.0);
                scrollOffsets.put(activeTabId, clamp(cur - dy, -44.0, maxScroll + 44.0));
                gestureBadge = "Scrolling";
            } else if (draggingSliderId != null) {
                updateDragFromPoint(draggingSliderId, cursor.x(), cursor.y(), regions, feedRect, maxScroll);
                gestureBadge = "scrollbar:feed".equals(draggingSliderId) ? "Scrolling" : "Pinching";
            } else if (isPanningCanvas && panLastPt != null) {
                panX = clamp(panX + (cursor.x() - panLastPt.x()), -420.0, 420.0);
                panY = clamp(panY + (cursor.y() - panLastPt.y()), -320.0, 320.0);
                panLastPt = cursor;
                gestureBadge = "Pinching";
            } else {
                gestureBadge = "Pinching";
            }
        } else if (!swipeDetector.isInCooldown(nowMs)) {
            gestureBadge = "Hovering";
        }

        if (pinch.justReleased()) {
            String target = pressedId;
            long elapsed = nowMs - pressStartMs;
            pressedId = null;

            if (isPinchScrolling) {
                isPinchScrolling = false;
                if (!activeTabId.isEmpty()) {
                    scrollVelocities.put(activeTabId, clamp(-primary.hand().indexVelocityY() * 0.65, -1800.0, 1800.0));
                }
                if (scrollDragMovedPx > 10.0) {
                    telemetry.recordScrollEvent(activeTabId, "Pinch drag scroll");
                }
                primaryPipeline.getPinchDetector().recordCooldown(nowMs);
                return;
            }

            if (isPanningCanvas) {
                isPanningCanvas = false;
                panLastPt = null;
                primaryPipeline.getPinchDetector().recordCooldown(nowMs);
                telemetry.recordTouchSuccess("canvas:pan", elapsed, "Panned Desktop 2 canvas");
                return;
            }

            if (draggingSliderId != null) {
                String sid = draggingSliderId;
                draggingSliderId = null;
                spawnRipple(cursor.x(), cursor.y(), ACCENT_GREEN, nowMs);
                primaryPipeline.getPinchDetector().recordCooldown(nowMs);
                telemetry.recordTouchSuccess(sid, elapsed, "Adjusted " + sid);
                return;
            }

            if (target != null) {
                HitRegion region = findRegion(regions, target);
                if (region != null && expandedContains(region.rect(), cursor.x(), cursor.y(), 14.0)) {
                    executeAction(target, nowMs);
                    spawnRipple(cursor.x(), cursor.y(), ACCENT_GREEN, nowMs);
                    depressedFlashId = target;
                    depressedFlashUntilMs = nowMs + 150;
                    primaryPipeline.getPinchDetector().recordCooldown(nowMs);
                    telemetry.recordTouchSuccess(target, elapsed, "Air-pinch " + target);
                } else {
                    telemetry.recordAborted(target, "Released outside " + target);
                }
            }
        }
    }

    private void processDepthTap(
            HandPipeline.ProcessedHand primary,
            String activeTarget,
            List<HitRegion> regions,
            Rectangle2D.Double feedRect,
            double maxScroll,
            long nowMs
    ) {
        Point3D cursor = primary.hand().indexTip();
        DepthTapState depth = primary.depthTap();

        if (activeDesktop == 0 && !depth.isTouching() && feedRect.contains(cursor.x(), cursor.y())) {
            checkVerticalFlick(primary.hand(), nowMs);
        }

        if (depthDraggingSliderId != null) {
            if (depth.isTouching()) {
                updateDragFromPoint(depthDraggingSliderId, cursor.x(), cursor.y(), regions, feedRect, maxScroll);
                gestureBadge = "Scrolling";
                return;
            }
            String sid = depthDraggingSliderId;
            depthDraggingSliderId = null;
            pressedId = null;
            primaryPipeline.getDepthTapDetector().recordCooldown(nowMs);
            telemetry.recordTouchSuccess(sid, nowMs - pressStartMs, "Depth-tap slider " + sid);
            return;
        }

        if (depth.justTouched() && !depth.inCooldown()) {
            if (activeTarget == null || "feed:scroll".equals(activeTarget) || "canvas:view".equals(activeTarget)) {
                if (activeTarget == null) {
                    spawnRipple(cursor.x(), cursor.y(), ACCENT_AMBER, nowMs);
                    primaryPipeline.getDepthTapDetector().recordCooldown(nowMs);
                    telemetry.recordAccidental("canvas", "Depth-tap outside controls");
                }
                return;
            }
            pressedId = activeTarget;
            pressStartMs = nowMs;

            if ("scrollbar:feed".equals(activeTarget)
                    || "sys:brightness".equals(activeTarget)
                    || "sys:volume".equals(activeTarget)) {
                depthDraggingSliderId = activeTarget;
                spawnRipple(cursor.x(), cursor.y(), ACCENT_CYAN, nowMs);
                return;
            }

            executeAction(activeTarget, nowMs);
            spawnRipple(cursor.x(), cursor.y(), ACCENT_GREEN, nowMs);
            depressedFlashId = activeTarget;
            depressedFlashUntilMs = nowMs + 190;
            primaryPipeline.getDepthTapDetector().recordCooldown(nowMs);
            telemetry.recordTouchSuccess(activeTarget, nowMs - hoverEnterMs, "Depth-tap " + activeTarget);
        }

        if (depth.justReleased()) {
            pressedId = null;
        }

        if (!swipeDetector.isInCooldown(nowMs)) {
            gestureBadge = depth.isTouching() ? "Pinching" : "Hovering";
        }
    }

    private void checkVerticalFlick(SmoothedHand hand, long nowMs) {
        if ((nowMs - lastFlickMs) < 260 || activeTabId.isEmpty()) {
            return;
        }
        double twoFingerGap = hand.indexTip().distance2D(hand.middleTip()) / Math.max(hand.handSizePx(), 16.0);
        double vy = hand.indexVelocityY();
        double vx = hand.indexVelocityX();
        if (twoFingerGap < 0.58 && Math.abs(vy) > 740.0 && Math.abs(vy) > Math.abs(vx) * 1.6) {
            lastFlickMs = nowMs;
            scrollVelocities.put(activeTabId, clamp(-vy * 1.25, -2400.0, 2400.0));
            gestureBadge = "Scrolling";
            telemetry.recordScrollEvent(activeTabId, "Inertial flick scroll");
        }
    }

    private void updateDragFromPoint(
            String id,
            double x,
            double y,
            List<HitRegion> regions,
            Rectangle2D.Double feedRect,
            double maxScroll
    ) {
        if ("scrollbar:feed".equals(id) && !activeTabId.isEmpty() && maxScroll > 0) {
            double ratio = clamp((y - (feedRect.y + 16.0)) / Math.max(feedRect.height - 32.0, 20.0), 0.0, 1.0);
            scrollOffsets.put(activeTabId, ratio * maxScroll);
            scrollVelocities.put(activeTabId, 0.0);
            return;
        }
        HitRegion reg = findRegion(regions, id);
        if (reg == null) {
            return;
        }
        double startX = reg.rect().x + 18.0;
        double endX = reg.rect().x + reg.rect().width - 18.0;
        double norm = clamp((x - startX) / Math.max(endX - startX, 20.0), 0.0, 1.0);
        if ("sys:brightness".equals(id)) {
            brightness = clamp(0.25 + norm * 0.75, 0.25, 1.0);
        } else if ("sys:volume".equals(id)) {
            volume = norm;
        }
    }

    private void executeAction(String target, long nowMs) {
        if ("top:mode".equals(target)) {
            toggleTouchMode();
            return;
        }
        if ("top:calibrate".equals(target)) {
            calibrateTouchPlane();
            return;
        }
        if ("top:export".equals(target)) {
            exportTelemetry();
            return;
        }
        if ("dock:prev".equals(target)) {
            switchDesktop(activeDesktop - 1, "dock-arrow");
            return;
        }
        if ("dock:next".equals(target)) {
            switchDesktop(activeDesktop + 1, "dock-arrow");
            return;
        }
        if (target.startsWith("dock:desktop:")) {
            int idx = Integer.parseInt(target.substring("dock:desktop:".length()));
            switchDesktop(idx, "dock-pill");
            return;
        }
        if (target.startsWith("tab-close:")) {
            String id = target.substring("tab-close:".length());
            for (OsTab t : tabs) {
                if (t.getId().equals(id) && !t.isClosing()) {
                    t.startClosing();
                    telemetry.recordTabClose(t.getId(), t.getTitle());
                    showToast("CLOSED " + t.getTitle().toUpperCase(), ACCENT_AMBER, nowMs);
                    break;
                }
            }
            return;
        }
        if ("tab:add".equals(target)) {
            if (!closedTabs.isEmpty()) {
                OsTab restored = closedTabs.pop();
                restored.resetClosing();
                tabs.add(restored);
                activeTabId = restored.getId();
                showToast("RESTORED " + restored.getTitle().toUpperCase(), ACCENT_GREEN, nowMs);
            } else if (tabs.size() < 5) {
                String id = "scratch-" + scratchCounter++;
                OsTab tab = new OsTab(id, "Scratchpad " + (scratchCounter - 1), OsTab.Kind.SCRATCH);
                tabs.add(tab);
                scrollOffsets.put(id, 0.0);
                scrollVelocities.put(id, 0.0);
                activeTabId = id;
                showToast("NEW TAB OPENED", ACCENT_GREEN, nowMs);
            }
            return;
        }
        if (target.startsWith("tab:")) {
            activeTabId = target.substring("tab:".length());
            return;
        }
        if ("canvas:zoom-mode".equals(target)) {
            zoomMode = !zoomMode;
            zoomActive = false;
            showToast(zoomMode ? "ZOOM MODE ON" : "PAN MODE ON", ACCENT_CYAN, nowMs);
            return;
        }
        if ("canvas:zoom-in".equals(target)) {
            zoomScale = clamp(zoomScale + 0.25, 0.5, 3.0);
            telemetry.recordZoomAction(zoomScale, "button-in");
            return;
        }
        if ("canvas:zoom-out".equals(target)) {
            zoomScale = clamp(zoomScale - 0.25, 0.5, 3.0);
            telemetry.recordZoomAction(zoomScale, "button-out");
            return;
        }
        if ("canvas:reset".equals(target)) {
            zoomScale = 1.0;
            panX = 0.0;
            panY = 0.0;
            telemetry.recordZoomAction(1.0, "reset");
            showToast("CANVAS RESET 100%", ACCENT_GREEN, nowMs);
            return;
        }
        if ("sys:wifi".equals(target)) {
            wifiOn = !wifiOn;
        } else if ("sys:bluetooth".equals(target)) {
            bluetoothOn = !bluetoothOn;
        } else if ("sys:mute".equals(target)) {
            muteOn = !muteOn;
        }
    }

    private void stepClosingTabs(double dt) {
        boolean any = false;
        for (OsTab t : tabs) {
            if (t.isClosing()) {
                t.stepClosing(dt);
                any = true;
            }
        }
        if (!any) {
            return;
        }
        Iterator<OsTab> it = tabs.iterator();
        while (it.hasNext()) {
            OsTab t = it.next();
            if (t.isClosing() && t.getClosingProgress() <= 0.0) {
                it.remove();
                closedTabs.push(t);
                if (activeTabId.equals(t.getId())) {
                    activeTabId = "";
                }
            }
        }
        if (activeTabId.isEmpty() && !tabs.isEmpty()) {
            activeTabId = tabs.get(0).getId();
        }
    }

    private void stepScrollPhysics(double maxScroll, double dt) {
        if (activeTabId.isEmpty() || isPinchScrolling) {
            return;
        }
        double offset = scrollOffsets.getOrDefault(activeTabId, 0.0);
        double vel = scrollVelocities.getOrDefault(activeTabId, 0.0);

        offset += vel * dt;
        vel *= Math.pow(0.045, dt);
        if (Math.abs(vel) < 8.0) {
            vel = 0.0;
        }
        if (offset < 0.0) {
            offset += (0.0 - offset) * Math.min(1.0, dt * 14.0);
            if (Math.abs(offset) < 0.5) {
                offset = 0.0;
            }
        } else if (offset > maxScroll) {
            offset += (maxScroll - offset) * Math.min(1.0, dt * 14.0);
            if (Math.abs(offset - maxScroll) < 0.5) {
                offset = maxScroll;
            }
        }
        scrollOffsets.put(activeTabId, offset);
        scrollVelocities.put(activeTabId, vel);
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_SPEED);
        g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        int w = getWidth();
        int h = getHeight();
        long nowMs = System.currentTimeMillis();

        if (displayMode == DisplayMode.SPATIAL_VR && targetMode == TargetMode.VIRTUAL_OS) {
            paintSpatialVrScene(g2, w, h, nowMs);
            g2.dispose();
            return;
        }

        if (displayMode == DisplayMode.PALM_AR && targetMode == TargetMode.VIRTUAL_OS) {
            paintPalmArScene(g2, w, h, nowMs);
            g2.dispose();
            return;
        }

        // Ambient cyber background
        g2.setPaint(new GradientPaint(0, 0, BG_TOP, 0, h, BG_BOTTOM));
        g2.fillRect(0, 0, w, h);

        // Subtle spatial backdrop grid
        g2.setColor(new Color(56, 189, 248, 12));
        for (int gx = 0; gx < w; gx += 48) {
            g2.drawLine(gx, 0, gx, h);
        }
        for (int gy = 0; gy < h; gy += 48) {
            g2.drawLine(0, gy, w, gy);
        }

        // Draw subtle hand skeleton behind workspace
        if (latestPrimary != null) {
            drawGhostHand(g2, latestPrimary.hand(), ACCENT_CYAN);
        }
        if (latestSecondary != null) {
            drawGhostHand(g2, latestSecondary.hand(), ACCENT_TEAL);
        }

        Rectangle2D.Double osRect = computeOsRect(w, h);
        Rectangle2D.Double dockRect = computeDockRect(osRect, w);
        Rectangle2D.Double feedRect = computeFeedRect(osRect);
        double maxScroll = getMaxScroll(feedRect);

        drawTopBar(g2, w, nowMs);
        drawOsWorkspace(g2, osRect, feedRect, maxScroll, nowMs);
        drawBottomDock(g2, dockRect, nowMs);

        if (latestPrimary != null && latestSecondary != null && activeDesktop == 1 && zoomActive) {
            drawZoomBridge(g2, latestPrimary.hand().indexTip(), latestSecondary.hand().indexTip());
        }

        drawRipples(g2, nowMs);
        if (latestPrimary != null) {
            drawReticle(g2, latestPrimary, true);
        }
        if (latestSecondary != null) {
            drawReticle(g2, latestSecondary, false);
        }

        g2.dispose();
    }

    private void paintPalmArScene(Graphics2D g2, int w, int h, long nowMs) {
        // 1. Live mirrored webcam feed backdrop (or cyber grid if camera frame hasn't arrived)
        if (latestThumbnail != null) {
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            double scale = Math.max((double) w / latestThumbnail.getWidth(), (double) h / latestThumbnail.getHeight());
            int dw = (int) Math.round(latestThumbnail.getWidth() * scale);
            int dh = (int) Math.round(latestThumbnail.getHeight() * scale);
            int dx = (w - dw) / 2;
            int dy = (h - dh) / 2;
            g2.drawImage(latestThumbnail, dx, dy, dw, dh, null);
            g2.setColor(new Color(6, 10, 18, 72));
            g2.fillRect(0, 0, w, h);
        } else {
            g2.setPaint(new GradientPaint(0, 0, BG_TOP, 0, h, BG_BOTTOM));
            g2.fillRect(0, 0, w, h);
            g2.setColor(new Color(56, 189, 248, 16));
            for (int gx = 0; gx < w; gx += 48) {
                g2.drawLine(gx, 0, gx, h);
            }
            for (int gy = 0; gy < h; gy += 48) {
                g2.drawLine(0, gy, w, gy);
            }
        }

        if (latestPrimary != null) {
            drawGhostHand(g2, latestPrimary.hand(), ACCENT_CYAN);
        }
        if (latestSecondary != null) {
            drawGhostHand(g2, latestSecondary.hand(), ACCENT_TEAL);
        }

        // 2. Render 3D Palm-Anchored Holographic Command Deck (never silently fall back to 2D screen space)
        if (latestArQuad != null) {
            ensureArOffscreenBuffer();
            palmCommandDeck.render(arOffscreenBuffer, latestDeckResult, latestDeckLocalUV, clutchPaused, nowMs);
            palmArProjector.drawGimbalAndTether(g2, latestArQuad);
            palmArProjector.drawWarpedPanel(g2, arOffscreenBuffer, latestArQuad, false);
        } else {
            drawPalmRadarPrompt(g2, w, h, nowMs);
        }

        // 3. Top status bar & Debug HUD Overlay
        drawTopBar(g2, w, nowMs);
        drawArDebugHud(g2, latestArQuad);

        // 4. Touchdown ripples & spatial pointer reticle
        drawRipples(g2, nowMs);
        if (latestSecondary != null) {
            drawReticle(g2, latestSecondary, true);
        } else if (latestPrimary != null && !arDualHandActive) {
            drawReticle(g2, latestPrimary, true);
        }
    }

    private void paintSpatialVrScene(Graphics2D g2, int w, int h, long nowMs) {
        // 1. Optional faint mirrored camera feed in corner-free full backdrop for subtle AR grounding
        g2.setPaint(new GradientPaint(0, 0, BG_TOP, 0, h, BG_BOTTOM));
        g2.fillRect(0, 0, w, h);
        if (latestThumbnail != null) {
            java.awt.Composite oldComp = g2.getComposite();
            g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.16f));
            double scale = Math.max((double) w / latestThumbnail.getWidth(), (double) h / latestThumbnail.getHeight());
            int dw = (int) Math.round(latestThumbnail.getWidth() * scale);
            int dh = (int) Math.round(latestThumbnail.getHeight() * scale);
            g2.drawImage(latestThumbnail, (w - dw) / 2, (h - dh) / 2, dw, dh, null);
            g2.setComposite(oldComp);
        }

        // 2. Render 3-layer Off-Axis Fish-Tank VR Renderable Media Scene + Fixed Corner Audio
        spatialRenderer.renderScene(
                g2,
                w,
                h,
                latestSpatialHit,
                hoveredId,
                spatialGrabCard != null ? spatialGrabCard.cardId : null,
                spatialAutoScrollActive,
                spatialPalmMenuOpen,
                bridgeFps,
                nowMs,
                audioController.getStatus(nowMs),
                notesStore
        );

        // 3. Draw glowing ghost hands & 3D spatial targeting laser ray
        if (latestPrimary != null) {
            drawGhostHand(g2, latestPrimary.hand(), ACCENT_CYAN);
            if (!spatialPalmMenuOpen) {
                drawSpatialLaserRay(g2, latestPrimary.hand(), latestSpatialHit);
            }
        }
        if (latestSecondary != null) {
            drawGhostHand(g2, latestSecondary.hand(), ACCENT_TEAL);
        }

        // 3b. When clenched fist triggered Palm AR inside Focused View, overlay 5-option deck on the palm
        if (spatialPalmMenuOpen && latestArQuad != null) {
            AppCardRegistry.AppCard fc = spatialRenderer.getFocusedCard();
            ensureArOffscreenBuffer();
            palmCommandDeck.renderFiveOption(
                    arOffscreenBuffer,
                    latestFiveOptionResult,
                    fc != null && fc.zoomExpanded,
                    spatialAutoScrollActive,
                    nowMs
            );
            palmArProjector.drawGimbalAndTether(g2, latestArQuad);
            palmArProjector.drawWarpedPanel(g2, arOffscreenBuffer, latestArQuad, false);
        }

        // 4. Top bar, ripples, reticles & 6-DoF Head Pose Telemetry pill
        drawTopBar(g2, w, nowMs);
        drawSpatialHeadTelemetryHud(g2, h);
        drawRipples(g2, nowMs);
        if (latestPrimary != null) {
            drawReticle(g2, latestPrimary, true);
        }
        if (latestSecondary != null) {
            drawReticle(g2, latestSecondary, false);
        }

        if (toastText != null && nowMs < toastUntilMs) {
            g2.setFont(new Font("Monospaced", Font.BOLD, 13));
            FontMetrics fm = g2.getFontMetrics();
            int tw = fm.stringWidth(toastText) + 32;
            int tx = (w - tw) / 2;
            int ty = 70;
            g2.setColor(new Color(8, 15, 28, 220));
            g2.fillRoundRect(tx, ty, tw, 30, 15, 15);
            g2.setColor(toastColor);
            g2.drawRoundRect(tx, ty, tw, 30, 15, 15);
            g2.drawString(toastText, tx + 16, ty + 20);
        }
    }

    private static final BasicStroke LASER_GLOW_STROKE =
            new BasicStroke(3.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
    private static final BasicStroke LASER_DASH_STROKE =
            new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1f, new float[]{7f, 5f}, 0f);
    private static final Font SPATIAL_HUD_BOLD = new Font("Monospaced", Font.BOLD, 11);
    private static final Font SPATIAL_HUD_PLAIN = new Font("Monospaced", Font.PLAIN, 11);

    private void drawSpatialLaserRay(
            Graphics2D g2,
            SmoothedHand hand,
            SpatialSceneRenderer.RayHit hit
    ) {
        if (hand.rawCanvasPoints().size() < 9) {
            return;
        }
        Point3D knuckle = hand.rawCanvasPoints().get(5);
        Point3D tip = hand.indexTip();
        double endX = hit != null ? hit.hitScreen().x : tip.x() + (tip.x() - knuckle.x()) * 2.2;
        double endY = hit != null ? hit.hitScreen().y : tip.y() + (tip.y() - knuckle.y()) * 2.2;

        Graphics2D rg = (Graphics2D) g2.create();
        rg.setStroke(LASER_GLOW_STROKE);
        rg.setColor(hit != null ? new Color(52, 211, 153, 60) : new Color(56, 189, 248, 50));
        rg.draw(new java.awt.geom.Line2D.Double(tip.x(), tip.y(), endX, endY));

        rg.setStroke(LASER_DASH_STROKE);
        rg.setColor(hit != null ? ACCENT_GREEN : ACCENT_CYAN);
        rg.draw(new java.awt.geom.Line2D.Double(tip.x(), tip.y(), endX, endY));

        if (hit != null) {
            rg.setColor(new Color(52, 211, 153, 95));
            rg.fill(new Ellipse2D.Double(endX - 9, endY - 9, 18, 18));
            rg.setColor(ACCENT_GREEN);
            rg.fill(new Ellipse2D.Double(endX - 4, endY - 4, 8, 8));
        }
        rg.dispose();
    }

    private void drawSpatialHeadTelemetryHud(Graphics2D g2, int h) {
        HeadPose eye = spatialRenderer.getSmoothedEye();
        int bw = 276;
        int bh = 88;
        int bx = 18;
        int by = Math.max(76, h - bh - 18);

        Graphics2D hg = (Graphics2D) g2.create();
        hg.setColor(new Color(8, 14, 26, 215));
        hg.fillRoundRect(bx, by, bw, bh, 12, 12);
        hg.setColor(new Color(56, 189, 248, 150));
        hg.drawRoundRect(bx, by, bw, bh, 12, 12);

        hg.setFont(SPATIAL_HUD_BOLD);
        hg.setColor(ACCENT_CYAN);
        hg.drawString("FISH-TANK VR • 6-DoF HEAD PARALLAX", bx + 12, by + 19);

        hg.setFont(SPATIAL_HUD_PLAIN);
        hg.setColor(TEXT_PRIMARY);
        hg.drawString(String.format("Eye (cm): X=%.1f  Y=%.1f  Z=%.1f",
                eye.x() * 100.0, eye.y() * 100.0, eye.z() * 100.0), bx + 12, by + 39);
        hg.setColor(TEXT_MUTED);
        hg.drawString(String.format("Pitch/Yaw: %.1f° / %.1f°   FPS: %.0f",
                eye.pitch(), eye.yaw(), bridgeFps), bx + 12, by + 56);
        hg.setColor(latestSpatialHit != null ? ACCENT_GREEN : ACCENT_TEAL);
        hg.drawString("Ray Target: " + (latestSpatialHit != null ? latestSpatialHit.targetId() : "Scanning Space"),
                bx + 12, by + 74);
        hg.dispose();
    }

    private void drawPalmRadarPrompt(Graphics2D g2, int w, int h, long nowMs) {
        int cx = w / 2;
        int cy = h / 2 + 12;
        double pulse = 0.5 + 0.5 * Math.sin(nowMs * 0.004);
        int radarR = (int) (74 + pulse * 14);

        Graphics2D rg = (Graphics2D) g2.create();
        rg.setColor(new Color(10, 18, 32, 185));
        rg.fillOval(cx - 88, cy - 88, 176, 176);

        rg.setColor(new Color(56, 189, 248, 90));
        rg.setStroke(new BasicStroke(1.5f));
        rg.drawOval(cx - 64, cy - 64, 128, 128);
        rg.setColor(new Color(34, 211, 238, (int) (130 + pulse * 90)));
        rg.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 0f, new float[]{8f, 6f}, 0f));
        rg.drawOval(cx - radarR, cy - radarR, radarR * 2, radarR * 2);

        // Stylized open-palm silhouette inside radar circle
        rg.setColor(new Color(56, 189, 248, 170));
        rg.setStroke(new BasicStroke(2.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        rg.fillRoundRect(cx - 18, cy - 4, 36, 36, 14, 14);
        int[] fx = {-15, -6, 3, 12};
        int[] fy = {-30, -38, -35, -26};
        for (int i = 0; i < 4; i++) {
            rg.fillRoundRect(cx + fx[i] - 3, cy + fy[i], 7, -fy[i] + 2, 6, 6);
        }
        rg.fillRoundRect(cx - 28, cy + 4, 14, 7, 6, 6);

        rg.setFont(new Font("Monospaced", Font.BOLD, 14));
        rg.setColor(ACCENT_CYAN);
        String msg = "PALM AR: HOLD OPEN PALM TOWARD CAMERA";
        FontMetrics fm = rg.getFontMetrics();
        rg.drawString(msg, cx - fm.stringWidth(msg) / 2, cy + 118);

        rg.setFont(new Font("Monospaced", Font.PLAIN, 11));
        rg.setColor(TEXT_MUTED);
        String sub = "Press 'A' to toggle SCREEN_SPACE / PALM_AR";
        FontMetrics fm2 = rg.getFontMetrics();
        rg.drawString(sub, cx - fm2.stringWidth(sub) / 2, cy + 138);
        rg.dispose();
    }

    private void drawArDebugHud(Graphics2D g2, PalmArProjector.ProjectedQuad quad) {
        Graphics2D dg = (Graphics2D) g2.create();
        int bx = 18;
        int by = 66;
        int bw = 420;
        int bh = 104;

        dg.setColor(new Color(8, 14, 26, 215));
        dg.fillRoundRect(bx, by, bw, bh, 12, 12);
        dg.setColor(quad != null ? new Color(52, 211, 153, 170) : new Color(245, 158, 11, 170));
        dg.setStroke(new BasicStroke(1.3f));
        dg.drawRoundRect(bx, by, bw, bh, 12, 12);

        dg.setFont(new Font("Monospaced", Font.BOLD, 11));
        dg.setColor(ACCENT_CYAN);
        dg.drawString("Mode: " + displayMode.name() + (arDualHandActive ? " (2-Hand)" : " (1-Hand)"), bx + 12, by + 20);

        dg.setColor(quad != null ? ACCENT_GREEN : ACCENT_AMBER);
        dg.drawString("Palm Found: " + (quad != null ? "YES" : "NO"), bx + 12, by + 38);

        dg.setColor(TEXT_PRIMARY);
        if (quad != null) {
            dg.drawString(String.format("Facing Dot: %.2f", quad.facingDot()), bx + 12, by + 56);
            Point2D.Double[] c = quad.corners();
            dg.setFont(new Font("Monospaced", Font.PLAIN, 10));
            dg.setColor(TEXT_MUTED);
            dg.drawString(String.format("Quad Projected: [%d,%d] [%d,%d] [%d,%d] [%d,%d]",
                    (int) c[0].x, (int) c[0].y,
                    (int) c[1].x, (int) c[1].y,
                    (int) c[2].x, (int) c[2].y,
                    (int) c[3].x, (int) c[3].y), bx + 12, by + 74);
            dg.setFont(new Font("Monospaced", Font.BOLD, 11));
            dg.setColor(ACCENT_TEAL);
            dg.drawString(String.format("Scale Factor: %.2fx", quad.expansion()), bx + 12, by + 92);
        } else {
            dg.drawString("Facing Dot: 0.00", bx + 12, by + 56);
            dg.setColor(TEXT_MUTED);
            dg.drawString("Quad Projected: [—]", bx + 12, by + 74);
            dg.drawString("Scale Factor: 1.00x", bx + 12, by + 92);
        }
        dg.dispose();
    }

    private void ensureArOffscreenBuffer() {
        if (arOffscreenBuffer == null
                || arOffscreenBuffer.getWidth() != PalmCommandDeck.DECK_SIZE
                || arOffscreenBuffer.getHeight() != PalmCommandDeck.DECK_SIZE) {
            arOffscreenBuffer = new BufferedImage(
                    PalmCommandDeck.DECK_SIZE,
                    PalmCommandDeck.DECK_SIZE,
                    BufferedImage.TYPE_INT_ARGB
            );
        }
    }

    private void drawTopBar(Graphics2D g2, int w, long nowMs) {
        g2.setColor(GLASS_DARK);
        g2.fillRoundRect(16, 12, w - 32, 46, 14, 14);
        g2.setColor(BORDER_SUBTLE);
        g2.drawRoundRect(16, 12, w - 32, 46, 14, 14);

        // Brand & connection dot
        g2.setColor(bridgeConnected ? ACCENT_GREEN : ACCENT_AMBER);
        g2.fillOval(30, 30, 10, 10);

        g2.setFont(new Font("Monospaced", Font.BOLD, 14));
        g2.setColor(TEXT_PRIMARY);
        g2.drawString("AIRHUD OS", 48, 39);

        g2.setFont(new Font("Monospaced", Font.PLAIN, 11));
        g2.setColor(TEXT_MUTED);
        String conn = bridgeConnected ? "Bridge: localhost:8765" : "Waiting for bridge (mouse active)";
        g2.drawString(conn + "  |  Touches: " + telemetry.getCompletedTouches()
                + "  Swipes: " + telemetry.getDesktopSwitches()
                + "  Scrolls: " + telemetry.getScrollEvents(), 144, 39);

        drawActionPill(g2, new Rectangle2D.Double(w - 376, 19, 116, 32), "top:mode",
                "Mode: " + touchMode.getLabel(), true, nowMs);
        drawActionPill(g2, new Rectangle2D.Double(w - 252, 19, 114, 32), "top:calibrate",
                "Calibrate Z (C)", false, nowMs);
        drawActionPill(g2, new Rectangle2D.Double(w - 130, 19, 102, 32), "top:export",
                "Export (E)", false, nowMs);
    }

    private void drawOsWorkspace(
            Graphics2D g2,
            Rectangle2D.Double osRect,
            Rectangle2D.Double feedRect,
            double maxScroll,
            long nowMs
    ) {
        int bgAlpha = (int) clamp(232 - (brightness - 0.25) * 65, 165, 238);
        g2.setColor(new Color(9, 15, 28, bgAlpha));
        g2.fill(new RoundRectangle2D.Double(osRect.x, osRect.y, osRect.width, osRect.height, 22, 22));
        g2.setColor(new Color(56, 189, 248, 72));
        g2.draw(new RoundRectangle2D.Double(osRect.x, osRect.y, osRect.width, osRect.height, 22, 22));

        Shape oldClip = g2.getClip();
        g2.setClip(new RoundRectangle2D.Double(osRect.x, osRect.y, osRect.width, osRect.height, 22, 22));

        for (int i = 0; i < 3; i++) {
            double rel = i - desktopSlideOffset;
            if (Math.abs(rel) > 1.08) {
                continue;
            }
            double dx = rel * (osRect.width + 24);
            Graphics2D dg = (Graphics2D) g2.create();
            dg.translate(dx, 0);
            if (i == 0) {
                drawDesktop1(dg, osRect, feedRect, maxScroll, nowMs);
            } else if (i == 1) {
                drawDesktop2(dg, osRect, nowMs);
            } else {
                drawDesktop3(dg, osRect, nowMs);
            }
            dg.dispose();
        }
        g2.setClip(oldClip);

        // Toast or REAL_DESKTOP safety warning overlay above OS frame
        if (toastText != null && nowMs < toastUntilMs) {
            g2.setFont(new Font("Monospaced", Font.BOLD, 12));
            g2.setColor(toastColor);
            FontMetrics fm = g2.getFontMetrics();
            int tw = fm.stringWidth(toastText);
            g2.drawString(toastText, (int) (osRect.getCenterX() - tw / 2.0), (int) (osRect.y - 8));
        } else if (targetMode == TargetMode.REAL_DESKTOP) {
            String warn = clutchPaused
                    ? "⚠ REAL_DESKTOP MODE — CLUTCH PAUSED (Press SPACE or P to Arm)"
                    : "● REAL_DESKTOP LIVE — Forwarding OS Input (" + systemInjector.getBackendName() + ")";
            Color wc = clutchPaused ? ACCENT_AMBER : ACCENT_RED;
            g2.setFont(new Font("Monospaced", Font.BOLD, 11));
            FontMetrics fm = g2.getFontMetrics();
            int tw = fm.stringWidth(warn);
            int bx = (int) (osRect.getCenterX() - (tw + 24) / 2.0);
            int by = (int) (osRect.y - 26);
            g2.setColor(new Color(9, 15, 28, 225));
            g2.fillRoundRect(bx, by, tw + 24, 22, 12, 12);
            g2.setColor(wc);
            g2.drawRoundRect(bx, by, tw + 24, 22, 12, 12);
            g2.drawString(warn, bx + 12, by + 15);
        }
    }

    private void drawDesktop1(
            Graphics2D g2,
            Rectangle2D.Double osRect,
            Rectangle2D.Double feedRect,
            double maxScroll,
            long nowMs
    ) {
        double tabBarX = osRect.x + 20;
        double tabBarY = osRect.y + 18;
        double addW = 36;
        double availW = osRect.width - 40 - addW - 10;
        double tabW = clamp(availW / Math.max(1, tabs.size()) - 8, 110, 210);

        for (int i = 0; i < tabs.size(); i++) {
            OsTab tab = tabs.get(i);
            double tx = tabBarX + i * (tabW + 8);
            Rectangle2D.Double tabRect = new Rectangle2D.Double(tx, tabBarY, tabW, 36);
            Rectangle2D.Double closeRect = new Rectangle2D.Double(tx + tabW - 26, tabBarY + 7, 20, 22);
            boolean active = tab.getId().equals(activeTabId);
            boolean hovered = ("tab:" + tab.getId()).equals(hoveredId) || ("tab-close:" + tab.getId()).equals(hoveredId);
            boolean closeHovered = ("tab-close:" + tab.getId()).equals(hoveredId);
            boolean pressed = isPressedVisual("tab:" + tab.getId(), nowMs);

            Graphics2D tg = (Graphics2D) g2.create();
            if (tab.isClosing()) {
                tg.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER,
                        (float) clamp(tab.getClosingProgress(), 0.0, 1.0)));
            }
            double yOff = pressed ? 3.0 : (hovered ? -1.0 : 0.0);
            tg.translate(0, yOff);

            tg.setColor(active ? new Color(56, 189, 248, 64)
                    : (hovered ? new Color(255, 255, 255, 26) : new Color(255, 255, 255, 12)));
            tg.fill(new RoundRectangle2D.Double(tabRect.x, tabRect.y, tabRect.width, tabRect.height, 10, 10));
            tg.setColor(active ? ACCENT_CYAN : (hovered ? new Color(125, 211, 252, 140) : BORDER_SUBTLE));
            tg.draw(new RoundRectangle2D.Double(tabRect.x, tabRect.y, tabRect.width, tabRect.height, 10, 10));

            tg.setFont(new Font("SansSerif", Font.BOLD, 12));
            tg.setColor(active ? TEXT_PRIMARY : TEXT_MUTED);
            tg.drawString(tab.getTitle(), (int) (tabRect.x + 12), (int) (tabRect.y + 22));

            tg.setColor(closeHovered ? new Color(248, 113, 113, 95) : new Color(255, 255, 255, 22));
            tg.fill(new RoundRectangle2D.Double(closeRect.x, closeRect.y, closeRect.width, closeRect.height, 6, 6));
            tg.setFont(new Font("Monospaced", Font.BOLD, 13));
            tg.setColor(closeHovered ? ACCENT_RED : TEXT_MUTED);
            tg.drawString("×", (int) (closeRect.x + 6), (int) (closeRect.y + 15));
            tg.dispose();
        }

        double addX = Math.min(tabBarX + tabs.size() * (tabW + 8), osRect.x + osRect.width - 20 - addW);
        drawActionPill(g2, new Rectangle2D.Double(addX, tabBarY, addW, 36), "tab:add", "+", false, nowMs);

        // Scrollable Feed
        g2.setColor(new Color(12, 20, 34, 195));
        g2.fill(new RoundRectangle2D.Double(feedRect.x, feedRect.y, feedRect.width, feedRect.height, 16, 16));
        g2.setColor(isPinchScrolling ? ACCENT_CYAN : BORDER_SUBTLE);
        g2.draw(new RoundRectangle2D.Double(feedRect.x, feedRect.y, feedRect.width, feedRect.height, 16, 16));

        Shape feedClip = g2.getClip();
        g2.setClip(new RoundRectangle2D.Double(feedRect.x, feedRect.y, feedRect.width, feedRect.height, 16, 16));

        OsTab activeTab = findTab(activeTabId);
        double scrollY = activeTab != null ? scrollOffsets.getOrDefault(activeTab.getId(), 0.0) : 0.0;

        if (activeTab == null) {
            g2.setFont(new Font("SansSerif", Font.BOLD, 14));
            g2.setColor(TEXT_MUTED);
            g2.drawString("All tabs closed — click or pinch '+' to restore", (int) (feedRect.x + 36), (int) feedRect.getCenterY());
        } else if (activeTab.getKind() == OsTab.Kind.TERMINAL) {
            for (int i = 0; i < TERMINAL_LOGS.length; i++) {
                double cy = feedRect.y + 14 + i * 74 - scrollY;
                if (cy + 64 < feedRect.y || cy > feedRect.y + feedRect.height) {
                    continue;
                }
                double cw = feedRect.width - 36;
                g2.setColor(CARD_BG);
                g2.fill(new RoundRectangle2D.Double(feedRect.x + 14, cy, cw, 62, 12, 12));
                g2.setColor(BORDER_SUBTLE);
                g2.draw(new RoundRectangle2D.Double(feedRect.x + 14, cy, cw, 62, 12, 12));

                String tag = TERMINAL_LOGS[i][0];
                g2.setColor("OK".equals(tag) ? ACCENT_GREEN : ACCENT_CYAN);
                g2.setFont(new Font("Monospaced", Font.BOLD, 11));
                g2.drawString("[" + tag + "]", (int) (feedRect.x + 26), (int) (cy + 25));

                g2.setFont(new Font("SansSerif", Font.BOLD, 13));
                g2.setColor(TEXT_PRIMARY);
                g2.drawString(TERMINAL_LOGS[i][1], (int) (feedRect.x + 86), (int) (cy + 25));

                g2.setFont(new Font("Monospaced", Font.PLAIN, 11));
                g2.setColor(TEXT_MUTED);
                g2.drawString(TERMINAL_LOGS[i][2], (int) (feedRect.x + 86), (int) (cy + 46));
            }
        } else if (activeTab.getKind() == OsTab.Kind.NOTES) {
            for (int i = 0; i < RESEARCH_NOTES.length; i++) {
                double cy = feedRect.y + 14 + i * 102 - scrollY;
                if (cy + 90 < feedRect.y || cy > feedRect.y + feedRect.height) {
                    continue;
                }
                double cw = feedRect.width - 36;
                g2.setColor(CARD_BG);
                g2.fill(new RoundRectangle2D.Double(feedRect.x + 14, cy, cw, 88, 14, 14));
                g2.setColor(new Color(56, 189, 248, 55));
                g2.draw(new RoundRectangle2D.Double(feedRect.x + 14, cy, cw, 88, 14, 14));

                g2.setFont(new Font("SansSerif", Font.BOLD, 13));
                g2.setColor(ACCENT_CYAN);
                g2.drawString(RESEARCH_NOTES[i][0], (int) (feedRect.x + 28), (int) (cy + 28));

                g2.setFont(new Font("SansSerif", Font.PLAIN, 12));
                g2.setColor(TEXT_PRIMARY);
                g2.drawString(RESEARCH_NOTES[i][1], (int) (feedRect.x + 28), (int) (cy + 54));
            }
        } else if (activeTab.getKind() == OsTab.Kind.GALLERY) {
            double colW = (feedRect.width - 50) / 2.0;
            for (int i = 0; i < GALLERY_CARDS.length; i++) {
                int col = i % 2;
                int row = i / 2;
                double cx = feedRect.x + 14 + col * (colW + 12);
                double cy = feedRect.y + 14 + row * 158 - scrollY;
                if (cy + 145 < feedRect.y || cy > feedRect.y + feedRect.height) {
                    continue;
                }
                g2.setPaint(new GradientPaint((float) cx, (float) cy, new Color(14, 116, 144),
                        (float) (cx + colW), (float) (cy + 142), new Color(30, 27, 75)));
                g2.fill(new RoundRectangle2D.Double(cx, cy, colW, 142, 14, 14));
                g2.setColor(new Color(255, 255, 255, 48));
                g2.drawOval((int) (cx + colW * 0.65), (int) (cy + 22), 44, 44);
                g2.setColor(new Color(7, 11, 20, 190));
                g2.fillRoundRect((int) (cx + 10), (int) (cy + 92), (int) (colW - 20), 40, 10, 10);
                g2.setFont(new Font("SansSerif", Font.BOLD, 12));
                g2.setColor(TEXT_PRIMARY);
                g2.drawString(GALLERY_CARDS[i][0], (int) (cx + 18), (int) (cy + 110));
                g2.setFont(new Font("Monospaced", Font.PLAIN, 10));
                g2.setColor(TEXT_MUTED);
                g2.drawString(GALLERY_CARDS[i][1], (int) (cx + 18), (int) (cy + 125));
            }
        } else {
            for (int i = 0; i < 6; i++) {
                double cy = feedRect.y + 14 + i * 94 - scrollY;
                g2.setColor(CARD_BG);
                g2.fill(new RoundRectangle2D.Double(feedRect.x + 14, cy, feedRect.width - 36, 80, 12, 12));
                g2.setFont(new Font("SansSerif", Font.BOLD, 13));
                g2.setColor(TEXT_PRIMARY);
                g2.drawString(activeTab.getTitle() + " • Card " + (i + 1), (int) (feedRect.x + 28), (int) (cy + 32));
                g2.setFont(new Font("SansSerif", Font.PLAIN, 12));
                g2.setColor(TEXT_MUTED);
                g2.drawString("Pinch-drag vertically or flick with open palm to scroll.", (int) (feedRect.x + 28), (int) (cy + 56));
            }
        }

        // Custom scrollbar
        if (maxScroll > 0 && activeTab != null) {
            double trackX = feedRect.x + feedRect.width - 12;
            double trackY = feedRect.y + 10;
            double trackH = feedRect.height - 20;
            g2.setColor(new Color(255, 255, 255, 25));
            g2.fillRoundRect((int) trackX, (int) trackY, 6, (int) trackH, 6, 6);

            double thumbH = Math.max(36.0, trackH * (feedRect.height / (feedRect.height + maxScroll)));
            double norm = clamp(scrollY / maxScroll, 0.0, 1.0);
            double thumbY = trackY + norm * (trackH - thumbH);
            g2.setColor(isPinchScrolling ? ACCENT_GREEN : ACCENT_CYAN);
            g2.fillRoundRect((int) trackX, (int) thumbY, 6, (int) thumbH, 6, 6);
        }

        g2.setClip(feedClip);
    }

    private void drawDesktop2(Graphics2D g2, Rectangle2D.Double osRect, long nowMs) {
        double barY = osRect.y + 18;
        double barX = osRect.x + 20;
        double rightEdge = osRect.x + osRect.width - 20;

        drawActionPill(g2, new Rectangle2D.Double(barX, barY, 134, 36), "canvas:zoom-mode",
                zoomMode ? "Zoom Mode: ON" : "Pan Mode: ON", zoomMode, nowMs);
        drawActionPill(g2, new Rectangle2D.Double(rightEdge - 226, barY, 38, 36), "canvas:zoom-out", "−", false, nowMs);

        g2.setColor(CARD_BG);
        g2.fillRoundRect((int) (rightEdge - 182), (int) barY, 58, 36, 10, 10);
        g2.setColor(ACCENT_CYAN);
        g2.drawRoundRect((int) (rightEdge - 182), (int) barY, 58, 36, 10, 10);
        g2.setFont(new Font("Monospaced", Font.BOLD, 12));
        g2.setColor(TEXT_PRIMARY);
        g2.drawString(String.format("%.0f%%", zoomScale * 100.0), (int) (rightEdge - 168), (int) (barY + 23));

        drawActionPill(g2, new Rectangle2D.Double(rightEdge - 118, barY, 38, 36), "canvas:zoom-in", "+", false, nowMs);
        drawActionPill(g2, new Rectangle2D.Double(rightEdge - 72, barY, 72, 36), "canvas:reset", "Reset", false, nowMs);

        Rectangle2D.Double view = computeCanvasViewRect(osRect);
        g2.setColor(new Color(8, 17, 30));
        g2.fill(new RoundRectangle2D.Double(view.x, view.y, view.width, view.height, 16, 16));
        g2.setColor(zoomActive || isPanningCanvas ? ACCENT_GREEN : BORDER_SUBTLE);
        g2.draw(new RoundRectangle2D.Double(view.x, view.y, view.width, view.height, 16, 16));

        Shape oldClip = g2.getClip();
        g2.setClip(new RoundRectangle2D.Double(view.x, view.y, view.width, view.height, 16, 16));

        Graphics2D vg = (Graphics2D) g2.create();
        vg.translate(view.getCenterX() + panX, view.getCenterY() + panY);
        vg.scale(zoomScale, zoomScale);

        vg.setStroke(new BasicStroke((float) (1.0 / zoomScale)));
        vg.setColor(new Color(56, 189, 248, 28));
        for (int gx = -500; gx <= 500; gx += 40) {
            vg.drawLine(gx, -400, gx, 400);
        }
        for (int gy = -400; gy <= 400; gy += 40) {
            vg.drawLine(-500, gy, 500, gy);
        }

        for (int rad : new int[]{70, 130, 200, 275}) {
            vg.setColor(rad == 130 ? new Color(34, 211, 238, 82) : new Color(148, 163, 184, 42));
            vg.drawOval(-rad, -rad, rad * 2, rad * 2);
        }

        int[][] nodes = {{0, 0}, {-165, -75}, {155, -62}, {-115, 105}, {170, 92}};
        String[] labels = {"CORE HUB", "LAB ALPHA", "SENSOR BAY", "ATRIUM WEST", "DOCK EAST"};
        vg.setStroke(new BasicStroke((float) (2.0 / zoomScale)));
        vg.setColor(new Color(56, 189, 248, 110));
        for (int i = 1; i < nodes.length; i++) {
            vg.drawLine(0, 0, nodes[i][0], nodes[i][1]);
        }
        for (int i = 0; i < nodes.length; i++) {
            int nx = nodes[i][0];
            int ny = nodes[i][1];
            int r = i == 0 ? 15 : 11;
            vg.setColor(new Color(10, 18, 32));
            vg.fillOval(nx - r, ny - r, r * 2, r * 2);
            vg.setColor(i == 0 ? ACCENT_GREEN : ACCENT_CYAN);
            vg.drawOval(nx - r, ny - r, r * 2, r * 2);
            vg.setFont(new Font("Monospaced", Font.BOLD, 10));
            vg.setColor(TEXT_PRIMARY);
            vg.drawString(labels[i], nx - 30, ny - r - 6);
        }
        vg.dispose();

        g2.setFont(new Font("SansSerif", Font.PLAIN, 11));
        g2.setColor(TEXT_MUTED);
        g2.drawString("Pinch-drag to pan • Show 2 hands for Dual-Hand Pinch-to-Zoom • Toggle Zoom Mode for 1 hand",
                (int) (view.x + 14), (int) (view.y + view.height - 12));
        g2.setClip(oldClip);
    }

    private void drawDesktop3(Graphics2D g2, Rectangle2D.Double osRect, long nowMs) {
        double padX = osRect.x + 24;
        double innerW = osRect.width - 48;

        // Clock & Status Card
        g2.setColor(CARD_BG);
        g2.fillRoundRect((int) padX, (int) (osRect.y + 22), (int) innerW, 116, 16, 16);
        g2.setColor(new Color(56, 189, 248, 65));
        g2.drawRoundRect((int) padX, (int) (osRect.y + 22), (int) innerW, 116, 16, 16);

        String timeStr = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
        String dateStr = LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, MMM d, yyyy"));

        g2.setFont(new Font("Monospaced", Font.BOLD, 34));
        g2.setColor(TEXT_PRIMARY);
        g2.drawString(timeStr, (int) (padX + 22), (int) (osRect.y + 74));

        g2.setFont(new Font("SansSerif", Font.PLAIN, 13));
        g2.setColor(TEXT_MUTED);
        g2.drawString(dateStr, (int) (padX + 22), (int) (osRect.y + 102));

        g2.setFont(new Font("Monospaced", Font.BOLD, 12));
        g2.setColor(ACCENT_GREEN);
        g2.drawString("TOM SEBASTIAN • 2117250020487", (int) (padX + innerW - 255), (int) (osRect.y + 64));
        g2.setFont(new Font("Monospaced", Font.PLAIN, 11));
        g2.setColor(TEXT_MUTED);
        g2.drawString("Touch Mode: " + touchMode.getLabel(), (int) (padX + innerW - 255), (int) (osRect.y + 88));

        double sliderStartY = osRect.y + 156;
        drawOsSlider(g2, new Rectangle2D.Double(padX, sliderStartY, innerW, 52), "sys:brightness",
                "Display Brightness", (brightness - 0.25) / 0.75,
                String.format("%.0f%%", brightness * 100.0), ACCENT_AMBER, nowMs);

        drawOsSlider(g2, new Rectangle2D.Double(padX, sliderStartY + 64, innerW, 52), "sys:volume",
                muteOn ? "Master Volume (Muted)" : "Master Volume", muteOn ? 0.0 : volume,
                muteOn ? "MUTED" : String.format("%.0f%%", volume * 100.0), ACCENT_CYAN, nowMs);

        double pillY = sliderStartY + 132;
        double gap = 14;
        double pillW = (innerW - gap * 2) / 3.0;
        drawTogglePill(g2, new Rectangle2D.Double(padX, pillY, pillW, 72), "sys:wifi", "Wi-Fi", wifiOn, ACCENT_CYAN, nowMs);
        drawTogglePill(g2, new Rectangle2D.Double(padX + pillW + gap, pillY, pillW, 72), "sys:bluetooth", "Bluetooth", bluetoothOn, ACCENT_TEAL, nowMs);
        drawTogglePill(g2, new Rectangle2D.Double(padX + (pillW + gap) * 2, pillY, pillW, 72), "sys:mute", "Mute", muteOn, ACCENT_RED, nowMs);
    }

    private void drawOsSlider(
            Graphics2D g2,
            Rectangle2D.Double r,
            String id,
            String label,
            double normVal,
            String valueText,
            Color accent,
            long nowMs
    ) {
        boolean hovered = id.equals(hoveredId);
        boolean pressed = id.equals(draggingSliderId) || id.equals(depthDraggingSliderId) || isPressedVisual(id, nowMs);

        g2.setColor(pressed ? new Color(56, 189, 248, 42) : (hovered ? new Color(24, 38, 60, 225) : CARD_BG));
        g2.fill(new RoundRectangle2D.Double(r.x, r.y, r.width, r.height, 14, 14));
        g2.setColor(pressed ? ACCENT_GREEN : (hovered ? ACCENT_CYAN : BORDER_SUBTLE));
        g2.draw(new RoundRectangle2D.Double(r.x, r.y, r.width, r.height, 14, 14));

        g2.setFont(new Font("SansSerif", Font.BOLD, 12));
        g2.setColor(TEXT_PRIMARY);
        g2.drawString(label, (int) (r.x + 16), (int) (r.y + 20));
        g2.setFont(new Font("Monospaced", Font.BOLD, 12));
        g2.drawString(valueText, (int) (r.x + r.width - 56), (int) (r.y + 20));

        int trackX = (int) (r.x + 18);
        int trackW = (int) (r.width - 36);
        int trackY = (int) (r.y + 36);
        g2.setColor(new Color(255, 255, 255, 36));
        g2.fillRoundRect(trackX, trackY - 3, trackW, 6, 6, 6);

        int fillW = (int) (trackW * clamp(normVal, 0.0, 1.0));
        g2.setColor(pressed ? ACCENT_GREEN : accent);
        g2.fillRoundRect(trackX, trackY - 3, fillW, 6, 6, 6);

        g2.setColor(TEXT_PRIMARY);
        g2.fillOval(trackX + fillW - 7, trackY - 7, 14, 14);
    }

    private void drawTogglePill(
            Graphics2D g2,
            Rectangle2D.Double r,
            String id,
            String label,
            boolean active,
            Color color,
            long nowMs
    ) {
        boolean hovered = id.equals(hoveredId);
        boolean pressed = isPressedVisual(id, nowMs);
        double yOff = pressed ? 3.0 : (hovered ? -1.5 : 0.0);

        Graphics2D pg = (Graphics2D) g2.create();
        pg.translate(0, yOff);
        pg.setColor(pressed ? new Color(10, 20, 34, 245)
                : (active ? new Color(color.getRed(), color.getGreen(), color.getBlue(), 48) : CARD_BG));
        pg.fill(new RoundRectangle2D.Double(r.x, r.y, r.width, r.height, 14, 14));
        pg.setColor(pressed ? ACCENT_GREEN : (active ? color : (hovered ? ACCENT_CYAN : BORDER_SUBTLE)));
        pg.draw(new RoundRectangle2D.Double(r.x, r.y, r.width, r.height, 14, 14));

        pg.setColor(active ? color : new Color(148, 163, 184, 90));
        pg.fillOval((int) (r.getCenterX() - 7), (int) (r.y + 18), 14, 14);

        pg.setFont(new Font("SansSerif", Font.BOLD, 12));
        pg.setColor(active ? TEXT_PRIMARY : TEXT_MUTED);
        FontMetrics fm = pg.getFontMetrics();
        String text = label + (active ? " ON" : " OFF");
        pg.drawString(text, (int) (r.getCenterX() - fm.stringWidth(text) / 2.0), (int) (r.y + 54));
        pg.dispose();
    }

    private void drawBottomDock(Graphics2D g2, Rectangle2D.Double dockRect, long nowMs) {
        g2.setColor(GLASS_DARK);
        g2.fill(new RoundRectangle2D.Double(dockRect.x, dockRect.y, dockRect.width, dockRect.height, 18, 18));
        g2.setColor(new Color(56, 189, 248, 70));
        g2.draw(new RoundRectangle2D.Double(dockRect.x, dockRect.y, dockRect.width, dockRect.height, 18, 18));

        double pad = 8;
        double arrowW = 36;
        drawActionPill(g2, new Rectangle2D.Double(dockRect.x + pad, dockRect.y + 9, arrowW, dockRect.height - 18),
                "dock:prev", "‹", false, nowMs);

        double startX = dockRect.x + pad + arrowW + 8;
        double pillW = 132;
        String[] labels = {"1 Browse & Feed", "2 Canvas & Zoom", "3 Controls"};
        for (int i = 0; i < 3; i++) {
            drawActionPill(g2, new Rectangle2D.Double(startX + i * (pillW + 8), dockRect.y + 9, pillW, dockRect.height - 18),
                    "dock:desktop:" + i, labels[i], activeDesktop == i, nowMs);
        }

        drawActionPill(g2, new Rectangle2D.Double(startX + 3 * (pillW + 8), dockRect.y + 9, arrowW, dockRect.height - 18),
                "dock:next", "›", false, nowMs);

        // Active gesture status badge
        double badgeX = startX + 3 * (pillW + 8) + arrowW + 14;
        if (dockRect.x + dockRect.width - badgeX > 85) {
            g2.setFont(new Font("Monospaced", Font.BOLD, 11));
            g2.setColor(TEXT_MUTED);
            g2.drawString("GESTURE:", (int) badgeX, (int) (dockRect.y + 23));
            g2.setColor("Scrolling".equals(gestureBadge) || gestureBadge.startsWith("Zooming")
                    ? ACCENT_GREEN : ACCENT_CYAN);
            g2.drawString(gestureBadge.toUpperCase(), (int) badgeX, (int) (dockRect.y + 40));
        }
    }

    private void drawActionPill(
            Graphics2D g2,
            Rectangle2D.Double r,
            String id,
            String text,
            boolean active,
            long nowMs
    ) {
        boolean hovered = id.equals(hoveredId);
        boolean pressed = isPressedVisual(id, nowMs);
        double yOff = pressed ? 3.0 : (hovered ? -1.0 : 0.0);

        Graphics2D bg = (Graphics2D) g2.create();
        bg.translate(0, yOff);
        bg.setColor(pressed ? new Color(52, 211, 153, 85)
                : (active ? new Color(56, 189, 248, 65)
                : (hovered ? new Color(255, 255, 255, 32) : new Color(255, 255, 255, 16))));
        bg.fill(new RoundRectangle2D.Double(r.x, r.y, r.width, r.height, 10, 10));
        bg.setColor(pressed ? ACCENT_GREEN : (active ? ACCENT_CYAN : (hovered ? ACCENT_TEAL : BORDER_SUBTLE)));
        bg.draw(new RoundRectangle2D.Double(r.x, r.y, r.width, r.height, 10, 10));

        bg.setFont(new Font("SansSerif", Font.BOLD, 12));
        bg.setColor(TEXT_PRIMARY);
        FontMetrics fm = bg.getFontMetrics();
        int tx = (int) (r.getCenterX() - fm.stringWidth(text) / 2.0);
        int ty = (int) (r.getCenterY() + fm.getAscent() / 2.0 - 2);
        bg.drawString(text, tx, ty);
        bg.dispose();
    }

    private void drawGhostHand(Graphics2D g2, SmoothedHand hand, Color color) {
        List<Point3D> pts = hand.rawCanvasPoints();
        if (pts.size() < 21) {
            return;
        }
        Graphics2D hg = (Graphics2D) g2.create();
        hg.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), 52));
        hg.setStroke(new BasicStroke(1.6f));
        for (int[] conn : HAND_CONNECTIONS) {
            Point3D a = pts.get(conn[0]);
            Point3D b = pts.get(conn[1]);
            hg.drawLine((int) a.x(), (int) a.y(), (int) b.x(), (int) b.y());
        }
        hg.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), 110));
        hg.fillOval((int) hand.thumbTip().x() - 4, (int) hand.thumbTip().y() - 4, 8, 8);
        hg.dispose();
    }

    private void drawZoomBridge(Graphics2D g2, Point3D p1, Point3D p2) {
        Graphics2D zg = (Graphics2D) g2.create();
        Stroke dashed = new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 0, new float[]{6, 4}, 0);
        zg.setStroke(dashed);
        zg.setColor(ACCENT_GREEN);
        zg.drawLine((int) p1.x(), (int) p1.y(), (int) p2.x(), (int) p2.y());
        zg.dispose();
    }

    private void drawReticle(Graphics2D g2, HandPipeline.ProcessedHand ph, boolean isPrimary) {
        Point3D cursor = ph.hand().indexTip();
        boolean hovering = isPrimary && hoveredId != null;

        Graphics2D rg = (Graphics2D) g2.create();
        if (touchMode == TouchMode.AIR_PINCH) {
            PinchState pinch = ph.pinch();
            boolean active = pinch.isPinching();
            double radius = active ? 9.0 : (hovering ? 14.0 : 12.0);
            double closeness = clamp(1.0 - (pinch.pinchRatio() - 0.40) / 0.50, 0.0, 1.0);
            double outerR = 23.0 - closeness * 11.0;

            rg.setColor(active ? ACCENT_GREEN : (hovering ? ACCENT_CYAN : new Color(148, 163, 184, 110)));
            rg.setStroke(new BasicStroke(1.5f));
            rg.draw(new Ellipse2D.Double(cursor.x() - outerR, cursor.y() - outerR, outerR * 2, outerR * 2));

            rg.setStroke(new BasicStroke(2.2f));
            rg.setColor(active ? ACCENT_GREEN : (hovering ? ACCENT_CYAN : TEXT_PRIMARY));
            rg.draw(new Ellipse2D.Double(cursor.x() - radius, cursor.y() - radius, radius * 2, radius * 2));
            rg.fill(new Ellipse2D.Double(cursor.x() - 3, cursor.y() - 3, 6, 6));

            if (isPrimary) {
                rg.setFont(new Font("Monospaced", Font.BOLD, 10));
                rg.drawString(String.format("%s %.2f", pinch.phase().name(), pinch.pinchRatio()),
                        (int) cursor.x() + 18, (int) cursor.y() + 4);
            }
        } else {
            DepthTapState depth = ph.depthTap();
            double prox = clamp(depth.proximity(), 0.0, 1.0);
            boolean touching = depth.isTouching();

            rg.setColor(touching ? ACCENT_GREEN : ACCENT_CYAN);
            rg.setStroke(new BasicStroke(2.5f));
            if (prox > 0.05) {
                rg.draw(new Arc2D.Double(cursor.x() - 15, cursor.y() - 15, 30, 30, 90, -360 * prox, Arc2D.OPEN));
            }
            rg.fill(new Ellipse2D.Double(cursor.x() - 4, cursor.y() - 4, 8, 8));
            if (isPrimary) {
                rg.setFont(new Font("Monospaced", Font.BOLD, 10));
                rg.drawString(String.format("%s %.0f%%", depth.phase().name(), prox * 100.0),
                        (int) cursor.x() + 18, (int) cursor.y() + 4);
            }
        }
        rg.dispose();
    }

    private void drawRipples(Graphics2D g2, long nowMs) {
        Iterator<Ripple> it = ripples.iterator();
        while (it.hasNext()) {
            Ripple r = it.next();
            long elapsed = nowMs - r.startMs();
            if (elapsed >= r.durationMs()) {
                it.remove();
                continue;
            }
            double t = (double) elapsed / r.durationMs();
            double rad = 10.0 + t * 42.0;
            int alpha = (int) clamp((1.0 - t) * 195.0, 0, 255);
            g2.setColor(new Color(r.color().getRed(), r.color().getGreen(), r.color().getBlue(), alpha));
            g2.setStroke(new BasicStroke((float) (2.6 * (1.0 - t * 0.5))));
            g2.draw(new Ellipse2D.Double(r.x() - rad, r.y() - rad, rad * 2, rad * 2));
        }
    }

    private List<HitRegion> collectRegions(
            int w,
            Rectangle2D.Double osRect,
            Rectangle2D.Double dockRect,
            Rectangle2D.Double feedRect,
            double maxScroll
    ) {
        return collectRegions(w, osRect, dockRect, feedRect, maxScroll, true);
    }

    private List<HitRegion> collectRegions(
            int w,
            Rectangle2D.Double osRect,
            Rectangle2D.Double dockRect,
            Rectangle2D.Double feedRect,
            double maxScroll,
            boolean includeTopBar
    ) {
        List<HitRegion> regions = new ArrayList<>();
        if (includeTopBar) {
            regions.add(new HitRegion("top:mode", new Rectangle2D.Double(w - 376, 19, 116, 32)));
            regions.add(new HitRegion("top:calibrate", new Rectangle2D.Double(w - 252, 19, 114, 32)));
            regions.add(new HitRegion("top:export", new Rectangle2D.Double(w - 130, 19, 102, 32)));
        }

        double pad = 8;
        double arrowW = 36;
        regions.add(new HitRegion("dock:prev", new Rectangle2D.Double(dockRect.x + pad, dockRect.y + 9, arrowW, dockRect.height - 18)));
        double startX = dockRect.x + pad + arrowW + 8;
        double pillW = 132;
        for (int i = 0; i < 3; i++) {
            regions.add(new HitRegion("dock:desktop:" + i,
                    new Rectangle2D.Double(startX + i * (pillW + 8), dockRect.y + 9, pillW, dockRect.height - 18)));
        }
        regions.add(new HitRegion("dock:next",
                new Rectangle2D.Double(startX + 3 * (pillW + 8), dockRect.y + 9, arrowW, dockRect.height - 18)));

        if (activeDesktop == 0) {
            double tabBarX = osRect.x + 20;
            double tabBarY = osRect.y + 18;
            double addW = 36;
            double availW = osRect.width - 40 - addW - 10;
            double tabW = clamp(availW / Math.max(1, tabs.size()) - 8, 110, 210);
            for (int i = 0; i < tabs.size(); i++) {
                OsTab tab = tabs.get(i);
                if (tab.isClosing()) {
                    continue;
                }
                double tx = tabBarX + i * (tabW + 8);
                regions.add(new HitRegion("tab-close:" + tab.getId(),
                        new Rectangle2D.Double(tx + tabW - 26, tabBarY + 7, 20, 22)));
                regions.add(new HitRegion("tab:" + tab.getId(),
                        new Rectangle2D.Double(tx, tabBarY, tabW, 36)));
            }
            double addX = Math.min(tabBarX + tabs.size() * (tabW + 8), osRect.x + osRect.width - 20 - addW);
            regions.add(new HitRegion("tab:add", new Rectangle2D.Double(addX, tabBarY, addW, 36)));
            if (maxScroll > 0) {
                regions.add(new HitRegion("scrollbar:feed",
                        new Rectangle2D.Double(feedRect.x + feedRect.width - 18, feedRect.y + 4, 18, feedRect.height - 8)));
            }
            regions.add(new HitRegion("feed:scroll", feedRect));
        } else if (activeDesktop == 1) {
            double barY = osRect.y + 18;
            double barX = osRect.x + 20;
            double rightEdge = osRect.x + osRect.width - 20;
            regions.add(new HitRegion("canvas:zoom-mode", new Rectangle2D.Double(barX, barY, 134, 36)));
            regions.add(new HitRegion("canvas:reset", new Rectangle2D.Double(rightEdge - 72, barY, 72, 36)));
            regions.add(new HitRegion("canvas:zoom-in", new Rectangle2D.Double(rightEdge - 118, barY, 38, 36)));
            regions.add(new HitRegion("canvas:zoom-out", new Rectangle2D.Double(rightEdge - 226, barY, 38, 36)));
            regions.add(new HitRegion("canvas:view", computeCanvasViewRect(osRect)));
        } else {
            double padX = osRect.x + 24;
            double innerW = osRect.width - 48;
            double sliderStartY = osRect.y + 156;
            regions.add(new HitRegion("sys:brightness", new Rectangle2D.Double(padX, sliderStartY, innerW, 52)));
            regions.add(new HitRegion("sys:volume", new Rectangle2D.Double(padX, sliderStartY + 64, innerW, 52)));
            double pillY = sliderStartY + 132;
            double gap = 14;
            double pw = (innerW - gap * 2) / 3.0;
            regions.add(new HitRegion("sys:wifi", new Rectangle2D.Double(padX, pillY, pw, 72)));
            regions.add(new HitRegion("sys:bluetooth", new Rectangle2D.Double(padX + pw + gap, pillY, pw, 72)));
            regions.add(new HitRegion("sys:mute", new Rectangle2D.Double(padX + (pw + gap) * 2, pillY, pw, 72)));
        }

        return regions;
    }

    private String resolveHitTarget(double x, double y, List<HitRegion> regions) {
        for (HitRegion r : regions) {
            double pad = r.id().equals(hoveredId) ? 4.0 : 0.0;
            if (expandedContains(r.rect(), x, y, pad)) {
                return r.id();
            }
        }
        return null;
    }

    private static HitRegion findRegion(List<HitRegion> regions, String id) {
        for (HitRegion r : regions) {
            if (r.id().equals(id)) {
                return r;
            }
        }
        return null;
    }

    private static boolean expandedContains(Rectangle2D.Double r, double x, double y, double pad) {
        return x >= r.x - pad && x <= r.x + r.width + pad && y >= r.y - pad && y <= r.y + r.height + pad;
    }

    private Rectangle2D.Double computeOsRect(int w, int h) {
        double pw = clamp(w * 0.84, 620, 1020);
        double ph = clamp(h * 0.68, 400, 560);
        double px = (w - pw) / 2.0;
        double py = clamp(72, 68, Math.max(72, h - ph - 84));
        return new Rectangle2D.Double(px, py, pw, ph);
    }

    private Rectangle2D.Double computeDockRect(Rectangle2D.Double osRect, int w) {
        double dw = clamp(osRect.width * 0.88, 560, Math.min(820, w - 32));
        return new Rectangle2D.Double((w - dw) / 2.0, osRect.y + osRect.height + 14, dw, 54);
    }

    private Rectangle2D.Double computeFeedRect(Rectangle2D.Double osRect) {
        return new Rectangle2D.Double(osRect.x + 20, osRect.y + 68, osRect.width - 40, osRect.height - 86);
    }

    private Rectangle2D.Double computeCanvasViewRect(Rectangle2D.Double osRect) {
        return new Rectangle2D.Double(osRect.x + 20, osRect.y + 68, osRect.width - 40, osRect.height - 86);
    }

    private double getMaxScroll(Rectangle2D.Double feedRect) {
        OsTab t = findTab(activeTabId);
        double contentH = 600;
        if (t != null) {
            contentH = switch (t.getKind()) {
                case TERMINAL -> TERMINAL_LOGS.length * 74.0 + 28;
                case NOTES -> RESEARCH_NOTES.length * 102.0 + 28;
                case GALLERY -> Math.ceil(GALLERY_CARDS.length / 2.0) * 158.0 + 34;
                case SCRATCH -> 600.0;
            };
        }
        return Math.max(0.0, contentH - feedRect.height);
    }

    private OsTab findTab(String id) {
        for (OsTab t : tabs) {
            if (t.getId().equals(id)) {
                return t;
            }
        }
        return null;
    }

    private boolean isPressedVisual(String id, long nowMs) {
        return id.equals(pressedId) || (id.equals(depressedFlashId) && nowMs < depressedFlashUntilMs);
    }

    private void showToast(String text, Color color, long nowMs) {
        this.toastText = text;
        this.toastColor = color;
        this.toastUntilMs = nowMs + 1400;
    }

    private void spawnRipple(double x, double y, Color color, long nowMs) {
        ripples.add(new Ripple(x, y, nowMs, 400, color));
        if (ripples.size() > 10) {
            ripples.remove(0);
        }
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }
}
