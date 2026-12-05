import type { DepthTapPhase, DepthTapState } from "../types";

export interface DepthTapConfig {
  /** Normalized forward Z-protrusion threshold to cross virtual touch plane */
  touchPlaneThreshold: number;
  /** Hysteresis gap below touchPlaneThreshold to release without bounce */
  releaseHysteresis: number;
  /** Baseline hover depth used to compute visual proximity 0..1 */
  hoverBaseline: number;
  /** Consecutive frames needed to engage/release */
  debounceFrames: number;
  /** Minimum ms between distinct air-tap activations */
  cooldownMs: number;
}

const DEFAULT_DEPTH_CONFIG: DepthTapConfig = {
  touchPlaneThreshold: 0.78,
  releaseHysteresis: 0.14,
  hoverBaseline: 0.34,
  debounceFrames: 2,
  cooldownMs: 360
};

/**
 * Calibrated Z-depth virtual touch plane detector for "Depth Air Tap".
 * Monitors scale-normalized forward index protrusion -(z8 - z0) / palmLen2D,
 * firing once per deliberate forward push with hysteresis and cooldown.
 */
export class DepthTapDetector {
  private readonly config: DepthTapConfig;
  private isTouching = false;
  private engageStreak = 0;
  private releaseStreak = 0;
  private lastTriggerMs = -Infinity;

  constructor(config: Partial<DepthTapConfig> = {}) {
    this.config = { ...DEFAULT_DEPTH_CONFIG, ...config };
  }

  getConfig(): Readonly<DepthTapConfig> {
    return { ...this.config };
  }

  setTouchPlaneThreshold(threshold: number): void {
    const clamped = Math.max(0.35, Math.min(1.6, threshold));
    this.config.touchPlaneThreshold = Number(clamped.toFixed(2));
    this.config.hoverBaseline = Number(Math.max(0.1, clamped - 0.44).toFixed(2));
  }

  calibrateFromHover(currentPushDepthRatio: number): number {
    const next = Math.max(0.45, Math.min(1.45, currentPushDepthRatio + 0.24));
    this.setTouchPlaneThreshold(next);
    this.reset();
    return this.config.touchPlaneThreshold;
  }

  reset(): void {
    this.isTouching = false;
    this.engageStreak = 0;
    this.releaseStreak = 0;
    this.lastTriggerMs = -Infinity;
  }

  recordCooldown(nowMs: number): void {
    this.lastTriggerMs = nowMs;
  }

  update(pushDepthRatio: number, nowMs: number): DepthTapState {
    const releaseThreshold = this.config.touchPlaneThreshold - this.config.releaseHysteresis;
    const neededFrames = Math.max(1, this.config.debounceFrames);
    const prevTouching = this.isTouching;

    if (!this.isTouching) {
      this.releaseStreak = 0;
      if (pushDepthRatio >= this.config.touchPlaneThreshold) {
        this.engageStreak += 1;
        if (this.engageStreak >= neededFrames) {
          this.isTouching = true;
          this.engageStreak = 0;
        }
      } else {
        this.engageStreak = 0;
      }
    } else {
      this.engageStreak = 0;
      if (pushDepthRatio <= releaseThreshold) {
        this.releaseStreak += 1;
        if (this.releaseStreak >= neededFrames) {
          this.isTouching = false;
          this.releaseStreak = 0;
        }
      } else {
        this.releaseStreak = 0;
      }
    }

    const inCooldown = nowMs - this.lastTriggerMs < this.config.cooldownMs;
    const span = Math.max(this.config.touchPlaneThreshold - this.config.hoverBaseline, 0.12);
    const proximity = Math.max(0, Math.min(1.25, (pushDepthRatio - this.config.hoverBaseline) / span));

    const phase: DepthTapPhase = inCooldown
      ? "cooldown"
      : this.isTouching
        ? "touchdown"
        : proximity >= 0.45
          ? "approaching"
          : "hover";

    return {
      isTouching: this.isTouching,
      justTouched: !prevTouching && this.isTouching,
      justReleased: prevTouching && !this.isTouching,
      pushDepthRatio,
      proximity,
      inCooldown,
      phase
    };
  }
}

