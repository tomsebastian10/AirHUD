/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.telemetry;

import com.airhud.model.TouchMode;
import com.airhud.util.SimpleJson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Logs touchless OS interactions (completed touches, desktop switches, tab closes,
 * scroll events, zoom actions, AR tracking stability, palm loss events, and selection latency)
 * and exports JSON/CSV sessions.
 */
public final class TelemetryLogger {
    public record Event(
            int id,
            String timestampIso,
            long elapsedMs,
            TouchMode mode,
            String kind,
            String target,
            Long selectionLatencyMs,
            String detail
    ) {
    }

    private final List<Event> events = new ArrayList<>();
    private final long sessionStartMs = System.currentTimeMillis();
    private int nextId = 1;
    private TouchMode activeMode = TouchMode.AIR_PINCH;

    public synchronized void setMode(TouchMode mode) {
        this.activeMode = mode;
    }

    public synchronized void recordTouchSuccess(String target, long latencyMs, String detail) {
        push("completed_touch", target, latencyMs, detail);
    }

    public synchronized void recordAccidental(String target, String detail) {
        push("accidental_trigger", target, null, detail);
    }

    public synchronized void recordAborted(String target, String detail) {
        push("aborted_touch", target, null, detail);
    }

    public synchronized void recordDesktopSwitch(int fromDesktop, int toDesktop, String method) {
        push("desktop_switch", "desktop:" + (toDesktop + 1), null,
                "Desktop " + (fromDesktop + 1) + " -> " + (toDesktop + 1) + " (" + method + ")");
    }

    public synchronized void recordTabClose(String tabId, String title) {
        push("tab_close", "tab:" + tabId, null, "Closed tab \"" + title + "\"");
    }

    public synchronized void recordScrollEvent(String target, String detail) {
        push("scroll_event", target, null, detail);
    }

    public synchronized void recordZoomAction(double scale, String method) {
        push("zoom_action", "desktop2:canvas", null,
                String.format("Zoom %.0f%% (%s)", scale * 100.0, method));
    }

    public synchronized void recordArTrackingStability(double facingDot, double expansion, double jitterPx) {
        push("ar_tracking_stability", "palm_ar", null,
                String.format("facing=%.2f scale=%.2fx jitter=%.1fpx", facingDot, expansion, jitterPx));
    }

    public synchronized void recordArPalmLoss(long heldMs) {
        push("ar_palm_loss", "palm_ar", heldMs,
                "Palm anchor lost after " + heldMs + "ms");
    }

    public synchronized void recordPalmDeckCommand(String sectorName, String triggerMethod) {
        push("palm_deck_command_fired", "palm_deck:" + sectorName, null,
                sectorName + " [" + triggerMethod + "]");
    }

    public synchronized void recordVoiceDictation(boolean active, String appId, String method) {
        String kind = active ? "voice_dictation_active" : "voice_dictation_idle";
        push(kind, appId != null ? ("app:" + appId) : "voice", null,
                (active ? "Engaged" : "Released") + " push-to-talk voice dictation (" + method + ")");
    }

    public synchronized int getCompletedTouches() {
        return countKind("completed_touch");
    }

    public synchronized int getDesktopSwitches() {
        return countKind("desktop_switch");
    }

    public synchronized int getTabCloses() {
        return countKind("tab_close");
    }

    public synchronized int getScrollEvents() {
        return countKind("scroll_event");
    }

    public synchronized int getZoomActions() {
        return countKind("zoom_action");
    }

    public synchronized int getArPalmLosses() {
        return countKind("ar_palm_loss");
    }

    public synchronized int getPalmDeckCommandsFired() {
        return countKind("palm_deck_command_fired");
    }

    public synchronized Long getAvgSelectionLatencyMs() {
        long sum = 0;
        int n = 0;
        for (Event e : events) {
            if ("completed_touch".equals(e.kind()) && e.selectionLatencyMs() != null) {
                sum += e.selectionLatencyMs();
                n++;
            }
        }
        return n > 0 ? Math.round((double) sum / n) : null;
    }

    public synchronized String exportToFiles() throws IOException {
        Path jsonPath = Path.of("telemetry_session.json");
        Path csvPath = Path.of("telemetry_session.csv");
        Files.writeString(jsonPath, toJson(), StandardCharsets.UTF_8);
        Files.writeString(csvPath, toCsv(), StandardCharsets.UTF_8);
        return jsonPath.toAbsolutePath().toString();
    }

    public synchronized String toJson() {
        StringBuilder sb = new StringBuilder();
        Long avgLatency = getAvgSelectionLatencyMs();
        sb.append("{\n");
        sb.append("  \"student\": \"Tom Sebastian\",\n");
        sb.append("  \"registerNumber\": \"2117250020487\",\n");
        sb.append("  \"exportedAt\": \"").append(Instant.now()).append("\",\n");
        sb.append("  \"summary\": {\n");
        sb.append("    \"completedTouches\": ").append(getCompletedTouches()).append(",\n");
        sb.append("    \"desktopSwitches\": ").append(getDesktopSwitches()).append(",\n");
        sb.append("    \"tabCloses\": ").append(getTabCloses()).append(",\n");
        sb.append("    \"scrollEvents\": ").append(getScrollEvents()).append(",\n");
        sb.append("    \"zoomActions\": ").append(getZoomActions()).append(",\n");
        sb.append("    \"arPalmLosses\": ").append(getArPalmLosses()).append(",\n");
        sb.append("    \"palmDeckCommandsFired\": ").append(getPalmDeckCommandsFired()).append(",\n");
        sb.append("    \"avgSelectionLatencyMs\": ").append(avgLatency == null ? "null" : avgLatency).append("\n");
        sb.append("  },\n");
        sb.append("  \"events\": [\n");
        for (int i = 0; i < events.size(); i++) {
            Event e = events.get(i);
            sb.append("    {")
                    .append("\"id\": ").append(e.id()).append(", ")
                    .append("\"timestampIso\": \"").append(e.timestampIso()).append("\", ")
                    .append("\"elapsedMs\": ").append(e.elapsedMs()).append(", ")
                    .append("\"mode\": \"").append(e.mode().name()).append("\", ")
                    .append("\"kind\": \"").append(e.kind()).append("\", ")
                    .append("\"target\": \"").append(SimpleJson.escape(e.target())).append("\", ")
                    .append("\"selectionLatencyMs\": ").append(e.selectionLatencyMs() == null ? "null" : e.selectionLatencyMs()).append(", ")
                    .append("\"detail\": \"").append(SimpleJson.escape(e.detail())).append("\"")
                    .append("}");
            if (i < events.size() - 1) {
                sb.append(",");
            }
            sb.append("\n");
        }
        sb.append("  ]\n");
        sb.append("}\n");
        return sb.toString();
    }

    public synchronized String toCsv() {
        StringBuilder sb = new StringBuilder();
        sb.append("id,timestampIso,elapsedMs,mode,kind,target,selectionLatencyMs,detail\n");
        for (Event e : events) {
            sb.append(e.id()).append(",")
                    .append(e.timestampIso()).append(",")
                    .append(e.elapsedMs()).append(",")
                    .append(e.mode().name()).append(",")
                    .append(e.kind()).append(",")
                    .append(e.target()).append(",")
                    .append(e.selectionLatencyMs() == null ? "" : e.selectionLatencyMs()).append(",")
                    .append("\"").append(e.detail().replace("\"", "\"\"")).append("\"\n");
        }
        return sb.toString();
    }

    private int countKind(String kind) {
        int count = 0;
        for (Event e : events) {
            if (kind.equals(e.kind())) {
                count++;
            }
        }
        return count;
    }

    private void push(String kind, String target, Long latencyMs, String detail) {
        events.add(new Event(
                nextId++,
                Instant.now().toString(),
                System.currentTimeMillis() - sessionStartMs,
                activeMode,
                kind,
                target,
                latencyMs,
                detail
        ));
    }
}
