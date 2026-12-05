/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.bridge;

import com.airhud.model.AppWindowInfo;
import com.airhud.model.HandPacket;
import com.airhud.model.HeadPose;
import com.airhud.model.PalmFrame;
import com.airhud.model.Point3D;
import com.airhud.util.SimpleJson;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;

/**
 * Connects to the local Python MediaPipe bridge over TCP localhost and streams
 * 2D screen landmarks, 3D world landmarks, 3D palm coordinate frames, mirrored
 * camera frames, and live packet rate/heartbeat.
 */
public final class LandmarkBridgeClient {
    static {
        ImageIO.setUseCache(false);
    }

    public record BridgeSnapshot(
            boolean connected,
            List<HandPacket> hands,
            HeadPose headPose,
            BufferedImage thumbnail,
            int workspaceCount,
            int activeWorkspace,
            BufferedImage desktopThumb,
            List<AppWindowInfo> appWindows,
            String activeAppId,
            String dictationPartial,
            String dictationFinal,
            long dictationFinalSeq,
            String dictationStatus,
            long receivedAtMs,
            double fps
    ) {
        public BridgeSnapshot(boolean connected, List<HandPacket> hands, long receivedAtMs) {
            this(connected, hands, null, null, 4, 0, null, List.of(), null,
                    "", "", 0L, "Mic Idle", receivedAtMs, 0.0);
        }
    }

    private final String host;
    private final int port;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicReference<BridgeSnapshot> latestSnapshot =
            new AtomicReference<>(new BridgeSnapshot(
                    false, List.of(), null, null, 4, 0, null, List.of(), null,
                    "", "", 0L, "Offline", 0L, 0.0));
    private final Object controlWriteLock = new Object();
    private volatile OutputStream activeOutput = null;
    private volatile boolean desiredDictationActive = false;
    private BufferedImage cachedThumb = null;
    private BufferedImage cachedDesktopThumb = null;
    private HeadPose cachedHeadPose = null;
    private int cachedWorkspaceCount = 4;
    private int cachedActiveWorkspace = 0;
    private List<AppWindowInfo> cachedAppWindows = List.of();
    private String cachedActiveAppId = null;
    private String cachedDictationPartial = "";
    private String cachedDictationFinal = "";
    private long cachedDictationFinalSeq = 0L;
    private String cachedDictationStatus = "Mic Idle";
    private long fpsWindowStartMs = 0L;
    private int fpsFrameCount = 0;
    private double measuredFps = 0.0;
    private Thread worker;

    public LandmarkBridgeClient(String host, int port) {
        this.host = host;
        this.port = port;
    }

    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        worker = new Thread(this::runLoop, "airhud-landmark-bridge");
        worker.setDaemon(true);
        worker.start();
    }

    public void stop() {
        running.set(false);
        if (worker != null) {
            worker.interrupt();
        }
    }

    public BridgeSnapshot getLatestSnapshot() {
        return latestSnapshot.get();
    }

    public void setDictationListening(boolean active) {
        desiredDictationActive = active;
        writeDictationCommand(activeOutput, active);
    }

    public boolean isDictationRequested() {
        return desiredDictationActive;
    }

    private void writeDictationCommand(OutputStream out, boolean active) {
        if (out == null) {
            return;
        }
        byte[] payload = String.format("{\"cmd\":\"dictation\",\"active\":%s}\n", active)
                .getBytes(StandardCharsets.UTF_8);
        synchronized (controlWriteLock) {
            try {
                out.write(payload);
                out.flush();
            } catch (IOException ignored) {
                // Socket may be reconnecting
            }
        }
    }

    private void runLoop() {
        while (running.get()) {
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(host, port), 1500);
                socket.setTcpNoDelay(true);
                socket.setSoTimeout(3000);
                OutputStream out = socket.getOutputStream();
                activeOutput = out;
                if (desiredDictationActive) {
                    writeDictationCommand(out, true);
                }
                fpsWindowStartMs = System.currentTimeMillis();
                fpsFrameCount = 0;
                measuredFps = 0.0;
                latestSnapshot.set(buildSnapshot(true, List.of(), fpsWindowStartMs, 0.0));

                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while (running.get() && (line = reader.readLine()) != null) {
                        if (line.isBlank()) {
                            continue;
                        }
                        BridgeSnapshot parsed = parsePacket(line);
                        latestSnapshot.set(parsed);
                    }
                }
            } catch (IOException | RuntimeException ex) {
                activeOutput = null;
                cachedThumb = null;
                cachedDesktopThumb = null;
                cachedHeadPose = null;
                cachedWorkspaceCount = 4;
                cachedActiveWorkspace = 0;
                cachedAppWindows = List.of();
                cachedActiveAppId = null;
                cachedDictationPartial = "";
                cachedDictationFinal = "";
                cachedDictationFinalSeq = 0L;
                cachedDictationStatus = "Offline";
                measuredFps = 0.0;
                latestSnapshot.set(new BridgeSnapshot(
                        false, List.of(), null, null,
                        cachedWorkspaceCount, cachedActiveWorkspace, null,
                        List.of(), null, "", "", 0L, "Offline",
                        System.currentTimeMillis(), 0.0));
                try {
                    Thread.sleep(900);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private BridgeSnapshot parsePacket(String jsonLine) {
        long now = System.currentTimeMillis();
        fpsFrameCount++;
        long elapsed = now - fpsWindowStartMs;
        if (elapsed >= 1000L) {
            measuredFps = (fpsFrameCount * 1000.0) / elapsed;
            fpsWindowStartMs = now;
            fpsFrameCount = 0;
        }

        Object parsed = SimpleJson.parse(jsonLine);
        if (!(parsed instanceof Map<?, ?> rootRaw)) {
            return buildSnapshot(true, List.of(), now, measuredFps);
        }
        Map<String, Object> root = (Map<String, Object>) rootRaw;

        if (root.get("thumb") instanceof String thumbB64 && !thumbB64.isEmpty()) {
            BufferedImage decoded = decodeThumbnail(thumbB64);
            if (decoded != null) {
                cachedThumb = decoded;
            }
        }
        if (root.get("desktopThumb") instanceof String deskB64 && !deskB64.isEmpty()) {
            BufferedImage decodedDesk = decodeThumbnail(deskB64);
            if (decodedDesk != null) {
                cachedDesktopThumb = decodedDesk;
            }
        }
        if (root.get("workspaceCount") instanceof Number wc) {
            cachedWorkspaceCount = Math.max(2, Math.min(8, wc.intValue()));
        }
        if (root.get("activeWorkspace") instanceof Number aw) {
            cachedActiveWorkspace = Math.max(0, Math.min(cachedWorkspaceCount - 1, aw.intValue()));
        }
        if (root.get("appWindows") instanceof List<?> rawApps && !rawApps.isEmpty()) {
            cachedAppWindows = extractAppWindows(rawApps);
        }
        if (root.get("activeAppId") instanceof String activeApp && !activeApp.isBlank()) {
            cachedActiveAppId = activeApp;
        }
        if (root.get("dictationPartial") instanceof String dp) {
            cachedDictationPartial = dp;
        }
        if (root.get("dictationStatus") instanceof String ds && !ds.isBlank()) {
            cachedDictationStatus = ds;
        }
        if (root.get("dictationFinal") instanceof String df && !df.isBlank()) {
            cachedDictationFinal = df;
        }
        if (root.get("dictationFinalSeq") instanceof Number seq) {
            cachedDictationFinalSeq = seq.longValue();
        }
        if (root.get("headPose") instanceof Map<?, ?> headRaw) {
            cachedHeadPose = extractHeadPose((Map<String, Object>) headRaw);
        }

        List<HandPacket> result = new ArrayList<>();
        Object handsObj = root.get("hands");
        if (handsObj instanceof List<?> handList && !handList.isEmpty()) {
            for (Object item : handList) {
                if (item instanceof Map<?, ?> handMapRaw) {
                    HandPacket pkt = extractHand((Map<String, Object>) handMapRaw);
                    if (pkt != null) {
                        result.add(pkt);
                    }
                }
            }
            return buildSnapshot(true, result, now, measuredFps);
        }

        HandPacket single = extractHand(root);
        if (single != null) {
            result.add(single);
        }
        return buildSnapshot(true, result, now, measuredFps);
    }

    private BridgeSnapshot buildSnapshot(boolean connected, List<HandPacket> hands, long now, double fps) {
        return new BridgeSnapshot(
                connected, hands, cachedHeadPose, cachedThumb,
                cachedWorkspaceCount, cachedActiveWorkspace, cachedDesktopThumb,
                cachedAppWindows, cachedActiveAppId,
                cachedDictationPartial, cachedDictationFinal, cachedDictationFinalSeq, cachedDictationStatus,
                now, fps);
    }

    @SuppressWarnings("unchecked")
    private static List<AppWindowInfo> extractAppWindows(List<?> list) {
        List<AppWindowInfo> out = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item instanceof Map<?, ?> raw) {
                Map<String, Object> m = (Map<String, Object>) raw;
                String appId = m.get("appId") instanceof String s ? s : "";
                if (appId.isBlank()) {
                    continue;
                }
                String displayName = m.get("displayName") instanceof String s ? s : appId;
                String title = m.get("windowTitle") instanceof String s ? s : displayName;
                String glyph = m.get("iconGlyph") instanceof String s ? s : "APP";
                String accent = m.get("accentHex") instanceof String s ? s : "#38BDF8";
                String launchCmd = m.get("launchCmd") instanceof String s ? s : appId;
                boolean running = m.get("running") instanceof Boolean b && b;
                boolean active = m.get("active") instanceof Boolean b && b;
                out.add(new AppWindowInfo(appId, displayName, title, glyph, accent, launchCmd, running, active));
            }
        }
        return List.copyOf(out);
    }

    private static HeadPose extractHeadPose(Map<String, Object> map) {
        return new HeadPose(
                toDouble(map.get("x")),
                toDouble(map.get("y")),
                Math.max(0.25, toDouble(map.get("z"))),
                toDouble(map.get("pitch")),
                toDouble(map.get("yaw"))
        );
    }

    private static BufferedImage decodeThumbnail(String b64) {
        try {
            byte[] bytes = Base64.getDecoder().decode(b64);
            return ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (IOException | IllegalArgumentException ex) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static HandPacket extractHand(Map<String, Object> map) {
        List<Point3D> pts = extractPointList(map.get("landmarks"));
        if (pts.size() < 21) {
            return null;
        }
        List<Point3D> worldPts = extractPointList(map.get("worldLandmarks"));
        String handedness = map.get("handedness") instanceof String s ? s : "Right";
        PalmFrame palmFrame = extractPalmFrame(map.get("palmFrame"));
        boolean isFist = map.get("isFist") instanceof Boolean b && b;
        int fingerCount = map.get("extendedFingerCount") instanceof Number n
                ? Math.max(0, Math.min(5, n.intValue()))
                : 0;
        return new HandPacket(pts, worldPts, handedness, palmFrame, isFist, fingerCount);
    }

    @SuppressWarnings("unchecked")
    private static List<Point3D> extractPointList(Object obj) {
        if (!(obj instanceof List<?> list)) {
            return List.of();
        }
        List<Point3D> pts = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item instanceof Map<?, ?> raw) {
                pts.add(extractPoint((Map<String, Object>) raw));
            }
        }
        return pts;
    }

    @SuppressWarnings("unchecked")
    private static PalmFrame extractPalmFrame(Object obj) {
        if (!(obj instanceof Map<?, ?> raw)) {
            return null;
        }
        Map<String, Object> map = (Map<String, Object>) raw;
        if (!(map.get("origin") instanceof Map<?, ?>)
                || !(map.get("normal") instanceof Map<?, ?>)
                || !(map.get("up") instanceof Map<?, ?>)
                || !(map.get("right") instanceof Map<?, ?>)) {
            return null;
        }
        Point3D origin = extractPoint((Map<String, Object>) map.get("origin"));
        Point3D normal = extractPoint((Map<String, Object>) map.get("normal"));
        Point3D up = extractPoint((Map<String, Object>) map.get("up"));
        Point3D right = extractPoint((Map<String, Object>) map.get("right"));
        double scale = toDouble(map.get("palmScaleMeters"));
        return new PalmFrame(origin, normal, up, right, scale > 0.0 ? scale : 0.09);
    }

    private static Point3D extractPoint(Map<String, Object> pt) {
        return new Point3D(
                toDouble(pt.get("x")),
                toDouble(pt.get("y")),
                toDouble(pt.get("z"))
        );
    }

    private static double toDouble(Object v) {
        return v instanceof Number n ? n.doubleValue() : 0.0;
    }
}
