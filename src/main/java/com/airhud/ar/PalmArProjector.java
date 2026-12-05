/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.ar;

import com.airhud.model.PalmFrame;
import com.airhud.model.Point3D;
import com.airhud.model.SmoothedHand;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.GeneralPath;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.util.List;

/**
 * 3D-to-2D spatial perspective projection engine anchoring the Virtual OS panel
 * ~4.0 cm above an open palm along its surface normal, with Smart Focus auto-scaling
 * (1.0x -> 1.8x), subdivided perspective image warping, inverse homography hit-testing,
 * and 3D coordinate gimbal + tether visualization.
 */
public final class PalmArProjector {
    public static final int PANEL_WIDTH = 680;
    public static final int PANEL_HEIGHT = 440;
    private static final double ELEVATION_METERS = 0.04;
    private static final int MESH_COLS = 8;
    private static final int MESH_ROWS = 5;

    public record ProjectedQuad(
            Point2D.Double[] corners, // TL, TR, BR, BL in Swing viewport pixels
            Point2D.Double palmOriginScreen,
            Point2D.Double wristScreen,
            Point2D.Double elevatedCenterScreen,
            Point2D.Double axisXEnd,
            Point2D.Double axisYEnd,
            Point2D.Double axisZEnd,
            double facingDot,
            double expansion,
            double jitterPx,
            Point3D[] cornersRel3D,
            double focalPx
    ) {
    }

    private double smoothedExpansion = 1.0;
    private Point2D.Double smoothedAnchor = null;
    private Point3D smoothedNormal = null;
    private Point3D smoothedUp = null;
    private Point2D.Double prevCenter = null;

    public void reset() {
        smoothedExpansion = 1.0;
        smoothedAnchor = null;
        smoothedNormal = null;
        smoothedUp = null;
        prevCenter = null;
    }

    public ProjectedQuad project(SmoothedHand anchorHand, PalmFrame rawFrame, int viewW, int viewH) {
        return project(anchorHand, rawFrame, viewW, viewH, PANEL_WIDTH, PANEL_HEIGHT);
    }

    public ProjectedQuad project(
            SmoothedHand anchorHand,
            PalmFrame rawFrame,
            int viewW,
            int viewH,
            int targetPanelW,
            int targetPanelH
    ) {
        PalmFrame frame = rawFrame != null ? rawFrame : fallbackPalmFrame(anchorHand);

        Point2D.Double rawAnchor = new Point2D.Double(
                (anchorHand.wrist().x() + anchorHand.middleMcp().x()) * 0.5,
                (anchorHand.wrist().y() + anchorHand.middleMcp().y()) * 0.5
        );
        if (smoothedAnchor == null) {
            smoothedAnchor = rawAnchor;
        } else {
            smoothedAnchor = new Point2D.Double(
                    smoothedAnchor.x + 0.34 * (rawAnchor.x - smoothedAnchor.x),
                    smoothedAnchor.y + 0.34 * (rawAnchor.y - smoothedAnchor.y)
            );
        }

        // Mirror world basis X to match horizontally mirrored webcam feed,
        // and apply 1.65x tilt gain so pitch/yaw/roll foreshortening is clearly visible.
        Point3D rawMirN = normalize(new Point3D(-frame.normal().x(), frame.normal().y(), frame.normal().z()));
        Point3D mirN = normalize(new Point3D(
                rawMirN.x() * 1.65,
                rawMirN.y() * 1.65,
                rawMirN.z()
        ));
        Point3D mirU = normalize(new Point3D(-frame.up().x(), frame.up().y(), frame.up().z()));

        smoothedNormal = smoothedNormal == null ? mirN : normalize(lerp3(smoothedNormal, mirN, 0.30));
        smoothedUp = smoothedUp == null ? mirU : normalize(lerp3(smoothedUp, mirU, 0.30));

        // Re-orthogonalize screen-right R = normalize(U x N) so UI stays left-to-right readable
        Point3D n = smoothedNormal;
        Point3D r = normalize(cross(smoothedUp, n));
        Point3D u = normalize(cross(n, r));

        // Smart Focus auto-scale when palm tilts directly toward camera (-Z)
        double facingDot = clamp(-rawMirN.z(), 0.0, 1.0);
        double targetExp = facingDot > 0.75
                ? 1.0 + 0.8 * clamp((facingDot - 0.75) / 0.22, 0.0, 1.0)
                : 1.0;
        smoothedExpansion += 0.14 * (targetExp - smoothedExpansion);

        double palmMeters = Math.max(frame.palmScaleMeters(), 0.065);
        double pxPerMeter = clamp(anchorHand.handSizePx() / palmMeters, 1500.0, 5400.0);
        double focalPx = Math.max(viewW * 0.50, 480.0);

        double elevPx = ELEVATION_METERS * pxPerMeter * 1.35;
        Point3D centerRel = new Point3D(n.x() * elevPx, n.y() * elevPx, n.z() * elevPx);

        double halfW = clamp(palmMeters * 1.65 * pxPerMeter * smoothedExpansion, 135.0, viewW * 0.42);
        double halfH = halfW * ((double) targetPanelH / Math.max(targetPanelW, 1));

        // 4 corners in relative 3D pixel space: TL, TR, BR, BL
        Point3D[] corners3D = new Point3D[]{
                add(centerRel, add(scale(r, -halfW), scale(u, halfH))),
                add(centerRel, add(scale(r, halfW), scale(u, halfH))),
                add(centerRel, add(scale(r, halfW), scale(u, -halfH))),
                add(centerRel, add(scale(r, -halfW), scale(u, -halfH)))
        };

        Point2D.Double[] corners2D = new Point2D.Double[4];
        for (int i = 0; i < 4; i++) {
            corners2D[i] = projectPoint(smoothedAnchor, corners3D[i], focalPx);
        }

        Point2D.Double elevated2D = projectPoint(smoothedAnchor, centerRel, focalPx);
        double jitterPx = prevCenter == null ? 0.0 : prevCenter.distance(elevated2D);
        prevCenter = elevated2D;

        double axisLen = 54.0;
        Point2D.Double axisX = projectPoint(smoothedAnchor, scale(r, axisLen), focalPx);
        Point2D.Double axisY = projectPoint(smoothedAnchor, scale(u, axisLen), focalPx);
        Point2D.Double axisZ = projectPoint(smoothedAnchor, scale(n, axisLen), focalPx);

        return new ProjectedQuad(
                corners2D,
                smoothedAnchor,
                new Point2D.Double(anchorHand.wrist().x(), anchorHand.wrist().y()),
                elevated2D,
                axisX,
                axisY,
                axisZ,
                facingDot,
                smoothedExpansion,
                jitterPx,
                corners3D,
                focalPx
        );
    }

    /**
     * Renders an offscreen BufferedImage (PANEL_WIDTH x PANEL_HEIGHT) into the 3D perspective quad
     * using subdivided triangle perspective warping for crisp trapezoid foreshortening.
     */
    public void drawWarpedPanel(Graphics2D g2, BufferedImage uiImage, ProjectedQuad quad) {
        drawWarpedPanel(g2, uiImage, quad, true);
    }

    /**
     * Renders an offscreen BufferedImage into the 3D perspective quad using subdivided triangle
     * perspective warping, optionally drawing the outer rectangular holographic frame & brackets.
     */
    public void drawWarpedPanel(Graphics2D g2, BufferedImage uiImage, ProjectedQuad quad, boolean drawRectFrame) {
        Point3D tl = quad.cornersRel3D()[0];
        Point3D tr = quad.cornersRel3D()[1];
        Point3D br = quad.cornersRel3D()[2];
        Point3D bl = quad.cornersRel3D()[3];

        // Precompute grid vertices in screen space via exact 3D-to-2D perspective divide
        Point2D.Double[][] grid = new Point2D.Double[MESH_ROWS + 1][MESH_COLS + 1];
        for (int row = 0; row <= MESH_ROWS; row++) {
            double v = (double) row / MESH_ROWS;
            for (int col = 0; col <= MESH_COLS; col++) {
                double u = (double) col / MESH_COLS;
                Point3D top = lerp3(tl, tr, u);
                Point3D bot = lerp3(bl, br, u);
                Point3D p3 = lerp3(top, bot, v);
                grid[row][col] = projectPoint(quad.palmOriginScreen(), p3, quad.focalPx());
            }
        }

        double cellW = (double) uiImage.getWidth() / MESH_COLS;
        double cellH = (double) uiImage.getHeight() / MESH_ROWS;

        Shape oldClip = g2.getClip();
        for (int row = 0; row < MESH_ROWS; row++) {
            double sv0 = row * cellH;
            double sv1 = (row + 1) * cellH;
            for (int col = 0; col < MESH_COLS; col++) {
                double su0 = col * cellW;
                double su1 = (col + 1) * cellW;

                Point2D.Double d00 = grid[row][col];
                Point2D.Double d10 = grid[row][col + 1];
                Point2D.Double d11 = grid[row + 1][col + 1];
                Point2D.Double d01 = grid[row + 1][col];

                drawTexturedTriangle(g2, uiImage,
                        su0, sv0, su1, sv0, su1, sv1,
                        d00.x, d00.y, d10.x, d10.y, d11.x, d11.y);
                drawTexturedTriangle(g2, uiImage,
                        su0, sv0, su1, sv1, su0, sv1,
                        d00.x, d00.y, d11.x, d11.y, d01.x, d01.y);
            }
        }
        g2.setClip(oldClip);

        if (!drawRectFrame) {
            return;
        }

        // Semi-transparent holographic backdrop & glowing rim
        GeneralPath rim = new GeneralPath();
        rim.moveTo(quad.corners()[0].x, quad.corners()[0].y);
        rim.lineTo(quad.corners()[1].x, quad.corners()[1].y);
        rim.lineTo(quad.corners()[2].x, quad.corners()[2].y);
        rim.lineTo(quad.corners()[3].x, quad.corners()[3].y);
        rim.closePath();

        g2.setColor(new Color(14, 116, 144, 42));
        g2.fill(rim);

        // Outer cyan/blue hologram halo
        g2.setColor(new Color(56, 189, 248, 70));
        g2.setStroke(new BasicStroke(6.0f));
        g2.draw(rim);

        // Crisp inner holographic border
        g2.setColor(quad.facingDot() > 0.75 ? new Color(52, 211, 153, 235) : new Color(56, 189, 248, 225));
        g2.setStroke(new BasicStroke(2.0f));
        g2.draw(rim);

        // Luminous corner brackets around the 4 projected quad vertices
        drawCornerBrackets(g2, quad.corners(), quad.facingDot() > 0.75 ? new Color(52, 211, 153) : new Color(34, 211, 238));
    }

    private static void drawCornerBrackets(Graphics2D g2, Point2D.Double[] c, Color color) {
        g2.setColor(color);
        g2.setStroke(new BasicStroke(3.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        for (int i = 0; i < 4; i++) {
            Point2D.Double cur = c[i];
            Point2D.Double prev = c[(i + 3) % 4];
            Point2D.Double next = c[(i + 1) % 4];
            drawBracketLeg(g2, cur, prev, 18.0);
            drawBracketLeg(g2, cur, next, 18.0);
        }
    }

    private static void drawBracketLeg(Graphics2D g2, Point2D.Double from, Point2D.Double toward, double len) {
        double dx = toward.x - from.x;
        double dy = toward.y - from.y;
        double dist = Math.hypot(dx, dy);
        if (dist < 1e-3) {
            return;
        }
        double scale = Math.min(len, dist * 0.25) / dist;
        g2.drawLine((int) from.x, (int) from.y, (int) (from.x + dx * scale), (int) (from.y + dy * scale));
    }

    /**
     * Draws the 3D RGB coordinate gimbal at the palm center and holographic tether from wrist to UI.
     */
    public void drawGimbalAndTether(Graphics2D g2, ProjectedQuad quad) {
        Graphics2D tg = (Graphics2D) g2.create();
        Point2D.Double o = quad.palmOriginScreen();
        Point2D.Double wrist = quad.wristScreen();
        Point2D.Double elev = quad.elevatedCenterScreen();

        // Holographic tether line connecting physical wrist to floating UI panel center
        tg.setColor(new Color(56, 189, 248, 210));
        tg.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND,
                0f, new float[]{7f, 5f}, 0f));
        tg.drawLine((int) wrist.x, (int) wrist.y, (int) elev.x, (int) elev.y);

        // Glowing anchor nodes at wrist and elevated panel center
        tg.setColor(new Color(34, 211, 238, 230));
        tg.fillOval((int) wrist.x - 4, (int) wrist.y - 4, 8, 8);
        tg.fillOval((int) elev.x - 5, (int) elev.y - 5, 10, 10);

        // 3D RGB coordinate gimbal at palm origin: X=Red, Y=Green, Z=Blue
        tg.setStroke(new BasicStroke(3.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        drawAxis(tg, o, quad.axisXEnd(), new Color(248, 113, 113), "X");
        drawAxis(tg, o, quad.axisYEnd(), new Color(52, 211, 153), "Y");
        drawAxis(tg, o, quad.axisZEnd(), new Color(59, 130, 246), "Z");

        tg.setColor(new Color(238, 246, 255));
        tg.fillOval((int) o.x - 4, (int) o.y - 4, 8, 8);
        tg.dispose();
    }

    /**
     * Maps a screen pointer (x, y) into normalized [u, v] panel coordinates via inverse homography.
     * Returns null if quad is degenerate.
     */
    public Point2D.Double screenToPanelUV(double sx, double sy, ProjectedQuad quad) {
        Point2D.Double[] c = quad.corners();
        // Newton-Raphson inversion of bilinear quad mapping P(u,v) -> (sx, sy)
        double u = 0.5;
        double v = 0.5;
        for (int iter = 0; iter < 6; iter++) {
            double x = (1 - u) * (1 - v) * c[0].x + u * (1 - v) * c[1].x + u * v * c[2].x + (1 - u) * v * c[3].x;
            double y = (1 - u) * (1 - v) * c[0].y + u * (1 - v) * c[1].y + u * v * c[2].y + (1 - u) * v * c[3].y;

            double ex = sx - x;
            double ey = sy - y;
            if (Math.abs(ex) < 0.2 && Math.abs(ey) < 0.2) {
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

    private static void drawAxis(Graphics2D g2, Point2D.Double o, Point2D.Double end, Color color, String label) {
        g2.setColor(color);
        g2.drawLine((int) o.x, (int) o.y, (int) end.x, (int) end.y);
        g2.setFont(new Font("Monospaced", Font.BOLD, 10));
        g2.drawString(label, (int) end.x + 3, (int) end.y - 3);
    }

    private static void drawTexturedTriangle(
            Graphics2D g2,
            BufferedImage img,
            double su0, double sv0, double su1, double sv1, double su2, double sv2,
            double dx0, double dy0, double dx1, double dy1, double dx2, double dy2
    ) {
        double du1 = su1 - su0;
        double dv1 = sv1 - sv0;
        double du2 = su2 - su0;
        double dv2 = sv2 - sv0;
        double det = du1 * dv2 - du2 * dv1;
        if (Math.abs(det) < 1e-6) {
            return;
        }

        double m00 = ((dx1 - dx0) * dv2 - (dx2 - dx0) * dv1) / det;
        double m01 = ((dx2 - dx0) * du1 - (dx1 - dx0) * du2) / det;
        double m10 = ((dy1 - dy0) * dv2 - (dy2 - dy0) * dv1) / det;
        double m11 = ((dy2 - dy0) * du1 - (dy1 - dy0) * du2) / det;
        double m02 = dx0 - m00 * su0 - m01 * sv0;
        double m12 = dy0 - m10 * su0 - m11 * sv0;

        GeneralPath clipTri = new GeneralPath();
        clipTri.moveTo(dx0, dy0);
        clipTri.lineTo(dx1, dy1);
        clipTri.lineTo(dx2, dy2);
        clipTri.closePath();

        g2.setClip(clipTri);
        AffineTransform oldTx = g2.getTransform();
        g2.transform(new AffineTransform(m00, m10, m01, m11, m02, m12));
        g2.drawImage(img, 0, 0, null);
        g2.setTransform(oldTx);
    }

    private static Point2D.Double projectPoint(Point2D.Double anchor, Point3D p3, double focalPx) {
        double denom = Math.max(focalPx * 0.40, focalPx + p3.z());
        double persp = focalPx / denom;
        return new Point2D.Double(anchor.x + p3.x() * persp, anchor.y + p3.y() * persp);
    }

    private static PalmFrame fallbackPalmFrame(SmoothedHand hand) {
        List<Point3D> pts = hand.rawCanvasPoints();
        Point3D p0 = pts.size() > 0 ? pts.get(0) : hand.wrist();
        Point3D p5 = pts.size() > 5 ? pts.get(5) : hand.middleMcp();
        Point3D p9 = pts.size() > 9 ? pts.get(9) : hand.middleMcp();
        Point3D p17 = pts.size() > 17 ? pts.get(17) : hand.wrist();

        Point3D u = normalize(new Point3D(p9.x() - p0.x(), p9.y() - p0.y(), p9.z() - p0.z()));
        Point3D v5 = new Point3D(p5.x() - p0.x(), p5.y() - p0.y(), p5.z() - p0.z());
        Point3D v17 = new Point3D(p17.x() - p0.x(), p17.y() - p0.y(), p17.z() - p0.z());
        Point3D n = normalize(cross(v5, v17));
        if (n.z() > 0) {
            n = new Point3D(-n.x(), -n.y(), -n.z());
        }
        Point3D r = normalize(cross(n, u));
        return new PalmFrame(new Point3D(0, 0, 0), n, u, r, 0.09);
    }

    private static Point3D add(Point3D a, Point3D b) {
        return new Point3D(a.x() + b.x(), a.y() + b.y(), a.z() + b.z());
    }

    private static Point3D scale(Point3D a, double s) {
        return new Point3D(a.x() * s, a.y() * s, a.z() * s);
    }

    private static Point3D lerp3(Point3D a, Point3D b, double t) {
        return new Point3D(
                a.x() + (b.x() - a.x()) * t,
                a.y() + (b.y() - a.y()) * t,
                a.z() + (b.z() - a.z()) * t
        );
    }

    private static Point3D cross(Point3D a, Point3D b) {
        return new Point3D(
                a.y() * b.z() - a.z() * b.y(),
                a.z() * b.x() - a.x() * b.z(),
                a.x() * b.y() - a.y() * b.x()
        );
    }

    private static Point3D normalize(Point3D v) {
        double len = Math.sqrt(v.x() * v.x() + v.y() * v.y() + v.z() * v.z());
        if (len < 1e-7) {
            return new Point3D(0, 0, -1);
        }
        return new Point3D(v.x() / len, v.y() / len, v.z() / len);
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }
}

