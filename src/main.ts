import "./styles/main.css";
import { FilesetResolver, HandLandmarker } from "@mediapipe/tasks-vision";
import { DepthTapDetector } from "./engine/depthTap";
import { VirtualOsEngine } from "./engine/hud";
import { PinchDetector } from "./engine/pinch";
import {
  distance2D,
  OneEuroFilter,
  Point3DSmoother,
  projectLandmark3DToMirroredCanvas,
  projectLandmarkToMirroredCanvas
} from "./engine/smoothing";
import { TelemetryTracker } from "./engine/telemetry";
import type {
  HandTrackingInput,
  NormalizedLandmark,
  OsState,
  Point2D,
  SmoothedHandFrame,
  TouchMode
} from "./types";

const MODEL_URL =
  "https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task";

function getEl<T extends Element>(id: string): T {
  const el = document.getElementById(id);
  if (!el) throw new Error(`Missing required DOM element #${id}`);
  return el as unknown as T;
}

/**
 * Per-hand smoothing, velocity estimation, pinch detection, and Z-depth tap pipeline.
 */
class HandTrackerPipeline {
  private readonly wristSmoother = new Point3DSmoother(1.4, 0.014);
  private readonly thumbSmoother = new Point3DSmoother(1.8, 0.02);
  private readonly indexSmoother = new Point3DSmoother(1.8, 0.024);
  private readonly middleMcpSmoother = new Point3DSmoother(1.4, 0.014);
  private readonly middleTipSmoother = new Point3DSmoother(1.8, 0.022);
  private readonly pushDepthFilter = new OneEuroFilter(2.2, 0.025);

  readonly pinchDetector = new PinchDetector();
  readonly depthTapDetector = new DepthTapDetector();

  private prevPalm: Point2D | null = null;
  private prevIndex: Point2D | null = null;
  private prevTimeMs: number | null = null;
  private palmVelocity: Point2D = { x: 0, y: 0 };
  private indexVelocity: Point2D = { x: 0, y: 0 };

  resetFilters(): void {
    this.wristSmoother.reset();
    this.thumbSmoother.reset();
    this.indexSmoother.reset();
    this.middleMcpSmoother.reset();
    this.middleTipSmoother.reset();
    this.pushDepthFilter.reset();
    this.prevPalm = null;
    this.prevIndex = null;
    this.prevTimeMs = null;
    this.palmVelocity = { x: 0, y: 0 };
    this.indexVelocity = { x: 0, y: 0 };
  }

  resetDetectors(): void {
    this.pinchDetector.reset();
    this.depthTapDetector.reset();
  }

  process(
    landmarks: NormalizedLandmark[],
    vw: number,
    vh: number,
    cw: number,
    ch: number,
    timestampMs: number
  ): HandTrackingInput {
    const rawCanvasPts: Point2D[] = landmarks.map((lm) =>
      projectLandmarkToMirroredCanvas(lm, vw, vh, cw, ch)
    );

    const wrist = this.wristSmoother.filter(
      projectLandmark3DToMirroredCanvas(landmarks[0], vw, vh, cw, ch),
      timestampMs
    );
    const thumbTip = this.thumbSmoother.filter(
      projectLandmark3DToMirroredCanvas(landmarks[4], vw, vh, cw, ch),
      timestampMs
    );
    const indexTip = this.indexSmoother.filter(
      projectLandmark3DToMirroredCanvas(landmarks[8], vw, vh, cw, ch),
      timestampMs
    );
    const middleMcp = this.middleMcpSmoother.filter(
      projectLandmark3DToMirroredCanvas(landmarks[9], vw, vh, cw, ch),
      timestampMs
    );
    const middleTip = this.middleTipSmoother.filter(
      projectLandmark3DToMirroredCanvas(landmarks[12], vw, vh, cw, ch),
      timestampMs
    );

    // Low-pass filtered velocities in px/sec
    if (this.prevPalm && this.prevIndex && this.prevTimeMs !== null) {
      const dtSec = Math.max((timestampMs - this.prevTimeMs) / 1000, 1 / 180);
      const rawPalmVx = (middleMcp.x - this.prevPalm.x) / dtSec;
      const rawPalmVy = (middleMcp.y - this.prevPalm.y) / dtSec;
      const rawIdxVx = (indexTip.x - this.prevIndex.x) / dtSec;
      const rawIdxVy = (indexTip.y - this.prevIndex.y) / dtSec;
      const alpha = 0.38;
      this.palmVelocity = {
        x: this.palmVelocity.x + alpha * (rawPalmVx - this.palmVelocity.x),
        y: this.palmVelocity.y + alpha * (rawPalmVy - this.palmVelocity.y)
      };
      this.indexVelocity = {
        x: this.indexVelocity.x + alpha * (rawIdxVx - this.indexVelocity.x),
        y: this.indexVelocity.y + alpha * (rawIdxVy - this.indexVelocity.y)
      };
    }
    this.prevPalm = { x: middleMcp.x, y: middleMcp.y };
    this.prevIndex = { x: indexTip.x, y: indexTip.y };
    this.prevTimeMs = timestampMs;

    const palmLenNorm = Math.max(
      Math.hypot(landmarks[0].x - landmarks[9].x, landmarks[0].y - landmarks[9].y),
      0.05
    );
    const rawPushDepth = -(landmarks[8].z - landmarks[0].z) / palmLenNorm;
    const pushDepthRatio = this.pushDepthFilter.filter(rawPushDepth, timestampMs);

    const hand: SmoothedHandFrame = {
      timestampMs,
      wrist,
      thumbTip,
      indexTip,
      middleMcp,
      middleTip,
      rawLandmarksCanvas: rawCanvasPts,
      handSizePx: distance2D(wrist, middleMcp),
      pushDepthRatio,
      palmVelocity: this.palmVelocity,
      indexVelocity: this.indexVelocity
    };

    const palmDepthDeltaPx = (wrist.z ?? 0) - (middleMcp.z ?? 0);
    const pinch = this.pinchDetector.update(
      thumbTip,
      indexTip,
      hand.handSizePx,
      timestampMs,
      palmDepthDeltaPx
    );
    const depthTap = this.depthTapDetector.update(pushDepthRatio, timestampMs);

    return { hand, pinch, depthTap };
  }
}

class AirHudApp {
  private readonly video = getEl<HTMLVideoElement>("webcam");
  private readonly canvas = getEl<HTMLCanvasElement>("hud-canvas");
  private readonly ctx = this.canvas.getContext("2d")!;

  private readonly banner = getEl<HTMLDivElement>("status-banner");
  private readonly bannerTitle = getEl<HTMLElement>("banner-title");
  private readonly bannerMessage = getEl<HTMLElement>("banner-message");
  private readonly bannerRetry = getEl<HTMLButtonElement>("banner-retry");

  private readonly trackingDot = getEl<HTMLElement>("tracking-dot");
  private readonly trackingStatus = getEl<HTMLElement>("tracking-status");
  private readonly modeIndicator = getEl<HTMLElement>("mode-indicator");

  private readonly topModePinch = getEl<HTMLButtonElement>("top-mode-pinch");
  private readonly topModeDepth = getEl<HTMLButtonElement>("top-mode-depth");
  private readonly btnCalibrateZ = getEl<HTMLButtonElement>("btn-calibrate-z");

  private readonly drawer = getEl<HTMLElement>("ux-drawer");
  private readonly drawerToggle = getEl<HTMLButtonElement>("drawer-toggle");
  private readonly drawerClose = getEl<HTMLButtonElement>("drawer-close");
  private readonly modePinchBtn = getEl<HTMLButtonElement>("mode-pinch");
  private readonly modeDepthBtn = getEl<HTMLButtonElement>("mode-depth");
  private readonly modeHint = getEl<HTMLElement>("mode-hint");

  private readonly metricSuccess = getEl<HTMLElement>("metric-success");
  private readonly metricAccidental = getEl<HTMLElement>("metric-accidental");
  private readonly metricLatency = getEl<HTMLElement>("metric-latency");
  private readonly metricCompletion = getEl<HTMLElement>("metric-completion");
  private readonly metricAborted = getEl<HTMLElement>("metric-aborted");
  private readonly sensorLabel = getEl<HTMLElement>("sensor-label");
  private readonly metricSensor = getEl<HTMLElement>("metric-sensor");
  private readonly sensorPhasePill = getEl<HTMLElement>("sensor-phase-pill");

  private readonly metricScrolls = getEl<HTMLElement>("metric-scrolls");
  private readonly metricSwipes = getEl<HTMLElement>("metric-swipes");
  private readonly metricZooms = getEl<HTMLElement>("metric-zooms");
  private readonly metricTabCloses = getEl<HTMLElement>("metric-tabcloses");

  private readonly pinchTuningSection = getEl<HTMLElement>("pinch-tuning-section");
  private readonly depthTuningSection = getEl<HTMLElement>("depth-tuning-section");

  private readonly engageSlider = getEl<HTMLInputElement>("engage-slider");
  private readonly engageVal = getEl<HTMLElement>("engage-val");
  private readonly engageDec = getEl<HTMLButtonElement>("engage-dec");
  private readonly engageInc = getEl<HTMLButtonElement>("engage-inc");

  private readonly releaseSlider = getEl<HTMLInputElement>("release-slider");
  private readonly releaseVal = getEl<HTMLElement>("release-val");
  private readonly releaseDec = getEl<HTMLButtonElement>("release-dec");
  private readonly releaseInc = getEl<HTMLButtonElement>("release-inc");

  private readonly zweightSlider = getEl<HTMLInputElement>("zweight-slider");
  private readonly zweightVal = getEl<HTMLElement>("zweight-val");
  private readonly zweightDec = getEl<HTMLButtonElement>("zweight-dec");
  private readonly zweightInc = getEl<HTMLButtonElement>("zweight-inc");

  private readonly depthSlider = getEl<HTMLInputElement>("depth-slider");
  private readonly depthVal = getEl<HTMLElement>("depth-val");
  private readonly depthDec = getEl<HTMLButtonElement>("depth-dec");
  private readonly depthInc = getEl<HTMLButtonElement>("depth-inc");
  private readonly drawerCalibrateZ = getEl<HTMLButtonElement>("drawer-calibrate-z");

  private readonly eventLog = getEl<HTMLUListElement>("event-log");
  private readonly btnFlagAccidental = getEl<HTMLButtonElement>("btn-flag-accidental");
  private readonly btnResetMetrics = getEl<HTMLButtonElement>("btn-reset-metrics");
  private readonly btnExportCsv = getEl<HTMLButtonElement>("btn-export-csv");
  private readonly btnExportJson = getEl<HTMLButtonElement>("btn-export-json");

  private readonly state: OsState = {
    mode: "air-pinch",
    activeDesktop: 0,
    desktopSlideOffset: 0,
    tabs: [
      { id: "logs", title: "Terminal / Logs", kind: "logs" },
      { id: "notes", title: "Research Notes", kind: "notes" },
      { id: "gallery", title: "Photo Gallery", kind: "gallery" }
    ],
    closedTabs: [],
    activeTabId: "logs",
    scrollOffsets: { logs: 0, notes: 0, gallery: 0 },
    scrollVelocities: { logs: 0, notes: 0, gallery: 0 },
    zoomScale: 1.0,
    panX: 0,
    panY: 0,
    zoomMode: false,
    brightness: 0.85,
    volume: 0.7,
    toggles: {
      wifi: true,
      bluetooth: true,
      mute: false,
      dnd: false
    },
    gestureBadge: "Idle"
  };

  private readonly primaryPipeline = new HandTrackerPipeline();
  private readonly secondaryPipeline = new HandTrackerPipeline();
  private readonly osEngine = new VirtualOsEngine();
  private readonly telemetry = new TelemetryTracker();

  private handLandmarker: HandLandmarker | null = null;
  private lastVideoTime = -1;
  private lastDetectTimestampMs = 0;
  private canvasWidth = 0;
  private canvasHeight = 0;
  private lastUiSyncMs = 0;
  private latestPushDepthRatio: number | null = null;
  private rafId: number | null = null;

  constructor() {
    this.bindUiEvents();
    this.setMode("air-pinch");
    this.syncTuningUi();
    this.resizeCanvas();
  }

  async start(): Promise<void> {
    this.showBanner("Initializing", "Requesting webcam access and loading dual-hand tracking…", false);
    window.addEventListener("resize", () => this.resizeCanvas());

    const [cameraOk, modelOk] = await Promise.all([
      this.initCamera(),
      this.initHandLandmarker()
    ]);

    if (cameraOk && modelOk) {
      this.hideBanner();
      this.trackingStatus.textContent = "Show 1 or 2 hands to interact";
      this.startLoop();
    }
  }

  private bindUiEvents(): void {
    this.bannerRetry.addEventListener("click", () => {
      void this.start();
    });

    const toggleDrawer = (open?: boolean) => {
      const shouldOpen = open ?? this.drawer.classList.contains("collapsed");
      this.drawer.classList.toggle("collapsed", !shouldOpen);
      this.drawerToggle.setAttribute("aria-expanded", String(shouldOpen));
    };

    this.drawerToggle.addEventListener("click", () => toggleDrawer());
    this.drawerClose.addEventListener("click", () => toggleDrawer(false));

    this.topModePinch.addEventListener("click", () => this.setMode("air-pinch"));
    this.topModeDepth.addEventListener("click", () => this.setMode("depth-tap"));
    this.modePinchBtn.addEventListener("click", () => this.setMode("air-pinch"));
    this.modeDepthBtn.addEventListener("click", () => this.setMode("depth-tap"));

    const calibrateZ = () => {
      if (this.latestPushDepthRatio === null) {
        this.trackingStatus.textContent = "Show hand in hover posture first to calibrate Z";
        return;
      }
      const next = this.primaryPipeline.depthTapDetector.calibrateFromHover(this.latestPushDepthRatio);
      this.secondaryPipeline.depthTapDetector.setTouchPlaneThreshold(next);
      this.syncTuningUi();
      this.trackingStatus.textContent = `Virtual touch plane calibrated to ${next.toFixed(2)}`;
    };

    this.btnCalibrateZ.addEventListener("click", calibrateZ);
    this.drawerCalibrateZ.addEventListener("click", calibrateZ);

    this.btnFlagAccidental.addEventListener("click", () => {
      this.telemetry.recordManualAccidentalFlag();
      this.renderTelemetry();
    });

    window.addEventListener("keydown", (e) => {
      if (e.key === "x" || e.key === "X") {
        this.telemetry.recordManualAccidentalFlag();
        this.renderTelemetry();
      }
    });

    this.btnResetMetrics.addEventListener("click", () => {
      this.telemetry.reset();
      this.renderTelemetry();
    });

    this.btnExportJson.addEventListener("click", () => {
      this.downloadFile(
        `airhud-os-telemetry-${Date.now()}.json`,
        this.telemetry.exportJson(),
        "application/json"
      );
    });

    this.btnExportCsv.addEventListener("click", () => {
      this.downloadFile(
        `airhud-os-telemetry-${Date.now()}.csv`,
        this.telemetry.exportCsv(),
        "text/csv"
      );
    });

    const applyThresholds = (engage: number, release: number) => {
      this.primaryPipeline.pinchDetector.setThresholds(engage, release);
      this.secondaryPipeline.pinchDetector.setThresholds(engage, release);
      this.syncTuningUi();
    };
    const applyZWeight = (next: number) => {
      this.primaryPipeline.pinchDetector.setZWeight(next);
      this.secondaryPipeline.pinchDetector.setZWeight(next);
      this.syncTuningUi();
    };
    const applyDepthThreshold = (next: number) => {
      this.primaryPipeline.depthTapDetector.setTouchPlaneThreshold(next);
      this.secondaryPipeline.depthTapDetector.setTouchPlaneThreshold(next);
      this.syncTuningUi();
    };

    this.engageSlider.addEventListener("input", () => {
      const cfg = this.primaryPipeline.pinchDetector.getConfig();
      const val = parseFloat(this.engageSlider.value);
      applyThresholds(val, Math.max(cfg.releaseRatio, val + 0.04));
    });
    this.engageDec.addEventListener("click", () => {
      const cfg = this.primaryPipeline.pinchDetector.getConfig();
      const val = cfg.engageRatio - 0.02;
      applyThresholds(val, Math.max(cfg.releaseRatio, val + 0.04));
    });
    this.engageInc.addEventListener("click", () => {
      const cfg = this.primaryPipeline.pinchDetector.getConfig();
      const val = cfg.engageRatio + 0.02;
      applyThresholds(val, Math.max(cfg.releaseRatio, val + 0.04));
    });

    this.releaseSlider.addEventListener("input", () => {
      const cfg = this.primaryPipeline.pinchDetector.getConfig();
      const val = parseFloat(this.releaseSlider.value);
      applyThresholds(Math.min(cfg.engageRatio, val - 0.04), val);
    });
    this.releaseDec.addEventListener("click", () => {
      const cfg = this.primaryPipeline.pinchDetector.getConfig();
      const val = cfg.releaseRatio - 0.02;
      applyThresholds(Math.min(cfg.engageRatio, val - 0.04), val);
    });
    this.releaseInc.addEventListener("click", () => {
      const cfg = this.primaryPipeline.pinchDetector.getConfig();
      const val = cfg.releaseRatio + 0.02;
      applyThresholds(Math.min(cfg.engageRatio, val - 0.04), val);
    });

    this.zweightSlider.addEventListener("input", () => applyZWeight(parseFloat(this.zweightSlider.value)));
    this.zweightDec.addEventListener("click", () =>
      applyZWeight(this.primaryPipeline.pinchDetector.getConfig().zWeight - 0.05)
    );
    this.zweightInc.addEventListener("click", () =>
      applyZWeight(this.primaryPipeline.pinchDetector.getConfig().zWeight + 0.05)
    );

    this.depthSlider.addEventListener("input", () => applyDepthThreshold(parseFloat(this.depthSlider.value)));
    this.depthDec.addEventListener("click", () =>
      applyDepthThreshold(this.primaryPipeline.depthTapDetector.getConfig().touchPlaneThreshold - 0.04)
    );
    this.depthInc.addEventListener("click", () =>
      applyDepthThreshold(this.primaryPipeline.depthTapDetector.getConfig().touchPlaneThreshold + 0.04)
    );
  }

  private setMode(mode: TouchMode): void {
    this.state.mode = mode;
    this.telemetry.setMode(mode);
    this.osEngine.reset();
    this.primaryPipeline.resetDetectors();
    this.secondaryPipeline.resetDetectors();

    const isPinch = mode === "air-pinch";
    this.topModePinch.classList.toggle("active", isPinch);
    this.topModeDepth.classList.toggle("active", !isPinch);
    this.modePinchBtn.classList.toggle("active", isPinch);
    this.modeDepthBtn.classList.toggle("active", !isPinch);

    this.modeIndicator.textContent = isPinch ? "AIR PINCH" : "DEPTH TAP";
    this.modeIndicator.classList.toggle("depth-tap", !isPinch);

    this.btnCalibrateZ.classList.toggle("hidden", isPinch);
    this.pinchTuningSection.classList.toggle("hidden", !isPinch);
    this.depthTuningSection.classList.toggle("hidden", isPinch);
    this.sensorLabel.textContent = isPinch ? "Pinch" : "Depth Z";

    this.modeHint.textContent = isPinch
      ? "Pinch to click/scroll/pan; swipe horizontally to switch desktops; 2 hands zoom Desktop 2."
      : "Push forward past virtual touch plane to click; flick to scroll; 2 hands zoom Desktop 2.";

    this.renderTelemetry();
  }

  private syncTuningUi(): void {
    const pCfg = this.primaryPipeline.pinchDetector.getConfig();
    this.engageSlider.value = pCfg.engageRatio.toFixed(2);
    this.engageVal.textContent = pCfg.engageRatio.toFixed(2);
    this.releaseSlider.value = pCfg.releaseRatio.toFixed(2);
    this.releaseVal.textContent = pCfg.releaseRatio.toFixed(2);
    this.zweightSlider.value = pCfg.zWeight.toFixed(2);
    this.zweightVal.textContent = pCfg.zWeight.toFixed(2);

    const dCfg = this.primaryPipeline.depthTapDetector.getConfig();
    this.depthSlider.value = dCfg.touchPlaneThreshold.toFixed(2);
    this.depthVal.textContent = dCfg.touchPlaneThreshold.toFixed(2);
  }

  private async initCamera(): Promise<boolean> {
    if (!navigator.mediaDevices?.getUserMedia) {
      this.trackingDot.classList.add("error");
      this.showBanner(
        "Camera Unavailable",
        "navigator.mediaDevices.getUserMedia is not supported in this context (use localhost or HTTPS).",
        true,
        true
      );
      return false;
    }

    try {
      const stream = await navigator.mediaDevices.getUserMedia({
        video: {
          facingMode: "user",
          width: { ideal: 1280 },
          height: { ideal: 720 }
        },
        audio: false
      });

      this.video.srcObject = stream;
      await this.video.play();
      this.resizeCanvas();
      return true;
    } catch (err) {
      const message =
        err instanceof Error
          ? err.message
          : "Camera permission denied or no webcam device found.";
      this.trackingDot.classList.add("error");
      this.trackingStatus.textContent = "Camera blocked";
      this.showBanner("Webcam Access Required", message, true, true);
      return false;
    }
  }

  private async initHandLandmarker(): Promise<boolean> {
    try {
      const vision = await FilesetResolver.forVisionTasks("/wasm");
      try {
        this.handLandmarker = await HandLandmarker.createFromOptions(vision, {
          baseOptions: { modelAssetPath: MODEL_URL, delegate: "GPU" },
          runningMode: "VIDEO",
          numHands: 2
        });
      } catch {
        this.handLandmarker = await HandLandmarker.createFromOptions(vision, {
          baseOptions: { modelAssetPath: MODEL_URL, delegate: "CPU" },
          runningMode: "VIDEO",
          numHands: 2
        });
      }
      return true;
    } catch (err) {
      const msg =
        err instanceof Error ? err.message : "Unable to load MediaPipe HandLandmarker model.";
      this.trackingDot.classList.add("error");
      this.trackingStatus.textContent = "Model load failed";
      this.showBanner("Hand Tracking Model Error", msg, true, false);
      return false;
    }
  }

  private startLoop(): void {
    if (this.rafId !== null) cancelAnimationFrame(this.rafId);

    const tick = () => {
      const nowMs = performance.now();
      this.processFrame(nowMs);
      this.rafId = requestAnimationFrame(tick);
    };
    this.rafId = requestAnimationFrame(tick);
  }

  private processFrame(nowMs: number): void {
    if (!this.handLandmarker || this.video.readyState < 2) {
      return;
    }

    if (this.video.currentTime === this.lastVideoTime) {
      return;
    }
    this.lastVideoTime = this.video.currentTime;

    const monotonicMs = Math.max(nowMs, this.lastDetectTimestampMs + 0.01);
    this.lastDetectTimestampMs = monotonicMs;

    const result = this.handLandmarker.detectForVideo(this.video, monotonicMs);
    const hands = (result.landmarks ?? []) as NormalizedLandmark[][];
    const vw = this.video.videoWidth;
    const vh = this.video.videoHeight;

    let primary: HandTrackingInput | null = null;
    let secondary: HandTrackingInput | null = null;

    if (hands[0] && hands[0].length >= 21) {
      primary = this.primaryPipeline.process(
        hands[0],
        vw,
        vh,
        this.canvasWidth,
        this.canvasHeight,
        monotonicMs
      );
      this.latestPushDepthRatio = primary.hand.pushDepthRatio;
    } else {
      this.primaryPipeline.resetFilters();
      this.latestPushDepthRatio = null;
    }

    if (hands[1] && hands[1].length >= 21) {
      secondary = this.secondaryPipeline.process(
        hands[1],
        vw,
        vh,
        this.canvasWidth,
        this.canvasHeight,
        monotonicMs
      );
    } else {
      this.secondaryPipeline.resetFilters();
    }

    if (primary) {
      this.trackingDot.classList.add("active");
      this.trackingDot.classList.remove("error");
      const handLabel = secondary ? "2 hands" : "1 hand";
      this.trackingStatus.textContent =
        this.state.mode === "air-pinch"
          ? `${handLabel} • ${primary.pinch.phase.toUpperCase()} (${primary.pinch.pinchRatio.toFixed(2)})`
          : `${handLabel} • ${primary.depthTap.phase.toUpperCase()} (${primary.depthTap.pushDepthRatio.toFixed(2)})`;

      if (nowMs - this.lastUiSyncMs > 90) {
        if (this.state.mode === "air-pinch") {
          this.metricSensor.textContent = primary.pinch.pinchRatio.toFixed(2);
          this.sensorPhasePill.textContent = primary.pinch.phase;
          this.sensorPhasePill.className = `phase-pill ${primary.pinch.phase}`;
        } else {
          this.metricSensor.textContent = primary.depthTap.pushDepthRatio.toFixed(2);
          this.sensorPhasePill.textContent = primary.depthTap.phase;
          this.sensorPhasePill.className = `phase-pill ${primary.depthTap.phase}`;
        }
        this.lastUiSyncMs = nowMs;
      }
    } else {
      this.trackingDot.classList.remove("active");
      this.trackingStatus.textContent = "Show 1 or 2 hands to interact";
      if (nowMs - this.lastUiSyncMs > 180) {
        this.metricSensor.textContent = "—";
        this.sensorPhasePill.textContent = this.state.mode === "air-pinch" ? "idle" : "hover";
        this.sensorPhasePill.className = "phase-pill idle";
        this.lastUiSyncMs = nowMs;
      }
    }

    this.osEngine.updateAndRender(
      this.ctx,
      this.canvasWidth,
      this.canvasHeight,
      primary,
      secondary,
      this.state,
      this.telemetry,
      () => this.renderTelemetry(),
      (ts) => this.primaryPipeline.pinchDetector.recordCooldown(ts),
      (ts) => this.primaryPipeline.depthTapDetector.recordCooldown(ts),
      monotonicMs
    );
  }

  private renderTelemetry(): void {
    const summary = this.telemetry.getSummary();
    this.metricSuccess.textContent = String(summary.completedTouches);
    this.metricAccidental.textContent = String(summary.accidentalOrPremature);
    this.metricAborted.textContent = String(summary.abortedTouches);
    this.metricLatency.textContent =
      summary.avgSelectionTimeMs !== null ? `${summary.avgSelectionTimeMs}` : "—";
    this.metricCompletion.textContent =
      summary.touchAccuracyRate !== null ? `${summary.touchAccuracyRate}%` : "—";

    this.metricScrolls.textContent = String(summary.scroll_events);
    this.metricSwipes.textContent = String(summary.desktop_switches);
    this.metricZooms.textContent = String(summary.zoom_actions);
    this.metricTabCloses.textContent = String(summary.tab_closes);

    this.eventLog.innerHTML = "";
    for (const evt of summary.recentEvents) {
      const li = document.createElement("li");
      if (
        evt.kind === "accidental_trigger" ||
        evt.kind === "premature_press" ||
        evt.kind === "manual_flag"
      ) {
        li.classList.add("warn");
      } else if (evt.kind === "aborted_touch") {
        li.classList.add("aborted");
      }

      const left = document.createElement("span");
      left.textContent = evt.detail;
      const right = document.createElement("span");
      right.textContent =
        evt.selectionLatencyMs !== undefined ? `${evt.selectionLatencyMs}ms` : evt.kind;
      li.append(left, right);
      this.eventLog.appendChild(li);
    }
  }

  private resizeCanvas(): void {
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    this.canvasWidth = window.innerWidth;
    this.canvasHeight = window.innerHeight;
    this.canvas.width = Math.round(this.canvasWidth * dpr);
    this.canvas.height = Math.round(this.canvasHeight * dpr);
    this.ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  }

  private showBanner(title: string, message: string, isError: boolean, showRetry = false): void {
    this.banner.classList.remove("hidden");
    this.banner.classList.toggle("error", isError);
    this.bannerTitle.textContent = title;
    this.bannerMessage.textContent = message;
    this.bannerRetry.classList.toggle("hidden", !showRetry);
  }

  private hideBanner(): void {
    this.banner.classList.add("hidden");
  }

  private downloadFile(filename: string, content: string, mime: string): void {
    const blob = new Blob([content], { type: mime });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = filename;
    a.click();
    URL.revokeObjectURL(url);
  }
}

const app = new AirHudApp();
void app.start();
