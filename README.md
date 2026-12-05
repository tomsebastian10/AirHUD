# AirHUD — Touchless Virtual Touchscreen & Linux Desktop Controller

**Author:** Tom Sebastian  
**Register Number:** 2117250020487  

AirHUD runs in two implementations in this repository:
1. **Java Swing + Maven Virtual OS (`pom.xml`, `src/main/java/...`)** with a local **Python MediaPipe TCP Bridge (`bridge/hand_bridge.py`)** and optional **Real Linux Desktop control (`ydotool`)**.
2. **WebAR TypeScript Prototype (`package.json`, `src/...`)** powered by `@mediapipe/tasks-vision`.

---

## Java Swing Build & Run

```bash
# 1. Compile Java project (zero warnings/errors enforced)
mvn clean compile

# 2. Start Python MediaPipe landmark bridge (Terminal 1)
python3 -m venv .venv
source .venv/bin/activate
pip install -r bridge/requirements.txt
python3 bridge/hand_bridge.py --preview

# 3. Launch AirHUD Swing Virtual OS (Terminal 2)
java -cp target/classes com.airhud.AirHudApp
```

### Keyboard Shortcuts
- `G`: Toggle target mode (`VIRTUAL_OS` ↔ `REAL_DESKTOP`)
- `P` or `Space`: Toggle safety clutch (`PAUSED` ↔ `LIVE`) in `REAL_DESKTOP` mode
- `M`: Toggle gesture commit mode (`Air Pinch` ↔ `Depth Tap`)
- `C`: Calibrate virtual Z touch plane from current hover posture
- `E`: Export UX telemetry to `telemetry_session.json` and `telemetry_session.csv`
- `1` / `2` / `3`: Switch Virtual OS desktops

---

## Enabling Real Linux Desktop Control (`ydotool` / `ydotoold` on Fedora)

When switched to `REAL_DESKTOP` mode (and unpaused with `P` or `Space`), AirHUD dispatches real OS pointer movement, left clicks, vertical scrolling, zoom shortcuts (`Ctrl`+`+`/`-`), and GNOME Wayland workspace switches (`Super`+`Alt`+`Left`/`Right`) via `ydotool`. If `ydotool` or `ydotoold` is missing, AirHUD safely falls back to `DryRunInputInjector` without crashing.

1. **Install `ydotool` on Fedora:**
   ```bash
   sudo dnf install ydotool
   ```

2. **Grant `/dev/uinput` access and add your user to the `input` group:**
   ```bash
   sudo usermod -aG input "$USER"
   echo 'KERNEL=="uinput", GROUP="input", MODE="0660", OPTIONS+="static_node=uinput"' | \
     sudo tee /etc/udev/rules.d/80-uinput.rules
   sudo udevadm control --reload-rules && sudo udevadm trigger
   ```
   *(Log out and log back in once so your new `input` group membership takes effect.)*

3. **Start the `ydotoold` user/system daemon before launching AirHUD:**
   ```bash
   ydotoold &
   # or enable systemd user service if packaged:
   systemctl --user enable --now ydotool
   ```

