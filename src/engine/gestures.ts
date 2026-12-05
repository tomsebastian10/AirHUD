import type { HandTrackingInput, Point2D } from "../types";
import { distance2D } from "./smoothing";

const SWIPE_COOLDOWN_MS = 400;
const FLICK_COOLDOWN_MS = 260;

function clamp(v: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, v));
}

export interface SwipeResult {
  direction: -1 | 1; // -1 = previous desktop (swipe right), +1 = next desktop (swipe left)
  method: "edge-swipe" | "two-hand-swipe";
}

export class WorkspaceGestureEngine {
  private lastSwipeMs = -Infinity;
  private swipeWindowStartMs = 0;
  private swipeAnchorX: number | null = null;
  private lastFlickMs = -Infinity;

  // Zoom state
  private zoomActive = false;
  private zoomModeKind: "dual-hand" | "single-hand" | null = null;
  private initialSpan = 0;
  private initialScale = 1;
  private smoothedScale = 1;
  private lastZoomRecordMs = -Infinity;

  reset(): void {
    this.swipeAnchorX = null;
    this.zoomActive = false;
    this.zoomModeKind = null;
  }

  resetZoomSession(): void {
    this.zoomActive = false;
    this.zoomModeKind = null;
  }

  isInSwipeCooldown(nowMs: number): boolean {
    return nowMs - this.lastSwipeMs < SWIPE_COOLDOWN_MS;
  }

  /**
   * Detects swift horizontal workspace swipes via wrist/palm velocity while locked out
   * during active drags, pinching, scrolling, or within the 400ms swipe cooldown.
   */
  detectDesktopSwipe(
    primary: HandTrackingInput,
    secondary: HandTrackingInput | null,
    isLockedByDrag: boolean,
    nowMs: number
  ): SwipeResult | null {
    if (isLockedByDrag || primary.pinch.isPinching || this.isInSwipeCooldown(nowMs)) {
      this.swipeAnchorX = primary.hand.middleMcp.x;
      this.swipeWindowStartMs = nowMs;
      return null;
    }

    // Dual-hand synchronized swipe
    if (secondary && !secondary.pinch.isPinching) {
      const vx1 = primary.hand.palmVelocity.x;
      const vx2 = secondary.hand.palmVelocity.x;
      if (
        Math.abs(vx1) > 640 &&
        Math.abs(vx2) > 640 &&
        Math.sign(vx1) === Math.sign(vx2)
      ) {
        this.lastSwipeMs = nowMs;
        this.swipeAnchorX = null;
        return {
          direction: vx1 < 0 ? 1 : -1,
          method: "two-hand-swipe"
        };
      }
    }

    // Single-hand swift horizontal swipe
    const palmX = primary.hand.middleMcp.x;
    const vx = primary.hand.palmVelocity.x;
    const vy = primary.hand.palmVelocity.y;

    if (this.swipeAnchorX === null || nowMs - this.swipeWindowStartMs > 280) {
      this.swipeAnchorX = palmX;
      this.swipeWindowStartMs = nowMs;
    }

    const dx = palmX - this.swipeAnchorX;
    const horizontalDominant = Math.abs(vx) > Math.abs(vy) * 1.65;
    if (horizontalDominant && Math.abs(vx) > 950 && Math.abs(dx) > 92) {
      this.lastSwipeMs = nowMs;
      this.swipeAnchorX = null;
      return {
        direction: vx < 0 ? 1 : -1,
        method: "edge-swipe"
      };
    }

    return null;
  }

  /**
   * Detects open-palm / two-finger vertical flick over a scrollable container
   * and returns an inertial velocity impulse in px/sec.
   */
  detectVerticalFlick(primary: HandTrackingInput, nowMs: number): number | null {
    if (primary.pinch.isPinching || nowMs - this.lastFlickMs < FLICK_COOLDOWN_MS) {
      return null;
    }

    const { indexTip, middleTip, handSizePx, indexVelocity } = primary.hand;
    const twoFingerGap = distance2D(indexTip, middleTip) / Math.max(handSizePx, 16);
    const vy = indexVelocity.y;
    const vx = indexVelocity.x;

    // Two fingers together (or open palm sweep) moving swiftly vertically
    if (twoFingerGap < 0.55 && Math.abs(vy) > 760 && Math.abs(vy) > Math.abs(vx) * 1.6) {
      this.lastFlickMs = nowMs;
      // Moving hand up (vy < 0) scrolls feed down (positive scroll offset), and vice versa
      return clamp(-vy * 1.25, -2400, 2400);
    }

    return null;
  }

  /**
   * Computes smooth pinch-to-zoom updates for Desktop 2's Canvas Viewer.
   * Supports dual-hand Euclidean span (primary) and single-hand spread when Zoom Mode is active.
   */
  updateCanvasZoom(
    primary: HandTrackingInput,
    secondary: HandTrackingInput | null,
    zoomModeEnabled: boolean,
    currentScale: number,
    canvasContainsPoint: (p: Point2D) => boolean,
    nowMs: number
  ): {
    active: boolean;
    nextScale: number;
    focalPoint: Point2D;
    method: "dual-hand" | "single-hand";
    shouldRecordTelemetry: boolean;
  } | null {
    // Mode 2: Dual-hand index-to-index zoom
    if (
      secondary &&
      canvasContainsPoint(primary.hand.indexTip) &&
      canvasContainsPoint(secondary.hand.indexTip)
    ) {
      const span = Math.max(
        distance2D(primary.hand.indexTip, secondary.hand.indexTip),
        24
      );
      const focalPoint: Point2D = {
        x: (primary.hand.indexTip.x + secondary.hand.indexTip.x) / 2,
        y: (primary.hand.indexTip.y + secondary.hand.indexTip.y) / 2
      };

      if (!this.zoomActive || this.zoomModeKind !== "dual-hand") {
        this.zoomActive = true;
        this.zoomModeKind = "dual-hand";
        this.initialSpan = span;
        this.initialScale = currentScale;
        this.smoothedScale = currentScale;
      }

      const rawTarget = clamp(this.initialScale * (span / this.initialSpan), 0.5, 3.0);
      this.smoothedScale += 0.24 * (rawTarget - this.smoothedScale);

      const shouldRecord = nowMs - this.lastZoomRecordMs > 650 && Math.abs(this.smoothedScale - currentScale) > 0.04;
      if (shouldRecord) this.lastZoomRecordMs = nowMs;

      return {
        active: true,
        nextScale: this.smoothedScale,
        focalPoint,
        method: "dual-hand",
        shouldRecordTelemetry: shouldRecord
      };
    }

    // Mode 1: Single-hand Zoom Mode (thumb-index or index-middle spread)
    if (zoomModeEnabled && canvasContainsPoint(primary.hand.indexTip)) {
      const thumbIndexNorm =
        distance2D(primary.hand.thumbTip, primary.hand.indexTip) /
        Math.max(primary.hand.handSizePx, 16);
      const indexMiddleNorm =
        distance2D(primary.hand.indexTip, primary.hand.middleTip) /
        Math.max(primary.hand.handSizePx, 16);
      const span = Math.max((thumbIndexNorm + indexMiddleNorm) * 0.5, 0.14);

      if (!this.zoomActive || this.zoomModeKind !== "single-hand") {
        this.zoomActive = true;
        this.zoomModeKind = "single-hand";
        this.initialSpan = span;
        this.initialScale = currentScale;
        this.smoothedScale = currentScale;
      }

      const ratio = span / this.initialSpan;
      const rawTarget = clamp(this.initialScale * Math.pow(ratio, 1.35), 0.5, 3.0);
      this.smoothedScale += 0.2 * (rawTarget - this.smoothedScale);

      const shouldRecord = nowMs - this.lastZoomRecordMs > 650 && Math.abs(this.smoothedScale - currentScale) > 0.04;
      if (shouldRecord) this.lastZoomRecordMs = nowMs;

      return {
        active: true,
        nextScale: this.smoothedScale,
        focalPoint: primary.hand.indexTip,
        method: "single-hand",
        shouldRecordTelemetry: shouldRecord
      };
    }

    this.zoomActive = false;
    this.zoomModeKind = null;
    return null;
  }
}

