/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.ui;

import com.airhud.engine.HandPipeline;
import com.airhud.model.Point3D;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.List;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/**
 * Compact floating corner HUD overlay shown when REAL_DESKTOP mode is active.
 * Displays a mirrored webcam/hand thumbnail, live tracking heartbeat, active gesture label,
 * and clutch status (PAUSED in amber / LIVE in green), plus quick restore and iconify controls.
 */
public final class MiniHudPanel extends JPanel {
    private static final long serialVersionUID = 1L;

    private static final Color BG_PANEL = new Color(10, 16, 29);
    private static final Color THUMB_BG = new Color(16, 25, 44);
    private static final Color BORDER_CYAN = new Color(56, 189, 248, 120);
    private static final Color AMBER = new Color(245, 158, 11);
    private static final Color GREEN = new Color(52, 211, 153);
    private static final Color CYAN = new Color(56, 189, 248);
    private static final Color TEXT_LIGHT = new Color(238, 246, 255);
    private static final Color TEXT_MUTED = new Color(147, 167, 194);

    private static final int[][] HAND_CONNECTIONS = {
            {0, 1}, {1, 2}, {2, 3}, {3, 4},
            {0, 5}, {5, 6}, {6, 7}, {7, 8},
            {5, 9}, {9, 10}, {10, 11}, {11, 12},
            {9, 13}, {13, 14}, {14, 15}, {15, 16},
            {13, 17}, {17, 18}, {18, 19}, {19, 20},
            {0, 17}
    };

    private static final Rectangle2D.Double CLUTCH_PILL = new Rectangle2D.Double(96, 37, 164, 24);
    private static final Rectangle2D.Double MINIMIZE_BTN = new Rectangle2D.Double(220, 8, 18, 18);
    private static final Rectangle2D.Double RESTORE_BTN = new Rectangle2D.Double(242, 8, 18, 18);

    private final transient VirtualOsPanel osPanel;
    private transient Point dragOffset = null;
    private boolean dragged = false;

    public MiniHudPanel(
            VirtualOsPanel osPanel,
            Runnable onRestoreVirtualOs,
            Runnable onMinimize
    ) {
        this.osPanel = osPanel;
        setDoubleBuffered(true);
        setOpaque(true);
        setBackground(BG_PANEL);
        setPreferredSize(new Dimension(270, 92));
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                dragOffset = e.getPoint();
                dragged = false;
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (dragOffset != null) {
                    var window = SwingUtilities.getWindowAncestor(MiniHudPanel.this);
                    if (window != null) {
                        Point screen = e.getLocationOnScreen();
                        window.setLocation(screen.x - dragOffset.x, screen.y - dragOffset.y);
                        dragged = true;
                    }
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (dragged) {
                    dragOffset = null;
                    return;
                }
                double x = e.getX();
                double y = e.getY();
                if (MINIMIZE_BTN.contains(x, y)) {
                    onMinimize.run();
                } else if (CLUTCH_PILL.contains(x, y)) {
                    osPanel.toggleClutchPaused();
                } else if (RESTORE_BTN.contains(x, y) || SwingUtilities.isLeftMouseButton(e)) {
                    onRestoreVirtualOs.run();
                }
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        int w = getWidth();
        int h = getHeight();
        boolean paused = osPanel.isClutchPaused();
        Color statusColor = paused ? AMBER : GREEN;

        // Opaque dark panel border
        g2.setColor(BG_PANEL);
        g2.fillRect(0, 0, w, h);
        g2.setColor(paused ? new Color(245, 158, 11, 180) : new Color(52, 211, 153, 190));
        g2.setStroke(new BasicStroke(1.6f));
        g2.drawRoundRect(1, 1, w - 3, h - 3, 12, 12);

        // Left: Mirrored webcam thumbnail + hand skeleton
        drawThumbnail(g2, 10, 10, 76, 72, statusColor);

        // Top-right mini buttons: Minimize (_) & Restore (⤢)
        drawMiniIconBtn(g2, MINIMIZE_BTN, "—");
        drawMiniIconBtn(g2, RESTORE_BTN, "⤢");

        // Top-left text: Gesture + Live Heartbeat dot
        long now = System.currentTimeMillis();
        long ageMs = now - osPanel.getLastBridgePacketMs();
        boolean connected = osPanel.isBridgeConnected();
        boolean fresh = connected && ageMs < 1500;
        boolean hasHand = osPanel.getLatestPrimary() != null;

        Color hbColor = !connected ? AMBER : (!fresh ? AMBER : (hasHand ? GREEN : CYAN));
        g2.setColor(hbColor);
        g2.fillOval(96, 13, 8, 8);

        String gesture = formatGestureLabel(osPanel.getGestureBadge(), paused);
        g2.setFont(new Font("SansSerif", Font.BOLD, 12));
        g2.setColor(TEXT_LIGHT);
        g2.drawString(gesture, 109, 22);

        // Heartbeat rate / status beside gesture
        String hbText = !connected ? "OFFLINE"
                : (!fresh ? "STALLED" : (hasHand ? String.format("%.0fHz", Math.max(1.0, osPanel.getBridgeFps())) : "NO HAND"));
        g2.setFont(new Font("Monospaced", Font.BOLD, 10));
        g2.setColor(hbColor);
        g2.drawString(hbText, 166, 22);

        // Middle: Clutch status pill (PAUSED in amber / LIVE in green)
        g2.setColor(new Color(statusColor.getRed(), statusColor.getGreen(), statusColor.getBlue(), 42));
        g2.fill(new RoundRectangle2D.Double(CLUTCH_PILL.x, CLUTCH_PILL.y, CLUTCH_PILL.width, CLUTCH_PILL.height, 10, 10));
        g2.setColor(statusColor);
        g2.setStroke(new BasicStroke(1.2f));
        g2.draw(new RoundRectangle2D.Double(CLUTCH_PILL.x, CLUTCH_PILL.y, CLUTCH_PILL.width, CLUTCH_PILL.height, 10, 10));

        g2.fillOval((int) CLUTCH_PILL.x + 10, (int) CLUTCH_PILL.y + 8, 8, 8);
        g2.setFont(new Font("Monospaced", Font.BOLD, 11));
        String clutchLabel = paused ? "PAUSED (Space/P)" : "LIVE • OS ACTIVE";
        g2.drawString(clutchLabel, (int) CLUTCH_PILL.x + 24, (int) CLUTCH_PILL.y + 16);

        // Bottom: Voice dictation readiness indicator, Active OS macro banner OR restore hint
        String macro = osPanel.getLastMacroBanner();
        if (osPanel.isVoiceDictationActive()) {
            g2.setColor(new Color(244, 63, 94, 52));
            g2.fillRoundRect(94, 65, 168, 19, 6, 6);
            g2.setFont(new Font("Monospaced", Font.BOLD, 10));
            g2.setColor(new Color(244, 63, 94));
            g2.drawString("🎙 VOICE DICTATION READY", 99, 78);
        } else if (macro != null && now < osPanel.getLastMacroBannerUntilMs()) {
            g2.setColor(new Color(56, 189, 248, 36));
            g2.fillRoundRect(94, 65, 168, 19, 6, 6);
            g2.setFont(new Font("Monospaced", Font.BOLD, 10));
            g2.setColor(GREEN);
            g2.drawString("▶ " + macro, 99, 78);
        } else {
            g2.setFont(new Font("Monospaced", Font.PLAIN, 10));
            g2.setColor(TEXT_MUTED);
            g2.drawString("Click HUD or G: Virtual OS", 96, 78);
        }

        g2.dispose();
    }

    private void drawThumbnail(Graphics2D g2, int x, int y, int w, int h, Color accent) {
        Shape oldClip = g2.getClip();
        RoundRectangle2D.Double box = new RoundRectangle2D.Double(x, y, w, h, 10, 10);
        g2.setColor(THUMB_BG);
        g2.fill(box);
        g2.setClip(box);

        BufferedImage thumb = osPanel.getLatestThumbnail();
        if (thumb != null) {
            g2.drawImage(thumb, x, y, w, h, null);
        } else {
            g2.setColor(new Color(56, 189, 248, 22));
            for (int gx = x; gx < x + w; gx += 16) {
                g2.drawLine(gx, y, gx, y + h);
            }
            for (int gy = y; gy < y + h; gy += 16) {
                g2.drawLine(x, gy, x + w, gy);
            }
        }

        HandPipeline.ProcessedHand primary = osPanel.getLatestPrimary();
        if (primary != null) {
            List<Point3D> pts = primary.hand().rawCanvasPoints();
            double refW = Math.max(osPanel.getLastProjectWidth(), 1280.0);
            double refH = Math.max(osPanel.getLastProjectHeight(), 720.0);
            if (pts.size() >= 21) {
                g2.setColor(new Color(56, 189, 248, 190));
                g2.setStroke(new BasicStroke(1.2f));
                for (int[] conn : HAND_CONNECTIONS) {
                    int ax = x + (int) ((pts.get(conn[0]).x() / refW) * w);
                    int ay = y + (int) ((pts.get(conn[0]).y() / refH) * h);
                    int bx = x + (int) ((pts.get(conn[1]).x() / refW) * w);
                    int by = y + (int) ((pts.get(conn[1]).y() / refH) * h);
                    g2.drawLine(ax, ay, bx, by);
                }
                int ix = x + (int) ((primary.hand().indexTip().x() / refW) * w);
                int iy = y + (int) ((primary.hand().indexTip().y() / refH) * h);
                g2.setColor(accent);
                g2.fillOval(ix - 3, iy - 3, 6, 6);
            }
        } else if (thumb == null) {
            g2.setFont(new Font("Monospaced", Font.BOLD, 9));
            g2.setColor(TEXT_MUTED);
            FontMetrics fm = g2.getFontMetrics();
            String msg = osPanel.isBridgeConnected() ? "NO HAND" : "CAM WAIT";
            g2.drawString(msg, x + (w - fm.stringWidth(msg)) / 2, y + h / 2 + 3);
        }

        g2.setClip(oldClip);
        g2.setColor(BORDER_CYAN);
        g2.setStroke(new BasicStroke(1.0f));
        g2.draw(box);
    }

    private static void drawMiniIconBtn(Graphics2D g2, Rectangle2D.Double r, String label) {
        g2.setColor(new Color(255, 255, 255, 24));
        g2.fill(new RoundRectangle2D.Double(r.x, r.y, r.width, r.height, 6, 6));
        g2.setFont(new Font("Monospaced", Font.BOLD, 11));
        g2.setColor(TEXT_MUTED);
        FontMetrics fm = g2.getFontMetrics();
        g2.drawString(label, (int) (r.getCenterX() - fm.stringWidth(label) / 2.0), (int) (r.y + 13));
    }

    private static String formatGestureLabel(String rawBadge, boolean paused) {
        if (paused) {
            return "Paused";
        }
        if (rawBadge == null || rawBadge.isBlank()) {
            return "Hover";
        }
        String lower = rawBadge.toLowerCase();
        if (lower.contains("scroll")) {
            return "Scroll";
        }
        if (lower.contains("click") || lower.contains("press")) {
            return "Click";
        }
        if (lower.contains("zoom")) {
            return "Zoom";
        }
        if (lower.contains("voice")) {
            return "Voice";
        }
        if (lower.contains("swipe")) {
            return "Swipe";
        }
        return "Hover";
    }
}
