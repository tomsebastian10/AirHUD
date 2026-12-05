/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.ar;

import com.airhud.ar.AppCardRegistry.AppCard;
import com.airhud.ar.AppCardRegistry.CardKind;
import com.airhud.audio.SpatialAudioController.TrackStatus;
import com.airhud.model.HeadPose;
import com.airhud.model.Point3D;
import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.GeneralPath;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Fish-Tank VR off-axis perspective renderer displaying AR-renderable local items
 * (PDF documents rendered via PDFBox, paginated text docs, images, Voice Notes, and
 * live Camera/Bridge feed) plus a fixed corner Music widget across Spiral, 3D Stack,
 * and Focus-Expand layouts.
 */
public final class SpatialSceneRenderer {
    private static final double SCREEN_HALF_W = 0.28;
    private static final double SCREEN_HALF_H = 0.165;
    private static final double CYLINDER_RADIUS = 0.72;
    private static final double DEEP_Z = -0.32;
    private static final double BG_UNSELECTED_Z = -0.45;
    private static final double FOREGROUND_Z = 0.145;

    private static final Color CYAN = new Color(56, 189, 248);
    private static final Color TEAL = new Color(34, 211, 238);
    private static final Color GREEN = new Color(52, 211, 153);
    private static final Color AMBER = new Color(245, 158, 11);
    private static final Color CORAL_RED = new Color(248, 113, 113);
    private static final Color TEXT_LIGHT = new Color(238, 246, 255);
    private static final Color TEXT_MUTED = new Color(147, 167, 194);

    private static final Font FONT_MONO_10_BOLD = new Font("Monospaced", Font.BOLD, 10);
    private static final Font FONT_MONO_9_BOLD = new Font("Monospaced", Font.BOLD, 9);
    private static final Font FONT_MONO_10_PLAIN = new Font("Monospaced", Font.PLAIN, 10);
    private static final Font FONT_SANS_12_BOLD = new Font("SansSerif", Font.BOLD, 12);
    private static final Font FONT_SANS_10_BOLD = new Font("SansSerif", Font.BOLD, 10);
    private static final BasicStroke STROKE_THIN = new BasicStroke(1.2f);
    private static final BasicStroke STROKE_MED = new BasicStroke(1.5f);
    private static final BasicStroke STROKE_BEVEL = new BasicStroke(2.0f);
    private static final BasicStroke STROKE_HOVER = new BasicStroke(2.4f);
    private static final BasicStroke STROKE_FOCUS = new BasicStroke(2.8f);

    public enum LayoutMode {
        SPIRAL("Media Spiral"),
        STACK("3D Media Stack"),
        FOCUSED("Focused Media");

        private final String label;

        LayoutMode(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    public static final class ForegroundWidget {
        public final String id;
        public final String label;
        public final double x;
        public final double y;
        public final double z;
        public final double w;
        public final double h;

        public ForegroundWidget(String id, String label, double x, double y, double z, double w, double h) {
            this.id = id;
            this.label = label;
            this.x = x;
            this.y = y;
            this.z = z;
            this.w = w;
            this.h = h;
        }
    }

    public record RayHit(
            String targetId,
            boolean isForegroundWidget,
            AppCard card,
            Point2D.Double hitScreen,
            double u,
            double v
    ) {
    }

    private final AppCardRegistry cardRegistry = new AppCardRegistry();
    private final List<ForegroundWidget> overviewWidgets = new ArrayList<>();
    private final List<ForegroundWidget> focusedWidgets = new ArrayList<>();
    private final List<ForegroundWidget> focusedNotesWidgets = new ArrayList<>();
    private final List<Point3D> starfield = new ArrayList<>();
    private final List<AppCard> sortedCardsBuffer = new ArrayList<>();

    private static final int STRIPS = 4;
    private final Point2D.Double[] topPts = new Point2D.Double[STRIPS + 1];
    private final Point2D.Double[] botPts = new Point2D.Double[STRIPS + 1];
    private final Point2D.Double[] shadowTop = new Point2D.Double[STRIPS + 1];
    private final Point2D.Double[] shadowBot = new Point2D.Double[STRIPS + 1];

    private HeadPose smoothedEye = HeadPose.DEFAULT;
    private LayoutMode layoutMode = LayoutMode.SPIRAL;
    private String focusedItemId = AppCardRegistry.EMPTY_CARD_ID;

    private double spiralAngle = 0.0;
    private double spiralAngleTarget = 0.0;
    private boolean sceneAnimating = false;

    public SpatialSceneRenderer() {
        rebuildWidgets();
        for (int i = 0; i < 65; i++) {
            double sx = Math.sin(i * 12.9898) * 0.44;
            double sy = Math.cos(i * 78.233) * 0.26;
            double sz = -0.05 - ((i * 37 % 100) / 100.0) * 0.38;
            starfield.add(new Point3D(sx, sy, sz));
        }
        snapCardsToTargets();
    }

    private void rebuildWidgets() {
        overviewWidgets.clear();
        overviewWidgets.add(new ForegroundWidget("fg:rotleft", "◀ ROTATE", -0.172, -0.120, FOREGROUND_Z, 0.076, 0.034));
        overviewWidgets.add(new ForegroundWidget("fg:stack", "STACK VIEW", -0.088, -0.120, FOREGROUND_Z, 0.084, 0.034));
        overviewWidgets.add(new ForegroundWidget("fg:clutch", "CLUTCH", 0.002, -0.120, FOREGROUND_Z, 0.088, 0.034));
        overviewWidgets.add(new ForegroundWidget("fg:rotright", "ROTATE ▶", 0.092, -0.120, FOREGROUND_Z, 0.076, 0.034));
        overviewWidgets.add(new ForegroundWidget("fg:reset", "RESET 3D", 0.176, -0.120, FOREGROUND_Z, 0.074, 0.034));

        focusedWidgets.clear();
        focusedWidgets.add(new ForegroundWidget("fg:overview", "⤢ OVERVIEW", -0.178, -0.122, FOREGROUND_Z, 0.084, 0.034));
        focusedWidgets.add(new ForegroundWidget("fg:prevpage", "◀ PREV", -0.090, -0.122, FOREGROUND_Z, 0.074, 0.034));
        focusedWidgets.add(new ForegroundWidget("fg:palmmenu", "✊ PALM MENU", 0.002, -0.122, FOREGROUND_Z, 0.094, 0.036));
        focusedWidgets.add(new ForegroundWidget("fg:clutch", "AUTO-SCROLL", 0.096, -0.122, FOREGROUND_Z, 0.084, 0.034));
        focusedWidgets.add(new ForegroundWidget("fg:nextpage", "NEXT ▶", 0.180, -0.122, FOREGROUND_Z, 0.074, 0.034));

        focusedNotesWidgets.clear();
        focusedNotesWidgets.add(new ForegroundWidget("fg:overview", "⤢ OVERVIEW", -0.178, -0.122, FOREGROUND_Z, 0.084, 0.034));
        focusedNotesWidgets.add(new ForegroundWidget("fg:dictate", "🎙 DICTATE", -0.088, -0.122, FOREGROUND_Z, 0.084, 0.034));
        focusedNotesWidgets.add(new ForegroundWidget("fg:palmmenu", "✊ PALM MENU", 0.004, -0.122, FOREGROUND_Z, 0.094, 0.036));
        focusedNotesWidgets.add(new ForegroundWidget("fg:newline", "↵ NEW LINE", 0.098, -0.122, FOREGROUND_Z, 0.082, 0.034));
        focusedNotesWidgets.add(new ForegroundWidget("fg:clearnote", "CLEAR", 0.180, -0.122, FOREGROUND_Z, 0.070, 0.034));
    }

    public AppCardRegistry getAppRegistry() {
        return cardRegistry;
    }

    public List<AppCard> getCards() {
        return cardRegistry.getCards();
    }

    public void syncDocuments(SpatialDocumentRenderer docs) {
        syncMediaScene(docs, null, null);
    }

    public void syncMediaScene(SpatialDocumentRenderer docs, VoiceNotesStore notes, BufferedImage cameraFeed) {
        cardRegistry.syncAll(docs, notes, cameraFeed);
        if (cardRegistry.findByAppId(focusedItemId) == null && !cardRegistry.getCards().isEmpty()) {
            focusedItemId = cardRegistry.getCards().get(0).appId;
        }
    }

    public void resetLayout() {
        layoutMode = LayoutMode.SPIRAL;
        int idx = indexOfItem(cardRegistry.getActiveAppId());
        int n = Math.max(cardRegistry.getCards().size(), 1);
        spiralAngleTarget = Math.max(0, idx) * (2.0 * Math.PI / n);
        for (AppCard c : cardRegistry.getCards()) {
            c.resetTransform();
        }
        updateLayoutTargets(System.currentTimeMillis());
    }

    public String getFocusedItemId() {
        return focusedItemId;
    }

    public AppCard getFocusedCard() {
        return cardRegistry.findByAppId(focusedItemId);
    }

    public LayoutMode getLayoutMode() {
        return layoutMode;
    }

    public void setLayoutMode(LayoutMode mode) {
        if (mode != null && mode != layoutMode) {
            layoutMode = mode;
            updateLayoutTargets(System.currentTimeMillis());
        }
    }

    public boolean isAnimating() {
        return sceneAnimating || layoutMode == LayoutMode.FOCUSED;
    }

    public void focusItem(String itemId) {
        AppCard target = cardRegistry.findByAppId(itemId);
        if (target == null && !cardRegistry.getCards().isEmpty()) {
            target = cardRegistry.getCards().get(0);
        }
        if (target == null) {
            return;
        }
        focusedItemId = target.appId;
        cardRegistry.setActiveAppId(focusedItemId);
        layoutMode = LayoutMode.FOCUSED;
        for (AppCard c : cardRegistry.getCards()) {
            c.resetTransform();
        }
        int idx = indexOfItem(focusedItemId);
        int n = Math.max(cardRegistry.getCards().size(), 1);
        spiralAngleTarget = Math.max(0, idx) * (2.0 * Math.PI / n);
        updateLayoutTargets(System.currentTimeMillis());
    }

    public void exitFocusedView(boolean toStack) {
        layoutMode = toStack ? LayoutMode.STACK : LayoutMode.SPIRAL;
        updateLayoutTargets(System.currentTimeMillis());
    }

    public void rotateSpiral(double deltaRadians) {
        spiralAngleTarget += deltaRadians;
    }

    public void stepSpiralSlot(int stepDir) {
        int n = Math.max(cardRegistry.getCards().size(), 1);
        double stepAngle = (2.0 * Math.PI) / n;
        spiralAngleTarget += stepDir * stepAngle;
    }

    public String getFrontItemId() {
        List<AppCard> list = cardRegistry.getCards();
        if (list.isEmpty()) {
            return AppCardRegistry.EMPTY_CARD_ID;
        }
        AppCard best = list.get(0);
        for (AppCard c : list) {
            if (c.curZ > best.curZ) {
                best = c;
            }
        }
        return best.appId;
    }

    public HeadPose getSmoothedEye() {
        return smoothedEye;
    }

    public void updateHeadPose(HeadPose raw) {
        HeadPose target = raw != null ? raw : HeadPose.DEFAULT;
        double a = 0.32;
        smoothedEye = new HeadPose(
                smoothedEye.x() + a * (clamp(target.x(), -0.36, 0.36) - smoothedEye.x()),
                smoothedEye.y() + a * (clamp(target.y(), -0.24, 0.24) - smoothedEye.y()),
                smoothedEye.z() + a * (clamp(target.z(), 0.30, 1.25) - smoothedEye.z()),
                smoothedEye.pitch() + a * (clamp(target.pitch(), -0.65, 0.65) - smoothedEye.pitch()),
                smoothedEye.yaw() + a * (clamp(target.yaw(), -0.75, 0.75) - smoothedEye.yaw())
        );
        stepAnimations(System.currentTimeMillis());
    }

    public void stepAnimations(long nowMs) {
        double spiralDiff = spiralAngleTarget - spiralAngle;
        spiralAngle += 0.22 * spiralDiff;
        updateLayoutTargets(nowMs);
        double lerp = 0.22;
        boolean moving = Math.abs(spiralDiff) > 1e-4;
        for (AppCard c : cardRegistry.getCards()) {
            double dx = c.targetX - c.curX;
            double dy = c.targetY - c.curY;
            double dz = c.targetZ - c.curZ;
            double dw = c.targetW - c.curW;
            if (Math.abs(dx) > 3e-4 || Math.abs(dy) > 3e-4 || Math.abs(dz) > 3e-4 || Math.abs(dw) > 3e-4) {
                moving = true;
            }
            c.curX += lerp * dx;
            c.curY += lerp * dy;
            c.curZ += lerp * dz;
            c.curYaw += lerp * (c.targetYaw - c.curYaw);
            c.curW += lerp * dw;
            c.curH += lerp * (c.targetH - c.curH);
            c.curOpacity += (float) (lerp * (c.targetOpacity - c.curOpacity));
        }
        sceneAnimating = moving;
    }

    private void snapCardsToTargets() {
        updateLayoutTargets(System.currentTimeMillis());
        for (AppCard c : cardRegistry.getCards()) {
            c.curX = c.targetX;
            c.curY = c.targetY;
            c.curZ = c.targetZ;
            c.curYaw = c.targetYaw;
            c.curW = c.targetW;
            c.curH = c.targetH;
            c.curOpacity = c.targetOpacity;
        }
    }

    private int indexOfItem(String itemId) {
        List<AppCard> list = cardRegistry.getCards();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).appId.equals(itemId)) {
                return i;
            }
        }
        return 0;
    }

    private void updateLayoutTargets(long nowMs) {
        List<AppCard> cards = cardRegistry.getCards();
        int n = Math.max(cards.size(), 1);
        double step = (2.0 * Math.PI) / n;
        String activeId = cardRegistry.getActiveAppId();

        int bgSlot = 0;
        int bgCount = Math.max(1, n - 1);

        for (int i = 0; i < cards.size(); i++) {
            AppCard card = cards.get(i);
            switch (layoutMode) {
                case SPIRAL -> {
                    if (cards.size() == 1) {
                        card.targetX = 0.0;
                        card.targetY = 0.02;
                        card.targetZ = 0.04;
                        card.targetYaw = 0.0;
                        card.targetW = 0.245;
                        card.targetH = 0.148;
                        card.targetOpacity = 1.0f;
                        continue;
                    }
                    double rel = wrapPi(i * step - spiralAngle);
                    double cosA = Math.cos(rel);
                    double sinA = Math.sin(rel);
                    double radiusX = 0.235;
                    double radiusZ = 0.155;
                    card.targetX = radiusX * sinA;
                    card.targetZ = 0.040 + radiusZ * (cosA - 1.0);
                    card.targetY = 0.018 + 0.052 * Math.sin(rel) - 0.024 * (1.0 - cosA);
                    card.targetYaw = -rel * 0.34;
                    double frontBoost = 1.0 + 0.12 * Math.max(0.0, cosA);
                    card.targetW = 0.200 * frontBoost;
                    card.targetH = 0.122 * frontBoost;
                    card.targetOpacity = (float) clamp(0.42 + 0.58 * ((cosA + 1.0) * 0.5), 0.38, 1.0);
                }
                case STACK -> {
                    double mid = (n - 1) * 0.5;
                    double relIdx = i - mid;
                    card.targetX = relIdx * 0.095;
                    card.targetY = 0.022 + ((i % 2 == 0) ? 0.042 : -0.026) - relIdx * 0.008;
                    double activePull = card.appId.equals(activeId) ? 0.032 : 0.0;
                    card.targetZ = 0.035 + activePull - Math.abs(relIdx) * 0.028;
                    card.targetYaw = -0.15 + relIdx * 0.068;
                    card.targetW = 0.184;
                    card.targetH = 0.112;
                    card.targetOpacity = 1.0f;
                }
                case FOCUSED -> {
                    if (card.appId.equals(focusedItemId)) {
                        double zoomMult = card.zoomExpanded ? 1.18 : 1.0;
                        card.targetX = card.offsetX;
                        card.targetY = 0.018 + card.offsetY;
                        card.targetZ = 0.055 + card.offsetZ;
                        card.targetYaw = card.yawDelta;
                        card.targetW = 0.362 * card.scale * zoomMult;
                        card.targetH = 0.218 * card.scale * zoomMult;
                        card.targetOpacity = 1.0f;
                    } else {
                        double norm = bgCount > 1 ? ((double) bgSlot / (bgCount - 1) - 0.5) : 0.0;
                        double driftX = Math.sin(nowMs * 0.0009 + bgSlot * 1.4) * 0.012;
                        double driftY = Math.cos(nowMs * 0.0011 + bgSlot * 1.7) * 0.010;
                        card.targetX = norm * 0.36 + driftX;
                        card.targetY = ((bgSlot % 2 == 0) ? 0.105 : -0.085) + driftY;
                        card.targetZ = BG_UNSELECTED_Z;
                        card.targetYaw = -norm * 0.32;
                        card.targetW = 0.138;
                        card.targetH = 0.084;
                        card.targetOpacity = 0.35f;
                        bgSlot++;
                    }
                }
            }
        }
    }

    private List<ForegroundWidget> activeWidgets() {
        if (layoutMode == LayoutMode.FOCUSED) {
            return AppCardRegistry.NOTES_CARD_ID.equals(focusedItemId) ? focusedNotesWidgets : focusedWidgets;
        }
        return overviewWidgets;
    }

    /**
     * Off-axis Fish-Tank VR projection from 3D room world meters onto Swing viewport pixels.
     */
    public Point2D.Double projectWorld(Point3D world, int viewW, int viewH) {
        double dz = Math.max(0.09, smoothedEye.z() - world.z());
        double t = smoothedEye.z() / dz;
        double sx = smoothedEye.x() + t * (world.x() - smoothedEye.x());
        double sy = smoothedEye.y() + t * (world.y() - smoothedEye.y());

        double px = (0.5 + sx / (2.0 * SCREEN_HALF_W)) * viewW;
        double py = (0.5 - sy / (2.0 * SCREEN_HALF_H)) * viewH;
        return new Point2D.Double(px, py);
    }

    /**
     * Casts a 3D pointer ray into fixed corner widgets, Layer 2 foreground widgets, and Layer 1 renderable cards.
     */
    public RayHit hitTestPointer(double screenX, double screenY, int viewW, int viewH) {
        int[] srcBtn = cornerAudioSourceRect(viewW, viewH);
        if (screenX >= srcBtn[0] - 4 && screenX <= srcBtn[0] + srcBtn[2] + 4
                && screenY >= srcBtn[1] - 4 && screenY <= srcBtn[1] + srcBtn[3] + 4) {
            return new RayHit("audio:source", true, null, new Point2D.Double(screenX, screenY), 0.5, 0.5);
        }
        String[] audioIds = {"audio:prev", "audio:play", "audio:next"};
        for (int i = 0; i < audioIds.length; i++) {
            int[] b = cornerAudioButtonRect(viewW, viewH, i);
            if (screenX >= b[0] - 4 && screenX <= b[0] + b[2] + 4
                    && screenY >= b[1] - 4 && screenY <= b[1] + b[3] + 4) {
                return new RayHit(audioIds[i], true, null, new Point2D.Double(screenX, screenY), 0.5, 0.5);
            }
        }

        for (ForegroundWidget fw : activeWidgets()) {
            Point2D.Double[] quad = projectFlatRect(fw.x, fw.y, fw.z, fw.w, fw.h, viewW, viewH);
            Point2D.Double uv = inverseQuad(screenX, screenY, quad);
            if (uv != null && uv.x >= -0.06 && uv.x <= 1.06 && uv.y >= -0.06 && uv.y <= 1.06) {
                return new RayHit(fw.id, true, null, new Point2D.Double(screenX, screenY), uv.x, uv.y);
            }
        }

        sortedCardsBuffer.clear();
        sortedCardsBuffer.addAll(cardRegistry.getCards());
        sortedCardsBuffer.sort(Comparator.comparingDouble((AppCard c) -> -c.curZ));
        for (AppCard card : sortedCardsBuffer) {
            Point2D.Double[] quad = getCardOuterQuad(card, viewW, viewH);
            Point2D.Double uv = inverseQuad(screenX, screenY, quad);
            if (uv != null && uv.x >= 0.0 && uv.x <= 1.0 && uv.y >= 0.0 && uv.y <= 1.0) {
                return new RayHit(card.cardId, false, card, new Point2D.Double(screenX, screenY), uv.x, uv.y);
            }
        }
        return null;
    }

    public void renderScene(
            Graphics2D g2,
            int viewW,
            int viewH,
            RayHit primaryHit,
            String hoveredId,
            String activeGrabId,
            boolean autoScrollActive,
            boolean palmMenuOpen,
            double fps,
            long nowMs
    ) {
        renderScene(g2, viewW, viewH, primaryHit, hoveredId, activeGrabId,
                autoScrollActive, palmMenuOpen, fps, nowMs, null, null);
    }

    public void renderScene(
            Graphics2D g2,
            int viewW,
            int viewH,
            RayHit primaryHit,
            String hoveredId,
            String activeGrabId,
            boolean autoScrollActive,
            boolean palmMenuOpen,
            double fps,
            long nowMs,
            TrackStatus audioStatus,
            VoiceNotesStore notes
    ) {
        drawLayer0RoomAndStars(g2, viewW, viewH);

        sortedCardsBuffer.clear();
        sortedCardsBuffer.addAll(cardRegistry.getCards());
        sortedCardsBuffer.sort(Comparator.comparingDouble(c -> c.curZ));
        for (AppCard card : sortedCardsBuffer) {
            boolean hovered = card.cardId.equals(hoveredId);
            boolean grabbed = card.cardId.equals(activeGrabId);
            drawMediaCard(g2, card, viewW, viewH, hovered, grabbed, nowMs, notes);
        }

        drawLayer2ForegroundHud(g2, viewW, viewH, hoveredId, autoScrollActive, palmMenuOpen, fps, notes);
        drawCornerAudioWidget(g2, viewW, viewH, audioStatus, hoveredId, nowMs);

        if (primaryHit != null) {
            g2.setColor(GREEN);
            g2.setStroke(STROKE_HOVER);
            g2.drawOval((int) primaryHit.hitScreen().x - 11, (int) primaryHit.hitScreen().y - 11, 22, 22);
            g2.fillOval((int) primaryHit.hitScreen().x - 3, (int) primaryHit.hitScreen().y - 3, 6, 6);
        }
    }

    private void drawLayer0RoomAndStars(Graphics2D g2, int viewW, int viewH) {
        Point2D.Double fTL = projectWorld(new Point3D(-SCREEN_HALF_W, SCREEN_HALF_H, 0.0), viewW, viewH);
        Point2D.Double fTR = projectWorld(new Point3D(SCREEN_HALF_W, SCREEN_HALF_H, 0.0), viewW, viewH);
        Point2D.Double fBR = projectWorld(new Point3D(SCREEN_HALF_W, -SCREEN_HALF_H, 0.0), viewW, viewH);
        Point2D.Double fBL = projectWorld(new Point3D(-SCREEN_HALF_W, -SCREEN_HALF_H, 0.0), viewW, viewH);

        Point2D.Double bTL = projectWorld(new Point3D(-SCREEN_HALF_W, SCREEN_HALF_H, DEEP_Z), viewW, viewH);
        Point2D.Double bTR = projectWorld(new Point3D(SCREEN_HALF_W, SCREEN_HALF_H, DEEP_Z), viewW, viewH);
        Point2D.Double bBR = projectWorld(new Point3D(SCREEN_HALF_W, -SCREEN_HALF_H, DEEP_Z), viewW, viewH);
        Point2D.Double bBL = projectWorld(new Point3D(-SCREEN_HALF_W, -SCREEN_HALF_H, DEEP_Z), viewW, viewH);

        g2.setColor(new Color(8, 15, 29, 175));
        g2.fill(quadPath(bTL, bTR, bBR, bBL));

        g2.setStroke(STROKE_THIN);
        g2.setColor(new Color(56, 189, 248, 45));
        g2.drawLine((int) fTL.x, (int) fTL.y, (int) bTL.x, (int) bTL.y);
        g2.drawLine((int) fTR.x, (int) fTR.y, (int) bTR.x, (int) bTR.y);
        g2.drawLine((int) fBR.x, (int) fBR.y, (int) bBR.x, (int) bBR.y);
        g2.drawLine((int) fBL.x, (int) fBL.y, (int) bBL.x, (int) bBL.y);

        for (double zSlice : new double[]{-0.09, -0.18, -0.27, BG_UNSELECTED_Z}) {
            Point2D.Double s0 = projectWorld(new Point3D(-SCREEN_HALF_W, SCREEN_HALF_H, zSlice), viewW, viewH);
            Point2D.Double s1 = projectWorld(new Point3D(SCREEN_HALF_W, SCREEN_HALF_H, zSlice), viewW, viewH);
            Point2D.Double s2 = projectWorld(new Point3D(SCREEN_HALF_W, -SCREEN_HALF_H, zSlice), viewW, viewH);
            Point2D.Double s3 = projectWorld(new Point3D(-SCREEN_HALF_W, -SCREEN_HALF_H, zSlice), viewW, viewH);
            g2.setColor(new Color(56, 189, 248, zSlice == BG_UNSELECTED_Z ? 55 : 26));
            g2.draw(quadPath(s0, s1, s2, s3));
        }

        for (int i = -4; i <= 4; i++) {
            double gx = i * (SCREEN_HALF_W / 4.5);
            Point2D.Double floorFront = projectWorld(new Point3D(gx, -SCREEN_HALF_H, 0.0), viewW, viewH);
            Point2D.Double floorBack = projectWorld(new Point3D(gx, -SCREEN_HALF_H, DEEP_Z), viewW, viewH);
            Point2D.Double ceilFront = projectWorld(new Point3D(gx, SCREEN_HALF_H, 0.0), viewW, viewH);
            Point2D.Double ceilBack = projectWorld(new Point3D(gx, SCREEN_HALF_H, DEEP_Z), viewW, viewH);
            g2.setColor(new Color(56, 189, 248, 22));
            g2.drawLine((int) floorFront.x, (int) floorFront.y, (int) floorBack.x, (int) floorBack.y);
            g2.drawLine((int) ceilFront.x, (int) ceilFront.y, (int) ceilBack.x, (int) ceilBack.y);
        }

        for (Point3D s : starfield) {
            Point2D.Double pt = projectWorld(s, viewW, viewH);
            int alpha = (int) clamp(180 + s.z() * 280, 40, 190);
            int size = s.z() > -0.15 ? 3 : 2;
            g2.setColor(new Color(148, 220, 255, alpha));
            g2.fillOval((int) pt.x, (int) pt.y, size, size);
        }
    }

    private void drawMediaCard(
            Graphics2D g2,
            AppCard card,
            int viewW,
            int viewH,
            boolean hovered,
            boolean grabbed,
            long nowMs,
            VoiceNotesStore notes
    ) {
        for (int i = 0; i <= STRIPS; i++) {
            double u = (double) i / STRIPS - 0.5;
            Point3D top3 = cardSurfacePoint(card, u, +0.5);
            Point3D bot3 = cardSurfacePoint(card, u, -0.5);
            topPts[i] = projectWorld(top3, viewW, viewH);
            botPts[i] = projectWorld(bot3, viewW, viewH);

            double shShiftX = -smoothedEye.x() * 0.045;
            double shShiftY = -smoothedEye.y() * 0.045 - 0.008;
            shadowTop[i] = projectWorld(new Point3D(top3.x() + shShiftX, top3.y() + shShiftY, top3.z() - 0.045), viewW, viewH);
            shadowBot[i] = projectWorld(new Point3D(bot3.x() + shShiftX, bot3.y() + shShiftY, bot3.z() - 0.045), viewW, viewH);
        }

        Composite oldComp = g2.getComposite();
        float opacity = Math.max(0.25f, Math.min(1.0f, card.curOpacity));
        if (opacity < 0.99f) {
            g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, opacity));
        }

        GeneralPath shadowPath = curvedCardPath(shadowTop, shadowBot);
        g2.setColor(new Color(2, 6, 14, 125));
        g2.fill(shadowPath);

        GeneralPath glassPath = curvedCardPath(topPts, botPts);
        Point2D.Double tl = topPts[0];
        Point2D.Double tr = topPts[STRIPS];
        Point2D.Double bl = botPts[0];
        Point2D.Double br = botPts[STRIPS];

        boolean isFocusedItem = layoutMode == LayoutMode.FOCUSED && card.appId.equals(focusedItemId);
        Color accent = card.accentColor != null ? card.accentColor : CYAN;

        float specBias = (float) clamp(0.5 + smoothedEye.x() * 1.4 + smoothedEye.yaw() * 0.5, 0.1, 0.9);
        Color topGlass = grabbed
                ? new Color(20, 62, 74, 228)
                : (hovered || isFocusedItem ? new Color(18, 36, 62, 224) : new Color(11, 20, 38, 214));
        Color botGlass = new Color(7, 13, 25, 232);
        g2.setPaint(new GradientPaint(
                (float) (tl.x + (tr.x - tl.x) * specBias), (float) tl.y, topGlass,
                (float) bl.x, (float) bl.y, botGlass
        ));
        g2.fill(glassPath);

        drawMediaCardContent(g2, glassPath, card, tl, tr, bl, br, accent, isFocusedItem, nowMs, notes);

        int rimAlpha = (int) clamp(150 + Math.abs(smoothedEye.x()) * 210 + Math.abs(smoothedEye.yaw()) * 110, 145, 255);
        g2.setStroke(grabbed || isFocusedItem ? STROKE_FOCUS : (hovered ? STROKE_HOVER : STROKE_MED));
        Color rimColor = grabbed ? GREEN
                : (hovered ? TEAL : (isFocusedItem ? accent : new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), rimAlpha)));
        g2.setColor(rimColor);
        g2.draw(glassPath);

        g2.setStroke(STROKE_BEVEL);
        g2.setColor(new Color(255, 255, 255, (int) clamp(80 + Math.abs(smoothedEye.yaw()) * 150, 65, 205)));
        for (int i = 0; i < STRIPS; i++) {
            g2.drawLine((int) topPts[i].x, (int) topPts[i].y, (int) topPts[i + 1].x, (int) topPts[i + 1].y);
        }

        g2.setComposite(oldComp);
    }

    private void drawMediaCardContent(
            Graphics2D g2,
            GeneralPath glassPath,
            AppCard card,
            Point2D.Double tl,
            Point2D.Double tr,
            Point2D.Double bl,
            Point2D.Double br,
            Color accent,
            boolean isFocusedItem,
            long nowMs,
            VoiceNotesStore notes
    ) {
        double cx = (tl.x + tr.x + bl.x + br.x) * 0.25;
        double cy = (tl.y + tr.y + bl.y + br.y) * 0.25;
        double w = Math.max(44.0, tl.distance(tr));
        double h = Math.max(30.0, tl.distance(bl));
        double angle = Math.atan2(tr.y - tl.y, tr.x - tl.x);

        Graphics2D cg = (Graphics2D) g2.create();
        Shape oldClip = cg.getClip();
        cg.setClip(glassPath);

        AffineTransform tx = new AffineTransform();
        tx.translate(cx, cy);
        tx.rotate(angle);
        cg.transform(tx);

        int hw = (int) (w * 0.5);
        int hh = (int) (h * 0.5);
        int headerH = h < 110 ? 20 : 28;

        int imgX = -hw + 4;
        int imgY = -hh + headerH + 3;
        int imgW = Math.max(20, (int) w - 8);
        int imgH = Math.max(16, (int) h - headerH - 7);

        if (card.kind == CardKind.NOTES) {
            drawNotesCardBody(cg, imgX, imgY, imgW, imgH, accent, isFocusedItem, nowMs, notes);
        } else if (card.previewTexture != null) {
            cg.setColor(new Color(14, 21, 36, 235));
            cg.fillRect(imgX, imgY, imgW, imgH);
            double fit = Math.min((double) imgW / card.previewTexture.getWidth(),
                    (double) imgH / card.previewTexture.getHeight());
            if (isFocusedItem && card.zoomExpanded) {
                fit *= 1.45;
            }
            int pw = Math.max(12, (int) Math.round(card.previewTexture.getWidth() * fit));
            int ph = Math.max(12, (int) Math.round(card.previewTexture.getHeight() * fit));
            int px = imgX + (imgW - pw) / 2;
            int py = imgY + (imgH - ph) / 2;
            Shape bodyClip = cg.getClip();
            cg.clipRect(imgX, imgY, imgW, imgH);
            cg.drawImage(card.previewTexture, px, py, pw, ph, null);
            cg.setClip(bodyClip);
        } else {
            cg.setPaint(new GradientPaint(
                    imgX, imgY, new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 42),
                    imgX, imgY + imgH, new Color(8, 15, 29, 232)));
            cg.fillRect(imgX, imgY, imgW, imgH);

            int badgeSize = Math.min(44, Math.max(22, imgH / 2));
            cg.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 52));
            cg.fillRoundRect(-badgeSize / 2, imgY + Math.max(6, (imgH - badgeSize) / 2 - 10), badgeSize, badgeSize, 12, 12);
            cg.setColor(accent);
            cg.setStroke(STROKE_MED);
            cg.drawRoundRect(-badgeSize / 2, imgY + Math.max(6, (imgH - badgeSize) / 2 - 10), badgeSize, badgeSize, 12, 12);

            cg.setFont(FONT_MONO_10_BOLD);
            FontMetrics gfm = cg.getFontMetrics();
            String glyph = card.iconGlyph != null ? card.iconGlyph : "DOC";
            int gy = imgY + Math.max(6, (imgH - badgeSize) / 2 - 10) + badgeSize / 2 + gfm.getAscent() / 3;
            cg.drawString(glyph, -gfm.stringWidth(glyph) / 2, gy);

            if (imgW > 130 && imgH > 68) {
                cg.setFont(FONT_MONO_10_PLAIN);
                cg.setColor(TEXT_MUTED);
                String sub;
                if (card.emptyState) {
                    sub = "Drop .pdf / .txt / .md / .png in ./docs";
                } else if (card.kind == CardKind.CAMERA) {
                    sub = "Waiting for webcam bridge feed...";
                } else {
                    sub = "Rendering " + card.displayName + "...";
                }
                if (sub.length() > 46) {
                    sub = sub.substring(0, 43) + "...";
                }
                FontMetrics sfm = cg.getFontMetrics();
                cg.drawString(sub, -sfm.stringWidth(sub) / 2, imgY + imgH - 12);
            }
        }

        cg.setColor(new Color(8, 15, 29, 224));
        cg.fillRect(-hw, -hh, (int) w + 2, headerH + 2);

        int chipW = h < 110 ? 26 : 32;
        cg.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 55));
        cg.fillRoundRect(-hw + 6, -hh + 4, chipW, headerH - 7, 6, 6);
        cg.setColor(accent);
        cg.setFont(h < 110 ? FONT_MONO_9_BOLD : FONT_MONO_10_BOLD);
        cg.drawString(card.iconGlyph, -hw + 9, -hh + headerH - 6);

        cg.setFont(h < 110 ? FONT_SANS_10_BOLD : FONT_SANS_12_BOLD);
        cg.setColor(TEXT_LIGHT);
        String headerName = trimLabel(card.displayName, w < 220 ? 15 : 26);
        cg.drawString(headerName, -hw + chipW + 12, -hh + headerH - 6);

        if (w > 145) {
            String status;
            Color statusColor = isFocusedItem ? GREEN : accent;
            if (card.emptyState) {
                status = "EMPTY";
            } else if (card.kind == CardKind.NOTES) {
                boolean requested = notes != null && notes.isDictationListening();
                boolean live = notes != null && notes.isActivelyListening();
                boolean problem = notes != null && notes.hasSttProblem();
                String sttTag = notes != null ? notes.getDisplayStatus() : "STT IDLE";
                if (live) {
                    status = (nowMs / 400) % 2 == 0 ? "● LISTENING" : "MIC LIVE";
                    statusColor = GREEN;
                } else if (requested && problem) {
                    status = "⚠ " + trimLabel(sttTag, 15);
                    statusColor = CORAL_RED;
                } else if (requested) {
                    status = "STARTING STT";
                    statusColor = AMBER;
                } else if (problem) {
                    status = trimLabel(sttTag, 15);
                    statusColor = AMBER;
                } else {
                    status = "STT READY";
                    statusColor = TEAL;
                }
            } else if (card.kind == CardKind.CAMERA) {
                status = card.previewTexture != null
                        ? ((nowMs / 500) % 2 == 0 ? "● LIVE CAM" : "BRIDGE FEED")
                        : "NO CAM";
            } else if (card.pdfItem || card.kind == CardKind.TEXT) {
                status = String.format("PG %d/%d%s", card.pageIndex + 1, Math.max(1, card.totalPages),
                        card.zoomExpanded ? " • 1.6x" : "");
            } else {
                status = isFocusedItem
                        ? (card.zoomExpanded ? "ZOOM 1.6x" : ((nowMs / 450) % 2 == 0 ? "FOCUSED" : "FIST->PALM AR"))
                        : "IMAGE";
            }
            cg.setFont(FONT_MONO_9_BOLD);
            cg.setColor(statusColor);
            FontMetrics fm = cg.getFontMetrics();
            cg.drawString(status, hw - fm.stringWidth(status) - 9, -hh + headerH - 6);
        }

        cg.setClip(oldClip);
        cg.dispose();
    }

    private void drawNotesCardBody(
            Graphics2D cg,
            int imgX,
            int imgY,
            int imgW,
            int imgH,
            Color accent,
            boolean isFocusedItem,
            long nowMs,
            VoiceNotesStore notes
    ) {
        cg.setColor(new Color(10, 18, 34, 240));
        cg.fillRect(imgX, imgY, imgW, imgH);

        boolean requested = notes != null && notes.isDictationListening();
        boolean live = notes != null && notes.isActivelyListening();
        boolean problem = notes != null && notes.hasSttProblem();
        String sttDisplay = notes != null ? notes.getDisplayStatus() : "STT IDLE";
        int bannerH = imgH >= 96 ? 18 : 0;
        if (bannerH > 0) {
            Color bg = live
                    ? new Color(16, 185, 129, 44)
                    : (requested && problem
                    ? new Color(248, 113, 113, 46)
                    : (requested ? new Color(245, 158, 11, 38) : new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 26)));
            cg.setColor(bg);
            cg.fillRect(imgX, imgY, imgW, bannerH);
            cg.setFont(FONT_MONO_9_BOLD);
            cg.setColor(live ? GREEN : (requested && problem ? CORAL_RED : (problem ? AMBER : TEXT_MUTED)));
            String banner;
            if (live) {
                banner = ((nowMs / 420) % 2 == 0 ? "● LISTENING • " : "○ LISTENING • ")
                        + trimLabel("SPEAK NOW (16kHz)", Math.max(14, imgW / 8));
            } else if (requested && problem) {
                banner = "⚠ " + trimLabel(sttDisplay + " • TYPE DIRECTLY", Math.max(20, imgW / 7));
            } else if (requested) {
                banner = "◌ STARTING STT • " + trimLabel(sttDisplay, Math.max(16, imgW / 8));
            } else {
                banner = trimLabel(sttDisplay + (isFocusedItem ? " • TAP DICTATE OR TYPE" : ""), Math.max(18, imgW / 7));
            }
            cg.drawString(banner, imgX + 8, imgY + 13);
        }

        int textTop = imgY + bannerH + 14;
        int lineH = imgH < 120 ? 13 : 15;
        int maxLines = Math.max(2, (imgY + imgH - textTop - 6) / lineH);
        int maxCols = Math.max(18, (imgW - 18) / 7);
        List<String> lines = notes != null
                ? notes.getWrappedLines(maxCols)
                : List.of("AirHUD Notes ready.", "Focus this card to dictate via mic or type.");

        int startIdx = Math.max(0, lines.size() - maxLines);
        cg.setFont(FONT_MONO_10_PLAIN);
        for (int idx = startIdx; idx < lines.size(); idx++) {
            int row = idx - startIdx;
            int y = textTop + row * lineH;
            String line = lines.get(idx);
            if (idx == lines.size() - 1 && live && (nowMs / 450) % 2 == 0) {
                line = line + " |";
            }
            cg.setColor(row == lines.size() - startIdx - 1 && live ? TEAL : TEXT_LIGHT);
            cg.drawString(line, imgX + 8, y);
        }
    }

    private void drawLayer2ForegroundHud(
            Graphics2D g2,
            int viewW,
            int viewH,
            String hoveredId,
            boolean autoScrollActive,
            boolean palmMenuOpen,
            double fps,
            VoiceNotesStore notes
    ) {
        boolean dictRequested = notes != null && notes.isDictationListening();
        boolean dictLive = notes != null && notes.isActivelyListening();
        boolean dictProblem = notes != null && notes.hasSttProblem();
        String dictTag = notes != null ? notes.getDisplayStatus() : "STT IDLE";
        for (ForegroundWidget fw : activeWidgets()) {
            Point2D.Double[] q = projectFlatRect(fw.x, fw.y, fw.z, fw.w, fw.h, viewW, viewH);
            GeneralPath path = quadPath(q[0], q[1], q[2], q[3]);
            boolean hovered = fw.id.equals(hoveredId);
            boolean isAuto = "fg:clutch".equals(fw.id);
            boolean isStackToggle = "fg:stack".equals(fw.id);
            boolean isPalmMenu = "fg:palmmenu".equals(fw.id);
            boolean isDictate = "fg:dictate".equals(fw.id);
            boolean isClearNote = "fg:clearnote".equals(fw.id);

            Color accent;
            if (isPalmMenu) {
                accent = palmMenuOpen ? GREEN : TEAL;
            } else if (isDictate) {
                accent = dictLive ? GREEN : (dictRequested && dictProblem ? CORAL_RED : (dictRequested ? AMBER : TEAL));
            } else if (isClearNote) {
                accent = AMBER;
            } else if (isAuto) {
                accent = autoScrollActive ? GREEN : AMBER;
            } else if (isStackToggle && layoutMode == LayoutMode.STACK) {
                accent = GREEN;
            } else {
                accent = CYAN;
            }

            g2.setColor(hovered || (isPalmMenu && palmMenuOpen) || (isAuto && autoScrollActive) || (isDictate && dictRequested)
                    ? new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 125)
                    : new Color(10, 18, 34, 222));
            g2.fill(path);

            g2.setStroke(hovered || (isPalmMenu && palmMenuOpen) || (isDictate && dictRequested) ? STROKE_HOVER : STROKE_MED);
            g2.setColor(accent);
            g2.draw(path);

            String text;
            if (isPalmMenu) {
                text = palmMenuOpen ? "✊ PALM AR: ON" : "✊ FIST: PALM AR";
            } else if (isDictate) {
                if (dictLive) {
                    text = "🎙 LISTENING";
                } else if (dictRequested && dictProblem) {
                    text = "⚠ " + trimLabel(dictTag, 13);
                } else if (dictRequested) {
                    text = "🎙 STARTING...";
                } else {
                    text = "🎙 DICTATE: OFF";
                }
            } else if (isAuto) {
                text = autoScrollActive ? "AUTO-SCROLL: ON" : "AUTO-SCROLL: OFF";
            } else if (isStackToggle) {
                text = layoutMode == LayoutMode.STACK ? "SPIRAL VIEW" : "STACK VIEW";
            } else {
                text = fw.label;
            }

            double cx = (q[0].x + q[1].x + q[2].x + q[3].x) * 0.25;
            double cy = (q[0].y + q[1].y + q[2].y + q[3].y) * 0.25;
            g2.setFont(FONT_MONO_10_BOLD);
            g2.setColor(TEXT_LIGHT);
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString(text, (int) (cx - fm.stringWidth(text) / 2.0), (int) (cy + 4));
        }

        Point2D.Double[] pillQ = projectFlatRect(0.0, 0.136, FOREGROUND_Z, 0.34, 0.024, viewW, viewH);
        g2.setColor(new Color(8, 14, 26, 208));
        g2.fill(quadPath(pillQ[0], pillQ[1], pillQ[2], pillQ[3]));
        Color pillColor = palmMenuOpen
                ? TEAL
                : (layoutMode == LayoutMode.FOCUSED && AppCardRegistry.NOTES_CARD_ID.equals(focusedItemId) && dictRequested && dictProblem
                ? CORAL_RED
                : GREEN);
        g2.setColor(new Color(pillColor.getRed(), pillColor.getGreen(), pillColor.getBlue(), 200));
        g2.setStroke(STROKE_THIN);
        g2.draw(quadPath(pillQ[0], pillQ[1], pillQ[2], pillQ[3]));

        double pcx = (pillQ[0].x + pillQ[1].x + pillQ[2].x + pillQ[3].x) * 0.25;
        double pcy = (pillQ[0].y + pillQ[1].y + pillQ[2].y + pillQ[3].y) * 0.25;
        AppCard focus = cardRegistry.findByAppId(layoutMode == LayoutMode.FOCUSED ? focusedItemId : cardRegistry.getActiveAppId());
        String itemTag = focus != null ? trimLabel(focus.displayName, 20) : "Local Media";
        String headTag;
        if (palmMenuOpen) {
            headTag = String.format("PALM AR 5-OPT ACTIVE • SHOW 1-5 FINGERS • %s", itemTag.toUpperCase());
        } else if (layoutMode == LayoutMode.FOCUSED && AppCardRegistry.NOTES_CARD_ID.equals(focusedItemId)) {
            headTag = String.format("VOICE NOTES • STT: %s • %.0f FPS", trimLabel(dictTag, 24), fps);
        } else if (layoutMode == LayoutMode.FOCUSED) {
            headTag = String.format("FOCUSED • %s • CLENCH FIST FOR PALM AR • %.0f FPS", itemTag.toUpperCase(), fps);
        } else {
            headTag = String.format("SPATIAL MEDIA • %s • FIST CARD TO SELECT • %.0f FPS", layoutMode.getLabel().toUpperCase(), fps);
        }
        g2.setFont(FONT_MONO_10_BOLD);
        g2.setColor(pillColor);
        FontMetrics fm = g2.getFontMetrics();
        g2.drawString(headTag, (int) (pcx - fm.stringWidth(headTag) / 2.0), (int) (pcy + 4));
    }

    private static int[] cornerAudioBox(int viewW, int viewH) {
        int bw = 282;
        int bh = 90;
        int bx = Math.max(12, viewW - bw - 18);
        int by = Math.min(68, Math.max(12, viewH - bh - 12));
        return new int[]{bx, by, bw, bh};
    }

    private static int[] cornerAudioButtonRect(int viewW, int viewH, int buttonIndex) {
        int[] box = cornerAudioBox(viewW, viewH);
        int btnW = 54;
        int btnH = 22;
        int gap = 8;
        int totalBtnW = btnW * 3 + gap * 2;
        int startX = box[0] + box[2] - totalBtnW - 12;
        int btnY = box[1] + box[3] - btnH - 9;
        return new int[]{startX + buttonIndex * (btnW + gap), btnY, btnW, btnH};
    }

    private static int[] cornerAudioSourceRect(int viewW, int viewH) {
        int[] box = cornerAudioBox(viewW, viewH);
        int btnH = 22;
        int btnY = box[1] + box[3] - btnH - 9;
        return new int[]{box[0] + 10, btnY, 72, btnH};
    }

    private void drawCornerAudioWidget(
            Graphics2D g2,
            int viewW,
            int viewH,
            TrackStatus audio,
            String hoveredId,
            long nowMs
    ) {
        int[] box = cornerAudioBox(viewW, viewH);
        int bx = box[0];
        int by = box[1];
        int bw = box[2];
        int bh = box[3];

        boolean hasTracks = audio != null && audio.hasTracks();
        boolean playing = audio != null && audio.playing();
        Color accent = playing ? GREEN : CYAN;

        g2.setColor(new Color(8, 15, 28, 224));
        g2.fillRoundRect(bx, by, bw, bh, 14, 14);
        g2.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), playing ? 210 : 140));
        g2.setStroke(playing ? STROKE_BEVEL : STROKE_MED);
        g2.drawRoundRect(bx, by, bw, bh, 14, 14);

        g2.setFont(FONT_MONO_9_BOLD);
        g2.setColor(accent);
        String srcLabel = audio != null ? audio.sourceLabel() : "AUDIO";
        String header = hasTracks
                ? String.format("%s • %d/%d", srcLabel, audio.trackIndex() + 1, audio.trackCount())
                : (srcLabel + " • IDLE");
        g2.drawString(trimLabel(header, 28), bx + 12, by + 17);

        double level = audio != null ? audio.audioLevel() : 0.0;
        for (int bar = 0; bar < 4; bar++) {
            double osc = playing
                    ? 0.35 + 0.65 * Math.abs(Math.sin(nowMs * 0.008 + bar * 1.15)) * Math.max(0.28, level)
                    : 0.16;
            int barH = Math.max(3, (int) Math.round(12 * osc));
            g2.setColor(playing ? GREEN : TEXT_MUTED);
            g2.fillRoundRect(bx + bw - 34 + bar * 6, by + 18 - barH, 4, barH, 2, 2);
        }

        g2.setFont(FONT_SANS_12_BOLD);
        g2.setColor(TEXT_LIGHT);
        String title = audio != null ? trimLabel(audio.trackName(), 28) : "No audio files";
        g2.drawString(title, bx + 12, by + 35);

        String subNote = audio != null && audio.statusNote() != null && !audio.statusNote().isBlank()
                ? trimLabel(audio.statusNote(), 28)
                : (playing ? "PLAYING" : "PAUSED");
        g2.setFont(FONT_MONO_9_BOLD);
        g2.setColor(playing ? TEAL : TEXT_MUTED);
        g2.drawString(subNote, bx + 12, by + 48);

        int barX = bx + 12;
        int barY = by + 53;
        int barW = bw - 24;
        g2.setColor(new Color(30, 41, 59, 220));
        g2.fillRoundRect(barX, barY, barW, 4, 3, 3);
        double prog = audio != null ? clamp(audio.progress(), 0.0, 1.0) : 0.0;
        g2.setColor(accent);
        g2.fillRoundRect(barX, barY, Math.max(4, (int) Math.round(barW * prog)), 4, 3, 3);

        int[] sr = cornerAudioSourceRect(viewW, viewH);
        boolean srcHov = "audio:source".equals(hoveredId);
        String modeText = "SRC:" + (audio != null ? audio.modeTag() : "AUTO");
        g2.setColor(srcHov ? new Color(TEAL.getRed(), TEAL.getGreen(), TEAL.getBlue(), 105) : new Color(15, 25, 44, 225));
        g2.fillRoundRect(sr[0], sr[1], sr[2], sr[3], 8, 8);
        g2.setColor(srcHov ? TEAL : AMBER);
        g2.setStroke(srcHov ? STROKE_HOVER : STROKE_THIN);
        g2.drawRoundRect(sr[0], sr[1], sr[2], sr[3], 8, 8);
        g2.setFont(FONT_MONO_9_BOLD);
        FontMetrics sfm = g2.getFontMetrics();
        g2.setColor(TEXT_LIGHT);
        g2.drawString(modeText, sr[0] + (sr[2] - sfm.stringWidth(modeText)) / 2, sr[1] + 15);

        String[] btnIds = {"audio:prev", "audio:play", "audio:next"};
        String[] btnLabels = {"◀ PREV", playing ? "PAUSE" : "PLAY ▶", "NEXT ▶"};
        for (int i = 0; i < 3; i++) {
            int[] r = cornerAudioButtonRect(viewW, viewH, i);
            boolean hov = btnIds[i].equals(hoveredId);
            boolean primary = (i == 1 && playing);
            g2.setColor(hov || primary
                    ? new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 110)
                    : new Color(15, 25, 44, 225));
            g2.fillRoundRect(r[0], r[1], r[2], r[3], 8, 8);
            g2.setColor(hov ? TEAL : (primary ? GREEN : new Color(56, 189, 248, 165)));
            g2.setStroke(hov ? STROKE_HOVER : STROKE_THIN);
            g2.drawRoundRect(r[0], r[1], r[2], r[3], 8, 8);
            FontMetrics fm = g2.getFontMetrics();
            g2.setColor(TEXT_LIGHT);
            g2.drawString(btnLabels[i], r[0] + (r[2] - fm.stringWidth(btnLabels[i])) / 2, r[1] + 15);
        }
    }

    private Point3D cardSurfacePoint(AppCard card, double uNorm, double vNorm) {
        double theta = card.curYaw - smoothedEye.yaw() * 0.14;
        double arcRad = uNorm * (card.curW / CYLINDER_RADIUS);

        double localX = CYLINDER_RADIUS * Math.sin(arcRad);
        double localZ = CYLINDER_RADIUS * (1.0 - Math.cos(arcRad)) * 0.65;

        double cosY = Math.cos(theta);
        double sinY = Math.sin(theta);
        double wx = card.curX + localX * cosY - localZ * sinY;
        double wz = card.curZ - localX * sinY - localZ * cosY;
        double wy = card.curY + vNorm * card.curH - smoothedEye.pitch() * 0.03;
        return new Point3D(wx, wy, wz);
    }

    private Point2D.Double[] getCardOuterQuad(AppCard card, int viewW, int viewH) {
        return new Point2D.Double[]{
                projectWorld(cardSurfacePoint(card, -0.5, +0.5), viewW, viewH),
                projectWorld(cardSurfacePoint(card, +0.5, +0.5), viewW, viewH),
                projectWorld(cardSurfacePoint(card, +0.5, -0.5), viewW, viewH),
                projectWorld(cardSurfacePoint(card, -0.5, -0.5), viewW, viewH)
        };
    }

    private Point2D.Double[] projectFlatRect(double cx, double cy, double z, double w, double h, int viewW, int viewH) {
        return new Point2D.Double[]{
                projectWorld(new Point3D(cx - w * 0.5, cy + h * 0.5, z), viewW, viewH),
                projectWorld(new Point3D(cx + w * 0.5, cy + h * 0.5, z), viewW, viewH),
                projectWorld(new Point3D(cx + w * 0.5, cy - h * 0.5, z), viewW, viewH),
                projectWorld(new Point3D(cx - w * 0.5, cy - h * 0.5, z), viewW, viewH)
        };
    }

    private static Point2D.Double inverseQuad(double sx, double sy, Point2D.Double[] c) {
        double u = 0.5;
        double v = 0.5;
        for (int iter = 0; iter < 6; iter++) {
            double x = (1 - u) * (1 - v) * c[0].x + u * (1 - v) * c[1].x + u * v * c[2].x + (1 - u) * v * c[3].x;
            double y = (1 - u) * (1 - v) * c[0].y + u * (1 - v) * c[1].y + u * v * c[2].y + (1 - u) * v * c[3].y;
            double ex = sx - x;
            double ey = sy - y;
            if (Math.abs(ex) < 0.25 && Math.abs(ey) < 0.25) {
                break;
            }
            double dxdU = -(1 - v) * c[0].x + (1 - v) * c[1].x + v * c[2].x - v * c[3].x;
            double dydU = -(1 - v) * c[0].y + (1 - v) * c[1].y + v * c[2].y - v * c[3].y;
            double dxdV = -(1 - u) * c[0].x - u * c[1].x + u * c[2].x + (1 - u) * c[3].x;
            double dydV = -(1 - u) * c[0].y - u * c[1].y + u * c[2].y + (1 - u) * c[3].y;
            double det = dxdU * dydV - dxdV * dydU;
            if (Math.abs(det) < 1e-5) {
                return null;
            }
            u += (ex * dydV - ey * dxdV) / det;
            v += (ey * dxdU - ex * dydU) / det;
        }
        return new Point2D.Double(u, v);
    }

    private static GeneralPath curvedCardPath(Point2D.Double[] top, Point2D.Double[] bot) {
        GeneralPath p = new GeneralPath();
        p.moveTo(top[0].x, top[0].y);
        for (int i = 1; i < top.length; i++) {
            p.lineTo(top[i].x, top[i].y);
        }
        for (int i = bot.length - 1; i >= 0; i--) {
            p.lineTo(bot[i].x, bot[i].y);
        }
        p.closePath();
        return p;
    }

    private static GeneralPath quadPath(Point2D.Double a, Point2D.Double b, Point2D.Double c, Point2D.Double d) {
        GeneralPath p = new GeneralPath();
        p.moveTo(a.x, a.y);
        p.lineTo(b.x, b.y);
        p.lineTo(c.x, c.y);
        p.lineTo(d.x, d.y);
        p.closePath();
        return p;
    }

    private static double wrapPi(double a) {
        while (a > Math.PI) a -= 2.0 * Math.PI;
        while (a < -Math.PI) a += 2.0 * Math.PI;
        return a;
    }

    private static String trimLabel(String s, int maxLen) {
        if (s == null) {
            return "";
        }
        return s.length() <= maxLen ? s : (s.substring(0, Math.max(1, maxLen - 3)) + "...");
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }
}
