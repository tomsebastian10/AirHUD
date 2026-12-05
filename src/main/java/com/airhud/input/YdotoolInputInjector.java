/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.input;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

/**
 * Linux/Wayland OS input backend using ydotool 1.0.4 (ydotoold) via ProcessBuilder.
 * Uses a bounded discrete command queue and a coalesced pointer-move slot so stale
 * cursor updates are dropped whenever a ydotool subprocess is already executing.
 */
public final class YdotoolInputInjector implements SystemInputInjector {
    private static final long COMMAND_TIMEOUT_MS = 350;
    private static final long MOVE_MIN_INTERVAL_MS = 24;
    private static final int DISCRETE_QUEUE_CAP = 8;

    private static final String KEY_CTRL = "29";
    private static final String KEY_EQUAL = "13";
    private static final String KEY_MINUS = "12";
    private static final String KEY_TAB = "15";
    private static final String KEY_D = "32";
    private static final String KEY_ALT = "56";
    private static final String KEY_PAGEUP = "104";
    private static final String KEY_LEFT = "105";
    private static final String KEY_RIGHT = "106";
    private static final String KEY_PAGEDOWN = "109";
    private static final String KEY_VOLUMEDOWN = "114";
    private static final String KEY_VOLUMEUP = "115";
    private static final String KEY_SUPER = "125";
    private static final String KEY_PLAYPAUSE = "164";

    private final SystemInputInjector fallback;
    private final String ydotoolBinary;
    private final String socketPath;
    private final AtomicBoolean ydotoolAvailable = new AtomicBoolean(false);
    private final AtomicBoolean fallbackLogged = new AtomicBoolean(false);
    private final AtomicBoolean running = new AtomicBoolean(true);

    private final AtomicReference<int[]> pendingMove = new AtomicReference<>(null);
    private final ArrayBlockingQueue<List<String>> discreteQueue = new ArrayBlockingQueue<>(DISCRETE_QUEUE_CAP);
    private final Thread workerThread;
    private long lastMoveExecMs = 0L;

    public YdotoolInputInjector(SystemInputInjector fallback) {
        this.fallback = fallback;
        this.ydotoolBinary = resolveYdotoolBinary();
        this.socketPath = resolveSocketPath();
        probeYdotool();

        this.workerThread = new Thread(this::workerLoop, "airhud-ydotool-worker");
        this.workerThread.setDaemon(true);
        this.workerThread.start();
    }

    public String getSocketPath() {
        return socketPath;
    }

    public String getYdotoolBinary() {
        return ydotoolBinary;
    }

    private void workerLoop() {
        while (running.get()) {
            boolean didWork = false;

            List<String> discreteCmd = discreteQueue.poll();
            if (discreteCmd != null) {
                didWork = true;
                if (ydotoolAvailable.get()) {
                    runCommand(discreteCmd);
                }
            } else {
                int[] move = pendingMove.get();
                if (move != null) {
                    long now = System.currentTimeMillis();
                    long waitLeft = MOVE_MIN_INTERVAL_MS - (now - lastMoveExecMs);
                    if (waitLeft <= 0) {
                        int[] latest = pendingMove.getAndSet(null);
                        if (latest != null && ydotoolAvailable.get()) {
                            didWork = true;
                            lastMoveExecMs = now;
                            runCommand(List.of(
                                    ydotoolBinary, "mousemove", "-a",
                                    "-x", String.valueOf(latest[0]),
                                    "-y", String.valueOf(latest[1])
                            ));
                        }
                    } else {
                        LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(waitLeft));
                        continue;
                    }
                }
            }

            if (!didWork && discreteQueue.isEmpty() && pendingMove.get() == null) {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(40));
            }
        }
    }

    private static String resolveYdotoolBinary() {
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null && !pathEnv.isBlank()) {
            for (String dir : pathEnv.split(File.pathSeparator)) {
                Path candidate = Path.of(dir, "ydotool");
                if (Files.isExecutable(candidate)) {
                    return candidate.toAbsolutePath().toString();
                }
            }
        }
        for (String fixed : List.of("/usr/bin/ydotool", "/usr/local/bin/ydotool")) {
            Path candidate = Path.of(fixed);
            if (Files.isExecutable(candidate)) {
                return fixed;
            }
        }
        return "ydotool";
    }

    private static String resolveSocketPath() {
        String envSocket = System.getenv("YDOTOOL_SOCKET");
        if (envSocket != null && !envSocket.isBlank()) {
            return envSocket.trim();
        }
        Path tmpSocket = Path.of("/tmp/.ydotool_socket");
        if (Files.exists(tmpSocket)) {
            return tmpSocket.toString();
        }
        String uid = resolveNumericUid();
        return "/run/user/" + uid + "/.ydotool_socket";
    }

    private static String resolveNumericUid() {
        try {
            Object uidAttr = Files.getAttribute(Path.of("/proc/self"), "unix:uid");
            if (uidAttr != null) {
                return String.valueOf(uidAttr);
            }
        } catch (IOException | UnsupportedOperationException ignored) {
            // Default UID 1000 fallback
        }
        return "1000";
    }

    private ProcessBuilder createProcessBuilder(List<String> cmd) {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        pb.environment().put("YDOTOOL_SOCKET", socketPath);
        return pb;
    }

    private void probeYdotool() {
        List<String> probeCmd = List.of(ydotoolBinary, "mousemove", "--help");
        try {
            Process p = createProcessBuilder(probeCmd).start();
            boolean finished = p.waitFor(COMMAND_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            if (!finished) {
                p.destroyForcibly();
                ydotoolAvailable.set(false);
                logFallbackOnce(String.format(
                        "Probe timed out (>%dms) [bin=%s, socket=%s]; falling back to %s",
                        COMMAND_TIMEOUT_MS, ydotoolBinary, socketPath, fallback.getBackendName()));
                return;
            }
            int exitCode = p.exitValue();
            if (exitCode == 0) {
                ydotoolAvailable.set(true);
                System.out.printf("[Ydotool] Ready [bin=%s, socket=%s]%n", ydotoolBinary, socketPath);
                return;
            }
            String output = readAvailable(p);
            ydotoolAvailable.set(false);
            logFallbackOnce(String.format(
                    "Probe failed (exit=%d) [bin=%s, socket=%s] output=\"%s\"; falling back to %s",
                    exitCode, ydotoolBinary, socketPath, output, fallback.getBackendName()));
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            ydotoolAvailable.set(false);
            logFallbackOnce(String.format(
                    "Probe exception (%s: %s) [bin=%s, socket=%s]; falling back to %s",
                    ex.getClass().getSimpleName(), ex.getMessage(),
                    ydotoolBinary, socketPath, fallback.getBackendName()));
        }
    }

    @Override
    public void movePointer(int x, int y) {
        if (!ydotoolAvailable.get()) {
            fallback.movePointer(x, y);
            return;
        }
        // Coalesce/overwrite stale coordinates so a busy ydotool process never causes backlog
        pendingMove.set(new int[]{x, y});
        LockSupport.unpark(workerThread);
    }

    @Override
    public void mouseDown(int button) {
        if (!ydotoolAvailable.get()) {
            fallback.mouseDown(button);
            return;
        }
        submitDiscrete(List.of(ydotoolBinary, "click", hexButtonCode(0x40, button)));
    }

    @Override
    public void mouseUp(int button) {
        if (!ydotoolAvailable.get()) {
            fallback.mouseUp(button);
            return;
        }
        submitDiscrete(List.of(ydotoolBinary, "click", hexButtonCode(0x80, button)));
    }

    @Override
    public void click(int button) {
        if (!ydotoolAvailable.get()) {
            fallback.click(button);
            return;
        }
        submitDiscrete(List.of(ydotoolBinary, "click", hexButtonCode(0xC0, button)));
    }

    @Override
    public void scrollVertical(int wheelClicks) {
        if (wheelClicks == 0) {
            return;
        }
        if (!ydotoolAvailable.get()) {
            fallback.scrollVertical(wheelClicks);
            return;
        }
        submitDiscrete(List.of(ydotoolBinary, "mousemove", "-w", "--", "0", String.valueOf(wheelClicks)));
    }

    @Override
    public void zoom(int deltaSteps) {
        if (deltaSteps == 0) {
            return;
        }
        if (!ydotoolAvailable.get()) {
            fallback.zoom(deltaSteps);
            return;
        }
        String key = deltaSteps > 0 ? KEY_EQUAL : KEY_MINUS;
        submitDiscrete(List.of(
                ydotoolBinary, "key",
                KEY_CTRL + ":1",
                key + ":1",
                key + ":0",
                KEY_CTRL + ":0"
        ));
    }

    @Override
    public void switchDesktop(int direction) {
        if (direction == 0) {
            return;
        }
        if (!ydotoolAvailable.get()) {
            fallback.switchDesktop(direction);
            return;
        }
        String arrow = direction < 0 ? KEY_LEFT : KEY_RIGHT;
        submitDiscrete(List.of(
                ydotoolBinary, "key",
                KEY_SUPER + ":1",
                KEY_ALT + ":1",
                arrow + ":1",
                arrow + ":0",
                KEY_ALT + ":0",
                KEY_SUPER + ":0"
        ));
    }

    @Override
    public void switchToWorkspace(int targetIndex, int currentIndex) {
        int delta = targetIndex - currentIndex;
        if (delta == 0) {
            return;
        }
        if (!ydotoolAvailable.get()) {
            fallback.switchToWorkspace(targetIndex, currentIndex);
            return;
        }
        int steps = Math.min(Math.abs(delta), 7);
        int dir = delta < 0 ? -1 : 1;
        for (int i = 0; i < steps; i++) {
            switchDesktop(dir);
        }
    }

    @Override
    public void mediaPlayPause() {
        if (!ydotoolAvailable.get()) {
            fallback.mediaPlayPause();
            return;
        }
        submitDiscrete(List.of(ydotoolBinary, "key", KEY_PLAYPAUSE + ":1", KEY_PLAYPAUSE + ":0"));
    }

    @Override
    public void volumeStep(int deltaSteps) {
        if (deltaSteps == 0) {
            return;
        }
        if (!ydotoolAvailable.get()) {
            fallback.volumeStep(deltaSteps);
            return;
        }
        String key = deltaSteps > 0 ? KEY_VOLUMEUP : KEY_VOLUMEDOWN;
        submitDiscrete(List.of(ydotoolBinary, "key", key + ":1", key + ":0"));
    }

    @Override
    public void pageTurn(int direction) {
        if (direction == 0) {
            return;
        }
        if (!ydotoolAvailable.get()) {
            fallback.pageTurn(direction);
            return;
        }
        String key = direction > 0 ? KEY_PAGEDOWN : KEY_PAGEUP;
        submitDiscrete(List.of(ydotoolBinary, "key", key + ":1", key + ":0"));
    }

    @Override
    public void snapWindow(int side) {
        if (side == 0) {
            return;
        }
        if (!ydotoolAvailable.get()) {
            fallback.snapWindow(side);
            return;
        }
        String arrow = side < 0 ? KEY_LEFT : KEY_RIGHT;
        submitDiscrete(List.of(
                ydotoolBinary, "key",
                KEY_SUPER + ":1",
                arrow + ":1",
                arrow + ":0",
                KEY_SUPER + ":0"
        ));
    }

    @Override
    public void focusDesktop() {
        if (!ydotoolAvailable.get()) {
            fallback.focusDesktop();
            return;
        }
        submitDiscrete(List.of(
                ydotoolBinary, "key",
                KEY_SUPER + ":1",
                KEY_D + ":1",
                KEY_D + ":0",
                KEY_SUPER + ":0"
        ));
    }

    @Override
    public void browserNav(int direction) {
        if (direction == 0) {
            return;
        }
        if (!ydotoolAvailable.get()) {
            fallback.browserNav(direction);
            return;
        }
        String arrow = direction < 0 ? KEY_LEFT : KEY_RIGHT;
        submitDiscrete(List.of(
                ydotoolBinary, "key",
                KEY_ALT + ":1",
                arrow + ":1",
                arrow + ":0",
                KEY_ALT + ":0"
        ));
    }

    @Override
    public void focusApplication(String appId, String windowTitle, String launchCmd) {
        if (!ydotoolAvailable.get()) {
            fallback.focusApplication(appId, windowTitle, launchCmd);
            return;
        }
        Thread activator = new Thread(() -> activateWindowAsync(appId, windowTitle, launchCmd), "airhud-app-focus");
        activator.setDaemon(true);
        activator.start();
    }

    private void activateWindowAsync(String appId, String windowTitle, String launchCmd) {
        boolean isRunning = isProcessRunning(appId, launchCmd);
        Path desktopPath = resolveDesktopFile(appId, windowTitle, launchCmd);
        String desktopId = desktopPath != null ? desktopPath.getFileName().toString() : null;

        // 1. If already running and pinned in GNOME Dash (1..9), raise directly via Super+<digit>
        if (isRunning && desktopId != null) {
            int dashSlot = findGnomeDashSlot(desktopId);
            if (dashSlot >= 1 && dashSlot <= 9) {
                String digitKey = String.valueOf(dashSlot + 1); // evdev KEY_1=2 .. KEY_9=10
                System.out.printf("[AppFocus] Activating app: %s via ydotool-dash (Super+%d -> %s)%n",
                        appId, dashSlot, desktopId);
                submitDiscrete(List.of(
                        ydotoolBinary, "key",
                        KEY_SUPER + ":1",
                        digitKey + ":1",
                        digitKey + ":0",
                        KEY_SUPER + ":0"
                ));
                return;
            }
        }

        // 2. Native GNOME Wayland activation/launch via gtk-launch or gio launch using .desktop ID
        if (desktopPath != null) {
            if (runDetachedLauncher(List.of("gtk-launch", desktopId))) {
                System.out.printf("[AppFocus] Activating app: %s via gtk-launch (%s)%n", appId, desktopId);
                return;
            }
            if (runDetachedLauncher(List.of("gio", "launch", desktopPath.toString()))) {
                System.out.printf("[AppFocus] Activating app: %s via gio-launch (%s)%n", appId, desktopPath);
                return;
            }
        }

        // 3. Running app without matching Dash favorite or .desktop launcher -> ydotool Alt+Tab cycle
        if (isRunning) {
            System.out.printf("[AppFocus] Activating app: %s via ydotool-alt-tab (process running)%n", appId);
            submitDiscrete(List.of(
                    ydotoolBinary, "key",
                    KEY_ALT + ":1",
                    KEY_TAB + ":1",
                    KEY_TAB + ":0",
                    KEY_ALT + ":0"
            ));
            return;
        }

        // 4. Fallback: start launchCmd directly in background if no desktop file matched
        if (launchCmd != null && !launchCmd.isBlank()) {
            List<String> tokens = splitCommandArgs(launchCmd);
            if (!tokens.isEmpty()) {
                try {
                    ProcessBuilder pb = new ProcessBuilder(tokens);
                    pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
                    pb.redirectError(ProcessBuilder.Redirect.DISCARD);
                    pb.start();
                    System.out.printf("[AppFocus] Activating app: %s via direct-exec (%s)%n", appId, launchCmd);
                    return;
                } catch (IOException ex) {
                    System.err.printf("[AppFocus] Failed direct-exec for %s (%s): %s%n",
                            appId, launchCmd, ex.getMessage());
                }
            }
        }

        System.err.printf("[AppFocus] Activating app: %s via ydotool-super-fallback (no launcher matched)%n", appId);
        submitDiscrete(List.of(
                ydotoolBinary, "key",
                KEY_SUPER + ":1",
                KEY_SUPER + ":0"
        ));
    }

    private static boolean isProcessRunning(String appId, String launchCmd) {
        List<String> names = resolveExactProcessNames(appId, launchCmd);
        for (String procName : names) {
            if (runQuickQuiet(List.of("pgrep", "-x", procName))) {
                return true;
            }
        }
        return false;
    }

    private static List<String> resolveExactProcessNames(String appId, String launchCmd) {
        if ("brave".equals(appId) || "chatgpt".equals(appId)) {
            return List.of("brave", "brave-browser");
        }
        if ("pdf".equals(appId)) {
            return List.of("papers", "evince", "okular");
        }
        if ("terminal".equals(appId)) {
            return List.of("ptyxis", "gnome-terminal", "gnome-terminal-server", "konsole", "kitty", "alacritty");
        }
        if ("docs".equals(appId)) {
            return List.of("soffice.bin", "libreoffice");
        }
        if (launchCmd != null && !launchCmd.isBlank()) {
            String base = Path.of(splitCommandArgs(launchCmd).get(0)).getFileName().toString();
            return List.of(base);
        }
        return appId != null ? List.of(appId) : List.of();
    }

    private static Path resolveDesktopFile(String appId, String windowTitle, String launchCmd) {
        List<String> candidates = new ArrayList<>();
        String lowId = appId != null ? appId.toLowerCase(Locale.ROOT) : "";
        switch (lowId) {
            case "brave" -> {
                candidates.add("brave-browser.desktop");
                candidates.add("com.brave.Browser.desktop");
            }
            case "pdf" -> {
                candidates.add("org.gnome.Papers.desktop");
                candidates.add("org.gnome.Evince.desktop");
                candidates.add("okularApplication_pdf.desktop");
            }
            case "terminal" -> {
                candidates.add("org.gnome.Ptyxis.desktop");
                candidates.add("org.gnome.Terminal.desktop");
                candidates.add("org.kde.konsole.desktop");
            }
            case "docs" -> {
                candidates.add("libreoffice-writer.desktop");
                candidates.add("libreoffice-impress.desktop");
                candidates.add("libreoffice-startcenter.desktop");
            }
            default -> {
                if (!lowId.isBlank() && !"chatgpt".equals(lowId)) {
                    candidates.add(lowId + ".desktop");
                }
            }
        }

        if (launchCmd != null && !launchCmd.isBlank() && !"chatgpt".equals(lowId)) {
            String bin = Path.of(splitCommandArgs(launchCmd).get(0)).getFileName().toString();
            candidates.add(bin + ".desktop");
        }

        List<Path> appDirs = List.of(
                Path.of(System.getProperty("user.home", ""), ".local", "share", "applications"),
                Path.of("/usr/local/share/applications"),
                Path.of("/usr/share/applications"),
                Path.of("/var/lib/flatpak/exports/share/applications")
        );

        for (String name : candidates) {
            for (Path dir : appDirs) {
                Path p = dir.resolve(name);
                if (Files.isRegularFile(p)) {
                    return p;
                }
            }
        }

        // For web/PWA apps like ChatGPT or generic titled windows, scan desktop entries for matching Name=
        String keyword = "chatgpt".equals(lowId) ? "chatgpt" : (windowTitle != null ? windowTitle.toLowerCase(Locale.ROOT) : "");
        if (!keyword.isBlank()) {
            for (Path dir : appDirs) {
                if (!Files.isDirectory(dir)) {
                    continue;
                }
                try (var stream = Files.list(dir)) {
                    var match = stream
                            .filter(p -> p.getFileName().toString().endsWith(".desktop"))
                            .filter(p -> desktopMatchesKeyword(p, keyword))
                            .findFirst();
                    if (match.isPresent()) {
                        return match.get();
                    }
                } catch (IOException ignored) {
                    // Ignore unreadable application directory
                }
            }
        }
        return null;
    }

    private static boolean desktopMatchesKeyword(Path desktopFile, String keyword) {
        try {
            List<String> lines = Files.readAllLines(desktopFile, StandardCharsets.UTF_8);
            for (String line : lines) {
                if (line.startsWith("Name=") || line.startsWith("Exec=")) {
                    if (line.toLowerCase(Locale.ROOT).contains(keyword)) {
                        return true;
                    }
                }
            }
        } catch (IOException ignored) {
            // Ignore unreadable file
        }
        return false;
    }

    private static int findGnomeDashSlot(String desktopId) {
        try {
            Process p = new ProcessBuilder("gsettings", "get", "org.gnome.shell", "favorite-apps")
                    .redirectErrorStream(true)
                    .start();
            if (!p.waitFor(280, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly();
                return -1;
            }
            if (p.exitValue() != 0) {
                return -1;
            }
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            if (!out.startsWith("[") || !out.endsWith("]")) {
                return -1;
            }
            String inner = out.substring(1, out.length() - 1);
            String[] items = inner.split(",");
            for (int i = 0; i < Math.min(items.length, 9); i++) {
                String clean = items[i].trim().replace("'", "").replace("\"", "");
                if (clean.equalsIgnoreCase(desktopId)) {
                    return i + 1;
                }
            }
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
        }
        return -1;
    }

    private static boolean runDetachedLauncher(List<String> cmd) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            boolean finished = p.waitFor(1200, TimeUnit.MILLISECONDS);
            return !finished || p.exitValue() == 0;
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return false;
        }
    }

    private static List<String> splitCommandArgs(String cmd) {
        List<String> args = new ArrayList<>();
        for (String token : cmd.trim().split("\\s+")) {
            if (!token.isBlank()) {
                args.add(token);
            }
        }
        return args;
    }

    private static boolean runQuickQuiet(List<String> cmd) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            boolean finished = p.waitFor(280, TimeUnit.MILLISECONDS);
            if (!finished) {
                p.destroyForcibly();
                return false;
            }
            return p.exitValue() == 0;
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return false;
        }
    }

    @Override
    public boolean isAvailable() {
        return ydotoolAvailable.get();
    }

    @Override
    public String getBackendName() {
        return ydotoolAvailable.get()
                ? "ydotool (" + socketPath + ")"
                : "ydotool -> " + fallback.getBackendName();
    }

    @Override
    public void shutdown() {
        running.set(false);
        pendingMove.set(null);
        discreteQueue.clear();
        LockSupport.unpark(workerThread);
    }

    private void submitDiscrete(List<String> cmd) {
        if (!discreteQueue.offer(cmd)) {
            discreteQueue.poll();
            discreteQueue.offer(cmd);
        }
        LockSupport.unpark(workerThread);
    }

    private void runCommand(List<String> cmd) {
        try {
            Process p = createProcessBuilder(cmd).start();
            boolean finished = p.waitFor(COMMAND_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            if (!finished) {
                p.destroyForcibly();
                logFallbackOnce(String.format(
                        "Command timed out (>%dms) [cmd=%s, bin=%s, socket=%s]; falling back to %s",
                        COMMAND_TIMEOUT_MS, String.join(" ", cmd), ydotoolBinary, socketPath, fallback.getBackendName()));
                ydotoolAvailable.set(false);
                return;
            }
            int exitCode = p.exitValue();
            if (exitCode != 0) {
                String out = readAvailable(p);
                logFallbackOnce(String.format(
                        "Command failed (exit=%d) [cmd=%s, bin=%s, socket=%s] output=\"%s\"; falling back to %s",
                        exitCode, String.join(" ", cmd), ydotoolBinary, socketPath, out, fallback.getBackendName()));
                ydotoolAvailable.set(false);
            }
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            logFallbackOnce(String.format(
                    "Command exception (%s: %s) [cmd=%s, bin=%s, socket=%s]; falling back to %s",
                    ex.getClass().getSimpleName(), ex.getMessage(),
                    String.join(" ", cmd), ydotoolBinary, socketPath, fallback.getBackendName()));
            ydotoolAvailable.set(false);
        }
    }

    private static String readAvailable(Process p) throws IOException {
        try (var in = p.getInputStream()) {
            int avail = Math.min(in.available(), 512);
            if (avail <= 0) {
                return "";
            }
            byte[] buf = in.readNBytes(avail);
            return new String(buf, StandardCharsets.UTF_8).trim();
        }
    }

    private void logFallbackOnce(String reason) {
        if (fallbackLogged.compareAndSet(false, true)) {
            System.err.println("[Ydotool] " + reason);
        }
    }

    private static String hexButtonCode(int actionMask, int button) {
        int btnIdx = Math.max(0, button - 1);
        return String.format("0x%02X", actionMask | btnIdx);
    }
}
