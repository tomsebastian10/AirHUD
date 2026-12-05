import type {
  DepthTapState,
  DesktopId,
  HandTrackingInput,
  OsState,
  OsTab,
  PinchState,
  Point2D
} from "../types";
import { WorkspaceGestureEngine } from "./gestures";
import { TelemetryTracker } from "./telemetry";

const HAND_CONNECTIONS: ReadonlyArray<readonly [number, number]> = [
  [0, 1], [1, 2], [2, 3], [3, 4],
  [0, 5], [5, 6], [6, 7], [7, 8],
  [5, 9], [9, 10], [10, 11], [11, 12],
  [9, 13], [13, 14], [14, 15], [15, 16],
  [13, 17], [17, 18], [18, 19], [19, 20],
  [0, 17]
];

interface Rect {
  x: number;
  y: number;
  w: number;
  h: number;
}

interface HitRegion {
  id: string;
  rect: Rect;
  desktop: DesktopId | "dock";
}

interface RippleEffect {
  x: number;
  y: number;
  startMs: number;
  durationMs: number;
  color: string;
}

function clamp(v: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, v));
}

function pointInRect(p: Point2D, r: Rect, pad = 0): boolean {
  return (
    p.x >= r.x - pad &&
    p.x <= r.x + r.w + pad &&
    p.y >= r.y - pad &&
    p.y <= r.y + r.h + pad
  );
}

const LOG_ENTRIES = [
  { tag: "OK", color: "#34d399", title: "HandLandmarker VIDEO pipeline locked", detail: "Dual-hand tracking active at 1280×720 mirrored" },
  { tag: "INFO", color: "#38bdf8", title: "One-Euro filter stabilized", detail: "Adaptive cutoff active (minCutoff=1.8, beta=0.024)" },
  { tag: "OK", color: "#34d399", title: "Scale-invariant pinch calibrated", detail: "Hysteresis engage=0.40 / release=0.54, Z-weight=0.35" },
  { tag: "INFO", color: "#22d3ee", title: "Anti-Midas-Touch gate armed", detail: "2-frame debounce + 350ms post-action cooldown" },
  { tag: "WARN", color: "#f59e0b", title: "Depth Air Tap plane standby", detail: "Calibrate Z plane in top bar for forward-poke clicks" },
  { tag: "OK", color: "#34d399", title: "Gesture disambiguation online", detail: "Scroll & pan drags lock out horizontal desktop swipes" },
  { tag: "INFO", color: "#818cf8", title: "Canvas viewer GPU vector pass", detail: "Zoom range 50%–300% with dual-hand midpoint anchor" },
  { tag: "OK", color: "#34d399", title: "Telemetry recorder streaming", detail: "Capturing scroll_events, desktop_switches, zoom_actions, tab_closes" },
  { tag: "INFO", color: "#38bdf8", title: "Inertial scroll physics enabled", detail: "Open-palm vertical flick + boundary spring bounce" },
  { tag: "OK", color: "#34d399", title: "Session ready for export", detail: "Open UX Lab drawer to export JSON or CSV logs" }
];

const RESEARCH_NOTES = [
  { title: "1. Eliminating the Midas-Touch Problem", body: "Continuous cursor tracking cannot distinguish casual resting gestures from selection intent without an explicit commit channel (pinch hysteresis or calibrated Z-plane threshold)." },
  { title: "2. Scale-Invariant Normalization", body: "Dividing thumb-index distance by wrist-to-MCP (0→9) length ensures thresholds hold whether the user sits 40cm or 90cm from the webcam." },
  { title: "3. Velocity-Based Swipe Disambiguation", body: "Horizontal workspace swipes require dominant vx velocity (>950 px/s), minimum lateral sweep, and are automatically suppressed during vertical drags or pan operations." },
  { title: "4. Dual-Hand vs Single-Hand Zoom", body: "Two-hand Euclidean span maps naturally to pinch-to-zoom; single-hand Zoom Mode preserves full capability when one hand holds coffee or notes." },
  { title: "5. Compensating for Zero Tactile Glass", body: "Visual depression (0.96x scale + downward shift), proximity rings, and touchdown ripples substitute for physical glass contact feedback." },
  { title: "6. Inertial Flick & Boundary Bounce", body: "Applying exponential velocity decay after an open-palm flick minimizes arm fatigue on long feeds compared to sustained pinch-dragging." },
  { title: "7. One-Euro Filtering Tradeoffs", body: "Low cutoff suppresses stationary tremor while velocity-scaled beta keeps fast swipes and drags responsive without perceptible lag." }
];

const GALLERY_CARDS = [
  { title: "Alpine Telemetry Station", meta: "46.5°N • 2400m • Vector Render", c1: "#0ea5e9", c2: "#1e1b4b" },
  { title: "Optics Calibration Grid", meta: "F/1.8 • 60fps • Spatial Mesh", c1: "#10b981", c2: "#0f172a" },
  { title: "Lunar Ridge Topomap", meta: "Contour Pass • 1.0x Scale", c1: "#6366f1", c2: "#090d16" },
  { title: "Solar Array Horizon", meta: "Telemetry Overlay • 1280×720", c1: "#f59e0b", c2: "#1e293b" },
  { title: "Bio-Lab Cleanroom HUD", meta: "Touchless Protocol • Zero Contact", c1: "#06b6d4", c2: "#0f172a" },
  { title: "Deep-Sea ROV Console", meta: "Dual-Hand Pinch Zoom • Active", c1: "#3b82f6", c2: "#020617" }
];

export class VirtualOsEngine {
  private readonly gestureEngine = new WorkspaceGestureEngine();

  private hoveredId: string | null = null;
  private hoverEnterMs = 0;
  private pressedId: string | null = null;
  private pressStartMs = 0;

  // Scroll drag state (Desktop 1)
  private isPinchScrolling = false;
  private scrollDragLastY = 0;
  private scrollDragMovedPx = 0;

  // Pan drag state (Desktop 2)
  private isPanningCanvas = false;
  private panLastPt: Point2D | null = null;

  // Slider drag state
  private draggingSliderId: string | null = null;
  private depthDraggingSliderId: string | null = null;

  // Visual feedback
  private depressedFlash: { id: string; untilMs: number } | null = null;
  private toast: { text: string; color: string; untilMs: number } | null = null;
  private ripples: RippleEffect[] = [];
  private lastFrameMs = performance.now();
  private scratchCounter = 1;

  reset(): void {
    this.hoveredId = null;
    this.pressedId = null;
    this.isPinchScrolling = false;
    this.isPanningCanvas = false;
    this.draggingSliderId = null;
    this.depthDraggingSliderId = null;
    this.gestureEngine.reset();
    this.ripples = [];
    this.toast = null;
  }

  updateAndRender(
    ctx: CanvasRenderingContext2D,
    width: number,
    height: number,
    primary: HandTrackingInput | null,
    secondary: HandTrackingInput | null,
    state: OsState,
    telemetry: TelemetryTracker,
    onStateChanged: () => void,
    onPinchCooldown: (nowMs: number) => void,
    onDepthCooldown: (nowMs: number) => void,
    nowMs: number
  ): void {
    const dt = clamp((nowMs - this.lastFrameMs) / 1000, 0.001, 0.05);
    this.lastFrameMs = nowMs;

    ctx.clearRect(0, 0, width, height);

    // Animate desktop horizontal slide offset smoothly
    const slideDiff = state.activeDesktop - state.desktopSlideOffset;
    if (Math.abs(slideDiff) > 0.002) {
      state.desktopSlideOffset += slideDiff * Math.min(1, dt * 13);
    } else {
      state.desktopSlideOffset = state.activeDesktop;
    }

    // Animate closing tabs & remove finished ones
    this.stepClosingTabs(state, dt);

    const osRect = this.computeOsRect(width, height);
    const dockRect = this.computeDockRect(osRect, width);

    // Subtle hand skeleton(s) behind the OS glass
    if (primary) this.drawGhostHand(ctx, primary.hand, "#38bdf8");
    if (secondary) this.drawGhostHand(ctx, secondary.hand, "#22d3ee");

    // Step inertial scrolling physics for Desktop 1 active tab
    const feedRect = this.computeFeedRect(osRect);
    const maxScroll = this.getMaxScrollForTab(state, feedRect);
    this.stepScrollPhysics(state, maxScroll, dt);

    // Collect interactive hit-regions for the active desktop + persistent dock
    const regions = this.collectRegions(osRect, dockRect, state, feedRect, maxScroll);

    // Process gestures & touch inputs
    if (primary) {
      const cursor = primary.hand.indexTip;
      const activeTarget = this.resolveHitTarget(cursor, regions);
      if (activeTarget !== this.hoveredId) {
        this.hoveredId = activeTarget;
        this.hoverEnterMs = nowMs;
      }

      // 1. Desktop 2 Zoom Check (Dual-hand or Single-hand Zoom Mode)
      const canvasViewRect = this.computeCanvasViewRect(osRect);
      let zoomUpdate = null;
      if (state.activeDesktop === 1 && Math.abs(slideDiff) < 0.15) {
        zoomUpdate = this.gestureEngine.updateCanvasZoom(
          primary,
          secondary,
          state.zoomMode,
          state.zoomScale,
          (p) => pointInRect(p, canvasViewRect, 14),
          nowMs
        );
      } else {
        this.gestureEngine.resetZoomSession();
      }

      if (zoomUpdate && zoomUpdate.active) {
        const prevScale = state.zoomScale;
        state.zoomScale = zoomUpdate.nextScale;
        // Scale pan subtly relative to focal point offset from canvas center
        const cx = canvasViewRect.x + canvasViewRect.w / 2;
        const cy = canvasViewRect.y + canvasViewRect.h / 2;
        const factor = state.zoomScale / Math.max(prevScale, 0.1);
        state.panX = (state.panX - (zoomUpdate.focalPoint.x - cx)) * factor + (zoomUpdate.focalPoint.x - cx);
        state.panY = (state.panY - (zoomUpdate.focalPoint.y - cy)) * factor + (zoomUpdate.focalPoint.y - cy);
        state.panX = clamp(state.panX, -420, 420);
        state.panY = clamp(state.panY, -320, 320);

        state.gestureBadge = `Zooming (${state.zoomScale.toFixed(2)}x)`;
        if (zoomUpdate.shouldRecordTelemetry) {
          telemetry.recordZoomAction(state.zoomScale, zoomUpdate.method);
          onStateChanged();
        }
      } else {
        // 2. Check horizontal workspace swipe (locked out while dragging/scrolling/panning)
        const lockedByDrag =
          this.isPinchScrolling ||
          this.isPanningCanvas ||
          this.draggingSliderId !== null ||
          this.depthDraggingSliderId !== null ||
          this.pressedId !== null;

        const swipe = this.gestureEngine.detectDesktopSwipe(primary, secondary, lockedByDrag, nowMs);
        if (swipe) {
          const nextDesktop = clamp(state.activeDesktop + swipe.direction, 0, 2) as DesktopId;
          if (nextDesktop !== state.activeDesktop) {
            const prev = state.activeDesktop;
            state.activeDesktop = nextDesktop;
            state.gestureBadge = "Swiping Desktop";
            this.showToast(`DESKTOP ${nextDesktop + 1}`, "#38bdf8", nowMs);
            telemetry.recordDesktopSwitch(prev, nextDesktop, swipe.method);
            onStateChanged();
          }
        } else {
          // 3. Process primary pointer mode (Air Pinch vs Depth Air Tap)
          if (state.mode === "air-pinch") {
            this.processAirPinch(
              primary,
              activeTarget,
              regions,
              osRect,
              feedRect,
              canvasViewRect,
              maxScroll,
              state,
              telemetry,
              onStateChanged,
              onPinchCooldown,
              nowMs
            );
          } else {
            this.processDepthTap(
              primary,
              activeTarget,
              regions,
              osRect,
              feedRect,
              canvasViewRect,
              maxScroll,
              state,
              telemetry,
              onStateChanged,
              onDepthCooldown,
              nowMs
            );
          }
        }
      }
    } else {
      this.hoveredId = null;
      this.pressedId = null;
      this.isPinchScrolling = false;
      this.isPanningCanvas = false;
      this.draggingSliderId = null;
      this.depthDraggingSliderId = null;
      state.gestureBadge = "Idle";
    }

    // Render OS workspace window (3 desktops with horizontal slide) + persistent dock + gesture badge
    this.drawOsWorkspace(ctx, osRect, dockRect, state, maxScroll, nowMs);

    // Draw dual-hand zoom bridge on Desktop 2 if active
    if (
      primary &&
      secondary &&
      state.activeDesktop === 1 &&
      state.gestureBadge.startsWith("Zooming")
    ) {
      this.drawZoomBridge(ctx, primary.hand.indexTip, secondary.hand.indexTip, state.zoomScale);
    }

    // Touchdown ripples + responsive reticles
    this.drawRipples(ctx, nowMs);
    if (primary) {
      this.drawReticle(ctx, primary.hand.indexTip, state, primary.pinch, primary.depthTap, true);
    }
    if (secondary) {
      this.drawReticle(ctx, secondary.hand.indexTip, state, secondary.pinch, secondary.depthTap, false);
    }
  }

  private computeOsRect(width: number, height: number): Rect {
    const w = clamp(width * 0.78, 520, 920);
    const h = clamp(height * 0.68, 380, 540);
    const x = (width - w) / 2;
    const y = clamp((height - h) / 2 - 14, 72, Math.max(72, height - h - 86));
    return { x, y, w, h };
  }

  private computeDockRect(osRect: Rect, viewportW: number): Rect {
    const w = clamp(osRect.w * 0.86, 460, Math.min(760, viewportW - 32));
    const h = 54;
    return {
      x: (viewportW - w) / 2,
      y: osRect.y + osRect.h + 14,
      w,
      h
    };
  }

  private computeFeedRect(osRect: Rect): Rect {
    return {
      x: osRect.x + 20,
      y: osRect.y + 68,
      w: osRect.w - 40,
      h: osRect.h - 86
    };
  }

  private computeCanvasViewRect(osRect: Rect): Rect {
    return {
      x: osRect.x + 20,
      y: osRect.y + 68,
      w: osRect.w - 40,
      h: osRect.h - 86
    };
  }

  private getMaxScrollForTab(state: OsState, feedRect: Rect): number {
    const tab = state.tabs.find((t) => t.id === state.activeTabId);
    let contentH = 820;
    if (tab?.kind === "logs") contentH = LOG_ENTRIES.length * 74 + 28;
    else if (tab?.kind === "notes") contentH = RESEARCH_NOTES.length * 106 + 28;
    else if (tab?.kind === "gallery") contentH = Math.ceil(GALLERY_CARDS.length / 2) * 164 + 34;
    else contentH = 620;

    return Math.max(0, contentH - feedRect.h);
  }

  private stepClosingTabs(state: OsState, dt: number): void {
    let changed = false;
    for (const tab of state.tabs) {
      if (tab.closingProgress !== undefined) {
        tab.closingProgress -= dt * 4.8;
        changed = true;
      }
    }
    if (!changed) return;

    const remaining: OsTab[] = [];
    for (const tab of state.tabs) {
      if (tab.closingProgress !== undefined && tab.closingProgress <= 0) {
        const cleanTab: OsTab = { id: tab.id, title: tab.title, kind: tab.kind };
        state.closedTabs.push(cleanTab);
        if (state.activeTabId === tab.id) {
          // Will assign below
          state.activeTabId = "";
        }
      } else {
        remaining.push(tab);
      }
    }
    state.tabs = remaining;
    if (!state.activeTabId && state.tabs.length > 0) {
      state.activeTabId = state.tabs[0].id;
    }
  }

  private stepScrollPhysics(state: OsState, maxScroll: number, dt: number): void {
    const tabId = state.activeTabId;
    if (!tabId) return;

    let offset = state.scrollOffsets[tabId] ?? 0;
    let vel = state.scrollVelocities[tabId] ?? 0;

    if (!this.isPinchScrolling) {
      offset += vel * dt;
      vel *= Math.pow(0.045, dt); // smooth friction deceleration
      if (Math.abs(vel) < 8) vel = 0;

      // Soft spring boundary bounce
      if (offset < 0) {
        offset += (0 - offset) * Math.min(1, dt * 14);
        if (Math.abs(offset) < 0.5) offset = 0;
      } else if (offset > maxScroll) {
        offset += (maxScroll - offset) * Math.min(1, dt * 14);
        if (Math.abs(offset - maxScroll) < 0.5) offset = maxScroll;
      }
    }

    state.scrollOffsets[tabId] = offset;
    state.scrollVelocities[tabId] = vel;
  }

  private collectRegions(
    osRect: Rect,
    dockRect: Rect,
    state: OsState,
    feedRect: Rect,
    maxScroll: number
  ): HitRegion[] {
    const regions: HitRegion[] = [];

    // Persistent Dock regions
    const arrowW = 36;
    const dockPad = 8;
    regions.push({
      id: "dock:prev",
      desktop: "dock",
      rect: { x: dockRect.x + dockPad, y: dockRect.y + 8, w: arrowW, h: dockRect.h - 16 }
    });

    const pillStartX = dockRect.x + dockPad + arrowW + 8;
    const pillW = 94;
    for (let i = 0; i < 3; i++) {
      regions.push({
        id: `dock:desktop:${i}`,
        desktop: "dock",
        rect: {
          x: pillStartX + i * (pillW + 8),
          y: dockRect.y + 8,
          w: pillW,
          h: dockRect.h - 16
        }
      });
    }

    regions.push({
      id: "dock:next",
      desktop: "dock",
      rect: {
        x: pillStartX + 3 * (pillW + 8),
        y: dockRect.y + 8,
        w: arrowW,
        h: dockRect.h - 16
      }
    });

    // Desktop-specific regions (only active desktop)
    if (state.activeDesktop === 0) {
      const tabBarX = osRect.x + 20;
      const tabBarY = osRect.y + 18;
      const addW = 36;
      const availW = osRect.w - 40 - addW - 10;
      const tabCount = Math.max(1, state.tabs.length);
      const tabW = clamp(availW / tabCount - 8, 108, 200);

      state.tabs.forEach((tab, idx) => {
        if (tab.closingProgress !== undefined) return;
        const tx = tabBarX + idx * (tabW + 8);
        const closeRect: Rect = { x: tx + tabW - 26, y: tabBarY + 7, w: 20, h: 22 };
        regions.push({ id: `tab-close:${tab.id}`, desktop: 0, rect: closeRect });
        regions.push({
          id: `tab:${tab.id}`,
          desktop: 0,
          rect: { x: tx, y: tabBarY, w: tabW, h: 36 }
        });
      });

      const addX = tabBarX + state.tabs.length * (tabW + 8);
      regions.push({
        id: "tab:add",
        desktop: 0,
        rect: { x: Math.min(addX, osRect.x + osRect.w - 20 - addW), y: tabBarY, w: addW, h: 36 }
      });

      if (maxScroll > 0) {
        regions.push({
          id: "scrollbar:feed",
          desktop: 0,
          rect: { x: feedRect.x + feedRect.w - 18, y: feedRect.y + 4, w: 18, h: feedRect.h - 8 }
        });
      }

      regions.push({ id: "feed:scroll", desktop: 0, rect: feedRect });
    } else if (state.activeDesktop === 1) {
      const barY = osRect.y + 18;
      const barX = osRect.x + 20;
      regions.push({ id: "canvas:zoom-mode", desktop: 1, rect: { x: barX, y: barY, w: 128, h: 36 } });
      const rightEdge = osRect.x + osRect.w - 20;
      regions.push({ id: "canvas:reset", desktop: 1, rect: { x: rightEdge - 72, y: barY, w: 72, h: 36 } });
      regions.push({ id: "canvas:zoom-in", desktop: 1, rect: { x: rightEdge - 118, y: barY, w: 38, h: 36 } });
      regions.push({ id: "canvas:zoom-out", desktop: 1, rect: { x: rightEdge - 226, y: barY, w: 38, h: 36 } });
      regions.push({ id: "canvas:view", desktop: 1, rect: this.computeCanvasViewRect(osRect) });
    } else if (state.activeDesktop === 2) {
      const padX = osRect.x + 24;
      const innerW = osRect.w - 48;
      const sliderStartY = osRect.y + 162;
      regions.push({
        id: "sys:brightness",
        desktop: 2,
        rect: { x: padX, y: sliderStartY, w: innerW, h: 52 }
      });
      regions.push({
        id: "sys:volume",
        desktop: 2,
        rect: { x: padX, y: sliderStartY + 64, w: innerW, h: 52 }
      });

      const pillY = sliderStartY + 132;
      const pillGap = 12;
      const pillW = (innerW - pillGap * 3) / 4;
      const keys = ["wifi", "bluetooth", "mute", "dnd"] as const;
      keys.forEach((k, idx) => {
        regions.push({
          id: `sys:${k}`,
          desktop: 2,
          rect: { x: padX + idx * (pillW + pillGap), y: pillY, w: pillW, h: 68 }
        });
      });
    }

    return regions;
  }

  private resolveHitTarget(cursor: Point2D, regions: HitRegion[]): string | null {
    for (const r of regions) {
      const pad = this.hoveredId === r.id ? 4 : 0;
      if (pointInRect(cursor, r.rect, pad)) {
        return r.id;
      }
    }
    return null;
  }

  private processAirPinch(
    primary: HandTrackingInput,
    activeTarget: string | null,
    regions: HitRegion[],
    osRect: Rect,
    feedRect: Rect,
    canvasViewRect: Rect,
    maxScroll: number,
    state: OsState,
    telemetry: TelemetryTracker,
    onStateChanged: () => void,
    onPinchCooldown: (nowMs: number) => void,
    nowMs: number
  ): void {
    const cursor = primary.hand.indexTip;
    const pinch = primary.pinch;

    // Open-palm / two-finger flick on Desktop 1 feed when not pinching
    if (
      state.activeDesktop === 0 &&
      !pinch.isPinching &&
      pointInRect(cursor, feedRect) &&
      state.activeTabId
    ) {
      const flickVel = this.gestureEngine.detectVerticalFlick(primary, nowMs);
      if (flickVel !== null) {
        state.scrollVelocities[state.activeTabId] = flickVel;
        state.gestureBadge = "Pinch-Scrolling";
        telemetry.recordScrollEvent(state.activeTabId, "Inertial flick scroll");
        onStateChanged();
      }
    }

    if (pinch.justPressed && !pinch.inCooldown) {
      if (!activeTarget) {
        this.spawnRipple(cursor, "#f59e0b", nowMs);
        telemetry.recordAccidentalTrigger("os-canvas", 0, "Air-pinch outside OS controls");
        onStateChanged();
        return;
      }

      this.pressedId = activeTarget;
      this.pressStartMs = nowMs;
      this.spawnRipple(cursor, "#38bdf8", nowMs);

      if (activeTarget === "feed:scroll") {
        this.isPinchScrolling = true;
        this.scrollDragLastY = cursor.y;
        this.scrollDragMovedPx = 0;
        if (state.activeTabId) state.scrollVelocities[state.activeTabId] = 0;
      } else if (activeTarget === "scrollbar:feed") {
        this.draggingSliderId = "scrollbar:feed";
        this.updateScrollbarFromCursor(cursor, feedRect, maxScroll, state);
      } else if (activeTarget === "canvas:view") {
        this.isPanningCanvas = true;
        this.panLastPt = { x: cursor.x, y: cursor.y };
      } else if (activeTarget === "sys:brightness" || activeTarget === "sys:volume") {
        this.draggingSliderId = activeTarget;
        const r = regions.find((reg) => reg.id === activeTarget)!.rect;
        this.updateOsSlider(activeTarget, cursor, r, state);
      }
    }

    // Active continuous drags while pinched
    if (pinch.isPinching) {
      if (this.isPinchScrolling && state.activeTabId) {
        const dy = cursor.y - this.scrollDragLastY;
        this.scrollDragLastY = cursor.y;
        this.scrollDragMovedPx += Math.abs(dy);
        const cur = state.scrollOffsets[state.activeTabId] ?? 0;
        // Soft rubberband resistance outside bounds
        const next = cur - dy;
        state.scrollOffsets[state.activeTabId] = clamp(next, -44, maxScroll + 44);
        state.gestureBadge = "Pinch-Scrolling";
      } else if (this.draggingSliderId === "scrollbar:feed") {
        this.updateScrollbarFromCursor(cursor, feedRect, maxScroll, state);
        state.gestureBadge = "Pinch-Scrolling";
      } else if (this.isPanningCanvas && this.panLastPt) {
        state.panX = clamp(state.panX + (cursor.x - this.panLastPt.x), -420, 420);
        state.panY = clamp(state.panY + (cursor.y - this.panLastPt.y), -320, 320);
        this.panLastPt = { x: cursor.x, y: cursor.y };
        state.gestureBadge = "Panning Canvas";
      } else if (this.draggingSliderId === "sys:brightness" || this.draggingSliderId === "sys:volume") {
        const r = regions.find((reg) => reg.id === this.draggingSliderId)?.rect;
        if (r) this.updateOsSlider(this.draggingSliderId, cursor, r, state);
        state.gestureBadge = "Adjusting Control";
      } else {
        state.gestureBadge = activeTarget ? "Pressing" : "Pinching";
      }
    } else if (!this.gestureEngine.isInSwipeCooldown(nowMs)) {
      state.gestureBadge = activeTarget ? "Hovering" : "Idle";
    }

    // Release
    if (pinch.justReleased) {
      const target = this.pressedId;
      const elapsed = nowMs - this.pressStartMs;
      this.pressedId = null;

      if (this.isPinchScrolling) {
        this.isPinchScrolling = false;
        if (state.activeTabId) {
          state.scrollVelocities[state.activeTabId] = clamp(-primary.hand.indexVelocity.y * 0.65, -1800, 1800);
        }
        if (this.scrollDragMovedPx > 10) {
          telemetry.recordScrollEvent(state.activeTabId, `Pinch-drag scroll (${Math.round(this.scrollDragMovedPx)}px)`);
        }
        onPinchCooldown(nowMs);
        onStateChanged();
        return;
      }

      if (this.isPanningCanvas) {
        this.isPanningCanvas = false;
        this.panLastPt = null;
        onPinchCooldown(nowMs);
        telemetry.recordTouchSuccess("canvas:pan", elapsed, "Panned Desktop 2 canvas");
        onStateChanged();
        return;
      }

      if (this.draggingSliderId) {
        const sid = this.draggingSliderId;
        this.draggingSliderId = null;
        this.spawnRipple(cursor, "#34d399", nowMs);
        onPinchCooldown(nowMs);
        telemetry.recordTouchSuccess(sid, elapsed, `Adjusted ${sid}`);
        onStateChanged();
        return;
      }

      if (target) {
        const region = regions.find((r) => r.id === target);
        if (region && pointInRect(cursor, region.rect, 14)) {
          this.executeAction(target, osRect, canvasViewRect, state, telemetry, nowMs);
          this.spawnRipple(cursor, "#34d399", nowMs);
          this.depressedFlash = { id: target, untilMs: nowMs + 150 };
          onPinchCooldown(nowMs);
          telemetry.recordTouchSuccess(target, elapsed, `Activated ${target}`);
        } else {
          telemetry.recordAbortedTouch(target, `Released outside ${target}`);
        }
        onStateChanged();
      }
    }
  }

  private processDepthTap(
    primary: HandTrackingInput,
    activeTarget: string | null,
    regions: HitRegion[],
    osRect: Rect,
    feedRect: Rect,
    canvasViewRect: Rect,
    maxScroll: number,
    state: OsState,
    telemetry: TelemetryTracker,
    onStateChanged: () => void,
    onDepthCooldown: (nowMs: number) => void,
    nowMs: number
  ): void {
    const cursor = primary.hand.indexTip;
    const depth = primary.depthTap;

    // Flick scroll still works smoothly with open-palm vertical sweep
    if (
      state.activeDesktop === 0 &&
      !depth.isTouching &&
      pointInRect(cursor, feedRect) &&
      state.activeTabId
    ) {
      const flickVel = this.gestureEngine.detectVerticalFlick(primary, nowMs);
      if (flickVel !== null) {
        state.scrollVelocities[state.activeTabId] = flickVel;
        state.gestureBadge = "Pinch-Scrolling";
        telemetry.recordScrollEvent(state.activeTabId, "Inertial flick scroll");
        onStateChanged();
      }
    }

    if (this.depthDraggingSliderId) {
      if (depth.isTouching) {
        if (this.depthDraggingSliderId === "scrollbar:feed") {
          this.updateScrollbarFromCursor(cursor, feedRect, maxScroll, state);
        } else {
          const r = regions.find((reg) => reg.id === this.depthDraggingSliderId)?.rect;
          if (r) this.updateOsSlider(this.depthDraggingSliderId, cursor, r, state);
        }
        state.gestureBadge = "Adjusting Control";
        return;
      }
      const sid = this.depthDraggingSliderId;
      this.depthDraggingSliderId = null;
      this.pressedId = null;
      onDepthCooldown(nowMs);
      telemetry.recordTouchSuccess(sid, nowMs - this.pressStartMs, `Depth-tap adjusted ${sid}`);
      onStateChanged();
      return;
    }

    if (depth.justTouched && !depth.inCooldown) {
      if (!activeTarget || activeTarget === "feed:scroll" || activeTarget === "canvas:view") {
        // If depth-tapping inside feed without flick, lightly nudge scroll or log miss outside OS
        if (!activeTarget) {
          this.spawnRipple(cursor, "#f59e0b", nowMs);
          onDepthCooldown(nowMs);
          telemetry.recordAccidentalTrigger("os-canvas", 0, "Depth-tap outside controls");
          onStateChanged();
        }
        return;
      }

      this.pressedId = activeTarget;
      this.pressStartMs = nowMs;

      if (
        activeTarget === "scrollbar:feed" ||
        activeTarget === "sys:brightness" ||
        activeTarget === "sys:volume"
      ) {
        this.depthDraggingSliderId = activeTarget;
        this.spawnRipple(cursor, "#38bdf8", nowMs);
        return;
      }

      this.executeAction(activeTarget, osRect, canvasViewRect, state, telemetry, nowMs);
      this.spawnRipple(cursor, "#34d399", nowMs);
      this.depressedFlash = { id: activeTarget, untilMs: nowMs + 190 };
      onDepthCooldown(nowMs);
      telemetry.recordTouchSuccess(activeTarget, nowMs - this.hoverEnterMs, `Depth-tap ${activeTarget}`);
      onStateChanged();
    }

    if (depth.justReleased) {
      this.pressedId = null;
    }

    if (!this.gestureEngine.isInSwipeCooldown(nowMs)) {
      state.gestureBadge = activeTarget ? "Hovering" : "Idle";
    }
  }

  private updateScrollbarFromCursor(
    cursor: Point2D,
    feedRect: Rect,
    maxScroll: number,
    state: OsState
  ): void {
    if (!state.activeTabId || maxScroll <= 0) return;
    const ratio = clamp((cursor.y - (feedRect.y + 18)) / Math.max(feedRect.h - 36, 20), 0, 1);
    state.scrollOffsets[state.activeTabId] = ratio * maxScroll;
    state.scrollVelocities[state.activeTabId] = 0;
  }

  private updateOsSlider(id: string, cursor: Point2D, r: Rect, state: OsState): void {
    const startX = r.x + 18;
    const endX = r.x + r.w - 18;
    const next = clamp((cursor.x - startX) / Math.max(endX - startX, 20), 0, 1);
    if (id === "sys:brightness") {
      state.brightness = clamp(0.25 + next * 0.75, 0.25, 1.0);
    } else if (id === "sys:volume") {
      state.volume = next;
    }
  }

  private executeAction(
    target: string,
    _osRect: Rect,
    _canvasViewRect: Rect,
    state: OsState,
    telemetry: TelemetryTracker,
    nowMs: number
  ): void {
    if (target === "dock:prev") {
      const next = Math.max(0, state.activeDesktop - 1) as DesktopId;
      if (next !== state.activeDesktop) {
        telemetry.recordDesktopSwitch(state.activeDesktop, next, "dock-arrow");
        state.activeDesktop = next;
        this.showToast(`DESKTOP ${next + 1}`, "#38bdf8", nowMs);
      }
      return;
    }

    if (target === "dock:next") {
      const next = Math.min(2, state.activeDesktop + 1) as DesktopId;
      if (next !== state.activeDesktop) {
        telemetry.recordDesktopSwitch(state.activeDesktop, next, "dock-arrow");
        state.activeDesktop = next;
        this.showToast(`DESKTOP ${next + 1}`, "#38bdf8", nowMs);
      }
      return;
    }

    if (target.startsWith("dock:desktop:")) {
      const idx = Number(target.slice(13)) as DesktopId;
      if (idx !== state.activeDesktop) {
        telemetry.recordDesktopSwitch(state.activeDesktop, idx, "dock-pill");
        state.activeDesktop = idx;
        this.showToast(`DESKTOP ${idx + 1}`, "#38bdf8", nowMs);
      }
      return;
    }

    if (target.startsWith("tab-close:")) {
      const id = target.slice(10);
      const tab = state.tabs.find((t) => t.id === id);
      if (tab && tab.closingProgress === undefined) {
        tab.closingProgress = 1;
        telemetry.recordTabClose(tab.id, tab.title);
        this.showToast(`CLOSED ${tab.title.toUpperCase()}`, "#f59e0b", nowMs);
      }
      return;
    }

    if (target.startsWith("tab:")) {
      const id = target.slice(4);
      if (id === "add") {
        if (state.closedTabs.length > 0) {
          const reopened = state.closedTabs.pop()!;
          state.tabs.push(reopened);
          state.activeTabId = reopened.id;
          this.showToast(`RESTORED ${reopened.title.toUpperCase()}`, "#34d399", nowMs);
        } else if (state.tabs.length < 5) {
          const newId = `scratch-${this.scratchCounter++}`;
          const newTab: OsTab = {
            id: newId,
            title: `Scratchpad ${this.scratchCounter - 1}`,
            kind: "scratch"
          };
          state.tabs.push(newTab);
          state.activeTabId = newId;
          this.showToast("NEW TAB OPENED", "#34d399", nowMs);
        }
      } else {
        state.activeTabId = id;
      }
      return;
    }

    if (target === "canvas:zoom-mode") {
      state.zoomMode = !state.zoomMode;
      this.gestureEngine.resetZoomSession();
      this.showToast(state.zoomMode ? "ZOOM MODE ON" : "PAN MODE ON", "#38bdf8", nowMs);
      return;
    }

    if (target === "canvas:zoom-in") {
      state.zoomScale = clamp(state.zoomScale + 0.25, 0.5, 3.0);
      telemetry.recordZoomAction(state.zoomScale, "button-in");
      return;
    }

    if (target === "canvas:zoom-out") {
      state.zoomScale = clamp(state.zoomScale - 0.25, 0.5, 3.0);
      telemetry.recordZoomAction(state.zoomScale, "button-out");
      return;
    }

    if (target === "canvas:reset") {
      state.zoomScale = 1.0;
      state.panX = 0;
      state.panY = 0;
      telemetry.recordZoomAction(1.0, "reset");
      this.showToast("VIEW RESET 100%", "#34d399", nowMs);
      return;
    }

    if (target === "sys:wifi") state.toggles.wifi = !state.toggles.wifi;
    else if (target === "sys:bluetooth") state.toggles.bluetooth = !state.toggles.bluetooth;
    else if (target === "sys:mute") state.toggles.mute = !state.toggles.mute;
    else if (target === "sys:dnd") state.toggles.dnd = !state.toggles.dnd;
  }

  private drawOsWorkspace(
    ctx: CanvasRenderingContext2D,
    osRect: Rect,
    dockRect: Rect,
    state: OsState,
    maxScroll: number,
    nowMs: number
  ): void {
    ctx.save();

    // OS Window shell with brightness tint
    const alphaBg = clamp(0.88 - (state.brightness - 0.25) * 0.24, 0.62, 0.88);
    ctx.fillStyle = `rgba(9, 15, 27, ${alphaBg.toFixed(2)})`;
    ctx.strokeStyle = "rgba(125, 211, 252, 0.28)";
    ctx.lineWidth = 1.5;
    ctx.beginPath();
    ctx.roundRect(osRect.x, osRect.y, osRect.w, osRect.h, 24);
    ctx.fill();
    ctx.stroke();

    // Clip sliding desktop viewports cleanly inside osRect
    ctx.save();
    ctx.beginPath();
    ctx.roundRect(osRect.x, osRect.y, osRect.w, osRect.h, 24);
    ctx.clip();

    for (let i = 0; i < 3; i++) {
      const rel = i - state.desktopSlideOffset;
      if (Math.abs(rel) > 1.08) continue;

      const dx = rel * (osRect.w + 24);
      ctx.save();
      ctx.translate(dx, 0);
      if (i === 0) this.drawDesktop1(ctx, osRect, state, maxScroll, nowMs);
      else if (i === 1) this.drawDesktop2(ctx, osRect, state, nowMs);
      else this.drawDesktop3(ctx, osRect, state, nowMs);
      ctx.restore();
    }
    ctx.restore();

    // Unobtrusive Gesture State HUD Badge (top-right corner of OS window)
    this.drawGestureBadge(ctx, osRect, state, nowMs);

    // Persistent Bottom OS Dock
    this.drawOsDock(ctx, dockRect, state, nowMs);

    ctx.restore();
  }

  private drawDesktop1(
    ctx: CanvasRenderingContext2D,
    osRect: Rect,
    state: OsState,
    maxScroll: number,
    nowMs: number
  ): void {
    const tabBarX = osRect.x + 20;
    const tabBarY = osRect.y + 18;
    const addW = 36;
    const availW = osRect.w - 40 - addW - 10;
    const tabCount = Math.max(1, state.tabs.length);
    const tabW = clamp(availW / tabCount - 8, 108, 200);

    // Tab strip
    state.tabs.forEach((tab, idx) => {
      const tx = tabBarX + idx * (tabW + 8);
      const tabRect: Rect = { x: tx, y: tabBarY, w: tabW, h: 36 };
      const closeRect: Rect = { x: tx + tabW - 26, y: tabBarY + 7, w: 20, h: 22 };
      const isActive = state.activeTabId === tab.id;
      const isHovered = this.hoveredId === `tab:${tab.id}` || this.hoveredId === `tab-close:${tab.id}`;
      const isCloseHovered = this.hoveredId === `tab-close:${tab.id}`;
      const isPressed = this.isPressedVisual(`tab:${tab.id}`, nowMs);
      const fade = tab.closingProgress ?? 1;

      ctx.save();
      ctx.globalAlpha = clamp(fade, 0, 1);
      this.withTactileTransform(ctx, tabRect, isHovered, isPressed, () => {
        ctx.beginPath();
        ctx.roundRect(tabRect.x, tabRect.y, tabRect.w, tabRect.h, 11);
        ctx.fillStyle = isActive
          ? "rgba(56, 189, 248, 0.24)"
          : isHovered
            ? "rgba(255, 255, 255, 0.1)"
            : "rgba(255, 255, 255, 0.04)";
        ctx.fill();
        ctx.lineWidth = isActive || isHovered ? 1.6 : 1;
        ctx.strokeStyle = isActive
          ? "#38bdf8"
          : isHovered
            ? "rgba(125, 211, 252, 0.5)"
            : "rgba(255, 255, 255, 0.1)";
        ctx.stroke();

        ctx.font = "600 12px Inter, sans-serif";
        ctx.fillStyle = isActive ? "#eef6ff" : "#93a7c2";
        ctx.textAlign = "left";
        ctx.textBaseline = "middle";
        ctx.fillText(tab.title, tabRect.x + 12, tabRect.y + 18, tabRect.w - 42);

        // Distinct '×' close hit-target
        ctx.beginPath();
        ctx.roundRect(closeRect.x, closeRect.y, closeRect.w, closeRect.h, 6);
        ctx.fillStyle = isCloseHovered ? "rgba(248, 113, 113, 0.3)" : "rgba(255, 255, 255, 0.06)";
        ctx.fill();
        ctx.font = "700 12px JetBrains Mono, monospace";
        ctx.fillStyle = isCloseHovered ? "#fca5a5" : "#93a7c2";
        ctx.textAlign = "center";
        ctx.fillText("×", closeRect.x + closeRect.w / 2, closeRect.y + closeRect.h / 2 + 0.5);
      });
      ctx.restore();
    });

    // '+' Add / Restore Tab button
    const addX = Math.min(tabBarX + state.tabs.length * (tabW + 8), osRect.x + osRect.w - 20 - addW);
    const addRect: Rect = { x: addX, y: tabBarY, w: addW, h: 36 };
    const addHover = this.hoveredId === "tab:add";
    const addPressed = this.isPressedVisual("tab:add", nowMs);
    this.withTactileTransform(ctx, addRect, addHover, addPressed, () => {
      ctx.beginPath();
      ctx.roundRect(addRect.x, addRect.y, addRect.w, addRect.h, 11);
      ctx.fillStyle = addHover ? "rgba(52, 211, 153, 0.22)" : "rgba(255, 255, 255, 0.06)";
      ctx.fill();
      ctx.strokeStyle = addHover ? "#34d399" : "rgba(255, 255, 255, 0.14)";
      ctx.lineWidth = 1.2;
      ctx.stroke();
      ctx.font = "700 16px JetBrains Mono, monospace";
      ctx.fillStyle = "#eef6ff";
      ctx.textAlign = "center";
      ctx.textBaseline = "middle";
      ctx.fillText("+", addRect.x + addRect.w / 2, addRect.y + addRect.h / 2 + 1);
    });

    // Scrollable Feed Container
    const feedRect = this.computeFeedRect(osRect);
    ctx.save();
    ctx.beginPath();
    ctx.roundRect(feedRect.x, feedRect.y, feedRect.w, feedRect.h, 16);
    ctx.fillStyle = "rgba(12, 20, 34, 0.72)";
    ctx.fill();
    ctx.strokeStyle =
      this.isPinchScrolling || this.hoveredId === "feed:scroll"
        ? "rgba(56, 189, 248, 0.35)"
        : "rgba(255, 255, 255, 0.08)";
    ctx.lineWidth = 1;
    ctx.stroke();
    ctx.clip();

    const activeTab = state.tabs.find((t) => t.id === state.activeTabId);
    const scrollY = activeTab ? state.scrollOffsets[activeTab.id] ?? 0 : 0;

    if (!activeTab) {
      ctx.font = "600 14px Inter, sans-serif";
      ctx.fillStyle = "#93a7c2";
      ctx.textAlign = "center";
      ctx.fillText("All tabs closed — tap '+' above to restore or open a tab", feedRect.x + feedRect.w / 2, feedRect.y + feedRect.h / 2);
    } else if (activeTab.kind === "logs") {
      LOG_ENTRIES.forEach((entry, idx) => {
        const cardY = feedRect.y + 14 + idx * 74 - scrollY;
        if (cardY + 64 < feedRect.y || cardY > feedRect.y + feedRect.h) return;
        const cardW = feedRect.w - 36;
        ctx.fillStyle = "rgba(20, 31, 50, 0.85)";
        ctx.strokeStyle = "rgba(255, 255, 255, 0.08)";
        ctx.beginPath();
        ctx.roundRect(feedRect.x + 14, cardY, cardW, 62, 12);
        ctx.fill();
        ctx.stroke();

        ctx.fillStyle = "rgba(255,255,255,0.08)";
        ctx.beginPath();
        ctx.roundRect(feedRect.x + 26, cardY + 14, 46, 20, 6);
        ctx.fill();
        ctx.font = "700 10px JetBrains Mono, monospace";
        ctx.fillStyle = entry.color;
        ctx.textAlign = "center";
        ctx.fillText(entry.tag, feedRect.x + 49, cardY + 27);

        ctx.textAlign = "left";
        ctx.font = "600 13px Inter, sans-serif";
        ctx.fillStyle = "#eef6ff";
        ctx.fillText(entry.title, feedRect.x + 84, cardY + 26, cardW - 96);

        ctx.font = "400 11px JetBrains Mono, monospace";
        ctx.fillStyle = "#93a7c2";
        ctx.fillText(entry.detail, feedRect.x + 84, cardY + 46, cardW - 96);
      });
    } else if (activeTab.kind === "notes") {
      RESEARCH_NOTES.forEach((note, idx) => {
        const cardY = feedRect.y + 14 + idx * 106 - scrollY;
        if (cardY + 94 < feedRect.y || cardY > feedRect.y + feedRect.h) return;
        const cardW = feedRect.w - 36;
        ctx.fillStyle = "rgba(20, 31, 50, 0.85)";
        ctx.strokeStyle = "rgba(56, 189, 248, 0.16)";
        ctx.beginPath();
        ctx.roundRect(feedRect.x + 14, cardY, cardW, 92, 14);
        ctx.fill();
        ctx.stroke();

        ctx.textAlign = "left";
        ctx.font = "600 13px Inter, sans-serif";
        ctx.fillStyle = "#38bdf8";
        ctx.fillText(note.title, feedRect.x + 28, cardY + 26, cardW - 44);

        ctx.font = "400 12px Inter, sans-serif";
        ctx.fillStyle = "#cbd5e1";
        this.drawWrappedText(ctx, note.body, feedRect.x + 28, cardY + 48, cardW - 44, 17);
      });
    } else if (activeTab.kind === "gallery") {
      const colW = (feedRect.w - 50) / 2;
      GALLERY_CARDS.forEach((card, idx) => {
        const col = idx % 2;
        const row = Math.floor(idx / 2);
        const cx = feedRect.x + 14 + col * (colW + 12);
        const cy = feedRect.y + 14 + row * 164 - scrollY;
        if (cy + 150 < feedRect.y || cy > feedRect.y + feedRect.h) return;

        const grad = ctx.createLinearGradient(cx, cy, cx + colW, cy + 148);
        grad.addColorStop(0, card.c1);
        grad.addColorStop(1, card.c2);
        ctx.fillStyle = grad;
        ctx.beginPath();
        ctx.roundRect(cx, cy, colW, 148, 14);
        ctx.fill();

        // Subtle horizon/grid art
        ctx.strokeStyle = "rgba(255,255,255,0.22)";
        ctx.lineWidth = 1;
        ctx.beginPath();
        ctx.arc(cx + colW * 0.72, cy + 44, 22, 0, Math.PI * 2);
        ctx.moveTo(cx + 14, cy + 92);
        ctx.bezierCurveTo(cx + colW * 0.35, cy + 64, cx + colW * 0.65, cy + 110, cx + colW - 14, cy + 78);
        ctx.stroke();

        ctx.fillStyle = "rgba(7, 11, 18, 0.72)";
        ctx.beginPath();
        ctx.roundRect(cx + 10, cy + 98, colW - 20, 40, 9);
        ctx.fill();

        ctx.textAlign = "left";
        ctx.font = "600 12px Inter, sans-serif";
        ctx.fillStyle = "#eef6ff";
        ctx.fillText(card.title, cx + 18, cy + 115);
        ctx.font = "400 10px JetBrains Mono, monospace";
        ctx.fillStyle = "#93a7c2";
        ctx.fillText(card.meta, cx + 18, cy + 130);
      });
    } else {
      for (let i = 0; i < 6; i++) {
        const cardY = feedRect.y + 14 + i * 96 - scrollY;
        ctx.fillStyle = "rgba(20, 31, 50, 0.85)";
        ctx.beginPath();
        ctx.roundRect(feedRect.x + 14, cardY, feedRect.w - 36, 82, 12);
        ctx.fill();
        ctx.textAlign = "left";
        ctx.font = "600 13px Inter, sans-serif";
        ctx.fillStyle = "#eef6ff";
        ctx.fillText(`${activeTab.title} — Block ${i + 1}`, feedRect.x + 28, cardY + 30);
        ctx.font = "400 12px Inter, sans-serif";
        ctx.fillStyle = "#93a7c2";
        ctx.fillText("Pinch-drag vertically or flick with open palm to scroll smoothly.", feedRect.x + 28, cardY + 54);
      }
    }

    // Custom Visual Scrollbar
    if (maxScroll > 0 && activeTab) {
      const trackX = feedRect.x + feedRect.w - 11;
      const trackY = feedRect.y + 10;
      const trackH = feedRect.h - 20;
      ctx.fillStyle = "rgba(255, 255, 255, 0.08)";
      ctx.beginPath();
      ctx.roundRect(trackX, trackY, 5, trackH, 999);
      ctx.fill();

      const thumbH = Math.max(36, trackH * (feedRect.h / (feedRect.h + maxScroll)));
      const norm = clamp(scrollY / maxScroll, 0, 1);
      const thumbY = trackY + norm * (trackH - thumbH);
      const activeSb = this.hoveredId === "scrollbar:feed" || this.isPinchScrolling;
      ctx.fillStyle = activeSb ? "#34d399" : "#38bdf8";
      ctx.beginPath();
      ctx.roundRect(trackX - (activeSb ? 1 : 0), thumbY, activeSb ? 7 : 5, thumbH, 999);
      ctx.fill();
    }

    ctx.restore();
  }

  private drawDesktop2(
    ctx: CanvasRenderingContext2D,
    osRect: Rect,
    state: OsState,
    nowMs: number
  ): void {
    const barY = osRect.y + 18;
    const barX = osRect.x + 20;
    const rightEdge = osRect.x + osRect.w - 20;

    // Toolbar buttons: Zoom Mode toggle, -, %, +, Reset
    this.drawOsButton(
      ctx,
      { x: barX, y: barY, w: 128, h: 36 },
      "canvas:zoom-mode",
      state.zoomMode ? "Zoom Mode: ON" : "Pan Mode: ON",
      state.zoomMode,
      nowMs
    );

    this.drawOsButton(ctx, { x: rightEdge - 226, y: barY, w: 38, h: 36 }, "canvas:zoom-out", "−", false, nowMs);

    // Zoom percentage pill
    ctx.fillStyle = "rgba(15, 24, 39, 0.9)";
    ctx.strokeStyle = "rgba(56, 189, 248, 0.35)";
    ctx.beginPath();
    ctx.roundRect(rightEdge - 182, barY, 58, 36, 10);
    ctx.fill();
    ctx.stroke();
    ctx.font = "700 12px JetBrains Mono, monospace";
    ctx.fillStyle = "#eef6ff";
    ctx.textAlign = "center";
    ctx.textBaseline = "middle";
    ctx.fillText(`${Math.round(state.zoomScale * 100)}%`, rightEdge - 153, barY + 18);

    this.drawOsButton(ctx, { x: rightEdge - 118, y: barY, w: 38, h: 36 }, "canvas:zoom-in", "+", false, nowMs);
    this.drawOsButton(ctx, { x: rightEdge - 72, y: barY, w: 72, h: 36 }, "canvas:reset", "Reset", false, nowMs);

    // Inspectable Vector Map / Spatial Diagram Viewport
    const view = this.computeCanvasViewRect(osRect);
    ctx.save();
    ctx.beginPath();
    ctx.roundRect(view.x, view.y, view.w, view.h, 16);
    ctx.fillStyle = "#08111e";
    ctx.fill();
    ctx.strokeStyle =
      this.isPanningCanvas || state.zoomMode
        ? "rgba(52, 211, 153, 0.45)"
        : "rgba(56, 189, 248, 0.25)";
    ctx.lineWidth = 1.2;
    ctx.stroke();
    ctx.clip();

    const cx = view.x + view.w / 2 + state.panX;
    const cy = view.y + view.h / 2 + state.panY;

    ctx.save();
    ctx.translate(cx, cy);
    ctx.scale(state.zoomScale, state.zoomScale);

    // Coordinate grid
    ctx.strokeStyle = "rgba(56, 189, 248, 0.1)";
    ctx.lineWidth = 1 / state.zoomScale;
    for (let gx = -500; gx <= 500; gx += 40) {
      ctx.beginPath();
      ctx.moveTo(gx, -400);
      ctx.lineTo(gx, 400);
      ctx.stroke();
    }
    for (let gy = -400; gy <= 400; gy += 40) {
      ctx.beginPath();
      ctx.moveTo(-500, gy);
      ctx.lineTo(500, gy);
      ctx.stroke();
    }

    // Concentric topographic / radar rings
    for (const rad of [70, 130, 200, 275]) {
      ctx.beginPath();
      ctx.arc(0, 0, rad, 0, Math.PI * 2);
      ctx.strokeStyle = rad === 130 ? "rgba(34, 211, 238, 0.3)" : "rgba(148, 163, 184, 0.16)";
      ctx.lineWidth = 1.3 / state.zoomScale;
      ctx.stroke();
    }

    // Transit / data links between spatial nodes
    const nodes = [
      { x: 0, y: 0, r: 16, label: "CORE HUB", sub: "0, 0 • Online", color: "#34d399" },
      { x: -165, y: -75, r: 12, label: "LAB ALPHA", sub: "Optics Array", color: "#38bdf8" },
      { x: 155, y: -62, r: 12, label: "SENSOR BAY", sub: "LiDAR + IR", color: "#22d3ee" },
      { x: -115, y: 105, r: 12, label: "ATRIUM WEST", sub: "Relay Node 4", color: "#818cf8" },
      { x: 170, y: 92, r: 12, label: "DOCK EAST", sub: "Telemetry Bus", color: "#f59e0b" }
    ];

    ctx.strokeStyle = "rgba(56, 189, 248, 0.42)";
    ctx.lineWidth = 2 / state.zoomScale;
    ctx.beginPath();
    for (let i = 1; i < nodes.length; i++) {
      ctx.moveTo(nodes[0].x, nodes[0].y);
      ctx.lineTo(nodes[i].x, nodes[i].y);
    }
    ctx.moveTo(nodes[1].x, nodes[1].y);
    ctx.lineTo(nodes[3].x, nodes[3].y);
    ctx.moveTo(nodes[2].x, nodes[2].y);
    ctx.lineTo(nodes[4].x, nodes[4].y);
    ctx.stroke();

    for (const n of nodes) {
      ctx.beginPath();
      ctx.arc(n.x, n.y, n.r, 0, Math.PI * 2);
      ctx.fillStyle = "rgba(10, 18, 32, 0.9)";
      ctx.fill();
      ctx.lineWidth = 2.4 / state.zoomScale;
      ctx.strokeStyle = n.color;
      ctx.stroke();

      ctx.font = "700 10px JetBrains Mono, monospace";
      ctx.fillStyle = "#eef6ff";
      ctx.textAlign = "center";
      ctx.fillText(n.label, n.x, n.y - n.r - 8);
      ctx.font = "400 9px JetBrains Mono, monospace";
      ctx.fillStyle = "#93a7c2";
      ctx.fillText(n.sub, n.x, n.y + n.r + 14);
    }

    ctx.restore();

    // Helper hint at bottom of canvas
    ctx.font = "500 11px Inter, sans-serif";
    ctx.fillStyle = "rgba(226, 232, 240, 0.72)";
    ctx.textAlign = "left";
    ctx.fillText(
      "Pinch-drag to pan • Show 2 hands for Dual-Hand Pinch-to-Zoom • Or toggle Zoom Mode",
      view.x + 14,
      view.y + view.h - 12
    );
    ctx.restore();
  }

  private drawDesktop3(
    ctx: CanvasRenderingContext2D,
    osRect: Rect,
    state: OsState,
    nowMs: number
  ): void {
    const padX = osRect.x + 24;
    const innerW = osRect.w - 48;

    // Header + Live System Clock card
    const clockCard: Rect = { x: padX, y: osRect.y + 22, w: innerW, h: 122 };
    ctx.fillStyle = "rgba(15, 24, 39, 0.85)";
    ctx.strokeStyle = "rgba(56, 189, 248, 0.24)";
    ctx.lineWidth = 1.2;
    ctx.beginPath();
    ctx.roundRect(clockCard.x, clockCard.y, clockCard.w, clockCard.h, 16);
    ctx.fill();
    ctx.stroke();

    const now = new Date();
    const timeStr = now.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit", second: "2-digit" });
    const dateStr = now.toLocaleDateString([], { weekday: "long", month: "short", day: "numeric" });

    ctx.textAlign = "left";
    ctx.font = "700 34px JetBrains Mono, monospace";
    ctx.fillStyle = "#eef6ff";
    ctx.fillText(timeStr, clockCard.x + 22, clockCard.y + 56);

    ctx.font = "500 13px Inter, sans-serif";
    ctx.fillStyle = "#93a7c2";
    ctx.fillText(dateStr, clockCard.x + 22, clockCard.y + 84);

    // Status indicators on right of clock card
    ctx.textAlign = "right";
    ctx.font = "600 12px JetBrains Mono, monospace";
    ctx.fillStyle = "#34d399";
    ctx.fillText("OS WORKSPACE • NOMINAL", clockCard.x + clockCard.w - 22, clockCard.y + 44);
    ctx.font = "400 11px JetBrains Mono, monospace";
    ctx.fillStyle = "#93a7c2";
    ctx.fillText(
      `Touch Engine: ${state.mode === "air-pinch" ? "Air Pinch" : "Depth Air Tap"}`,
      clockCard.x + clockCard.w - 22,
      clockCard.y + 68
    );
    ctx.fillText(
      `Active Radios: ${state.toggles.wifi ? "Wi-Fi" : "Offline"} • ${state.toggles.bluetooth ? "BT On" : "BT Off"}`,
      clockCard.x + clockCard.w - 22,
      clockCard.y + 88
    );

    // Brightness & Volume Sliders
    const sliderStartY = osRect.y + 162;
    this.drawOsSlider(
      ctx,
      { x: padX, y: sliderStartY, w: innerW, h: 52 },
      "sys:brightness",
      "Display Brightness",
      (state.brightness - 0.25) / 0.75,
      `${Math.round(state.brightness * 100)}%`,
      "#fbbf24",
      nowMs
    );
    this.drawOsSlider(
      ctx,
      { x: padX, y: sliderStartY + 64, w: innerW, h: 52 },
      "sys:volume",
      state.toggles.mute ? "Master Volume (Muted)" : "Master Volume",
      state.toggles.mute ? 0 : state.volume,
      state.toggles.mute ? "MUTED" : `${Math.round(state.volume * 100)}%`,
      "#38bdf8",
      nowMs
    );

    // 4 Quick-Toggle Pills
    const pillY = sliderStartY + 132;
    const pillGap = 12;
    const pillW = (innerW - pillGap * 3) / 4;
    const toggleDefs = [
      { id: "sys:wifi", label: "Wi-Fi", active: state.toggles.wifi, color: "#38bdf8" },
      { id: "sys:bluetooth", label: "Bluetooth", active: state.toggles.bluetooth, color: "#818cf8" },
      { id: "sys:mute", label: "Mute", active: state.toggles.mute, color: "#f87171" },
      { id: "sys:dnd", label: "Do Not Disturb", active: state.toggles.dnd, color: "#a78bfa" }
    ];

    toggleDefs.forEach((t, idx) => {
      const r: Rect = { x: padX + idx * (pillW + pillGap), y: pillY, w: pillW, h: 68 };
      const isHovered = this.hoveredId === t.id;
      const isPressed = this.isPressedVisual(t.id, nowMs);

      this.withTactileTransform(ctx, r, isHovered, isPressed, () => {
        ctx.beginPath();
        ctx.roundRect(r.x, r.y, r.w, r.h, 14);
        ctx.fillStyle = t.active
          ? "rgba(56, 189, 248, 0.18)"
          : isHovered
            ? "rgba(255, 255, 255, 0.09)"
            : "rgba(15, 24, 39, 0.85)";
        ctx.fill();
        ctx.lineWidth = isHovered || isPressed ? 1.8 : 1.1;
        ctx.strokeStyle = isPressed
          ? "#34d399"
          : t.active
            ? t.color
            : isHovered
              ? "rgba(255,255,255,0.4)"
              : "rgba(255,255,255,0.1)";
        ctx.stroke();

        ctx.beginPath();
        ctx.arc(r.x + r.w / 2, r.y + 24, 7, 0, Math.PI * 2);
        ctx.fillStyle = t.active ? t.color : "rgba(148, 163, 184, 0.35)";
        ctx.fill();

        ctx.font = "600 12px Inter, sans-serif";
        ctx.fillStyle = t.active ? "#eef6ff" : "#93a7c2";
        ctx.textAlign = "center";
        ctx.textBaseline = "alphabetic";
        ctx.fillText(t.label, r.x + r.w / 2, r.y + 52);
      });
    });
  }

  private drawOsSlider(
    ctx: CanvasRenderingContext2D,
    r: Rect,
    id: string,
    label: string,
    normVal: number,
    valueLabel: string,
    accent: string,
    nowMs: number
  ): void {
    const isHovered = this.hoveredId === id;
    const isPressed =
      this.draggingSliderId === id ||
      this.depthDraggingSliderId === id ||
      this.isPressedVisual(id, nowMs);

    ctx.save();
    ctx.beginPath();
    ctx.roundRect(r.x, r.y, r.w, r.h, 14);
    ctx.fillStyle = isPressed
      ? "rgba(56, 189, 248, 0.14)"
      : isHovered
        ? "rgba(24, 38, 60, 0.88)"
        : "rgba(15, 24, 39, 0.82)";
    ctx.fill();
    ctx.lineWidth = isHovered || isPressed ? 1.6 : 1;
    ctx.strokeStyle = isPressed ? "#34d399" : isHovered ? "#38bdf8" : "rgba(255,255,255,0.1)";
    ctx.stroke();

    ctx.font = "600 12px Inter, sans-serif";
    ctx.fillStyle = "#cbd5e1";
    ctx.textAlign = "left";
    ctx.fillText(label, r.x + 16, r.y + 19);

    ctx.font = "700 12px JetBrains Mono, monospace";
    ctx.fillStyle = "#eef6ff";
    ctx.textAlign = "right";
    ctx.fillText(valueLabel, r.x + r.w - 16, r.y + 19);

    const trackX = r.x + 18;
    const trackW = r.w - 36;
    const trackY = r.y + 36;
    ctx.lineCap = "round";
    ctx.lineWidth = 6;
    ctx.strokeStyle = "rgba(255, 255, 255, 0.14)";
    ctx.beginPath();
    ctx.moveTo(trackX, trackY);
    ctx.lineTo(trackX + trackW, trackY);
    ctx.stroke();

    const fillX = trackX + trackW * clamp(normVal, 0, 1);
    ctx.strokeStyle = isPressed ? "#34d399" : accent;
    ctx.beginPath();
    ctx.moveTo(trackX, trackY);
    ctx.lineTo(fillX, trackY);
    ctx.stroke();

    ctx.beginPath();
    ctx.arc(fillX, trackY, isPressed ? 9 : 7.5, 0, Math.PI * 2);
    ctx.fillStyle = "#eef6ff";
    ctx.fill();
    ctx.restore();
  }

  private drawOsButton(
    ctx: CanvasRenderingContext2D,
    r: Rect,
    id: string,
    label: string,
    active: boolean,
    nowMs: number
  ): void {
    const isHovered = this.hoveredId === id;
    const isPressed = this.isPressedVisual(id, nowMs);

    this.withTactileTransform(ctx, r, isHovered, isPressed, () => {
      ctx.beginPath();
      ctx.roundRect(r.x, r.y, r.w, r.h, 10);
      ctx.fillStyle = isPressed
        ? "rgba(52, 211, 153, 0.28)"
        : active
          ? "rgba(52, 211, 153, 0.22)"
          : isHovered
            ? "rgba(56, 189, 248, 0.22)"
            : "rgba(255, 255, 255, 0.06)";
      ctx.fill();
      ctx.lineWidth = isHovered || active || isPressed ? 1.6 : 1;
      ctx.strokeStyle = isPressed || active
        ? "#34d399"
        : isHovered
          ? "#38bdf8"
          : "rgba(255, 255, 255, 0.12)";
      ctx.stroke();

      ctx.font = "600 12px Inter, sans-serif";
      ctx.fillStyle = "#eef6ff";
      ctx.textAlign = "center";
      ctx.textBaseline = "middle";
      ctx.fillText(label, r.x + r.w / 2, r.y + r.h / 2);
    });
  }

  private drawOsDock(
    ctx: CanvasRenderingContext2D,
    dockRect: Rect,
    state: OsState,
    nowMs: number
  ): void {
    ctx.save();
    ctx.beginPath();
    ctx.roundRect(dockRect.x, dockRect.y, dockRect.w, dockRect.h, 18);
    ctx.fillStyle = "rgba(9, 15, 27, 0.85)";
    ctx.fill();
    ctx.strokeStyle = "rgba(125, 211, 252, 0.26)";
    ctx.lineWidth = 1.2;
    ctx.stroke();

    const arrowW = 36;
    const dockPad = 8;
    this.drawOsButton(
      ctx,
      { x: dockRect.x + dockPad, y: dockRect.y + 8, w: arrowW, h: dockRect.h - 16 },
      "dock:prev",
      "‹",
      false,
      nowMs
    );

    const pillStartX = dockRect.x + dockPad + arrowW + 8;
    const pillW = 94;
    const labels = ["1 Browse", "2 Canvas", "3 System"];
    for (let i = 0; i < 3; i++) {
      this.drawOsButton(
        ctx,
        { x: pillStartX + i * (pillW + 8), y: dockRect.y + 8, w: pillW, h: dockRect.h - 16 },
        `dock:desktop:${i}`,
        labels[i],
        state.activeDesktop === i,
        nowMs
      );
    }

    this.drawOsButton(
      ctx,
      { x: pillStartX + 3 * (pillW + 8), y: dockRect.y + 8, w: arrowW, h: dockRect.h - 16 },
      "dock:next",
      "›",
      false,
      nowMs
    );

    // Right status readout on dock: active tab + current gesture mode
    const activeTab = state.tabs.find((t) => t.id === state.activeTabId);
    const infoX = pillStartX + 3 * (pillW + 8) + arrowW + 14;
    if (dockRect.x + dockRect.w - infoX > 90) {
      ctx.textAlign = "left";
      ctx.font = "600 11px JetBrains Mono, monospace";
      ctx.fillStyle = "#93a7c2";
      ctx.fillText(
        `TAB: ${activeTab ? activeTab.title : "None"}`,
        infoX,
        dockRect.y + 22,
        dockRect.x + dockRect.w - infoX - 12
      );
      ctx.fillStyle = state.mode === "air-pinch" ? "#38bdf8" : "#34d399";
      ctx.fillText(
        `MODE: ${state.mode === "air-pinch" ? "AIR PINCH" : "DEPTH TAP"}`,
        infoX,
        dockRect.y + 38
      );
    }

    ctx.restore();
  }

  private drawGestureBadge(
    ctx: CanvasRenderingContext2D,
    osRect: Rect,
    state: OsState,
    nowMs: number
  ): void {
    const label =
      this.toast && nowMs < this.toast.untilMs ? this.toast.text : state.gestureBadge;
    const color =
      this.toast && nowMs < this.toast.untilMs
        ? this.toast.color
        : state.gestureBadge.startsWith("Zooming") || state.gestureBadge === "Pinch-Scrolling"
          ? "#34d399"
          : state.gestureBadge === "Swiping Desktop"
            ? "#22d3ee"
            : "#93a7c2";

    ctx.save();
    ctx.font = "700 11px JetBrains Mono, monospace";
    const textW = ctx.measureText(label).width;
    const badgeW = textW + 24;
    const bx = osRect.x + osRect.w - badgeW;
    const by = osRect.y - 30;

    ctx.fillStyle = "rgba(9, 15, 27, 0.85)";
    ctx.strokeStyle = "rgba(125, 211, 252, 0.28)";
    ctx.beginPath();
    ctx.roundRect(bx, by, badgeW, 24, 999);
    ctx.fill();
    ctx.stroke();

    ctx.fillStyle = color;
    ctx.textAlign = "center";
    ctx.textBaseline = "middle";
    ctx.fillText(label, bx + badgeW / 2, by + 12);
    ctx.restore();
  }

  private drawZoomBridge(
    ctx: CanvasRenderingContext2D,
    p1: Point2D,
    p2: Point2D,
    scale: number
  ): void {
    ctx.save();
    ctx.strokeStyle = "rgba(52, 211, 153, 0.85)";
    ctx.lineWidth = 2.2;
    ctx.setLineDash([6, 4]);
    ctx.beginPath();
    ctx.moveTo(p1.x, p1.y);
    ctx.lineTo(p2.x, p2.y);
    ctx.stroke();
    ctx.setLineDash([]);

    const mx = (p1.x + p2.x) / 2;
    const my = (p1.y + p2.y) / 2;
    ctx.fillStyle = "rgba(9, 15, 27, 0.9)";
    ctx.beginPath();
    ctx.roundRect(mx - 34, my - 13, 68, 26, 999);
    ctx.fill();
    ctx.strokeStyle = "#34d399";
    ctx.lineWidth = 1.4;
    ctx.stroke();

    ctx.font = "700 11px JetBrains Mono, monospace";
    ctx.fillStyle = "#34d399";
    ctx.textAlign = "center";
    ctx.textBaseline = "middle";
    ctx.fillText(`${Math.round(scale * 100)}%`, mx, my);
    ctx.restore();
  }

  private drawGhostHand(
    ctx: CanvasRenderingContext2D,
    hand: { rawLandmarksCanvas: Point2D[]; thumbTip: Point2D },
    color: string
  ): void {
    const pts = hand.rawLandmarksCanvas;
    if (pts.length < 21) return;
    ctx.save();
    ctx.strokeStyle = color;
    ctx.globalAlpha = 0.2;
    ctx.lineWidth = 1.5;
    ctx.beginPath();
    for (const [a, b] of HAND_CONNECTIONS) {
      ctx.moveTo(pts[a].x, pts[a].y);
      ctx.lineTo(pts[b].x, pts[b].y);
    }
    ctx.stroke();
    ctx.globalAlpha = 0.4;
    ctx.fillStyle = color;
    ctx.beginPath();
    ctx.arc(hand.thumbTip.x, hand.thumbTip.y, 4, 0, Math.PI * 2);
    ctx.fill();
    ctx.restore();
  }

  private drawReticle(
    ctx: CanvasRenderingContext2D,
    cursor: Point2D,
    state: OsState,
    pinch: PinchState,
    depth: DepthTapState,
    isPrimary: boolean
  ): void {
    ctx.save();
    const hovering = isPrimary && this.hoveredId !== null;

    if (state.mode === "air-pinch") {
      const active = pinch.isPinching;
      const radius = active ? 8 : hovering ? 13 : 11;
      const closeness = clamp(1 - (pinch.pinchRatio - 0.4) / 0.5, 0, 1);

      ctx.beginPath();
      ctx.arc(cursor.x, cursor.y, 22 - closeness * 11, 0, Math.PI * 2);
      ctx.strokeStyle = active
        ? "rgba(52, 211, 153, 0.85)"
        : hovering
          ? "rgba(56, 189, 248, 0.55)"
          : "rgba(148, 163, 184, 0.35)";
      ctx.lineWidth = 1.5;
      ctx.stroke();

      ctx.beginPath();
      ctx.arc(cursor.x, cursor.y, radius, 0, Math.PI * 2);
      ctx.strokeStyle = active ? "#34d399" : hovering ? "#38bdf8" : "#eef6ff";
      ctx.lineWidth = 2;
      ctx.stroke();

      ctx.beginPath();
      ctx.arc(cursor.x, cursor.y, 3, 0, Math.PI * 2);
      ctx.fillStyle = active ? "#34d399" : "#eef6ff";
      ctx.fill();

      if (isPrimary) {
        ctx.font = "600 10px JetBrains Mono, monospace";
        ctx.fillStyle = active ? "#34d399" : "#cbd5e1";
        ctx.textAlign = "left";
        ctx.fillText(`${pinch.phase.toUpperCase()} ${pinch.pinchRatio.toFixed(2)}`, cursor.x + 16, cursor.y + 4);
      }
    } else {
      const prox = clamp(depth.proximity, 0, 1);
      const touching = depth.isTouching;
      ctx.beginPath();
      ctx.arc(cursor.x, cursor.y, 26 - prox * 15, 0, Math.PI * 2);
      ctx.strokeStyle = touching ? "#34d399" : "rgba(56, 189, 248, 0.55)";
      ctx.lineWidth = 1.5;
      ctx.stroke();

      if (prox > 0.05) {
        ctx.beginPath();
        ctx.arc(cursor.x, cursor.y, 14, -Math.PI / 2, -Math.PI / 2 + Math.PI * 2 * prox);
        ctx.strokeStyle = touching ? "#34d399" : "#38bdf8";
        ctx.lineWidth = 2.6;
        ctx.stroke();
      }

      ctx.beginPath();
      ctx.arc(cursor.x, cursor.y, touching ? 5.5 : 3.2, 0, Math.PI * 2);
      ctx.fillStyle = touching ? "#34d399" : "#eef6ff";
      ctx.fill();

      if (isPrimary) {
        ctx.font = "600 10px JetBrains Mono, monospace";
        ctx.fillStyle = touching ? "#34d399" : "#cbd5e1";
        ctx.textAlign = "left";
        ctx.fillText(`${depth.phase.toUpperCase()} ${Math.round(prox * 100)}%`, cursor.x + 18, cursor.y + 4);
      }
    }
    ctx.restore();
  }

  private drawRipples(ctx: CanvasRenderingContext2D, nowMs: number): void {
    this.ripples = this.ripples.filter((r) => nowMs - r.startMs < r.durationMs);
    for (const r of this.ripples) {
      const t = (nowMs - r.startMs) / r.durationMs;
      const radius = 10 + t * 40;
      ctx.save();
      ctx.beginPath();
      ctx.arc(r.x, r.y, radius, 0, Math.PI * 2);
      ctx.strokeStyle = r.color;
      ctx.globalAlpha = (1 - t) * 0.72;
      ctx.lineWidth = 2.4 * (1 - t * 0.6);
      ctx.stroke();
      ctx.restore();
    }
  }

  private drawWrappedText(
    ctx: CanvasRenderingContext2D,
    text: string,
    x: number,
    y: number,
    maxWidth: number,
    lineHeight: number
  ): void {
    const words = text.split(" ");
    let line = "";
    let curY = y;
    for (const word of words) {
      const test = line ? `${line} ${word}` : word;
      if (ctx.measureText(test).width > maxWidth && line) {
        ctx.fillText(line, x, curY);
        line = word;
        curY += lineHeight;
      } else {
        line = test;
      }
    }
    if (line) ctx.fillText(line, x, curY);
  }

  private isPressedVisual(id: string, nowMs: number): boolean {
    if (this.pressedId === id) return true;
    return this.depressedFlash?.id === id && nowMs < this.depressedFlash.untilMs;
  }

  private withTactileTransform(
    ctx: CanvasRenderingContext2D,
    r: Rect,
    isHovered: boolean,
    isPressed: boolean,
    drawFn: () => void
  ): void {
    ctx.save();
    const cx = r.x + r.w / 2;
    const cy = r.y + r.h / 2;
    const scale = isPressed ? 0.96 : isHovered ? 1.015 : 1;
    const offsetY = isPressed ? 2.2 : isHovered ? -1.2 : 0;
    ctx.translate(cx, cy + offsetY);
    ctx.scale(scale, scale);
    ctx.translate(-cx, -cy);
    drawFn();
    ctx.restore();
  }

  private showToast(text: string, color: string, nowMs: number): void {
    this.toast = { text, color, untilMs: nowMs + 1100 };
  }

  private spawnRipple(pos: Point2D, color: string, nowMs: number): void {
    this.ripples.push({ x: pos.x, y: pos.y, startMs: nowMs, durationMs: 400, color });
    if (this.ripples.length > 10) this.ripples.shift();
  }
}

export { VirtualOsEngine as VirtualTouchscreenEngine };
