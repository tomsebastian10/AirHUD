import type { NormalizedLandmark, Point2D, Point3D } from "../types";

/**
 * 1D One-Euro Filter: suppresses jitter when stationary while keeping lag low during rapid movement.
 */
export class OneEuroFilter {
  private prevRaw: number | null = null;
  private prevFiltered: number | null = null;
  private prevDeriv = 0;
  private prevTimeMs: number | null = null;

  constructor(
    private readonly minCutoff = 1.6,
    private readonly beta = 0.015,
    private readonly dCutoff = 1.0
  ) {}

  reset(): void {
    this.prevRaw = null;
    this.prevFiltered = null;
    this.prevDeriv = 0;
    this.prevTimeMs = null;
  }

  filter(value: number, timestampMs: number): number {
    if (this.prevRaw === null || this.prevFiltered === null || this.prevTimeMs === null) {
      this.prevRaw = value;
      this.prevFiltered = value;
      this.prevDeriv = 0;
      this.prevTimeMs = timestampMs;
      return value;
    }

    const dtSec = Math.max((timestampMs - this.prevTimeMs) / 1000, 1 / 240);
    this.prevTimeMs = timestampMs;

    const rawDeriv = (value - this.prevRaw) / dtSec;
    this.prevRaw = value;

    const alphaD = OneEuroFilter.alpha(this.dCutoff, dtSec);
    this.prevDeriv = alphaD * rawDeriv + (1 - alphaD) * this.prevDeriv;

    const cutoff = this.minCutoff + this.beta * Math.abs(this.prevDeriv);
    const alpha = OneEuroFilter.alpha(cutoff, dtSec);
    this.prevFiltered = alpha * value + (1 - alpha) * this.prevFiltered;
    return this.prevFiltered;
  }

  private static alpha(cutoffHz: number, dtSec: number): number {
    const tau = 1 / (2 * Math.PI * cutoffHz);
    return 1 / (1 + tau / dtSec);
  }
}

export class Point2DSmoother {
  private readonly filterX: OneEuroFilter;
  private readonly filterY: OneEuroFilter;

  constructor(minCutoff = 1.8, beta = 0.018) {
    this.filterX = new OneEuroFilter(minCutoff, beta);
    this.filterY = new OneEuroFilter(minCutoff, beta);
  }

  reset(): void {
    this.filterX.reset();
    this.filterY.reset();
  }

  filter(point: Point2D, timestampMs: number): Point2D {
    return {
      x: this.filterX.filter(point.x, timestampMs),
      y: this.filterY.filter(point.y, timestampMs)
    };
  }
}

export class Point3DSmoother {
  private readonly filterX: OneEuroFilter;
  private readonly filterY: OneEuroFilter;
  private readonly filterZ: OneEuroFilter;

  constructor(minCutoff = 1.8, beta = 0.018) {
    this.filterX = new OneEuroFilter(minCutoff, beta);
    this.filterY = new OneEuroFilter(minCutoff, beta);
    this.filterZ = new OneEuroFilter(minCutoff * 0.85, beta * 0.8);
  }

  reset(): void {
    this.filterX.reset();
    this.filterY.reset();
    this.filterZ.reset();
  }

  filter(point: Point3D, timestampMs: number): Point3D {
    return {
      x: this.filterX.filter(point.x, timestampMs),
      y: this.filterY.filter(point.y, timestampMs),
      z: point.z !== undefined ? this.filterZ.filter(point.z, timestampMs) : undefined
    };
  }
}

/**
 * Exponential moving average helper for gentle HUD anchor damping.
 */
export function expSmoothPoint(prev: Point2D | null, next: Point2D, alpha: number): Point2D {
  if (!prev) {
    return { x: next.x, y: next.y };
  }
  return {
    x: prev.x + alpha * (next.x - prev.x),
    y: prev.y + alpha * (next.y - prev.y)
  };
}

/**
 * Projects a MediaPipe normalized landmark [0..1] onto a horizontally mirrored
 * canvas matching CSS `object-fit: cover`.
 */
export function projectLandmarkToMirroredCanvas(
  lm: NormalizedLandmark,
  videoWidth: number,
  videoHeight: number,
  canvasWidth: number,
  canvasHeight: number
): Point2D {
  const projected = projectLandmark3DToMirroredCanvas(
    lm,
    videoWidth,
    videoHeight,
    canvasWidth,
    canvasHeight
  );
  return { x: projected.x, y: projected.y };
}

/**
 * Projects a MediaPipe normalized 3D landmark onto mirrored canvas pixel coordinates,
 * scaling `z` into the same pixel metric as `x`.
 */
export function projectLandmark3DToMirroredCanvas(
  lm: NormalizedLandmark,
  videoWidth: number,
  videoHeight: number,
  canvasWidth: number,
  canvasHeight: number
): Point3D {
  if (videoWidth <= 0 || videoHeight <= 0) {
    return {
      x: (1 - lm.x) * canvasWidth,
      y: lm.y * canvasHeight,
      z: lm.z * canvasWidth
    };
  }

  const scale = Math.max(canvasWidth / videoWidth, canvasHeight / videoHeight);
  const scaledWidth = videoWidth * scale;
  const scaledHeight = videoHeight * scale;
  const offsetX = (scaledWidth - canvasWidth) / 2;
  const offsetY = (scaledHeight - canvasHeight) / 2;

  return {
    x: (1 - lm.x) * scaledWidth - offsetX,
    y: lm.y * scaledHeight - offsetY,
    z: lm.z * scaledWidth
  };
}

export function distance2D(a: Point2D, b: Point2D): number {
  return Math.hypot(a.x - b.x, a.y - b.y);
}

