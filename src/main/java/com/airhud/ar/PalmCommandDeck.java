/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.ar;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Arc2D;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;

/**
 * 3D Holographic Palm Command Deck: a 6-sector circular/hexagonal quick-action macro wheel
 * anchored above the palm, supporting 400ms dwell confirmation, pinch/depth-tap triggering,
 * and 300ms debounced cooldown.
 */
public final class PalmCommandDeck {
    public static final int DECK_SIZE = 520;
    private static final long DWELL_DURATION_MS = 400L;
    private static final long COOLDOWN_MS = 300L;
    private static final long PULSE_DURATION_MS = 280L;

    private static final Color CYAN = new Color(56, 189, 248);
    private static final Color NEON_BLUE = new Color(59, 130, 246);
    private static final Color GREEN = new Color(52, 211, 153);
    private static final Color AMBER = new Color(245, 158, 11);
    private static final Color BACK_DARK = new Color(8, 15, 29, 210);
    private static final Color TEXT_LIGHT = new Color(238, 246, 255);
    private static final Color TEXT_MUTED = new Color(147, 167, 194);

    public enum CommandId {
        PLAY_PAUSE("PLAY / PAUSE", 0),
        VOL_UP("VOL +", 1),
        VOL_DOWN("VOL -", 1),
        PREV_SLIDE("PREV SLIDE", 2),
        NEXT_SLIDE("NEXT SLIDE", 2),
        CLUTCH_TOGGLE("CLUTCH", 3),
        SNAP_RIGHT("SNAP RIGHT", 4),
        SNAP_LEFT("SNAP LEFT", 4),
        FOCUS_DESKTOP("DESKTOP", 5);

        private final String label;
        private final int sectorIndex;

        CommandId(String label, int sectorIndex) {
            this.label = label;
            this.sectorIndex = sectorIndex;
        }

        public String getLabel() {
            return label;
        }

        public int getSectorIndex() {
            return sectorIndex;
        }
    }

    public record DeckResult(
            CommandId hoveredCommand,
            CommandId firedCommand,
            String triggerMethod,
            double dwellProgress
    ) {
    }

    public enum FiveOption {
        NEXT_PAGE(1, "NEXT PAGE", "Advance PDF / Media"),
        PREV_PAGE(2, "PREV PAGE", "Prev PDF / Media"),
        TOGGLE_ZOOM(3, "ZOOM 1.6x", "Toggle Scale"),
        TOGGLE_AUTO_SCROLL(4, "AUTO-SCROLL", "Auto-Step / Clutch"),
        OVERVIEW_EXIT(5, "OVERVIEW", "Close & Back");

        private final int fingerNumber;
        private final String title;
        private final String hint;

        FiveOption(int fingerNumber, String title, String hint) {
            this.fingerNumber = fingerNumber;
            this.title = title;
            this.hint = hint;
        }

        public int getFingerNumber() {
            return fingerNumber;
        }

        public String getTitle() {
            return title;
        }

        public String getHint() {
            return hint;
        }

        public static FiveOption forFingers(int count) {
            return switch (count) {
                case 1 -> NEXT_PAGE;
                case 2 -> PREV_PAGE;
                case 3 -> TOGGLE_ZOOM;
                case 4 -> TOGGLE_AUTO_SCROLL;
                case 5 -> OVERVIEW_EXIT;
                default -> null;
            };
        }
    }

    public record FiveOptionResult(
            FiveOption activeOption,
            FiveOption firedOption,
            int fingerCount,
            double holdProgress
    ) {
    }

    private static final long FINGER_HOLD_MS = 420L;
    private static final long FINGER_COOLDOWN_MS = 650L;

    private CommandId hoveredCommand = null;
    private long hoverStartMs = 0L;
    private boolean dwellFiredForCurrentHover = false;
    private long lastTriggerMs = 0L;

    private int candidateFingers = 0;
    private long fingerHoldStartMs = 0L;
    private boolean fingerFiredForHold = false;
    private long lastFingerTriggerMs = 0L;

    private int pulseSector = -1;
    private long pulseUntilMs = 0L;
    private String centerStatusText = "READY";
    private long centerStatusUntilMs = 0L;

    public void reset() {
        hoveredCommand = null;
        hoverStartMs = 0L;
        dwellFiredForCurrentHover = false;
        resetFiveOptionHold();
    }

    public void resetFiveOptionHold() {
        candidateFingers = 0;
        fingerHoldStartMs = 0L;
        fingerFiredForHold = false;
    }

    public FiveOptionResult updateFiveOption(
            int extendedFingers,
            Point2D.Double ignoredUV,
            boolean ignoredImmediateTrigger,
            long nowMs
    ) {
        return updateFiveOption(extendedFingers, nowMs);
    }

    /**
     * Evaluates the 5-option Palm AR menu strictly by debounced extended finger count (1..5),
     * suppressing pinch triggers and raycast UV hover hits to eliminate gesture cross-talk.
     */
    public FiveOptionResult updateFiveOption(int extendedFingers, long nowMs) {
        int clampedFingers = Math.max(0, Math.min(5, extendedFingers));

        if (clampedFingers != candidateFingers) {
            candidateFingers = clampedFingers;
            fingerHoldStartMs = nowMs;
            fingerFiredForHold = false;
        }

        FiveOption activeOpt = FiveOption.forFingers(candidateFingers);
        FiveOption firedOpt = null;
        double progress = 0.0;
        boolean inCooldown = (nowMs - lastFingerTriggerMs) < FINGER_COOLDOWN_MS;

        if (activeOpt != null) {
            long heldMs = Math.max(0L, nowMs - fingerHoldStartMs);
            progress = Math.min(1.0, (double) heldMs / FINGER_HOLD_MS);
            if (!inCooldown && progress >= 1.0 && !fingerFiredForHold) {
                firedOpt = activeOpt;
                fingerFiredForHold = true;
                lastFingerTriggerMs = nowMs;
                pulseSector = activeOpt.getFingerNumber() - 1;
                pulseUntilMs = nowMs + PULSE_DURATION_MS;
                centerStatusText = "[" + activeOpt.getFingerNumber() + "] " + activeOpt.getTitle();
                centerStatusUntilMs = nowMs + 1100L;
            }
        }

        return new FiveOptionResult(activeOpt, firedOpt, candidateFingers, progress);
    }

    public DeckResult update(
            Point2D.Double localUV,
            boolean immediateTrigger,
            String immediateKind,
            long nowMs
    ) {
        CommandId target = resolveCommand(localUV);

        if (target != hoveredCommand) {
            hoveredCommand = target;
            hoverStartMs = nowMs;
            dwellFiredForCurrentHover = false;
        }

        double dwellProgress = 0.0;
        CommandId fired = null;
        String method = null;
        boolean inCooldown = (nowMs - lastTriggerMs) < COOLDOWN_MS;

        if (hoveredCommand != null) {
            long heldMs = Math.max(0L, nowMs - hoverStartMs);
            dwellProgress = Math.min(1.0, (double) heldMs / DWELL_DURATION_MS);

            if (!inCooldown) {
                if (immediateTrigger) {
                    fired = hoveredCommand;
                    method = immediateKind;
                } else if (dwellProgress >= 1.0 && !dwellFiredForCurrentHover) {
                    fired = hoveredCommand;
                    method = "dwell";
                    dwellFiredForCurrentHover = true;
                }
            }

            if (fired != null) {
                lastTriggerMs = nowMs;
                dwellFiredForCurrentHover = true;
                pulseSector = fired.getSectorIndex();
                pulseUntilMs = nowMs + PULSE_DURATION_MS;
                centerStatusText = fired.getLabel();
                centerStatusUntilMs = nowMs + 1200L;
            }
        }

        return new DeckResult(hoveredCommand, fired, method, dwellProgress);
    }

    public void render(
            BufferedImage img,
            DeckResult result,
            Point2D.Double localUV,
            boolean clutchPaused,
            long nowMs
    ) {
        Graphics2D g2 = img.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        g2.setComposite(AlphaComposite.Clear);
        g2.fillRect(0, 0, DECK_SIZE, DECK_SIZE);
        g2.setComposite(AlphaComposite.SrcOver);

        double cx = DECK_SIZE * 0.5;
        double cy = DECK_SIZE * 0.5;
        double innerR = 68.0;
        double outerR = 232.0;

        // Outer hexagonal cyber halo
        drawHexagon(g2, cx, cy, 248.0, new Color(10, 18, 34, 140), new Color(56, 189, 248, 120), 2.0f);
        drawHexagon(g2, cx, cy, 238.0, null, new Color(59, 130, 246, 95), 1.2f);

        // 6 radial sectors starting at top (-120 deg to -60 deg clockwise in standard screen coords)
        // Note: Java2D Arc2D uses counter-clockwise angles with 0 = East, 90 = North.
        // We map screen angle thetaDeg (0=East, 90=South, -90=North) -> Arc2D start = -thetaEnd.
        for (int idx = 0; idx < 6; idx++) {
            double startScreenDeg = -120.0 + idx * 60.0;
            double endScreenDeg = startScreenDeg + 60.0;

            boolean sectorHovered = result.hoveredCommand() != null
                    && result.hoveredCommand().getSectorIndex() == idx;
            boolean pulsing = (pulseSector == idx) && nowMs < pulseUntilMs;
            double pulseExpand = pulsing ? 8.0 * ((double) (pulseUntilMs - nowMs) / PULSE_DURATION_MS) : 0.0;

            double rIn = innerR + 4.0;
            double rOut = outerR + pulseExpand;

            Shape wedge = createWedgeRing(cx, cy, rIn, rOut, startScreenDeg + 2.5, endScreenDeg - 2.5);

            Color accent = switch (idx) {
                case 3 -> clutchPaused ? AMBER : GREEN;
                case 1, 2 -> CYAN;
                default -> NEON_BLUE;
            };

            g2.setColor(pulsing
                    ? new Color(GREEN.getRed(), GREEN.getGreen(), GREEN.getBlue(), 145)
                    : (sectorHovered
                    ? new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 88)
                    : BACK_DARK));
            g2.fill(wedge);

            g2.setStroke(new BasicStroke(pulsing ? 3.2f : (sectorHovered ? 2.4f : 1.4f)));
            g2.setColor(pulsing ? GREEN : (sectorHovered ? CYAN : new Color(56, 189, 248, 115)));
            g2.draw(wedge);

            // Highlight active split half for dual-action sectors (1=VOL, 2=SLIDE, 4=SNAP)
            if (sectorHovered && (idx == 1 || idx == 2 || idx == 4) && result.hoveredCommand() != null) {
                boolean firstHalf = isFirstHalfCommand(result.hoveredCommand());
                double subStart = firstHalf ? startScreenDeg + 2.5 : startScreenDeg + 30.0;
                double subEnd = firstHalf ? startScreenDeg + 30.0 : endScreenDeg - 2.5;
                Shape subWedge = createWedgeRing(cx, cy, rIn + 2, rOut - 2, subStart, subEnd);
                g2.setColor(new Color(56, 189, 248, 75));
                g2.fill(subWedge);
            }

            drawSectorContent(g2, cx, cy, (rIn + rOut) * 0.5, startScreenDeg + 30.0, idx, clutchPaused, sectorHovered, result.hoveredCommand());
        }

        // Center hub + dwell ring
        g2.setColor(new Color(8, 14, 28, 235));
        g2.fill(new Ellipse2D.Double(cx - innerR, cy - innerR, innerR * 2, innerR * 2));
        g2.setStroke(new BasicStroke(2.0f));
        g2.setColor(clutchPaused ? AMBER : GREEN);
        g2.draw(new Ellipse2D.Double(cx - innerR, cy - innerR, innerR * 2, innerR * 2));

        // 400ms dwell progress ring around center hub
        if (result.hoveredCommand() != null && result.dwellProgress() > 0.02) {
            g2.setStroke(new BasicStroke(4.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.setColor(result.dwellProgress() >= 1.0 ? GREEN : CYAN);
            g2.draw(new Arc2D.Double(
                    cx - innerR - 3, cy - innerR - 3,
                    (innerR + 3) * 2, (innerR + 3) * 2,
                    90.0, -360.0 * result.dwellProgress(), Arc2D.OPEN
            ));
        }

        // Center hub text
        g2.setFont(new Font("Monospaced", Font.BOLD, 11));
        g2.setColor(clutchPaused ? AMBER : GREEN);
        String clutchTitle = clutchPaused ? "OS: PAUSED" : "OS: LIVE";
        FontMetrics fm1 = g2.getFontMetrics();
        g2.drawString(clutchTitle, (int) (cx - fm1.stringWidth(clutchTitle) / 2.0), (int) (cy - 10));

        String sub = nowMs < centerStatusUntilMs
                ? centerStatusText
                : (result.hoveredCommand() != null ? result.hoveredCommand().getLabel() : "PALM DECK");
        g2.setFont(new Font("SansSerif", Font.BOLD, 12));
        g2.setColor(TEXT_LIGHT);
        FontMetrics fm2 = g2.getFontMetrics();
        g2.drawString(sub, (int) (cx - fm2.stringWidth(sub) / 2.0), (int) (cy + 12));

        g2.setFont(new Font("Monospaced", Font.PLAIN, 9));
        g2.setColor(TEXT_MUTED);
        String hint = result.hoveredCommand() != null ? "Dwell 400ms or Tap" : "Hover Sector";
        FontMetrics fm3 = g2.getFontMetrics();
        g2.drawString(hint, (int) (cx - fm3.stringWidth(hint) / 2.0), (int) (cy + 29));

        // Local pointer indicator inside the projected deck
        if (localUV != null) {
            double px = localUV.x * DECK_SIZE;
            double py = localUV.y * DECK_SIZE;
            g2.setColor(GREEN);
            g2.setStroke(new BasicStroke(2.2f));
            g2.drawOval((int) px - 10, (int) py - 10, 20, 20);
            g2.fillOval((int) px - 3, (int) py - 3, 6, 6);
        }

        g2.dispose();
    }

    public void renderFiveOption(
            BufferedImage img,
            FiveOptionResult result,
            boolean zoomExpanded,
            boolean autoScrollActive,
            long nowMs
    ) {
        Graphics2D g2 = img.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        g2.setComposite(AlphaComposite.Clear);
        g2.fillRect(0, 0, DECK_SIZE, DECK_SIZE);
        g2.setComposite(AlphaComposite.SrcOver);

        double cx = DECK_SIZE * 0.5;
        double cy = DECK_SIZE * 0.5;
        double innerR = 72.0;
        double outerR = 236.0;

        drawHexagon(g2, cx, cy, 248.0, new Color(10, 18, 34, 155), new Color(56, 189, 248, 130), 2.0f);

        FiveOption[] options = FiveOption.values();
        for (int idx = 0; idx < 5; idx++) {
            FiveOption opt = options[idx];
            double startScreenDeg = -126.0 + idx * 72.0;
            double endScreenDeg = startScreenDeg + 72.0;

            boolean selected = result.activeOption() == opt;
            boolean pulsing = (pulseSector == idx) && nowMs < pulseUntilMs;
            double pulseExpand = pulsing ? 8.0 * ((double) (pulseUntilMs - nowMs) / PULSE_DURATION_MS) : 0.0;

            double rIn = innerR + 4.0;
            double rOut = outerR + pulseExpand;
            Shape wedge = createWedgeRing(cx, cy, rIn, rOut, startScreenDeg + 2.5, endScreenDeg - 2.5);

            Color accent = switch (opt) {
                case TOGGLE_ZOOM -> zoomExpanded ? GREEN : CYAN;
                case TOGGLE_AUTO_SCROLL -> autoScrollActive ? GREEN : AMBER;
                case OVERVIEW_EXIT -> new Color(248, 113, 113);
                default -> CYAN;
            };

            g2.setColor(pulsing
                    ? new Color(GREEN.getRed(), GREEN.getGreen(), GREEN.getBlue(), 155)
                    : (selected
                    ? new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 95)
                    : BACK_DARK));
            g2.fill(wedge);

            g2.setStroke(new BasicStroke(pulsing ? 3.2f : (selected ? 2.6f : 1.4f)));
            g2.setColor(pulsing ? GREEN : (selected ? GREEN : new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 130)));
            g2.draw(wedge);

            double midRad = Math.toRadians(startScreenDeg + 36.0);
            double midR = (rIn + rOut) * 0.52;
            double sx = cx + Math.cos(midRad) * midR;
            double sy = cy + Math.sin(midRad) * midR;

            g2.setFont(new Font("Monospaced", Font.BOLD, 18));
            g2.setColor(selected || pulsing ? TEXT_LIGHT : accent);
            String numTag = "[" + opt.getFingerNumber() + "]";
            FontMetrics nfm = g2.getFontMetrics();
            g2.drawString(numTag, (int) (sx - nfm.stringWidth(numTag) / 2.0), (int) (sy - 8));

            g2.setFont(new Font("Monospaced", Font.BOLD, 11));
            g2.setColor(TEXT_LIGHT);
            FontMetrics lfm = g2.getFontMetrics();
            g2.drawString(opt.getTitle(), (int) (sx - lfm.stringWidth(opt.getTitle()) / 2.0), (int) (sy + 12));

            g2.setFont(new Font("Monospaced", Font.PLAIN, 9));
            g2.setColor(selected ? GREEN : TEXT_MUTED);
            FontMetrics hfm = g2.getFontMetrics();
            g2.drawString(opt.getHint(), (int) (sx - hfm.stringWidth(opt.getHint()) / 2.0), (int) (sy + 26));
        }

        // Center hub + finger-count hold progress ring
        g2.setColor(new Color(8, 14, 28, 240));
        g2.fill(new Ellipse2D.Double(cx - innerR, cy - innerR, innerR * 2, innerR * 2));
        g2.setStroke(new BasicStroke(2.2f));
        g2.setColor(result.fingerCount() > 0 ? GREEN : CYAN);
        g2.draw(new Ellipse2D.Double(cx - innerR, cy - innerR, innerR * 2, innerR * 2));

        if (result.activeOption() != null && result.holdProgress() > 0.02) {
            g2.setStroke(new BasicStroke(4.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.setColor(result.holdProgress() >= 1.0 ? GREEN : CYAN);
            g2.draw(new Arc2D.Double(
                    cx - innerR - 4, cy - innerR - 4,
                    (innerR + 4) * 2, (innerR + 4) * 2,
                    90.0, -360.0 * result.holdProgress(), Arc2D.OPEN
            ));
        }

        g2.setFont(new Font("Monospaced", Font.BOLD, 12));
        g2.setColor(CYAN);
        String fingerBadge = "FINGERS: " + result.fingerCount();
        FontMetrics fmb = g2.getFontMetrics();
        g2.drawString(fingerBadge, (int) (cx - fmb.stringWidth(fingerBadge) / 2.0), (int) (cy - 12));

        String centerMain = nowMs < centerStatusUntilMs
                ? centerStatusText
                : (result.activeOption() != null
                ? ("[" + result.activeOption().getFingerNumber() + "] " + result.activeOption().getTitle())
                : "SHOW 1-5");
        g2.setFont(new Font("SansSerif", Font.BOLD, 12));
        g2.setColor(TEXT_LIGHT);
        FontMetrics fmc = g2.getFontMetrics();
        g2.drawString(centerMain, (int) (cx - fmc.stringWidth(centerMain) / 2.0), (int) (cy + 10));

        g2.setFont(new Font("Monospaced", Font.PLAIN, 9));
        g2.setColor(TEXT_MUTED);
        String hint = "Hold 1-5 Fingers to Pick";
        FontMetrics fmh = g2.getFontMetrics();
        g2.drawString(hint, (int) (cx - fmh.stringWidth(hint) / 2.0), (int) (cy + 28));

        g2.dispose();
    }

    private static CommandId resolveCommand(Point2D.Double localUV) {
        if (localUV == null) {
            return null;
        }
        double dx = localUV.x - 0.5;
        double dy = localUV.y - 0.5;
        double rNorm = Math.hypot(dx, dy) * 2.0; // 1.0 = edge of deck
        if (rNorm < 0.25 || rNorm > 1.08) {
            return null;
        }

        double deg = Math.toDegrees(Math.atan2(dy, dx)); // -180..180, 0=East, -90=North
        if (deg < -120.0) {
            deg += 360.0;
        }
        // Now deg is in [-120, 240)
        int sector = (int) Math.floor((deg + 120.0) / 60.0);
        double offsetInSector = (deg + 120.0) - sector * 60.0;
        boolean firstHalf = offsetInSector < 30.0;

        return switch (sector) {
            case 0 -> CommandId.PLAY_PAUSE;
            case 1 -> firstHalf ? CommandId.VOL_UP : CommandId.VOL_DOWN;
            case 2 -> firstHalf ? CommandId.PREV_SLIDE : CommandId.NEXT_SLIDE;
            case 3 -> CommandId.CLUTCH_TOGGLE;
            case 4 -> firstHalf ? CommandId.SNAP_RIGHT : CommandId.SNAP_LEFT;
            case 5 -> CommandId.FOCUS_DESKTOP;
            default -> null;
        };
    }

    private static boolean isFirstHalfCommand(CommandId id) {
        return id == CommandId.VOL_UP || id == CommandId.PREV_SLIDE || id == CommandId.SNAP_RIGHT;
    }

    private static Shape createWedgeRing(
            double cx, double cy, double rIn, double rOut, double startScreenDeg, double endScreenDeg
    ) {
        double extent = endScreenDeg - startScreenDeg;
        double arcStart = -endScreenDeg;
        Arc2D.Double outer = new Arc2D.Double(cx - rOut, cy - rOut, rOut * 2, rOut * 2, arcStart, extent, Arc2D.PIE);
        Area area = new Area(outer);
        area.subtract(new Area(new Ellipse2D.Double(cx - rIn, cy - rIn, rIn * 2, rIn * 2)));
        return area;
    }

    private static void drawHexagon(
            Graphics2D g2, double cx, double cy, double radius, Color fill, Color stroke, float width
    ) {
        Path2D.Double hex = new Path2D.Double();
        for (int i = 0; i < 6; i++) {
            double ang = Math.toRadians(-90 + i * 60);
            double x = cx + Math.cos(ang) * radius;
            double y = cy + Math.sin(ang) * radius;
            if (i == 0) {
                hex.moveTo(x, y);
            } else {
                hex.lineTo(x, y);
            }
        }
        hex.closePath();
        if (fill != null) {
            g2.setColor(fill);
            g2.fill(hex);
        }
        if (stroke != null) {
            g2.setColor(stroke);
            g2.setStroke(new BasicStroke(width));
            g2.draw(hex);
        }
    }

    private static void drawSectorContent(
            Graphics2D g2,
            double cx,
            double cy,
            double midR,
            double midScreenDeg,
            int sectorIdx,
            boolean clutchPaused,
            boolean hovered,
            CommandId hoveredCmd
    ) {
        double rad = Math.toRadians(midScreenDeg);
        double sx = cx + Math.cos(rad) * midR;
        double sy = cy + Math.sin(rad) * midR;

        String icon;
        String label1;
        String label2 = null;

        switch (sectorIdx) {
            case 0 -> {
                icon = "⏯";
                label1 = "PLAY / PAUSE";
            }
            case 1 -> {
                icon = "🔊";
                label1 = "VOL +  |  VOL −";
                label2 = hovered && hoveredCmd != null ? "→ " + hoveredCmd.getLabel() : "Upper + / Lower −";
            }
            case 2 -> {
                icon = "⇳";
                label1 = "PREV  |  NEXT";
                label2 = hovered && hoveredCmd != null ? "→ " + hoveredCmd.getLabel() : "PageUp / PageDn";
            }
            case 3 -> {
                icon = clutchPaused ? "⏸" : "⚡";
                label1 = clutchPaused ? "ARM CLUTCH" : "PAUSE CLUTCH";
                label2 = clutchPaused ? "Currently PAUSED" : "Currently LIVE";
            }
            case 4 -> {
                icon = "◫";
                label1 = "SNAP L  |  R";
                label2 = hovered && hoveredCmd != null ? "→ " + hoveredCmd.getLabel() : "Tile Window";
            }
            default -> {
                icon = "▣";
                label1 = "DESKTOP";
                label2 = "Super + D";
            }
        }

        g2.setFont(new Font("SansSerif", Font.BOLD, 19));
        g2.setColor(hovered ? TEXT_LIGHT : CYAN);
        FontMetrics fmIcon = g2.getFontMetrics();
        g2.drawString(icon, (int) (sx - fmIcon.stringWidth(icon) / 2.0), (int) (sy - 8));

        g2.setFont(new Font("Monospaced", Font.BOLD, 11));
        g2.setColor(TEXT_LIGHT);
        FontMetrics fm1 = g2.getFontMetrics();
        g2.drawString(label1, (int) (sx - fm1.stringWidth(label1) / 2.0), (int) (sy + 12));

        if (label2 != null) {
            g2.setFont(new Font("Monospaced", Font.PLAIN, 9));
            g2.setColor(hovered ? GREEN : TEXT_MUTED);
            FontMetrics fm2 = g2.getFontMetrics();
            g2.drawString(label2, (int) (sx - fm2.stringWidth(label2) / 2.0), (int) (sy + 26));
        }
    }
}

