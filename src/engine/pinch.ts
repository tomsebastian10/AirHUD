import type { PinchPhase, PinchState, Point3D } from "../types";
import { distance2D } from "./smoothing";

export interface PinchConfig {
  engageRatio: number;
  releaseRatio: number;
  cooldownMs: number;
  debounceFrames: number;
  zWeight: number;
}

const DEFAULT_CONFIG: PinchConfig = {
  engageRatio: 0.40,
  releaseRatio: 0.54,
  cooldownMs: 350,
  debounceFrames: 2,
  zWeight: 0.35
};

/**
 * Scale-invariant pinch detector using normalized thumb-index tip distance
 * divided by palm reference length (wrist 0 to middle MCP 9), with consecutive-frame
 * debouncing, widened hysteresis, optional mild Z-depth weighting, and cooldown.
 */
export class PinchDetector {
  private readonly config: PinchConfig;
  private isPinching = false;
  private lastTriggerMs = -Infinity;
  private engageStreak = 0;
  private releaseStreak = 0;

  constructor(config: Partial<PinchConfig> = {}) {
    this.config = { ...DEFAULT_CONFIG, ...config };
  }

  getConfig(): Readonly<PinchConfig> {
    return { ...this.config };
  }

  setThresholds(engageRatio: number, releaseRatio: number): void {
    const clampedEngage = Math.max(0.15, Math.min(0.75, engageRatio));
    const clampedRelease = Math.max(clampedEngage + 0.04, Math.min(0.95, releaseRatio));
    this.config.engageRatio = Number(clampedEngage.toFixed(2));
    this.config.releaseRatio = Number(clampedRelease.toFixed(2));
  }

  setZWeight(zWeight: number): void {
    this.config.zWeight = Number(Math.max(0, Math.min(1, zWeight)).toFixed(2));
  }

  reset(): void {
    this.isPinching = false;
    this.lastTriggerMs = -Infinity;
    this.engageStreak = 0;
    this.releaseStreak = 0;
  }

  recordCooldown(nowMs: number): void {
    this.lastTriggerMs = nowMs;
  }

  update(
    thumbTip: Point3D,
    indexTip: Point3D,
    handSizePx: number,
    nowMs: number,
    palmDepthDeltaPx = 0
  ): PinchState {
    const weightedPalmZ = this.config.zWeight * palmDepthDeltaPx;
    const effectivePalmSize = Math.hypot(handSizePx, weightedPalmZ);
    const safeScale = Math.max(effectivePalmSize, 16);

    const dz =
      thumbTip.z !== undefined && indexTip.z !== undefined
        ? this.config.zWeight * (thumbTip.z - indexTip.z)
        : 0;
    const pinchDistPx = Math.hypot(distance2D(thumbTip, indexTip), dz);
    const pinchRatio = pinchDistPx / safeScale;

    const prevPinching = this.isPinching;
    const neededFrames = Math.max(1, this.config.debounceFrames);

    if (!this.isPinching) {
      this.releaseStreak = 0;
      if (pinchRatio <= this.config.engageRatio) {
        this.engageStreak += 1;
        if (this.engageStreak >= neededFrames) {
          this.isPinching = true;
          this.engageStreak = 0;
        }
      } else {
        this.engageStreak = 0;
      }
    } else {
      this.engageStreak = 0;
      if (pinchRatio >= this.config.releaseRatio) {
        this.releaseStreak += 1;
        if (this.releaseStreak >= neededFrames) {
          this.isPinching = false;
          this.releaseStreak = 0;
        }
      } else {
        this.releaseStreak = 0;
      }
    }

    const inCooldown = nowMs - this.lastTriggerMs < this.config.cooldownMs;
    const phase: PinchPhase = inCooldown ? "cooldown" : this.isPinching ? "pinching" : "idle";

    return {
      isPinching: this.isPinching,
      justPressed: !prevPinching && this.isPinching,
      justReleased: prevPinching && !this.isPinching,
      normalizedDistance: pinchRatio,
      pinchRatio,
      inCooldown,
      phase
    };
  }
}

