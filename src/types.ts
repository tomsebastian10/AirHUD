export interface Point2D {
  x: number;
  y: number;
}

export interface Point3D extends Point2D {
  z?: number;
}

export interface NormalizedLandmark {
  x: number;
  y: number;
  z: number;
}

export type TouchMode = "air-pinch" | "depth-tap";

/** @deprecated Alias kept for backwards compatibility */
export type InteractionMode = TouchMode;

export type PinchPhase = "idle" | "pinching" | "cooldown";

export type DepthTapPhase = "hover" | "approaching" | "touchdown" | "cooldown";

export type DesktopId = 0 | 1 | 2;

export type TabKind = "logs" | "notes" | "gallery" | "scratch";

export interface OsTab {
  id: string;
  title: string;
  kind: TabKind;
  /** 1 -> 0 fade-out animation progress when closing */
  closingProgress?: number;
}

export interface SmoothedHandFrame {
  timestampMs: number;
  wrist: Point3D;
  thumbTip: Point3D;
  indexTip: Point3D;
  middleMcp: Point3D;
  middleTip: Point3D;
  rawLandmarksCanvas: Point2D[];
  handSizePx: number;
  /** Positive scale-invariant index protrusion toward camera: -(z8 - z0) / palmLen2D */
  pushDepthRatio: number;
  /** Smoothed palm velocity in px/s */
  palmVelocity: Point2D;
  /** Smoothed index fingertip velocity in px/s */
  indexVelocity: Point2D;
}

export interface PinchState {
  isPinching: boolean;
  justPressed: boolean;
  justReleased: boolean;
  normalizedDistance: number;
  pinchRatio: number;
  inCooldown: boolean;
  phase: PinchPhase;
}

export interface DepthTapState {
  isTouching: boolean;
  justTouched: boolean;
  justReleased: boolean;
  pushDepthRatio: number;
  /** 0..1+ normalized progress toward virtual touch plane */
  proximity: number;
  inCooldown: boolean;
  phase: DepthTapPhase;
}

export interface HandTrackingInput {
  hand: SmoothedHandFrame;
  pinch: PinchState;
  depthTap: DepthTapState;
}

export interface SystemToggles {
  wifi: boolean;
  bluetooth: boolean;
  mute: boolean;
  dnd: boolean;
}

export interface OsState {
  mode: TouchMode;
  activeDesktop: DesktopId;
  /** Animated slide position 0..2 */
  desktopSlideOffset: number;
  tabs: OsTab[];
  closedTabs: OsTab[];
  activeTabId: string;
  scrollOffsets: Record<string, number>;
  scrollVelocities: Record<string, number>;
  /** Desktop 2 viewer zoom (0.5..3.0) and pan offsets */
  zoomScale: number;
  panX: number;
  panY: number;
  zoomMode: boolean;
  /** Desktop 3 controls */
  brightness: number;
  volume: number;
  toggles: SystemToggles;
  gestureBadge: string;
}

export type TelemetryEventKind =
  | "touch_success"
  | "accidental_trigger"
  | "premature_press"
  | "aborted_touch"
  | "manual_flag"
  | "scroll_events"
  | "desktop_switches"
  | "zoom_actions"
  | "tab_closes";

export interface TelemetryEvent {
  id: number;
  timestampIso: string;
  elapsedMs: number;
  mode: TouchMode;
  kind: TelemetryEventKind;
  target: string;
  selectionLatencyMs?: number;
  detail: string;
}

export interface TelemetrySummary {
  mode: TouchMode;
  completedTouches: number;
  accidentalOrPremature: number;
  abortedTouches: number;
  scroll_events: number;
  desktop_switches: number;
  zoom_actions: number;
  tab_closes: number;
  avgSelectionTimeMs: number | null;
  touchAccuracyRate: number | null; // 0..100
  recentEvents: TelemetryEvent[];
}
