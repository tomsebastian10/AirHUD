/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.audio;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.LineEvent;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.UnsupportedAudioFileException;

/**
 * Spatial corner Music & System Media controller.
 * - Plays local .wav/.mp3/.ogg/.m4a files via javax.sound.sampled PCM Clip or external
 *   non-blocking CLI playback (ffplay, mpv, or paplay).
 * - Polls desktop/browser MPRIS media state asynchronously via playerctl and exposes
 *   AUTO / LOCAL / SYS control switching.
 */
public final class SpatialAudioController {
    public enum SourceMode {
        AUTO("AUTO"),
        LOCAL("LOCAL"),
        SYSTEM("SYS");

        private final String tag;

        SourceMode(String tag) {
            this.tag = tag;
        }

        public String tag() {
            return tag;
        }

        public SourceMode next() {
            SourceMode[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }
    }

    public record TrackStatus(
            boolean hasTracks,
            int trackIndex,
            int trackCount,
            String trackName,
            boolean playing,
            double progress,
            double audioLevel,
            String statusNote,
            String sourceLabel,
            String modeTag
    ) {
    }

    private record SystemMediaState(
            boolean available,
            boolean playing,
            String status,
            String playerName,
            String titleArtist,
            double positionSec,
            double durationSec,
            long capturedAtMs
    ) {
        static final SystemMediaState NONE = new SystemMediaState(false, false, "No Player", "", "", 0.0, 0.0, 0L);
    }

    private static final long DEFAULT_DURATION_MS = 180_000L;

    private final List<Path> tracks = new ArrayList<>();
    private final String cliPlayerBin;
    private final String ffprobeBin;
    private final boolean playerctlAvailable;
    private final ScheduledExecutorService poller;

    private SourceMode sourceMode = SourceMode.AUTO;
    private int currentTrackIdx = 0;
    private Clip activeClip = null;
    private Process activeProcess = null;
    private boolean localPlaying = false;
    private boolean systemSticky = false;
    private boolean usingCliPlayback = false;
    private long playStartMs = 0L;
    private long pausedOffsetMs = 0L;
    private long activeTrackDurationMs = DEFAULT_DURATION_MS;
    private String localStatusNote = "Ready";
    private volatile SystemMediaState systemMedia = SystemMediaState.NONE;

    public SpatialAudioController() {
        this(resolveMusicDirectory(), true);
    }

    public SpatialAudioController(Path musicDir) {
        this(musicDir, true);
    }

    public SpatialAudioController(Path musicDir, boolean enableMprisPoll) {
        this.cliPlayerBin = resolveFirstExecutable("ffplay", "mpv", "paplay");
        this.ffprobeBin = resolveFirstExecutable("ffprobe");
        this.playerctlAvailable = enableMprisPoll && resolveFirstExecutable("playerctl") != null;

        scanDirectory(musicDir);
        localStatusNote = tracks.isEmpty() ? "No Local Tracks" : tracks.get(0).getFileName().toString();

        if (this.playerctlAvailable) {
            this.poller = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "airhud-mpris-poller");
                t.setDaemon(true);
                return t;
            });
            this.poller.scheduleWithFixedDelay(this::pollSystemMediaSafe, 50L, 1200L, TimeUnit.MILLISECONDS);
        } else {
            this.poller = null;
        }
    }

    private static String resolveFirstExecutable(String... names) {
        for (String name : names) {
            for (String dir : List.of("/usr/bin", "/bin", "/usr/local/bin")) {
                Path candidate = Path.of(dir, name);
                if (Files.isExecutable(candidate)) {
                    return candidate.toString();
                }
            }
        }
        return null;
    }

    private static Path resolveMusicDirectory() {
        String prop = System.getProperty("airhud.music.dir");
        if (prop != null && !prop.isBlank()) {
            return Path.of(prop.trim());
        }
        String env = System.getenv("AIRHUD_MUSIC_DIR");
        if (env != null && !env.isBlank()) {
            return Path.of(env.trim());
        }
        String home = System.getProperty("user.home", ".");
        List<Path> candidates = List.of(
                Path.of("music"),
                Path.of(home, "Music")
        );
        for (Path dir : candidates) {
            if (Files.isDirectory(dir) && hasAudioFiles(dir)) {
                return dir;
            }
        }
        return Path.of(home, "Music");
    }

    private static boolean hasAudioFiles(Path dir) {
        try (var stream = Files.list(dir)) {
            return stream.anyMatch(SpatialAudioController::isAudioFile);
        } catch (IOException ex) {
            return false;
        }
    }

    private static boolean isAudioFile(Path p) {
        if (!Files.isRegularFile(p)) {
            return false;
        }
        String low = p.getFileName().toString().toLowerCase(Locale.ROOT);
        return low.endsWith(".wav")
                || low.endsWith(".mp3")
                || low.endsWith(".ogg")
                || low.endsWith(".m4a");
    }

    private void scanDirectory(Path dir) {
        if (dir == null || !Files.isDirectory(dir)) {
            return;
        }
        try (var stream = Files.list(dir)) {
            stream.filter(SpatialAudioController::isAudioFile)
                    .sorted((a, b) -> {
                        int wa = a.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".wav") ? 0 : 1;
                        int wb = b.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".wav") ? 0 : 1;
                        if (wa != wb) {
                            return Integer.compare(wa, wb);
                        }
                        return a.getFileName().toString().compareToIgnoreCase(b.getFileName().toString());
                    })
                    .limit(40)
                    .forEach(tracks::add);
        } catch (IOException ignored) {
            // Gracefully keep empty list
        }
    }

    public synchronized SourceMode toggleSourceMode() {
        sourceMode = sourceMode.next();
        if (sourceMode == SourceMode.LOCAL) {
            systemSticky = false;
        }
        if (sourceMode == SourceMode.SYSTEM && localPlaying) {
            pauseLocalInternal();
        }
        return sourceMode;
    }

    public synchronized SourceMode getSourceMode() {
        return sourceMode;
    }

    private boolean useSystemTarget(SystemMediaState sys) {
        if (sourceMode == SourceMode.SYSTEM) {
            return true;
        }
        if (sourceMode == SourceMode.LOCAL) {
            return false;
        }
        // AUTO: prefer local when actively playing; else follow active/playing or recently controlled MPRIS media
        if (localPlaying) {
            return false;
        }
        if (sys.available() && sys.playing()) {
            systemSticky = true;
            return true;
        }
        if (systemSticky && sys.available() && !"Stopped".equalsIgnoreCase(sys.status())) {
            return true;
        }
        return sys.available() && tracks.isEmpty();
    }

    public synchronized void togglePlayPause() {
        SystemMediaState sys = systemMedia;
        if (useSystemTarget(sys)) {
            if (localPlaying) {
                pauseLocalInternal();
            }
            dispatchPlayerctlAsync("play-pause");
            return;
        }
        if (tracks.isEmpty()) {
            if (sys.available()) {
                dispatchPlayerctlAsync("play-pause");
            } else {
                localStatusNote = "Add audio to ~/Music";
            }
            return;
        }
        if (localPlaying) {
            pauseLocalInternal();
        } else {
            systemSticky = false;
            playLocalCurrentInternal();
        }
    }

    public synchronized void nextTrack() {
        SystemMediaState sys = systemMedia;
        if (useSystemTarget(sys)) {
            dispatchPlayerctlAsync("next");
            return;
        }
        if (tracks.isEmpty()) {
            if (sys.available()) {
                dispatchPlayerctlAsync("next");
            }
            return;
        }
        currentTrackIdx = (currentTrackIdx + 1) % tracks.size();
        resetLocalPosition();
        if (localPlaying) {
            playLocalCurrentInternal();
        } else {
            localStatusNote = "Ready";
        }
    }

    public synchronized void prevTrack() {
        SystemMediaState sys = systemMedia;
        if (useSystemTarget(sys)) {
            dispatchPlayerctlAsync("previous");
            return;
        }
        if (tracks.isEmpty()) {
            if (sys.available()) {
                dispatchPlayerctlAsync("previous");
            }
            return;
        }
        currentTrackIdx = (currentTrackIdx - 1 + tracks.size()) % tracks.size();
        resetLocalPosition();
        if (localPlaying) {
            playLocalCurrentInternal();
        } else {
            localStatusNote = "Ready";
        }
    }

    private void playLocalCurrentInternal() {
        stopLocalPlaybackProcesses();
        usingCliPlayback = false;
        Path track = tracks.get(currentTrackIdx);
        activeTrackDurationMs = probeTrackDurationMs(track);

        try (AudioInputStream rawStream = AudioSystem.getAudioInputStream(track.toFile())) {
            AudioFormat base = rawStream.getFormat();
            AudioFormat decodedFormat = new AudioFormat(
                    AudioFormat.Encoding.PCM_SIGNED,
                    base.getSampleRate(),
                    16,
                    base.getChannels(),
                    base.getChannels() * 2,
                    base.getSampleRate(),
                    false
            );
            AudioInputStream pcmStream = AudioSystem.getAudioInputStream(decodedFormat, rawStream);
            Clip clip = AudioSystem.getClip();
            clip.open(pcmStream);
            if (clip.getMicrosecondLength() > 0) {
                activeTrackDurationMs = clip.getMicrosecondLength() / 1000L;
            }
            if (pausedOffsetMs > 0 && clip.getMicrosecondLength() > 0) {
                long us = Math.min(pausedOffsetMs * 1000L, Math.max(0L, clip.getMicrosecondLength() - 10_000L));
                clip.setMicrosecondPosition(us);
            }
            clip.addLineListener(ev -> {
                if (ev.getType() == LineEvent.Type.STOP) {
                    onClipStopped(clip);
                }
            });
            clip.start();
            activeClip = clip;
            localPlaying = true;
            localStatusNote = "Playing PCM";
            return;
        } catch (UnsupportedAudioFileException | LineUnavailableException | IOException ex) {
            // Fall through to CLI audio backend
        }

        if (launchCliTrack(track, pausedOffsetMs)) {
            usingCliPlayback = true;
            playStartMs = System.currentTimeMillis();
            localPlaying = true;
            String binName = Path.of(cliPlayerBin).getFileName().toString();
            localStatusNote = "Playing (" + binName + ")";
        } else {
            usingCliPlayback = true;
            playStartMs = System.currentTimeMillis();
            localPlaying = true;
            localStatusNote = "No CLI/JVM codec (sim)";
        }
    }

    private boolean launchCliTrack(Path track, long offsetMs) {
        if (cliPlayerBin == null) {
            return false;
        }
        String binName = Path.of(cliPlayerBin).getFileName().toString();
        double offsetSec = Math.max(0.0, offsetMs / 1000.0);
        List<String> cmd = new ArrayList<>();
        cmd.add(cliPlayerBin);
        if ("ffplay".equals(binName)) {
            cmd.add("-nodisp");
            cmd.add("-autoexit");
            cmd.add("-loglevel");
            cmd.add("quiet");
            if (offsetSec > 0.2) {
                cmd.add("-ss");
                cmd.add(String.format(Locale.ROOT, "%.2f", offsetSec));
            }
            cmd.add(track.toAbsolutePath().toString());
        } else if ("mpv".equals(binName)) {
            cmd.add("--no-video");
            cmd.add("--really-quiet");
            if (offsetSec > 0.2) {
                cmd.add(String.format(Locale.ROOT, "--start=%.2f", offsetSec));
            }
            cmd.add(track.toAbsolutePath().toString());
        } else {
            cmd.add(track.toAbsolutePath().toString());
        }

        try {
            Process proc = new ProcessBuilder(cmd)
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start();
            activeProcess = proc;
            Thread watcher = new Thread(() -> {
                try {
                    int exit = proc.waitFor();
                    onCliProcessExited(proc, exit);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }, "airhud-audio-wait");
            watcher.setDaemon(true);
            watcher.start();
            return true;
        } catch (IOException ex) {
            return false;
        }
    }

    private long probeTrackDurationMs(Path track) {
        if (ffprobeBin == null) {
            return DEFAULT_DURATION_MS;
        }
        try {
            Process proc = new ProcessBuilder(
                    ffprobeBin,
                    "-v", "error",
                    "-show_entries", "format=duration",
                    "-of", "default=noprint_wrappers=1:nokey=1",
                    track.toAbsolutePath().toString()
            ).redirectErrorStream(true).start();
            if (!proc.waitFor(450, TimeUnit.MILLISECONDS)) {
                proc.destroyForcibly();
                return DEFAULT_DURATION_MS;
            }
            String out = readAll(proc).trim();
            if (!out.isEmpty()) {
                double secs = Double.parseDouble(out);
                if (secs > 0.5 && secs < 36_000.0) {
                    return Math.round(secs * 1000.0);
                }
            }
        } catch (Exception ignored) {
            // Keep default duration fallback
        }
        return DEFAULT_DURATION_MS;
    }

    private synchronized void onClipStopped(Clip stopped) {
        if (activeClip == stopped && localPlaying && !usingCliPlayback) {
            long pos = stopped.getMicrosecondPosition();
            long len = stopped.getMicrosecondLength();
            if (len > 0 && pos >= len - 25_000L) {
                currentTrackIdx = (currentTrackIdx + 1) % tracks.size();
                pausedOffsetMs = 0L;
                playLocalCurrentInternal();
            }
        }
    }

    private synchronized void onCliProcessExited(Process proc, int exitCode) {
        if (activeProcess == proc && localPlaying && usingCliPlayback) {
            activeProcess = null;
            if (exitCode == 0 && !tracks.isEmpty()) {
                currentTrackIdx = (currentTrackIdx + 1) % tracks.size();
                pausedOffsetMs = 0L;
                playLocalCurrentInternal();
            } else {
                localPlaying = false;
                localStatusNote = "Audio stopped";
            }
        }
    }

    private void pauseLocalInternal() {
        if (activeClip != null) {
            pausedOffsetMs = activeClip.getMicrosecondPosition() / 1000L;
            stopLocalPlaybackProcesses();
        } else if (localPlaying && usingCliPlayback) {
            long dur = Math.max(1000L, activeTrackDurationMs);
            pausedOffsetMs = (pausedOffsetMs + Math.max(0L, System.currentTimeMillis() - playStartMs)) % dur;
            stopLocalPlaybackProcesses();
        }
        localPlaying = false;
        localStatusNote = "Paused";
    }

    private void resetLocalPosition() {
        stopLocalPlaybackProcesses();
        pausedOffsetMs = 0L;
        playStartMs = System.currentTimeMillis();
    }

    private void stopLocalPlaybackProcesses() {
        if (activeClip != null) {
            Clip old = activeClip;
            activeClip = null;
            old.stop();
            old.close();
        }
        if (activeProcess != null) {
            Process oldProc = activeProcess;
            activeProcess = null;
            oldProc.destroy();
            try {
                if (!oldProc.waitFor(120, TimeUnit.MILLISECONDS)) {
                    oldProc.destroyForcibly();
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                oldProc.destroyForcibly();
            }
        }
    }

    private void dispatchPlayerctlAsync(String verb) {
        if (!playerctlAvailable) {
            return;
        }
        Thread t = new Thread(() -> {
            runQuickCommand(800, "playerctl", verb);
            pollSystemMediaSafe();
        }, "airhud-playerctl-cmd");
        t.setDaemon(true);
        t.start();
    }

    private void pollSystemMediaSafe() {
        if (!playerctlAvailable) {
            return;
        }
        try {
            String rawStatus = runQuickCommand(500, "playerctl", "status").trim();
            if (rawStatus.isEmpty()) {
                systemMedia = SystemMediaState.NONE;
                return;
            }
            String meta = runQuickCommand(500,
                    "playerctl", "metadata", "--format", "{{playerName}}||{{title}} — {{artist}}||{{mpris:length}}").trim();
            String playerName = "Desktop";
            String titleArtist = "System Media";
            double durationSec = 0.0;
            if (!meta.isEmpty()) {
                String[] parts = meta.split("\\|\\|", -1);
                if (parts.length >= 1 && !parts[0].isBlank()) {
                    playerName = parts[0].trim();
                }
                if (parts.length >= 2 && !parts[1].isBlank()) {
                    String cleaned = parts[1].trim();
                    if (cleaned.endsWith(" —")) {
                        cleaned = cleaned.substring(0, cleaned.length() - 2).trim();
                    } else if (cleaned.startsWith("— ")) {
                        cleaned = cleaned.substring(2).trim();
                    }
                    if (!cleaned.isEmpty()) {
                        titleArtist = cleaned;
                    }
                }
                if (parts.length >= 3 && !parts[2].isBlank()) {
                    try {
                        long us = Long.parseLong(parts[2].trim());
                        if (us > 0) {
                            durationSec = us / 1_000_000.0;
                        }
                    } catch (NumberFormatException ignored) {
                        // Missing mpris:length on some browser streams
                    }
                }
            }
            double positionSec = 0.0;
            String posRaw = runQuickCommand(400, "playerctl", "position").trim();
            if (!posRaw.isEmpty()) {
                try {
                    positionSec = Math.max(0.0, Double.parseDouble(posRaw));
                } catch (NumberFormatException ignored) {
                    // Ignore non-numeric position
                }
            }
            boolean isPlaying = "Playing".equalsIgnoreCase(rawStatus);
            systemMedia = new SystemMediaState(
                    true,
                    isPlaying,
                    rawStatus,
                    playerName,
                    titleArtist,
                    positionSec,
                    durationSec,
                    System.currentTimeMillis()
            );
        } catch (Exception ignored) {
            systemMedia = SystemMediaState.NONE;
        }
    }

    private static String runQuickCommand(long timeoutMs, String... args) {
        try {
            Process proc = new ProcessBuilder(args)
                    .redirectErrorStream(false)
                    .start();
            if (!proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                proc.destroyForcibly();
                return "";
            }
            if (proc.exitValue() != 0) {
                return "";
            }
            return readAll(proc);
        } catch (Exception ex) {
            return "";
        }
    }

    private static String readAll(Process proc) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(line);
            }
        }
        return sb.toString();
    }

    public synchronized TrackStatus getStatus(long nowMs) {
        SystemMediaState sys = systemMedia;
        if (useSystemTarget(sys)) {
            if (!sys.available()) {
                return new TrackStatus(false, 0, 0, "No Active Player", false, 0.0, 0.08,
                        "No MPRIS media", "SYS", sourceMode.tag());
            }
            double elapsedPos = sys.positionSec();
            if (sys.playing() && sys.capturedAtMs() > 0) {
                elapsedPos += Math.max(0.0, (nowMs - sys.capturedAtMs()) / 1000.0);
            }
            double progress = sys.durationSec() > 0.5
                    ? Math.max(0.0, Math.min(1.0, elapsedPos / sys.durationSec()))
                    : (sys.playing() ? (0.2 + 0.6 * (0.5 + 0.5 * Math.sin(nowMs * 0.002))) : 0.0);
            double level = sys.playing()
                    ? (0.38 + 0.52 * (0.5 + 0.5 * Math.sin(nowMs * 0.012)))
                    : 0.08;
            String srcLabel = "SYS:" + sys.playerName().toUpperCase(Locale.ROOT);
            return new TrackStatus(
                    true,
                    0,
                    1,
                    sys.titleArtist(),
                    sys.playing(),
                    progress,
                    level,
                    "MPRIS " + sys.status(),
                    srcLabel,
                    sourceMode.tag()
            );
        }

        if (tracks.isEmpty()) {
            return new TrackStatus(false, 0, 0, "No Audio Tracks", false, 0.0, 0.0,
                    localStatusNote, "EMPTY", sourceMode.tag());
        }
        String name = tracks.get(currentTrackIdx).getFileName().toString();
        double progress;
        if (activeClip != null && activeClip.getMicrosecondLength() > 0) {
            progress = Math.max(0.0, Math.min(1.0,
                    (double) activeClip.getMicrosecondPosition() / activeClip.getMicrosecondLength()));
        } else {
            long dur = Math.max(1000L, activeTrackDurationMs);
            long elapsed = localPlaying ? (pausedOffsetMs + Math.max(0L, nowMs - playStartMs)) : pausedOffsetMs;
            if (localPlaying && activeProcess == null && usingCliPlayback && elapsed >= dur) {
                currentTrackIdx = (currentTrackIdx + 1) % tracks.size();
                pausedOffsetMs = 0L;
                playStartMs = nowMs;
                elapsed = 0L;
                name = tracks.get(currentTrackIdx).getFileName().toString();
            }
            progress = Math.max(0.0, Math.min(1.0, (double) (elapsed % dur) / dur));
        }

        double level = localPlaying
                ? (0.35 + 0.55 * (0.5 + 0.5 * Math.sin(nowMs * 0.011 + currentTrackIdx)))
                : 0.08;
        String hint = sys.playing() ? ("SYS LIVE • " + localStatusNote) : localStatusNote;
        return new TrackStatus(
                true,
                currentTrackIdx,
                tracks.size(),
                name,
                localPlaying,
                progress,
                level,
                hint,
                "LOCAL",
                sourceMode.tag()
        );
    }

    public synchronized void shutdown() {
        localPlaying = false;
        stopLocalPlaybackProcesses();
        if (poller != null) {
            poller.shutdownNow();
        }
    }
}
