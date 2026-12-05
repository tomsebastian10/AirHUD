#!/usr/bin/env python3
"""
AirHUD - Touchless Gesture Virtual OS (Python Vision Bridge)
Author: Tom Sebastian
Register Number: 2117250020487

Captures webcam frames using OpenCV + MediaPipe (2-hand tracking + 1-face 6-DoF
FaceMesh/FaceLandmarker head pose with One-Euro smoothing) and streams JSON
packets over localhost TCP (127.0.0.1:8765) to the Java Swing spatial engine.
"""

import argparse
import base64
import json
import math
import os
import queue
import shutil
import socket
import subprocess
import sys
import threading
import time
import urllib.request
from pathlib import Path
from typing import Callable, Dict, List, Optional, Tuple

import cv2
import mediapipe as mp

try:
    import numpy as np  # type: ignore
except ImportError:
    np = None  # type: ignore

try:
    import mss  # type: ignore
except ImportError:
    mss = None  # type: ignore

try:
    import vosk  # type: ignore
except ImportError:
    vosk = None  # type: ignore

try:
    import sounddevice as sd  # type: ignore
except ImportError:
    sd = None  # type: ignore

HAND_TASK_MODEL_URL = (
    "https://storage.googleapis.com/mediapipe-models/hand_landmarker/"
    "hand_landmarker/float16/1/hand_landmarker.task"
)
FACE_TASK_MODEL_URL = (
    "https://storage.googleapis.com/mediapipe-models/face_landmarker/"
    "face_landmarker/float16/1/face_landmarker.task"
)


class OneEuroFilter:
    """1D One-Euro filter to eliminate head-pose micro-jitter while keeping motion crisp."""

    def __init__(self, min_cutoff: float = 1.4, beta: float = 0.025, d_cutoff: float = 1.0) -> None:
        self.min_cutoff = min_cutoff
        self.beta = beta
        self.d_cutoff = d_cutoff
        self._initialized = False
        self._prev_raw = 0.0
        self._prev_filtered = 0.0
        self._prev_deriv = 0.0
        self._prev_ts_ms = 0

    @staticmethod
    def _alpha(cutoff_hz: float, dt_sec: float) -> float:
        tau = 1.0 / (2.0 * math.pi * cutoff_hz)
        return 1.0 / (1.0 + tau / dt_sec)

    def filter(self, value: float, ts_ms: int) -> float:
        if not self._initialized:
            self._initialized = True
            self._prev_raw = value
            self._prev_filtered = value
            self._prev_deriv = 0.0
            self._prev_ts_ms = ts_ms
            return value

        dt_sec = max((ts_ms - self._prev_ts_ms) / 1000.0, 1.0 / 240.0)
        self._prev_ts_ms = ts_ms

        raw_deriv = (value - self._prev_raw) / dt_sec
        self._prev_raw = value

        a_d = self._alpha(self.d_cutoff, dt_sec)
        self._prev_deriv = a_d * raw_deriv + (1.0 - a_d) * self._prev_deriv

        cutoff = self.min_cutoff + self.beta * abs(self._prev_deriv)
        a = self._alpha(cutoff, dt_sec)
        self._prev_filtered = a * value + (1.0 - a) * self._prev_filtered
        return self._prev_filtered


class HeadPoseSmoother:
    def __init__(self) -> None:
        self.fx = OneEuroFilter(1.3, 0.025)
        self.fy = OneEuroFilter(1.3, 0.025)
        self.fz = OneEuroFilter(1.1, 0.02)
        self.fpitch = OneEuroFilter(1.4, 0.02)
        self.fyaw = OneEuroFilter(1.4, 0.02)

    def smooth(self, pose: Dict[str, float], ts_ms: int) -> Dict[str, float]:
        return {
            "x": round(self.fx.filter(pose["x"], ts_ms), 4),
            "y": round(self.fy.filter(pose["y"], ts_ms), 4),
            "z": round(self.fz.filter(pose["z"], ts_ms), 4),
            "pitch": round(self.fpitch.filter(pose["pitch"], ts_ms), 4),
            "yaw": round(self.fyaw.filter(pose["yaw"], ts_ms), 4),
        }


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="AirHUD MediaPipe Hand + Head Pose + STT TCP Bridge")
    parser.add_argument("--host", default="127.0.0.1", help="TCP bind host (default: 127.0.0.1)")
    parser.add_argument("--port", type=int, default=8765, help="TCP bind port (default: 8765)")
    parser.add_argument("--camera", type=int, default=0, help="Webcam index (default: 0)")
    parser.add_argument("--preview", action="store_true", help="Show mirrored OpenCV debug preview")
    parser.add_argument("--vosk-model", default=None, help="Path to optional Vosk speech model directory")
    parser.add_argument("--dictation", action="store_true", help="Enable live mic STT immediately on startup")
    return parser.parse_args()


class SpeechDictationEngine:
    """
    Optional non-blocking 16kHz mono microphone speech-to-text worker (vosk + sounddevice).
    Degrades gracefully when vosk, sounddevice, or a local Vosk model directory is absent.
    """

    def __init__(self, stop_event: threading.Event, model_override: Optional[str], start_active: bool) -> None:
        self._stop = stop_event
        self._lock = threading.Lock()
        self._listening = threading.Event()
        if start_active:
            self._listening.set()

        self._partial = ""
        self._last_final = ""
        self._final_seq = 0
        self._status = "STT IDLE"
        self._stream_error: Optional[str] = None
        self._audio_q: "queue.Queue[bytes]" = queue.Queue(maxsize=48)
        self._thread: Optional[threading.Thread] = None
        self._model = None

        model_dir = self._resolve_model_dir(model_override)
        if vosk is None:
            self._status = "NO VOSK (install vosk)"
            print(f"[STT] {self._status}; Voice Notes dictation disabled (install 'vosk' + model).")
        elif sd is None:
            self._status = "NO SOUNDDEVICE (mic off)"
            print(f"[STT] {self._status}; continuing without mic input.")
        elif model_dir is None:
            self._status = "NO VOSK MODEL"
            print(
                "[STT] NO VOSK MODEL found. Pass --vosk-model <dir> or place vosk-model* in "
                "./models, ~/models, ~/.cache/vosk, or ~/.cache/airhud."
            )
        else:
            try:
                vosk.SetLogLevel(-1)
                self._model = vosk.Model(str(model_dir))
                self._status = "LISTENING" if start_active else "STT READY"
                self._thread = threading.Thread(target=self._run, name="airhud-vosk-stt", daemon=True)
                self._thread.start()
                print(f"[STT] Vosk loaded ({model_dir}) @ 16kHz mono.")
            except Exception as ex:
                self._stream_error = f"MIC ERROR ({ex})"
                self._status = self._stream_error
                print(f"[STT] Warning: {self._status}; continuing without mic.")

    @staticmethod
    def _resolve_model_dir(cli_override: Optional[str]) -> Optional[Path]:
        candidates: List[Path] = []
        if cli_override:
            candidates.append(Path(cli_override).expanduser())
        env_model = os.environ.get("AIRHUD_VOSK_MODEL")
        if env_model:
            candidates.append(Path(env_model).expanduser())

        search_roots = [
            Path.cwd() / "models",
            Path.home() / "models",
            Path.home() / ".cache" / "vosk",
            Path.home() / ".cache" / "airhud",
            Path(__file__).resolve().parent,
        ]
        for root in search_roots:
            candidates.append(root)
            candidates.append(root / "vosk-model")
            if root.is_dir():
                for child in sorted(root.iterdir()):
                    if child.is_dir() and child.name.startswith("vosk-model"):
                        candidates.append(child)

        for p in candidates:
            if p.is_dir() and (p / "conf").exists():
                return p
        return None

    def set_listening(self, active: bool) -> None:
        if active:
            self._listening.set()
            with self._lock:
                if self._stream_error is not None:
                    self._status = self._stream_error
                elif self._model is not None:
                    if self._thread is not None and not self._thread.is_alive():
                        self._status = "MIC ERROR (stream closed)"
                    else:
                        self._status = "LISTENING"
        else:
            self._listening.clear()
            with self._lock:
                self._partial = ""
                if self._stream_error is None and self._model is not None:
                    self._status = "STT READY"
        print(f"[STT] Dictation toggled active={active} -> status='{self._status}'")

    def poll(self) -> Tuple[str, str, int, str]:
        with self._lock:
            return self._partial, self._last_final, self._final_seq, self._status

    def _run(self) -> None:
        if vosk is None or sd is None or self._model is None:
            return
        recognizer = vosk.KaldiRecognizer(self._model, 16000)

        def audio_callback(indata, frames, time_info, status) -> None:
            if self._listening.is_set() and not self._stop.is_set():
                try:
                    self._audio_q.put_nowait(bytes(indata))
                except queue.Full:
                    pass

        try:
            with sd.RawInputStream(
                samplerate=16000,
                blocksize=4000,
                dtype="int16",
                channels=1,
                callback=audio_callback,
            ):
                while not self._stop.is_set():
                    if not self._listening.is_set():
                        self._stop.wait(0.12)
                        continue
                    try:
                        chunk = self._audio_q.get(timeout=0.15)
                    except queue.Empty:
                        continue
                    if recognizer.AcceptWaveform(chunk):
                        res = json.loads(recognizer.Result())
                        text = str(res.get("text", "")).strip()
                        if text:
                            with self._lock:
                                self._last_final = text
                                self._final_seq += 1
                                self._partial = ""
                    else:
                        part = json.loads(recognizer.PartialResult())
                        ptxt = str(part.get("partial", "")).strip()
                        with self._lock:
                            self._partial = ptxt
        except Exception as ex:
            with self._lock:
                self._stream_error = f"MIC ERROR ({ex})"
                self._status = self._stream_error
                self._partial = ""
            print(f"[STT] Mic stream stopped: {ex}")


class ClientPool:
    def __init__(self, on_command: Optional[Callable[[Dict[str, object]], None]] = None) -> None:
        self._lock = threading.Lock()
        self._clients: List[socket.socket] = []
        self._on_command = on_command

    def add(self, conn: socket.socket) -> None:
        conn.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        with self._lock:
            self._clients.append(conn)
        if self._on_command is not None:
            threading.Thread(
                target=self._read_client_loop,
                args=(conn,),
                name="airhud-client-cmd",
                daemon=True,
            ).start()

    def _read_client_loop(self, conn: socket.socket) -> None:
        buf = b""
        try:
            while True:
                data = conn.recv(1024)
                if not data:
                    break
                buf += data
                while b"\n" in buf:
                    raw_line, buf = buf.split(b"\n", 1)
                    line = raw_line.decode("utf-8", errors="ignore").strip()
                    if not line:
                        continue
                    try:
                        obj = json.loads(line)
                        if isinstance(obj, dict) and self._on_command is not None:
                            self._on_command(obj)
                    except json.JSONDecodeError:
                        pass
        except OSError:
            pass

    def broadcast(self, payload_line: bytes) -> None:
        dead: List[socket.socket] = []
        with self._lock:
            for conn in self._clients:
                try:
                    conn.sendall(payload_line)
                except OSError:
                    dead.append(conn)
            for conn in dead:
                self._clients.remove(conn)
                try:
                    conn.close()
                except OSError:
                    pass

    def close_all(self) -> None:
        with self._lock:
            for conn in self._clients:
                try:
                    conn.close()
                except OSError:
                    pass
            self._clients.clear()


class DesktopMonitor:
    """
    Non-blocking background worker capturing GNOME workspace state (workspaceCount,
    activeWorkspace) and live screen frames via mss without delaying hand/head tracking.
    """

    def __init__(self, stop_event: threading.Event, default_workspaces: int = 4) -> None:
        self._stop = stop_event
        self._lock = threading.Lock()
        self._workspace_count = max(2, default_workspaces)
        self._active_workspace = 0
        self._app_windows: List[Dict[str, object]] = self._default_presets()
        self._active_app_id = "brave"
        self._desktop_thumb_b64: Optional[str] = None
        self._desktop_thumb_seq = 0
        self._thread = threading.Thread(target=self._run, name="airhud-desktop-monitor", daemon=True)
        self._has_wmctrl = shutil.which("wmctrl") is not None
        self._has_xdotool = shutil.which("xdotool") is not None
        self._has_gsettings = shutil.which("gsettings") is not None
        self._has_gdbus = shutil.which("gdbus") is not None
        self._gdbus_eval_ok = True

    def start(self) -> None:
        self._thread.start()

    def snapshot(self) -> Tuple[int, int, List[Dict[str, object]], str, Optional[str], int]:
        with self._lock:
            return (
                self._workspace_count,
                self._active_workspace,
                list(self._app_windows),
                self._active_app_id,
                self._desktop_thumb_b64,
                self._desktop_thumb_seq,
            )

    @staticmethod
    def _default_presets() -> List[Dict[str, object]]:
        return [
            {
                "appId": "brave",
                "displayName": "Brave Browser",
                "windowTitle": "Brave Web Browser",
                "iconGlyph": "BRV",
                "accentHex": "#FB923C",
                "launchCmd": "brave-browser",
                "running": False,
                "active": False,
            },
            {
                "appId": "pdf",
                "displayName": "PDF Viewer",
                "windowTitle": "Documents / PDF Reader",
                "iconGlyph": "PDF",
                "accentHex": "#F87171",
                "launchCmd": "papers",
                "running": False,
                "active": False,
            },
            {
                "appId": "terminal",
                "displayName": "Terminal",
                "windowTitle": "Fedora Workstation Shell",
                "iconGlyph": ">_",
                "accentHex": "#34D399",
                "launchCmd": "ptyxis",
                "running": False,
                "active": False,
            },
            {
                "appId": "chatgpt",
                "displayName": "ChatGPT / AI",
                "windowTitle": "ChatGPT • Browser App",
                "iconGlyph": "AI",
                "accentHex": "#2DD4BF",
                "launchCmd": "brave-browser --app=https://chatgpt.com",
                "running": False,
                "active": False,
            },
            {
                "appId": "docs",
                "displayName": "Document Viewer",
                "windowTitle": "Presentation / Slides / Writer",
                "iconGlyph": "DOC",
                "accentHex": "#38BDF8",
                "launchCmd": "libreoffice",
                "running": False,
                "active": False,
            },
        ]

    @staticmethod
    def _classify_app(hint: str, title: str) -> Optional[Tuple[str, str, str, str, str]]:
        low = f"{hint} {title}".lower()
        if "chatgpt" in low or "openai" in low or "claude" in low or "gemini" in low:
            return ("chatgpt", "ChatGPT / AI", "AI", "#2DD4BF", "brave-browser --app=https://chatgpt.com")
        if "brave" in low or "chrome" in low or "firefox" in low:
            return ("brave", "Brave Browser", "BRV", "#FB923C", "brave-browser")
        if ".pdf" in low or "evince" in low or "papers" in low or "okular" in low or "document viewer" in low:
            return ("pdf", "PDF Viewer", "PDF", "#F87171", "papers")
        if "ptyxis" in low or "gnome-terminal" in low or "konsole" in low or "alacritty" in low or "kitty" in low or "terminal" in low:
            return ("terminal", "Terminal", ">_", "#34D399", "ptyxis")
        if "libreoffice" in low or "impress" in low or "writer" in low or ".pptx" in low or ".docx" in low:
            return ("docs", "Document Viewer", "DOC", "#38BDF8", "libreoffice")
        return None

    def _query_app_windows(self) -> Tuple[List[Dict[str, object]], str]:
        presets: Dict[str, Dict[str, object]] = {p["appId"]: dict(p) for p in self._default_presets()}  # type: ignore[misc]
        discovered_extra: List[Dict[str, object]] = []
        active_id = "brave"
        found_active = False

        # 1. Try GNOME Shell window list via gdbus if Eval is permitted
        if self._has_gdbus and self._gdbus_eval_ok:
            try:
                js_expr = (
                    "JSON.stringify(global.get_window_actors()"
                    ".map(a => a.meta_window)"
                    ".filter(w => w && w.get_window_type() === 0 && !w.is_skip_taskbar())"
                    ".map(w => ({c: w.get_wm_class() || '', t: w.get_title() || '', f: w.has_focus()})))"
                )
                out = subprocess.run(
                    [
                        "gdbus", "call", "--session",
                        "--dest", "org.gnome.Shell",
                        "--object-path", "/org/gnome/Shell",
                        "--method", "org.gnome.Shell.Eval",
                        js_expr,
                    ],
                    capture_output=True,
                    text=True,
                    timeout=0.35,
                    check=False,
                )
                if out.returncode == 0 and "(true," in out.stdout:
                    raw_json = out.stdout.split("'", 2)[1]
                    items = json.loads(raw_json)
                    for item in items:
                        wclass = str(item.get("c", ""))
                        wtitle = str(item.get("t", ""))
                        focused = bool(item.get("f", False))
                        matched = self._classify_app(wclass, wtitle)
                        if matched is not None:
                            app_id = matched[0]
                            presets[app_id]["running"] = True
                            if wtitle:
                                presets[app_id]["windowTitle"] = wtitle[:46]
                            if focused:
                                presets[app_id]["active"] = True
                                active_id = app_id
                                found_active = True
                        elif wtitle and len(discovered_extra) < 3 and "airhud" not in wtitle.lower():
                            slug = "".join(ch for ch in wclass.lower() if ch.isalnum())[:12] or "win"
                            discovered_extra.append(
                                {
                                    "appId": slug,
                                    "displayName": (wclass.split(".")[-1] or wtitle[:18]),
                                    "windowTitle": wtitle[:46],
                                    "iconGlyph": (wclass[:3] or "WIN").upper(),
                                    "accentHex": "#60A5FA",
                                    "launchCmd": wclass.lower(),
                                    "running": True,
                                    "active": focused,
                                }
                            )
                            if focused:
                                active_id = slug
                                found_active = True
                else:
                    self._gdbus_eval_ok = False
            except Exception:
                self._gdbus_eval_ok = False

        # 2. Try wmctrl -l -x for X11 / XWayland windows
        if self._has_wmctrl:
            try:
                out = subprocess.run(["wmctrl", "-l", "-x"], capture_output=True, text=True, timeout=0.35, check=False)
                if out.returncode == 0:
                    for ln in out.stdout.splitlines():
                        parts = ln.split(None, 4)
                        if len(parts) < 5:
                            continue
                        wclass, wtitle = parts[2], parts[4]
                        if "airhud" in wtitle.lower():
                            continue
                        matched = self._classify_app(wclass, wtitle)
                        if matched is not None:
                            app_id = matched[0]
                            presets[app_id]["running"] = True
                            presets[app_id]["windowTitle"] = wtitle[:46]
                        elif len(discovered_extra) < 2:
                            slug = "".join(ch for ch in wclass.split(".")[0].lower() if ch.isalnum())[:12] or "app"
                            if all(d["appId"] != slug for d in discovered_extra):
                                discovered_extra.append(
                                    {
                                        "appId": slug,
                                        "displayName": (wclass.split(".")[-1] or slug).title()[:20],
                                        "windowTitle": wtitle[:46],
                                        "iconGlyph": slug[:3].upper(),
                                        "accentHex": "#60A5FA",
                                        "launchCmd": wclass.split(".")[0].lower(),
                                        "running": True,
                                        "active": False,
                                    }
                                )
            except Exception:
                pass

        # 3. Scan lightweight /proc cmdlines for running native Wayland apps (Brave, Papers/Evince, Ptyxis, LibreOffice)
        proc_root = Path("/proc")
        if proc_root.exists():
            try:
                for p in proc_root.iterdir():
                    if not p.name.isdigit():
                        continue
                    try:
                        raw_cmd = (p / "cmdline").read_bytes()
                    except OSError:
                        continue
                    if not raw_cmd:
                        continue
                    cmd_str = raw_cmd.replace(b"\x00", b" ").decode("utf-8", errors="ignore")
                    if "--type=" in cmd_str:
                        continue
                    matched = self._classify_app(cmd_str, cmd_str)
                    if matched is not None:
                        app_id = matched[0]
                        presets[app_id]["running"] = True
                        if app_id == "chatgpt" and "chatgpt" in cmd_str.lower():
                            presets["chatgpt"]["windowTitle"] = "ChatGPT • Live Session"
            except OSError:
                pass

        # 4. Also check xdotool active window title if available
        if self._has_xdotool and not found_active:
            try:
                out = subprocess.run(
                    ["xdotool", "getactivewindow", "getwindowname"],
                    capture_output=True,
                    text=True,
                    timeout=0.25,
                    check=False,
                )
                if out.returncode == 0 and out.stdout.strip():
                    matched = self._classify_app("", out.stdout.strip())
                    if matched is not None:
                        active_id = matched[0]
                        presets[active_id]["running"] = True
                        presets[active_id]["active"] = True
                        found_active = True
            except Exception:
                pass

        if not found_active:
            for item in presets.values():
                if item["running"]:
                    item["active"] = True
                    active_id = str(item["appId"])
                    found_active = True
                    break
        if not found_active:
            presets["brave"]["active"] = True
            active_id = "brave"

        ordered: List[Dict[str, object]] = list(presets.values()) + discovered_extra
        return ordered[:8], active_id

    def _query_workspaces(self) -> Tuple[int, int]:
        count = 0
        active = 0

        if self._has_gdbus and self._gdbus_eval_ok:
            try:
                out = subprocess.run(
                    [
                        "gdbus", "call", "--session",
                        "--dest", "org.gnome.Shell",
                        "--object-path", "/org/gnome/Shell",
                        "--method", "org.gnome.Shell.Eval",
                        "global.workspace_manager.n_workspaces + ':' + global.workspace_manager.get_active_workspace_index()",
                    ],
                    capture_output=True,
                    text=True,
                    timeout=0.35,
                    check=False,
                )
                if out.returncode == 0 and "(true," in out.stdout:
                    payload = out.stdout.split("'", 2)[1]
                    parts = payload.split(":")
                    if len(parts) == 2:
                        count = max(2, min(8, int(parts[0])))
                        active = max(0, min(count - 1, int(parts[1])))
                        return count, active
                else:
                    self._gdbus_eval_ok = False
            except Exception:
                self._gdbus_eval_ok = False

        if self._has_wmctrl:
            try:
                out = subprocess.run(
                    ["wmctrl", "-d"],
                    capture_output=True,
                    text=True,
                    timeout=0.35,
                    check=False,
                )
                if out.returncode == 0:
                    lines = [ln for ln in out.stdout.splitlines() if ln.strip()]
                    if lines:
                        wm_count = len(lines)
                        for idx, ln in enumerate(lines):
                            fields = ln.split()
                            if len(fields) >= 2 and fields[1] == "*":
                                active = idx
                                break
                        if wm_count >= 2:
                            return min(8, wm_count), max(0, min(wm_count - 1, active))
            except Exception:
                pass

        if self._has_gsettings:
            try:
                out = subprocess.run(
                    ["gsettings", "get", "org.gnome.desktop.wm.preferences", "num-workspaces"],
                    capture_output=True,
                    text=True,
                    timeout=0.35,
                    check=False,
                )
                if out.returncode == 0:
                    val = int(out.stdout.strip())
                    count = max(2, min(8, val))
            except Exception:
                pass

        if count < 2:
            count = 4
        return count, max(0, min(count - 1, active))

    def _run(self) -> None:
        sct = None
        if mss is not None and np is not None:
            try:
                sct = mss.mss()
            except Exception as ex:
                print(f"[Bridge] Screen capture unavailable ({ex}); continuing without desktopThumb.")
                sct = None

        last_ws_poll = 0.0
        while not self._stop.is_set():
            now = time.monotonic()
            if (now - last_ws_poll) >= 1.6:
                last_ws_poll = now
                ws_count, ws_active = self._query_workspaces()
                app_wins, active_app = self._query_app_windows()
                with self._lock:
                    self._workspace_count = ws_count
                    self._active_workspace = ws_active
                    self._app_windows = app_wins
                    self._active_app_id = active_app

            if sct is not None and np is not None:
                try:
                    mon = sct.monitors[1] if len(sct.monitors) > 1 else sct.monitors[0]
                    raw = sct.grab(mon)
                    bgra = np.asarray(raw)
                    bgr = bgra[:, :, :3]
                    small = cv2.resize(bgr, (384, 216), interpolation=cv2.INTER_LINEAR)
                    ok_jpg, jpg_buf = cv2.imencode(
                        ".jpg", small, [int(cv2.IMWRITE_JPEG_QUALITY), 46]
                    )
                    if ok_jpg:
                        b64 = base64.b64encode(jpg_buf.tobytes()).decode("ascii")
                        with self._lock:
                            self._desktop_thumb_b64 = b64
                            self._desktop_thumb_seq += 1
                except Exception:
                    pass

            self._stop.wait(0.28)

        if sct is not None:
            try:
                sct.close()
            except Exception:
                pass


def accept_loop(server: socket.socket, pool: ClientPool, stop_event: threading.Event) -> None:
    server.settimeout(0.5)
    while not stop_event.is_set():
        try:
            conn, addr = server.accept()
            print(f"[Bridge] Java client connected from {addr[0]}:{addr[1]}")
            pool.add(conn)
        except socket.timeout:
            continue
        except OSError:
            break


def ensure_model(url: str, filename: str) -> Path:
    cache_dir = Path.home() / ".cache" / "airhud"
    cache_dir.mkdir(parents=True, exist_ok=True)
    model_path = cache_dir / filename
    if not model_path.exists():
        print(f"[Bridge] Downloading {filename} to {model_path}...")
        urllib.request.urlretrieve(url, model_path)
    return model_path


def _vec_sub(a: Dict[str, float], b: Dict[str, float]) -> Tuple[float, float, float]:
    return (a["x"] - b["x"], a["y"] - b["y"], a["z"] - b["z"])


def _vec_norm(v: Tuple[float, float, float]) -> float:
    return math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])


def _vec_normalize(v: Tuple[float, float, float]) -> Tuple[float, float, float]:
    n = _vec_norm(v)
    if n < 1e-7:
        return (0.0, 0.0, -1.0)
    return (v[0] / n, v[1] / n, v[2] / n)


def _vec_cross(
    a: Tuple[float, float, float], b: Tuple[float, float, float]
) -> Tuple[float, float, float]:
    return (
        a[1] * b[2] - a[2] * b[1],
        a[2] * b[0] - a[0] * b[2],
        a[0] * b[1] - a[1] * b[0],
    )


def _vec_dict(v: Tuple[float, float, float]) -> Dict[str, float]:
    return {"x": round(v[0], 5), "y": round(v[1], 5), "z": round(v[2], 5)}


def compute_palm_frame(
    world_pts: List[Dict[str, float]], handedness: str
) -> Optional[Dict[str, object]]:
    if len(world_pts) < 18:
        return None
    w0 = world_pts[0]
    w5 = world_pts[5]
    w9 = world_pts[9]
    w17 = world_pts[17]

    origin = (
        (w0["x"] + w9["x"]) * 0.5,
        (w0["y"] + w9["y"]) * 0.5,
        (w0["z"] + w9["z"]) * 0.5,
    )
    up_raw = _vec_sub(w9, w0)
    palm_scale = _vec_norm(up_raw)
    u = _vec_normalize(up_raw)

    n = _vec_normalize(_vec_cross(_vec_sub(w5, w0), _vec_sub(w17, w0)))
    if handedness.lower() == "left":
        n = (-n[0], -n[1], -n[2])

    r = _vec_normalize(_vec_cross(n, u))
    u = _vec_normalize(_vec_cross(r, n))

    return {
        "origin": _vec_dict(origin),
        "normal": _vec_dict(n),
        "up": _vec_dict(u),
        "right": _vec_dict(r),
        "palmScaleMeters": round(palm_scale, 5),
    }


def _pt_dist(a: Dict[str, float], b: Dict[str, float]) -> float:
    return math.sqrt(
        (a["x"] - b["x"]) ** 2 + (a["y"] - b["y"]) ** 2 + (a["z"] - b["z"]) ** 2
    )


def _pt_dist2d(a: Dict[str, float], b: Dict[str, float]) -> float:
    return math.hypot(a["x"] - b["x"], a["y"] - b["y"])


class HandPoseClassifier:
    """
    Classifies clenched fist (`isFist`) and extended finger count (`extendedFingerCount`, 0..5)
    from 21 landmarks with 2-3 frame temporal stability / debounce so single-frame noise
    does not flicker or fire intermediate transitions.
    """

    FINGER_TRIPLES = (
        (5, 6, 8),    # Index: MCP, PIP, TIP
        (9, 10, 12),  # Middle
        (13, 14, 16), # Ring
        (17, 18, 20), # Pinky
    )

    def __init__(self, required_stable_frames: int = 3) -> None:
        self._req = max(2, required_stable_frames)
        self._state: Dict[str, Dict[str, object]] = {}

    @classmethod
    def classify_raw(
        cls, screen_pts: List[Dict[str, float]], world_pts: List[Dict[str, float]]
    ) -> Tuple[bool, int]:
        pts = world_pts if len(world_pts) >= 21 else screen_pts
        if len(pts) < 21:
            return False, 0

        wrist = pts[0]
        middle_mcp = pts[9]
        index_mcp = pts[5]
        pinky_mcp = pts[17]
        use_3d = pts is world_pts
        dist_fn = _pt_dist if use_3d else _pt_dist2d

        palm_scale = max(dist_fn(wrist, middle_mcp), 1e-4)

        extended_four = 0
        curled_four = 0
        for mcp_i, pip_i, tip_i in cls.FINGER_TRIPLES:
            d_tip_w = dist_fn(pts[tip_i], wrist)
            d_pip_w = dist_fn(pts[pip_i], wrist)
            d_tip_m = dist_fn(pts[tip_i], pts[mcp_i])
            d_pip_m = dist_fn(pts[pip_i], pts[mcp_i])
            if d_tip_w > d_pip_w * 1.12 and d_tip_m > d_pip_m * 1.10:
                extended_four += 1
            elif d_tip_w < d_pip_w * 1.04 or d_tip_m < palm_scale * 0.56:
                curled_four += 1

        # Thumb extension: tip (4) meaningfully farther from pinky MCP (17) & index MCP (5) than IP (3)
        thumb_tip = pts[4]
        thumb_ip = pts[3]
        thumb_out_pinky = dist_fn(thumb_tip, pinky_mcp) > dist_fn(thumb_ip, pinky_mcp) * 1.12
        thumb_out_idx = dist_fn(thumb_tip, index_mcp) > palm_scale * 0.44
        thumb_extended = 1 if (thumb_out_pinky and thumb_out_idx) else 0

        extended_count = max(0, min(5, extended_four + thumb_extended))
        thumb_tucked = dist_fn(thumb_tip, index_mcp) < palm_scale * 0.78
        is_fist = (curled_four == 4) and (extended_four == 0) and thumb_tucked
        return is_fist, extended_count

    def update(
        self,
        key: str,
        screen_pts: List[Dict[str, float]],
        world_pts: List[Dict[str, float]],
        ts_ms: int,
    ) -> Tuple[bool, int]:
        raw_fist, raw_count = self.classify_raw(screen_pts, world_pts)
        slot = self._state.get(key)
        if slot is None or (ts_ms - int(slot["last_ts"])) > 450:  # type: ignore[arg-type]
            self._state[key] = {
                "stable_fist": raw_fist,
                "stable_count": raw_count,
                "cand_fist": raw_fist,
                "cand_fist_n": 1,
                "cand_count": raw_count,
                "cand_count_n": 1,
                "last_ts": ts_ms,
            }
            return raw_fist, raw_count

        slot["last_ts"] = ts_ms
        if raw_fist == slot["cand_fist"]:
            slot["cand_fist_n"] = int(slot["cand_fist_n"]) + 1  # type: ignore[arg-type]
        else:
            slot["cand_fist"] = raw_fist
            slot["cand_fist_n"] = 1
        if int(slot["cand_fist_n"]) >= self._req:  # type: ignore[arg-type]
            slot["stable_fist"] = raw_fist

        if raw_count == slot["cand_count"]:
            slot["cand_count_n"] = int(slot["cand_count_n"]) + 1  # type: ignore[arg-type]
        else:
            slot["cand_count"] = raw_count
            slot["cand_count_n"] = 1
        if int(slot["cand_count_n"]) >= self._req:  # type: ignore[arg-type]
            slot["stable_count"] = raw_count

        return bool(slot["stable_fist"]), int(slot["stable_count"])  # type: ignore[arg-type]


def extract_head_pose_from_landmarks(face_lms) -> Optional[Dict[str, float]]:
    """Compute mirrored 3D head position (Xh, Yh, Zh) in meters and Pitch/Yaw from landmarks 1, 33, 263."""
    if len(face_lms) <= 263:
        return None
    nose = face_lms[1]
    eye_l = face_lms[33]
    eye_r = face_lms[263]

    eye_dist = math.hypot(eye_r.x - eye_l.x, eye_r.y - eye_l.y)
    if eye_dist < 0.015:
        return None

    # Standard webcam FOV ~62 deg, human inter-outer-eye ~0.095m
    z_m = max(0.28, min(1.30, 0.082 / eye_dist))
    # Mirrored X: moving right in physical space moves mirrored nose right (+X)
    x_m = ((0.5 - nose.x) * 0.56) * (z_m / 0.55)
    y_m = ((0.5 - nose.y) * 0.36) * (z_m / 0.55)

    eye_mid_x = (eye_l.x + eye_r.x) * 0.5
    eye_mid_y = (eye_l.y + eye_r.y) * 0.5
    half_eye = max(eye_dist * 0.5, 0.02)

    yaw = math.atan2(eye_mid_x - nose.x, half_eye)
    pitch = math.atan2((nose.y - eye_mid_y) - 0.04, half_eye)

    return {
        "x": max(-0.45, min(0.45, x_m)),
        "y": max(-0.32, min(0.32, y_m)),
        "z": z_m,
        "pitch": max(-0.7, min(0.7, pitch)),
        "yaw": max(-0.85, min(0.85, yaw)),
    }


def create_trackers():
    head_smoother = HeadPoseSmoother()
    pose_classifier = HandPoseClassifier(required_stable_frames=3)

    if hasattr(mp, "solutions") and hasattr(mp.solutions, "hands"):
        mp_hands = mp.solutions.hands
        hand_tracker = mp_hands.Hands(
            static_image_mode=False,
            max_num_hands=2,
            model_complexity=0,
            min_detection_confidence=0.55,
            min_tracking_confidence=0.55,
        )
        face_tracker = None
        if hasattr(mp.solutions, "face_mesh"):
            face_tracker = mp.solutions.face_mesh.FaceMesh(
                static_image_mode=False,
                max_num_faces=1,
                refine_landmarks=False,
                min_detection_confidence=0.55,
                min_tracking_confidence=0.55,
            )

        face_stride = 0
        last_head_pose: Optional[Dict[str, float]] = None

        def detect(rgb_frame, ts_ms: int) -> Tuple[List[Dict[str, object]], Optional[Dict[str, float]]]:
            nonlocal face_stride, last_head_pose
            rgb_frame.flags.writeable = False
            results = hand_tracker.process(rgb_frame)
            packets: List[Dict[str, object]] = []
            if results.multi_hand_landmarks:
                world_list = results.multi_hand_world_landmarks or []
                for idx, hand_lms in enumerate(results.multi_hand_landmarks):
                    handedness = "Right"
                    if results.multi_handedness and idx < len(results.multi_handedness):
                        handedness = results.multi_handedness[idx].classification[0].label
                    pts = [
                        {"x": round(lm.x, 5), "y": round(lm.y, 5), "z": round(lm.z, 5)}
                        for lm in hand_lms.landmark
                    ]
                    if idx < len(world_list):
                        world_pts = [
                            {"x": round(lm.x, 5), "y": round(lm.y, 5), "z": round(lm.z, 5)}
                            for lm in world_list[idx].landmark
                        ]
                    else:
                        world_pts = pts
                    palm_frame = compute_palm_frame(world_pts, handedness)
                    is_fist, finger_count = pose_classifier.update(f"{handedness}:{idx}", pts, world_pts, ts_ms)
                    packets.append(
                        {
                            "landmarks": pts,
                            "worldLandmarks": world_pts,
                            "handedness": handedness,
                            "palmFrame": palm_frame,
                            "isFist": is_fist,
                            "extendedFingerCount": finger_count,
                        }
                    )

            face_stride += 1
            if face_tracker is not None and (face_stride % 2 == 1 or last_head_pose is None):
                small_face = cv2.resize(rgb_frame, (320, 180), interpolation=cv2.INTER_LINEAR)
                small_face.flags.writeable = False
                f_res = face_tracker.process(small_face)
                if f_res.multi_face_landmarks:
                    raw_pose = extract_head_pose_from_landmarks(f_res.multi_face_landmarks[0].landmark)
                    if raw_pose is not None:
                        last_head_pose = head_smoother.smooth(raw_pose, ts_ms)

            return packets, last_head_pose

        def close_all() -> None:
            hand_tracker.close()
            if face_tracker is not None:
                face_tracker.close()

        return detect, close_all

    from mediapipe.tasks.python import BaseOptions
    from mediapipe.tasks.python import vision

    hand_model = ensure_model(HAND_TASK_MODEL_URL, "hand_landmarker.task")
    hand_landmarker = vision.HandLandmarker.create_from_options(
        vision.HandLandmarkerOptions(
            base_options=BaseOptions(model_asset_path=str(hand_model)),
            running_mode=vision.RunningMode.VIDEO,
            num_hands=2,
        )
    )

    face_landmarker = None
    try:
        face_model = ensure_model(FACE_TASK_MODEL_URL, "face_landmarker.task")
        face_landmarker = vision.FaceLandmarker.create_from_options(
            vision.FaceLandmarkerOptions(
                base_options=BaseOptions(model_asset_path=str(face_model)),
                running_mode=vision.RunningMode.VIDEO,
                num_faces=1,
            )
        )
    except Exception as ex:
        print(f"[Bridge] Warning: FaceLandmarker unavailable ({ex}); continuing with hands only.")

    def detect_tasks(rgb_frame, ts_ms: int) -> Tuple[List[Dict[str, object]], Optional[Dict[str, float]]]:
        mp_img = mp.Image(image_format=mp.ImageFormat.SRGB, data=rgb_frame)
        res = hand_landmarker.detect_for_video(mp_img, ts_ms)
        packets: List[Dict[str, object]] = []
        world_list = res.hand_world_landmarks or []
        for idx, hand_lms in enumerate(res.hand_landmarks):
            handedness = "Right"
            if res.handedness and idx < len(res.handedness) and res.handedness[idx]:
                handedness = res.handedness[idx][0].category_name
            pts = [{"x": round(lm.x, 5), "y": round(lm.y, 5), "z": round(lm.z, 5)} for lm in hand_lms]
            if idx < len(world_list):
                world_pts = [
                    {"x": round(lm.x, 5), "y": round(lm.y, 5), "z": round(lm.z, 5)}
                    for lm in world_list[idx]
                ]
            else:
                world_pts = pts
            palm_frame = compute_palm_frame(world_pts, handedness)
            is_fist, finger_count = pose_classifier.update(f"{handedness}:{idx}", pts, world_pts, ts_ms)
            packets.append(
                {
                    "landmarks": pts,
                    "worldLandmarks": world_pts,
                    "handedness": handedness,
                    "palmFrame": palm_frame,
                    "isFist": is_fist,
                    "extendedFingerCount": finger_count,
                }
            )

        head_pose = None
        if face_landmarker is not None:
            f_res = face_landmarker.detect_for_video(mp_img, ts_ms)
            if f_res.face_landmarks:
                raw_pose = extract_head_pose_from_landmarks(f_res.face_landmarks[0])
                if raw_pose is not None:
                    head_pose = head_smoother.smooth(raw_pose, ts_ms)

        return packets, head_pose

    def close_tasks() -> None:
        hand_landmarker.close()
        if face_landmarker is not None:
            face_landmarker.close()

    return detect_tasks, close_tasks


def draw_preview_landmarks(frame, hand_packets: List[Dict[str, object]]) -> None:
    h, w, _ = frame.shape
    for pkt in hand_packets:
        pts: List[Tuple[int, int]] = []
        for lm in pkt["landmarks"]:  # type: ignore[index]
            px = int(lm["x"] * w)  # type: ignore[index]
            py = int(lm["y"] * h)  # type: ignore[index]
            pts.append((px, py))
            cv2.circle(frame, (px, py), 4, (56, 189, 248), -1)
        if len(pts) > 8:
            cv2.circle(frame, pts[8], 7, (52, 211, 153), 2)


def main() -> int:
    args = parse_args()

    cap = cv2.VideoCapture(args.camera)
    cap.set(cv2.CAP_PROP_FRAME_WIDTH, 640)
    cap.set(cv2.CAP_PROP_FRAME_HEIGHT, 360)
    cap.set(cv2.CAP_PROP_BUFFERSIZE, 1)
    if not cap.isOpened():
        print(f"[Bridge] Error: Unable to open webcam index {args.camera}", file=sys.stderr)
        return 1

    server = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    server.bind((args.host, args.port))
    server.listen(4)

    stop_event = threading.Event()
    speech_engine = SpeechDictationEngine(stop_event, args.vosk_model, args.dictation)

    def handle_client_cmd(cmd_obj: Dict[str, object]) -> None:
        if cmd_obj.get("cmd") == "dictation":
            speech_engine.set_listening(bool(cmd_obj.get("active", False)))

    pool = ClientPool(on_command=handle_client_cmd)
    threading.Thread(target=accept_loop, args=(server, pool, stop_event), daemon=True).start()
    desktop_monitor = DesktopMonitor(stop_event)
    desktop_monitor.start()

    detect_fn, close_tracker = create_trackers()
    print(f"[Bridge] Streaming 2-hand 3D landmarks + 6-DoF headPose + live desktop + STT on tcp://{args.host}:{args.port}")
    print("[Bridge] Press Ctrl+C (or 'q' in preview window) to stop.")

    last_ts_ms = 0
    last_frame_ms = 0
    last_sent_desktop_seq = -1
    last_sent_final_seq = 0
    try:
        while not stop_event.is_set():
            ok, frame = cap.read()
            if not ok:
                time.sleep(0.01)
                continue

            rgb = cv2.cvtColor(frame, cv2.COLOR_BGR2RGB)
            now_ms = int(time.monotonic() * 1000)
            ts_ms = max(now_ms, last_ts_ms + 1)
            last_ts_ms = ts_ms

            hand_packets, head_pose = detect_fn(rgb, ts_ms)
            ws_count, ws_active, app_wins, active_app, desktop_b64, desktop_seq = desktop_monitor.snapshot()
            dict_partial, dict_final, dict_seq, dict_status = speech_engine.poll()
            primary: Optional[dict] = hand_packets[0] if hand_packets else None
            packet: Dict[str, object] = {
                "timestampMs": ts_ms,
                "landmarks": primary["landmarks"] if primary else [],
                "worldLandmarks": primary["worldLandmarks"] if primary else [],
                "handedness": primary["handedness"] if primary else "None",
                "palmFrame": primary["palmFrame"] if primary else None,
                "isFist": primary["isFist"] if primary else False,
                "extendedFingerCount": primary["extendedFingerCount"] if primary else 0,
                "hands": hand_packets,
                "headPose": head_pose,
                "workspaceCount": ws_count,
                "activeWorkspace": ws_active,
                "appWindows": app_wins,
                "activeAppId": active_app,
                "dictationPartial": dict_partial,
                "dictationStatus": dict_status,
                "dictationFinalSeq": dict_seq,
            }
            if dict_final and dict_seq != last_sent_final_seq:
                last_sent_final_seq = dict_seq
                packet["dictationFinal"] = dict_final

            if desktop_b64 is not None and desktop_seq != last_sent_desktop_seq:
                last_sent_desktop_seq = desktop_seq
                packet["desktopThumb"] = desktop_b64

            if (ts_ms - last_frame_ms) >= 65:
                last_frame_ms = ts_ms
                mirrored_small = cv2.resize(cv2.flip(frame, 1), (320, 180), interpolation=cv2.INTER_LINEAR)
                ok_jpg, jpg_buf = cv2.imencode(".jpg", mirrored_small, [int(cv2.IMWRITE_JPEG_QUALITY), 46])
                if ok_jpg:
                    packet["thumb"] = base64.b64encode(jpg_buf.tobytes()).decode("ascii")

            pool.broadcast((json.dumps(packet) + "\n").encode("utf-8"))

            if args.preview:
                draw_preview_landmarks(frame, hand_packets)
                cv2.imshow("AirHUD Bridge Preview", cv2.flip(frame, 1))
                if cv2.waitKey(1) & 0xFF == ord("q"):
                    break
    except KeyboardInterrupt:
        pass
    finally:
        stop_event.set()
        close_tracker()
        pool.close_all()
        server.close()
        cap.release()
        if args.preview:
            cv2.destroyAllWindows()
        print("[Bridge] Shutdown complete.")

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
