# AirHUD — Java Swing + MediaPipe Bridge

**Author:** Tom Sebastian  
**Register Number:** 2117250020487  

## Architecture

- **Primary Application (Java 21 + Maven):** 3D Fish-Tank VR (`SPATIAL_VR`), Palm Hologram (`PALM_AR`), `SCREEN_SPACE`, and `REAL_DESKTOP` (`ydotool`) Swing UI with OpenGL acceleration and Apache PDFBox rendering (`-Xlint:all,-dangling-doc-comments -Werror`).
- **Vision & Speech Bridge (`bridge/hand_bridge.py`):** Streams 21-landmark dual-hand tracking, 6-DoF head pose, live webcam feed, and optional offline `vosk` 16 kHz mono dictation over TCP `localhost:8765`.
- **Corner Audio Widget:** Queries active desktop/browser media via `playerctl` (`MPRIS`) and plays local `.wav`, `.mp3`, `.ogg`, and `.m4a` tracks from `~/Music` or `./music` via PCM `Clip` / `ffplay` / `mpv` / `paplay`.
- **Static Showcase (`docs/index.html`):** Static landing page for `github.io` documenting local setup (since webcam, MediaPipe, `playerctl`, microphone STT, and Wayland input require local execution).

## Build & Run Locally

1. **Compile Java Application (Maven, `-Werror` enforced):**
   ```bash
   mvn clean compile
   ```

2. **Start the Python MediaPipe Bridge (Terminal 1):**
   ```bash
   python3 -m venv .venv
   source .venv/bin/activate
   pip install -r bridge/requirements.txt
   # Optional offline STT: install vosk + sounddevice and pass --vosk-model (or place in ./models, ~/models, ~/.cache/vosk)
   python3 bridge/hand_bridge.py --preview
   ```

3. **Launch AirHUD Java Swing OS (Terminal 2):**
   ```bash
   ./run-airhud.sh
   ```
   Or manually via Maven with OpenGL acceleration:
   ```bash
   MAVEN_OPTS="-Dsun.java2d.opengl=true -Dsun.java2d.noddraw=true" mvn exec:java
   ```

## Container Build Verification (`Dockerfile`)

Verify Java 21 compilation (`-Werror`) and Python bridge syntax inside a container:
```bash
docker build -t airhud-verify .
docker run --rm airhud-verify
```

## Hotkeys
- `G`: Toggle target mode (`VIRTUAL_OS` <-> `REAL_DESKTOP`)
- `A`: Cycle display mode (`SPATIAL_VR` -> `PALM_AR` -> `SCREEN_SPACE`)
- `P` / `Space`: Toggle safety clutch (`PAUSED` <-> `LIVE`)
- `Ctrl+D`: Toggle Voice Notes STT dictation (also available on the toolbar and Notes card HUD)
- `M`: Toggle `Air Pinch` / `Depth Tap` touch mode
- `C`: Calibrate virtual Z touch plane from current hover posture
- `E`: Export UX telemetry to `telemetry_session.json` & `telemetry_session.csv`
- `1` / `2` / `3`: Switch active OS desktop
