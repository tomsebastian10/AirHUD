/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.ar;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Persistent Voice Notes model backing the 3D Spatial Notes card.
 * Saves/loads notes to disk and merges live speech-to-text partials/finals streamed over TCP 8765.
 */
public final class VoiceNotesStore {
    private final Path notesFile;
    private String committedText;
    private String partialText = "";
    private String sttStatus = "STT IDLE";
    private boolean dictationListening = false;
    private long lastProcessedFinalSeq = 0L;
    private boolean dirty = true;

    public VoiceNotesStore() {
        this(resolveNotesPath());
    }

    public VoiceNotesStore(Path path) {
        this.notesFile = path;
        this.committedText = loadFromDisk();
    }

    private static Path resolveNotesPath() {
        String prop = System.getProperty("airhud.notes.file");
        if (prop != null && !prop.isBlank()) {
            return Path.of(prop.trim());
        }
        String env = System.getenv("AIRHUD_NOTES_FILE");
        if (env != null && !env.isBlank()) {
            return Path.of(env.trim());
        }
        return Path.of("airhud_notes.txt");
    }

    private String loadFromDisk() {
        if (Files.isRegularFile(notesFile)) {
            try {
                String content = Files.readString(notesFile, StandardCharsets.UTF_8);
                if (!content.isBlank()) {
                    return content;
                }
            } catch (IOException ignored) {
                // Fall back to default note text
            }
        }
        String starter = "AirHUD Spatial Voice Notes\n- Tap [MIC DICTATE] to stream speech-to-text.\n";
        saveQuietly(starter);
        return starter;
    }

    public synchronized void updateFromBridge(
            String partial,
            String finalText,
            long finalSeq,
            String status
    ) {
        if (status != null && !status.isBlank() && !status.equals(sttStatus)) {
            sttStatus = status;
            dirty = true;
        }
        String safePartial = partial != null ? partial.trim() : "";
        if (!safePartial.equals(partialText)) {
            partialText = safePartial;
            dirty = true;
        }
        if (finalSeq <= 0L) {
            lastProcessedFinalSeq = 0L;
        } else if (finalText != null && !finalText.isBlank() && finalSeq != lastProcessedFinalSeq) {
            lastProcessedFinalSeq = finalSeq;
            appendCommittedInternal(finalText.trim());
            partialText = "";
        }
    }

    public synchronized void appendText(String text) {
        if (text != null && !text.isEmpty()) {
            committedText = committedText + text;
            saveQuietly(committedText);
            dirty = true;
        }
    }

    public synchronized void backspaceChar() {
        if (!committedText.isEmpty()) {
            committedText = committedText.substring(0, committedText.length() - 1);
            saveQuietly(committedText);
            dirty = true;
        }
    }

    public synchronized void appendNewLine() {
        if (!committedText.endsWith("\n")) {
            committedText = committedText + "\n";
        }
        committedText = committedText + "- ";
        saveQuietly(committedText);
        dirty = true;
    }

    public synchronized void clearNotes() {
        committedText = "AirHUD Spatial Voice Notes\n";
        partialText = "";
        saveQuietly(committedText);
        dirty = true;
    }

    private void appendCommittedInternal(String utterance) {
        if (!committedText.isEmpty() && !committedText.endsWith("\n") && !committedText.endsWith(" ")) {
            committedText = committedText + " ";
        }
        committedText = committedText + utterance;
        saveQuietly(committedText);
        dirty = true;
    }

    private void saveQuietly(String text) {
        try {
            Path parent = notesFile.toAbsolutePath().getParent();
            if (parent != null && !Files.exists(parent)) {
                Files.createDirectories(parent);
            }
            Files.writeString(notesFile, text, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            System.err.printf("[Notes] Failed saving %s: %s%n", notesFile, ex.getMessage());
        }
    }

    public synchronized boolean isDictationListening() {
        return dictationListening;
    }

    public synchronized void setDictationListening(boolean active) {
        if (this.dictationListening != active) {
            this.dictationListening = active;
            if (!active) {
                partialText = "";
            }
            dirty = true;
        }
    }

    public synchronized String getSttStatus() {
        return sttStatus;
    }

    public synchronized boolean hasSttProblem() {
        if (sttStatus == null || sttStatus.isBlank()) {
            return true;
        }
        String up = sttStatus.toUpperCase(Locale.ROOT);
        return up.contains("NO VOSK")
                || up.contains("NO SOUNDDEVICE")
                || up.contains("MIC ERROR")
                || up.contains("STT ERROR")
                || up.contains("UNAVAILABLE")
                || up.contains("MISSING")
                || up.contains("OFFLINE");
    }

    public synchronized boolean isActivelyListening() {
        return dictationListening && !hasSttProblem()
                && sttStatus.toUpperCase(Locale.ROOT).startsWith("LISTENING");
    }

    public synchronized String getDisplayStatus() {
        if (hasSttProblem()) {
            return sttStatus.toUpperCase(Locale.ROOT);
        }
        if (dictationListening) {
            return "LISTENING";
        }
        return sttStatus != null && !sttStatus.isBlank() ? sttStatus.toUpperCase(Locale.ROOT) : "STT IDLE";
    }

    public synchronized Path getNotesFile() {
        return notesFile;
    }

    public synchronized String getCommittedText() {
        return committedText;
    }

    public synchronized String getPartialText() {
        return partialText;
    }

    public synchronized boolean consumeDirty() {
        boolean was = dirty;
        dirty = false;
        return was;
    }

    public synchronized List<String> getWrappedLines(int maxCols) {
        String combined = partialText.isEmpty()
                ? committedText
                : (committedText + (committedText.endsWith("\n") || committedText.endsWith(" ") ? "" : " ") + partialText + "_");
        List<String> wrapped = new ArrayList<>();
        String[] rawLines = combined.split("\\r?\\n", -1);
        for (String line : rawLines) {
            if (line.length() <= maxCols) {
                wrapped.add(line);
            } else {
                int idx = 0;
                while (idx < line.length()) {
                    int end = Math.min(line.length(), idx + maxCols);
                    wrapped.add(line.substring(idx, end));
                    idx = end;
                }
            }
        }
        return wrapped;
    }
}

