import type { TelemetryEvent, TelemetrySummary, TouchMode } from "../types";

export class TelemetryTracker {
  private events: TelemetryEvent[] = [];
  private nextId = 1;
  private sessionStartMs = performance.now();
  private mode: TouchMode = "air-pinch";

  setMode(mode: TouchMode): void {
    this.mode = mode;
  }

  getMode(): TouchMode {
    return this.mode;
  }

  reset(): void {
    this.events = [];
    this.nextId = 1;
    this.sessionStartMs = performance.now();
  }

  recordTouchSuccess(target: string, selectionLatencyMs: number, detail: string): void {
    this.pushEvent({
      kind: "touch_success",
      target,
      selectionLatencyMs: Math.round(selectionLatencyMs),
      detail
    });
  }

  recordAccidentalTrigger(target: string, selectionLatencyMs: number, detail: string): void {
    this.pushEvent({
      kind: "accidental_trigger",
      target,
      selectionLatencyMs: Math.round(selectionLatencyMs),
      detail
    });
  }

  recordPrematurePress(target: string, detail: string): void {
    this.pushEvent({
      kind: "premature_press",
      target,
      detail
    });
  }

  recordAbortedTouch(target: string, detail: string): void {
    this.pushEvent({
      kind: "aborted_touch",
      target,
      detail
    });
  }

  recordManualAccidentalFlag(): void {
    this.pushEvent({
      kind: "manual_flag",
      target: "manual",
      detail: "Observer flagged accidental touch"
    });
  }

  recordScrollEvent(target: string, detail: string): void {
    this.pushEvent({
      kind: "scroll_events",
      target,
      detail
    });
  }

  recordDesktopSwitch(fromDesktop: number, toDesktop: number, method: string): void {
    this.pushEvent({
      kind: "desktop_switches",
      target: `desktop:${toDesktop + 1}`,
      detail: `Desktop ${fromDesktop + 1} → ${toDesktop + 1} (${method})`
    });
  }

  recordZoomAction(scale: number, method: string): void {
    this.pushEvent({
      kind: "zoom_actions",
      target: "desktop2:canvas",
      detail: `Zoom ${Math.round(scale * 100)}% (${method})`
    });
  }

  recordTabClose(tabId: string, title: string): void {
    this.pushEvent({
      kind: "tab_closes",
      target: `tab:${tabId}`,
      detail: `Closed tab "${title}"`
    });
  }

  getSummary(): TelemetrySummary {
    const modeEvents = this.events.filter((e) => e.mode === this.mode);
    const successes = modeEvents.filter((e) => e.kind === "touch_success");
    const accidental = modeEvents.filter(
      (e) =>
        e.kind === "accidental_trigger" ||
        e.kind === "premature_press" ||
        e.kind === "manual_flag"
    );
    const aborted = modeEvents.filter((e) => e.kind === "aborted_touch");

    const scroll_events = modeEvents.filter((e) => e.kind === "scroll_events").length;
    const desktop_switches = modeEvents.filter((e) => e.kind === "desktop_switches").length;
    const zoom_actions = modeEvents.filter((e) => e.kind === "zoom_actions").length;
    const tab_closes = modeEvents.filter((e) => e.kind === "tab_closes").length;

    const latencies = successes
      .map((e) => e.selectionLatencyMs)
      .filter((v): v is number => typeof v === "number");

    const avgSelectionTimeMs =
      latencies.length > 0
        ? Math.round(latencies.reduce((a, b) => a + b, 0) / latencies.length)
        : null;

    const totalAttempts = successes.length + aborted.length + accidental.length;
    const touchAccuracyRate =
      totalAttempts > 0 ? Math.round((successes.length / totalAttempts) * 100) : null;

    return {
      mode: this.mode,
      completedTouches: successes.length,
      accidentalOrPremature: accidental.length,
      abortedTouches: aborted.length,
      scroll_events,
      desktop_switches,
      zoom_actions,
      tab_closes,
      avgSelectionTimeMs,
      touchAccuracyRate,
      recentEvents: this.events.slice(-14).reverse()
    };
  }

  exportJson(): string {
    return JSON.stringify(
      {
        exportedAt: new Date().toISOString(),
        activeMode: this.mode,
        summaryByMode: {
          "air-pinch": this.summarizeForMode("air-pinch"),
          "depth-tap": this.summarizeForMode("depth-tap")
        },
        events: this.events
      },
      null,
      2
    );
  }

  exportCsv(): string {
    const header = "id,timestampIso,elapsedMs,mode,kind,target,selectionLatencyMs,detail";
    const rows = this.events.map((e) => {
      const escapedDetail = `"${e.detail.replace(/"/g, '""')}"`;
      return [
        e.id,
        e.timestampIso,
        e.elapsedMs,
        e.mode,
        e.kind,
        e.target,
        e.selectionLatencyMs ?? "",
        escapedDetail
      ].join(",");
    });
    return [header, ...rows].join("\n");
  }

  private summarizeForMode(mode: TouchMode) {
    const prev = this.mode;
    this.mode = mode;
    const summary = this.getSummary();
    this.mode = prev;
    return {
      completedTouches: summary.completedTouches,
      accidentalOrPremature: summary.accidentalOrPremature,
      abortedTouches: summary.abortedTouches,
      scroll_events: summary.scroll_events,
      desktop_switches: summary.desktop_switches,
      zoom_actions: summary.zoom_actions,
      tab_closes: summary.tab_closes,
      avgSelectionTimeMs: summary.avgSelectionTimeMs,
      touchAccuracyRate: summary.touchAccuracyRate
    };
  }

  private pushEvent(
    partial: Omit<TelemetryEvent, "id" | "timestampIso" | "elapsedMs" | "mode">
  ): void {
    this.events.push({
      id: this.nextId++,
      timestampIso: new Date().toISOString(),
      elapsedMs: Math.round(performance.now() - this.sessionStartMs),
      mode: this.mode,
      ...partial
    });
  }
}
