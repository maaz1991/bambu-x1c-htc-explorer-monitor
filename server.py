#!/usr/bin/env python3
"""
Bambu Lab X1C MQTT-to-HTTP Bridge + On-Demand RTSPS Camera Snapshot Server
for HTC Explorer A310e (Android 4.0.4) Multi-Tab Dashboard.
"""

from __future__ import annotations

import asyncio
import copy
import glob
import json
import logging
from logging.handlers import RotatingFileHandler
import os
import shutil
import ssl
import subprocess
import sys
import threading
import time
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Any, Dict, List, Optional

import paho.mqtt.client as mqtt
from fastapi import FastAPI, HTTPException, Request, Response
from fastapi.responses import FileResponse, JSONResponse, StreamingResponse
from pydantic import BaseModel

# ---------------------------------------------------------------------------
# Configuration
# ---------------------------------------------------------------------------
BASE_DIR = Path(__file__).resolve().parent


def _load_dotenv(dotenv_path: Path) -> None:
    """Load simple KEY=VALUE pairs from .env if present without overriding active env vars."""
    if not dotenv_path.is_file():
        return
    for raw in dotenv_path.read_text(encoding="utf-8", errors="ignore").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        k = k.strip()
        v = v.strip().strip('"').strip("'")
        if k and k not in os.environ:
            os.environ[k] = v


_load_dotenv(BASE_DIR / ".env")

X1C_IP = os.environ.get("X1C_IP", "192.168.1.100")
X1C_ACCESS_CODE = os.environ.get("X1C_ACCESS_CODE", "YOUR_ACCESS_CODE")
X1C_SERIAL = os.environ.get("X1C_SERIAL", "00M09XXXXXXXXXX")
X1C_MQTT_PORT = int(os.environ.get("X1C_MQTT_PORT", "8883"))
X1C_RTSPS_PORT = int(os.environ.get("X1C_RTSPS_PORT", "322"))
BRIDGE_PORT = int(os.environ.get("BRIDGE_PORT", "8080"))
BRIDGE_HOST = os.environ.get("BRIDGE_HOST", "0.0.0.0")
INDEX_FILE = BASE_DIR / "index.html"
LOG_FILE = BASE_DIR / "bridge.log"

REPORT_TOPIC = f"device/{X1C_SERIAL}/report"
REQUEST_TOPIC = f"device/{X1C_SERIAL}/request"

_log_handlers: List[logging.Handler] = [
    RotatingFileHandler(str(LOG_FILE), maxBytes=2_000_000, backupCount=2, encoding="utf-8")
]
if sys.stderr is not None:
    _log_handlers.append(logging.StreamHandler(sys.stderr))

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] %(message)s",
    handlers=_log_handlers,
)
logger = logging.getLogger("x1c-bridge")

# ---------------------------------------------------------------------------
# Bambu Lab Stage & Speed Mappings
# ---------------------------------------------------------------------------
STAGE_MAP: Dict[int, str] = {
    -1: "Idle",
    0: "Printing",
    1: "Auto Bed Leveling",
    2: "Preheating Bed",
    3: "Vibration Comp",
    4: "Changing Filament",
    5: "M400 Pause",
    6: "Paused (Runout)",
    7: "Heating Hotend",
    8: "Calibrating Extrusion",
    9: "Scanning Bed",
    10: "1st Layer Inspect",
    11: "ID Build Plate",
    12: "Calibrating Lidar",
    13: "Homing Toolhead",
    14: "Cleaning Nozzle",
    15: "Check Extruder Temp",
    16: "Paused by User",
    17: "Front Cover Off",
    18: "Calibrating Lidar",
    19: "Flow Calibration",
    20: "Nozzle Temp Error",
    21: "Bed Temp Error",
    22: "Unloading Filament",
    23: "Step Loss Pause",
    24: "Loading Filament",
    25: "Motor Noise Calib",
    26: "AMS Lost Pause",
    27: "Low Fan Speed",
    28: "Chamber Ctrl Error",
    29: "Cooling Chamber",
    30: "User Gcode Pause",
    31: "Motor Noise Test",
    32: "Nozzle Covered",
    33: "Cutter Error",
    34: "1st Layer Error",
    35: "Nozzle Clog",
    54: "Preparing Print",
    255: "Idle",
}

SPEED_MAP: Dict[int, str] = {
    1: "Silent",
    2: "Standard",
    3: "Sport",
    4: "Ludicrous",
}

SPEED_PCT_MAP: Dict[int, int] = {
    1: 50,
    2: 100,
    3: 124,
    4: 166,
}


# ---------------------------------------------------------------------------
# Helpers
# ---------------------------------------------------------------------------
def _safe_int(val: Any, default: int = 0) -> int:
    try:
        if val is None or val == "":
            return default
        return int(float(val))
    except (ValueError, TypeError):
        return default


def _safe_float(val: Any, default: float = 0.0) -> float:
    try:
        if val is None or val == "":
            return default
        return float(val)
    except (ValueError, TypeError):
        return default


def _fan_level_to_pct(val: Any) -> int:
    """Bambu reports fan speed strings on a 0..15 scale -> 0..100%."""
    raw = _safe_int(val, 0)
    if raw <= 0:
        return 0
    if raw <= 15:
        return int(round((raw / 15.0) * 100.0))
    return min(100, raw)


def _find_ffmpeg() -> Optional[str]:
    env_path = os.environ.get("FFMPEG_PATH")
    if env_path and os.path.isfile(env_path):
        return env_path
    found = shutil.which("ffmpeg")
    if found:
        return found
    local_app = os.environ.get("LOCALAPPDATA", "")
    patterns = [
        os.path.join(local_app, "Microsoft", "WinGet", "Packages", "Gyan.FFmpeg*", "**", "ffmpeg.exe"),
        os.path.join(local_app, "Microsoft", "WinGet", "Links", "ffmpeg.exe"),
        r"C:\ffmpeg\bin\ffmpeg.exe",
    ]
    for pat in patterns:
        matches = glob.glob(pat, recursive=True)
        if matches:
            return matches[0]
    return None


def _deep_merge(target: Dict[str, Any], patch: Dict[str, Any]) -> None:
    """Deep-merge Bambu partial MQTT report deltas into in-memory state."""
    for key, val in patch.items():
        if key == "lights_report" and isinstance(val, list):
            existing = target.get("lights_report")
            if not isinstance(existing, list):
                target["lights_report"] = copy.deepcopy(val)
            else:
                by_node = {
                    item.get("node"): item
                    for item in existing
                    if isinstance(item, dict) and "node" in item
                }
                for item in val:
                    if isinstance(item, dict) and "node" in item:
                        by_node[item["node"]] = copy.deepcopy(item)
                target["lights_report"] = list(by_node.values())
        elif key == "ams" and isinstance(val, dict):
            existing_ams = target.get("ams")
            if not isinstance(existing_ams, dict):
                target["ams"] = copy.deepcopy(val)
            else:
                for ams_k, ams_v in val.items():
                    if ams_k == "ams" and isinstance(ams_v, list):
                        existing_units = existing_ams.get("ams")
                        if not isinstance(existing_units, list):
                            existing_ams["ams"] = copy.deepcopy(ams_v)
                        else:
                            units_by_id = {
                                str(u.get("id")): u
                                for u in existing_units
                                if isinstance(u, dict) and "id" in u
                            }
                            for u in ams_v:
                                if not isinstance(u, dict) or "id" not in u:
                                    continue
                                uid = str(u["id"])
                                if uid not in units_by_id:
                                    units_by_id[uid] = copy.deepcopy(u)
                                else:
                                    for uk, uv in u.items():
                                        if uk == "tray" and isinstance(uv, list):
                                            old_trays = units_by_id[uid].get("tray")
                                            if not isinstance(old_trays, list):
                                                units_by_id[uid]["tray"] = copy.deepcopy(uv)
                                            else:
                                                trays_by_id = {
                                                    str(t.get("id")): t
                                                    for t in old_trays
                                                    if isinstance(t, dict) and "id" in t
                                                }
                                                for t in uv:
                                                    if isinstance(t, dict) and "id" in t:
                                                        tid = str(t["id"])
                                                        if tid in trays_by_id:
                                                            trays_by_id[tid].update(copy.deepcopy(t))
                                                        else:
                                                            trays_by_id[tid] = copy.deepcopy(t)
                                                units_by_id[uid]["tray"] = sorted(
                                                    trays_by_id.values(),
                                                    key=lambda x: _safe_int(x.get("id"), 99),
                                                )
                                        else:
                                            units_by_id[uid][uk] = copy.deepcopy(uv)
                            existing_ams["ams"] = sorted(
                                units_by_id.values(),
                                key=lambda x: _safe_int(x.get("id"), 999),
                            )
                    else:
                        existing_ams[ams_k] = copy.deepcopy(ams_v)
        elif isinstance(val, dict) and isinstance(target.get(key), dict):
            _deep_merge(target[key], val)
        else:
            target[key] = copy.deepcopy(val)


def _extract_chamber_temp(p: Dict[str, Any]) -> Optional[float]:
    if "chamber_temper" in p and p["chamber_temper"] is not None:
        return round(_safe_float(p["chamber_temper"]), 1)

    candidates = [
        p.get("device", {}).get("ctc", {}).get("info", {}).get("temp")
        if isinstance(p.get("device"), dict)
        else None,
        p.get("info", {}).get("temp") if isinstance(p.get("info"), dict) else None,
    ]
    for raw in candidates:
        if raw is None:
            continue
        if isinstance(raw, (int, float)):
            iv = int(raw)
            if iv > 1000:
                actual = iv & 0xFFFF
                if actual >= 0x8000:
                    actual -= 0x10000
                return float(actual)
            return round(float(raw), 1)
    return None


def _normalize_hex_color(raw_color: Any) -> str:
    s = str(raw_color or "").strip().lstrip("#")
    if len(s) >= 6:
        hex6 = s[:6].upper()
        try:
            int(hex6, 16)
            return f"#{hex6}"
        except ValueError:
            pass
    return "#333333"


def _parse_ams(p: Dict[str, Any]) -> Dict[str, Any]:
    ams_root = p.get("ams") if isinstance(p.get("ams"), dict) else {}
    units = ams_root.get("ams") if isinstance(ams_root.get("ams"), list) else []
    tray_now_int = _safe_int(ams_root.get("tray_now"), 255)

    snow_val = 65535
    device = p.get("device")
    if isinstance(device, dict):
        ext = device.get("extruder")
        if isinstance(ext, dict) and isinstance(ext.get("info"), list) and ext["info"]:
            first_ext = ext["info"][0]
            if isinstance(first_ext, dict):
                snow_val = _safe_int(first_ext.get("snow"), 65535)

    trays_out: List[Dict[str, Any]] = []
    unit_summaries: List[Dict[str, Any]] = []

    ht_count = sum(
        1 for u in units if isinstance(u, dict) and _safe_int(u.get("id"), 0) >= 128
    )

    for u in sorted(
        [x for x in units if isinstance(x, dict)],
        key=lambda x: _safe_int(x.get("id"), 999),
    ):
        uid = _safe_int(u.get("id"), 0)
        is_ht = uid >= 128
        unit_summaries.append(
            {
                "id": uid,
                "is_ht": is_ht,
                "temp": _safe_float(u.get("temp"), 0.0),
                "humidity": _safe_int(u.get("humidity_raw", u.get("humidity")), 0),
                "dry_time": _safe_int(u.get("dry_time"), 0),
            }
        )

        trays = u.get("tray") if isinstance(u.get("tray"), list) else []
        for t in sorted(
            [x for x in trays if isinstance(x, dict)],
            key=lambda x: _safe_int(x.get("id"), 99),
        ):
            tid = _safe_int(t.get("id"), 0)
            if is_ht:
                ht_idx = uid - 128 + 1
                label = "HT" if ht_count <= 1 else f"HT{ht_idx}"
                global_id = uid
                is_active = (
                    tray_now_int == uid
                    or tray_now_int == (16 + (uid - 128))
                    or (snow_val != 65535 and snow_val == ((uid << 8) | tid))
                )
            else:
                unit_letter = chr(ord("A") + (uid % 26))
                label = f"{unit_letter}{tid + 1}"
                global_id = uid * 4 + tid
                is_active = (
                    tray_now_int == global_id
                    or (snow_val != 65535 and snow_val == ((uid << 8) | tid))
                )

            tray_type = str(t.get("tray_type") or "").strip()
            cols = t.get("cols")
            raw_col = t.get("tray_color") or (cols[0] if isinstance(cols, list) and cols else "")
            color = _normalize_hex_color(raw_col) if tray_type else "#222222"
            remain = _safe_int(t.get("remain"), -1)

            trays_out.append(
                {
                    "unit_id": uid,
                    "is_ht": is_ht,
                    "slot_index": tid,
                    "global_id": global_id,
                    "label": label,
                    "type": tray_type if tray_type else "Empty",
                    "sub_brand": str(t.get("tray_sub_brands") or "").strip(),
                    "color": color,
                    "remain": remain,
                    "loaded": bool(tray_type),
                    "active": is_active,
                }
            )

    return {
        "tray_now": tray_now_int,
        "trays": trays_out,
        "units": unit_summaries,
    }


def _parse_chamber_light(p: Dict[str, Any]) -> str:
    lights = p.get("lights_report")
    if isinstance(lights, list):
        for entry in lights:
            if isinstance(entry, dict) and entry.get("node") == "chamber_light":
                mode = str(entry.get("mode") or "off").lower()
                return "on" if mode == "on" else "off"
    return "off"


# ---------------------------------------------------------------------------
# On-Demand X1C RTSPS Camera Manager (15 FPS low-latency, 0% idle CPU)
# ---------------------------------------------------------------------------
class CameraManager:
    IDLE_TIMEOUT_SEC = 18.0
    TARGET_FPS = 15

    def __init__(self) -> None:
        self._ffmpeg_path = _find_ffmpeg()
        self._lock = threading.Lock()
        self._frame_ready = threading.Event()
        self._latest_frame: Optional[bytes] = None
        self._frame_ts: float = 0.0
        self._frame_seq: int = 0
        self._fps_window_ts: float = 0.0
        self._fps_window_frames: int = 0
        self._measured_fps: float = 0.0
        self._last_request_ts: float = 0.0
        self._active_stream_id: Optional[str] = None
        self._proc: Optional[subprocess.Popen] = None
        self._worker: Optional[threading.Thread] = None
        self._stop_all = threading.Event()
        logger.info("CameraManager initialized (ffmpeg=%s)", self._ffmpeg_path)

    @property
    def available(self) -> bool:
        return bool(self._ffmpeg_path)

    @property
    def measured_fps(self) -> float:
        with self._lock:
            if time.time() - self._frame_ts > 3.0:
                return 0.0
            return round(self._measured_fps, 1)

    def stop(self) -> None:
        self._stop_all.set()
        with self._lock:
            self._active_stream_id = None
        self._kill_proc()

    def register_stream(self, sid: str) -> None:
        with self._lock:
            self._active_stream_id = sid
            self._last_request_ts = time.time()
        self._ensure_worker()

    def stop_stream(self, sid: Optional[str] = None) -> None:
        with self._lock:
            if sid is None or self._active_stream_id == sid:
                self._active_stream_id = None

    def is_stream_active(self, sid: str) -> bool:
        with self._lock:
            return (not self._stop_all.is_set()) and (self._active_stream_id == sid)

    def touch(self) -> None:
        with self._lock:
            self._last_request_ts = time.time()

    def _kill_proc(self) -> None:
        with self._lock:
            proc = self._proc
            self._proc = None
        if proc is not None:
            try:
                proc.terminate()
                proc.wait(timeout=2)
            except Exception:
                try:
                    proc.kill()
                except Exception:
                    pass

    def _ensure_worker(self) -> None:
        with self._lock:
            if self._worker is not None and self._worker.is_alive():
                return
            self._worker = threading.Thread(
                target=self._run_loop, daemon=True, name="x1c-camera-worker"
            )
            self._worker.start()

    def _run_loop(self) -> None:
        if not self._ffmpeg_path:
            return
        rtsp_url = f"rtsps://bblp:{X1C_ACCESS_CODE}@{X1C_IP}:{X1C_RTSPS_PORT}/streaming/live/1"
        cmd = [
            self._ffmpeg_path,
            "-hide_banner",
            "-loglevel",
            "error",
            "-fflags",
            "nobuffer",
            "-flags",
            "low_delay",
            "-analyzeduration",
            "500000",
            "-probesize",
            "500000",
            "-rtsp_transport",
            "tcp",
            "-i",
            rtsp_url,
            "-vf",
            "scale=310:176:flags=fast_bilinear",
            "-r",
            str(self.TARGET_FPS),
            "-f",
            "image2pipe",
            "-vcodec",
            "mjpeg",
            "-q:v",
            "7",
            "-",
        ]
        creation_flags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
        logger.info("Starting low-latency X1C RTSPS stream (310x176 @ %dfps)", self.TARGET_FPS)

        while not self._stop_all.is_set():
            with self._lock:
                idle = time.time() - self._last_request_ts
            if idle > self.IDLE_TIMEOUT_SEC:
                logger.info("Stopping idle X1C camera stream (%.1fs idle)", idle)
                break

            proc: Optional[subprocess.Popen] = None
            try:
                proc = subprocess.Popen(
                    cmd,
                    stdout=subprocess.PIPE,
                    stderr=subprocess.DEVNULL,
                    bufsize=0,
                    creationflags=creation_flags,
                )
                with self._lock:
                    self._proc = proc
                    self._fps_window_ts = time.time()
                    self._fps_window_frames = 0

                def _idle_watchdog(p: subprocess.Popen) -> None:
                    while p.poll() is None and not self._stop_all.is_set():
                        time.sleep(2.0)
                        with self._lock:
                            elapsed = time.time() - self._last_request_ts
                        if elapsed > self.IDLE_TIMEOUT_SEC:
                            try:
                                p.terminate()
                            except Exception:
                                pass
                            return

                threading.Thread(
                    target=_idle_watchdog, args=(proc,), daemon=True
                ).start()

                buf = bytearray()
                stdout = proc.stdout
                assert stdout is not None
                while not self._stop_all.is_set():
                    chunk = stdout.read(8192)
                    if not chunk:
                        break
                    buf.extend(chunk)
                    while True:
                        soi = buf.find(b"\xff\xd8")
                        if soi == -1:
                            if len(buf) > 131072:
                                buf.clear()
                            break
                        if soi > 0:
                            del buf[:soi]
                        eoi = buf.find(b"\xff\xd9", 2)
                        if eoi == -1:
                            if len(buf) > 262144:
                                buf.clear()
                            break
                        frame = bytes(buf[: eoi + 2])
                        del buf[: eoi + 2]
                        now = time.time()
                        with self._lock:
                            self._latest_frame = frame
                            self._frame_ts = now
                            self._frame_seq += 1
                            self._fps_window_frames += 1
                            dt = now - self._fps_window_ts
                            if dt >= 2.0:
                                self._measured_fps = self._fps_window_frames / dt
                                self._fps_window_ts = now
                                self._fps_window_frames = 0
                        self._frame_ready.set()
            except Exception as exc:
                logger.warning("Camera worker error: %s", exc)
            finally:
                if proc is not None:
                    try:
                        proc.terminate()
                        proc.wait(timeout=1)
                    except Exception:
                        try:
                            proc.kill()
                        except Exception:
                            pass
                with self._lock:
                    if self._proc is proc:
                        self._proc = None

            with self._lock:
                still_wanted = (time.time() - self._last_request_ts) <= self.IDLE_TIMEOUT_SEC
            if not still_wanted or self._stop_all.is_set():
                break
            time.sleep(1.0)

        logger.info("X1C camera worker exited cleanly")

    def get_latest_if_newer(self, last_seq: int) -> Optional[tuple[bytes, int]]:
        with self._lock:
            if self._latest_frame is not None and self._frame_seq > last_seq:
                return self._latest_frame, self._frame_seq
            return None

    def get_frame(self, wait_timeout: float = 6.5) -> tuple[bytes, float, int]:
        if not self._ffmpeg_path:
            raise HTTPException(status_code=503, detail="ffmpeg not installed on bridge host")

        now = time.time()
        with self._lock:
            self._last_request_ts = now
            fresh_enough = (
                self._latest_frame is not None and (now - self._frame_ts) < 5.0
            )
            if not fresh_enough:
                self._frame_ready.clear()

        self._ensure_worker()

        if not fresh_enough:
            self._frame_ready.wait(timeout=wait_timeout)

        with self._lock:
            if self._latest_frame is None:
                raise HTTPException(status_code=503, detail="Camera stream warming up")
            return self._latest_frame, max(0.0, time.time() - self._frame_ts), self._frame_seq


# ---------------------------------------------------------------------------
# MQTT Bridge Manager
# ---------------------------------------------------------------------------
class BambuBridge:
    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._state: Dict[str, Any] = {}
        self._connected: bool = False
        self._last_update_ts: Optional[float] = None
        self._last_error: Optional[str] = None
        self._seq_id: int = 100
        self._stop_event = threading.Event()
        self._client: Optional[mqtt.Client] = None
        self._pushall_thread: Optional[threading.Thread] = None

    def _next_seq(self) -> str:
        with self._lock:
            self._seq_id += 1
            return str(self._seq_id)

    def start(self) -> None:
        client = mqtt.Client(
            callback_api_version=mqtt.CallbackAPIVersion.VERSION2,
            client_id=f"x1c-htc-{X1C_SERIAL[-6:]}",
        )
        client.username_pw_set("bblp", X1C_ACCESS_CODE)
        client.tls_set(cert_reqs=ssl.CERT_NONE)
        client.tls_insecure_set(True)
        client.reconnect_delay_set(min_delay=1, max_delay=20)

        client.on_connect = self._on_connect
        client.on_disconnect = self._on_disconnect
        client.on_message = self._on_message

        self._client = client
        try:
            client.connect_async(X1C_IP, X1C_MQTT_PORT, keepalive=60)
            client.loop_start()
            logger.info("MQTT bridge connecting to %s:%d (serial %s)", X1C_IP, X1C_MQTT_PORT, X1C_SERIAL)
        except Exception as exc:
            with self._lock:
                self._last_error = str(exc)
            logger.exception("Failed to initiate MQTT connection")

        self._pushall_thread = threading.Thread(
            target=self._periodic_pushall, daemon=True, name="pushall-loop"
        )
        self._pushall_thread.start()

    def stop(self) -> None:
        self._stop_event.set()
        if self._client is not None:
            try:
                self._client.loop_stop()
                self._client.disconnect()
            except Exception:
                pass

    def _request_pushall(self) -> None:
        if self._client is None:
            return
        payload = {
            "pushing": {
                "sequence_id": self._next_seq(),
                "command": "pushall",
                "version": 1,
                "push_target": 1,
            }
        }
        try:
            self._client.publish(REQUEST_TOPIC, json.dumps(payload), qos=0)
        except Exception as exc:
            logger.warning("pushall publish failed: %s", exc)

    def _periodic_pushall(self) -> None:
        while not self._stop_event.wait(300):
            if self._connected:
                self._request_pushall()

    def _on_connect(
        self,
        client: mqtt.Client,
        userdata: Any,
        flags: Any,
        reason_code: Any,
        properties: Any = None,
    ) -> None:
        ok = getattr(reason_code, "is_failure", False) is False
        with self._lock:
            self._connected = ok
            self._last_error = None if ok else str(reason_code)
        if ok:
            logger.info("Connected to Bambu X1C MQTT broker (%s)", reason_code)
            client.subscribe(REPORT_TOPIC)
            self._request_pushall()
        else:
            logger.error("MQTT connect failed: %s", reason_code)

    def _on_disconnect(
        self,
        client: mqtt.Client,
        userdata: Any,
        disconnect_flags: Any,
        reason_code: Any,
        properties: Any = None,
    ) -> None:
        with self._lock:
            self._connected = False
            if getattr(reason_code, "is_failure", False):
                self._last_error = f"Disconnected: {reason_code}"
        logger.warning("Disconnected from X1C MQTT (%s); auto-reconnecting", reason_code)

    def _on_message(
        self,
        client: mqtt.Client,
        userdata: Any,
        msg: mqtt.MQTTMessage,
    ) -> None:
        try:
            data = json.loads(msg.payload.decode("utf-8", errors="replace"))
        except Exception:
            return
        print_section = data.get("print")
        if not isinstance(print_section, dict):
            return
        with self._lock:
            _deep_merge(self._state, print_section)
            self._last_update_ts = time.time()
            self._connected = True
            self._last_error = None

    def get_status(self) -> Dict[str, Any]:
        with self._lock:
            p = copy.deepcopy(self._state)
            connected = self._connected
            last_ts = self._last_update_ts
            last_err = self._last_error

        now = time.time()
        stale_sec = round(now - last_ts, 1) if last_ts is not None else None

        gcode_state = str(p.get("gcode_state") or "UNKNOWN").upper()
        stg_cur = _safe_int(p.get("stg_cur"), -1)
        if stg_cur == -1 or stg_cur == 255:
            if gcode_state == "FINISH":
                stg_name = "Print Complete"
            elif gcode_state == "FAILED":
                stg_name = "Print Failed"
            elif gcode_state == "PAUSE":
                stg_name = "Paused"
            elif gcode_state == "RUNNING":
                stg_name = "Printing"
            else:
                stg_name = "Idle"
        else:
            stg_name = STAGE_MAP.get(stg_cur, f"Stage {stg_cur}")

        spd_lvl = _safe_int(p.get("spd_lvl"), 2)
        if spd_lvl not in SPEED_MAP:
            spd_lvl = 2

        print_error = _safe_int(p.get("print_error"), 0)
        hms_list = p.get("hms") if isinstance(p.get("hms"), list) else []

        subtask = str(p.get("subtask_name") or "").strip()
        if not subtask:
            gf = str(p.get("gcode_file") or "")
            subtask = os.path.basename(gf) if gf else ""

        chamber_temp = _extract_chamber_temp(p)
        ams_info = _parse_ams(p)
        chamber_light = _parse_chamber_light(p)

        return {
            "connected": connected,
            "has_telemetry": last_ts is not None,
            "last_update_ts": last_ts,
            "stale_seconds": stale_sec,
            "mqtt_error": last_err,
            "printer_ip": X1C_IP,
            "printer_serial": X1C_SERIAL,
            "camera_available": camera.available,
            "camera_fps": camera.measured_fps,
            "gcode_state": gcode_state,
            "subtask_name": subtask,
            "mc_percent": _safe_int(p.get("mc_percent"), 0),
            "mc_remaining_time": _safe_int(p.get("mc_remaining_time"), 0),
            "layer_num": _safe_int(p.get("layer_num"), 0),
            "total_layer_num": _safe_int(p.get("total_layer_num"), 0),
            "stg_cur": stg_cur,
            "stg_name": stg_name,
            "nozzle_temper": round(_safe_float(p.get("nozzle_temper"), 0.0), 1),
            "nozzle_target_temper": round(_safe_float(p.get("nozzle_target_temper"), 0.0), 1),
            "bed_temper": round(_safe_float(p.get("bed_temper"), 0.0), 1),
            "bed_target_temper": round(_safe_float(p.get("bed_target_temper"), 0.0), 1),
            "chamber_temper": chamber_temp,
            "chamber_light": chamber_light,
            "lights_report": p.get("lights_report", []),
            "part_fan_pct": _fan_level_to_pct(p.get("cooling_fan_speed")),
            "aux_fan_pct": _fan_level_to_pct(p.get("big_fan1_speed")),
            "chamber_fan_pct": _fan_level_to_pct(p.get("big_fan2_speed")),
            "spd_lvl": spd_lvl,
            "spd_name": SPEED_MAP.get(spd_lvl, "Standard"),
            "spd_mag": _safe_int(p.get("spd_mag"), SPEED_PCT_MAP.get(spd_lvl, 100)),
            "ams": ams_info,
            "print_error": print_error,
            "print_error_hex": f"0x{print_error:08X}" if print_error else "0x00000000",
            "hms_count": len(hms_list),
            "wifi_signal": str(p.get("wifi_signal") or ""),
        }

    def send_command(self, command: str, value: Optional[int] = None) -> Dict[str, Any]:
        if not self._connected or self._client is None:
            raise HTTPException(status_code=503, detail="MQTT not connected to X1C")

        cmd = command.strip().lower()
        seq = self._next_seq()
        payload: Dict[str, Any]

        if cmd == "pause":
            payload = {"print": {"sequence_id": seq, "command": "pause", "param": ""}}
        elif cmd == "resume":
            payload = {"print": {"sequence_id": seq, "command": "resume", "param": ""}}
        elif cmd == "stop":
            payload = {"print": {"sequence_id": seq, "command": "stop", "param": ""}}
        elif cmd == "light_on":
            payload = {
                "system": {
                    "sequence_id": seq,
                    "command": "ledctrl",
                    "led_node": "chamber_light",
                    "led_mode": "on",
                    "led_on_time": 500,
                    "led_off_time": 500,
                    "loop_times": 0,
                    "interval_time": 0,
                }
            }
        elif cmd == "light_off":
            payload = {
                "system": {
                    "sequence_id": seq,
                    "command": "ledctrl",
                    "led_node": "chamber_light",
                    "led_mode": "off",
                    "led_on_time": 500,
                    "led_off_time": 500,
                    "loop_times": 0,
                    "interval_time": 0,
                }
            }
        elif cmd == "speed":
            if value not in (1, 2, 3, 4):
                raise HTTPException(
                    status_code=400, detail="speed value must be an integer 1..4"
                )
            payload = {
                "print": {
                    "sequence_id": seq,
                    "command": "print_speed",
                    "param": str(value),
                }
            }
        elif cmd in ("fan_part", "fan_aux", "fan_chamber"):
            if value is None or value < 0 or value > 100:
                raise HTTPException(
                    status_code=400, detail="fan value must be an integer 0..100"
                )
            p_map = {"fan_part": 1, "fan_aux": 2, "fan_chamber": 3}
            pwm = int(round((value / 100.0) * 255.0))
            payload = {
                "print": {
                    "sequence_id": seq,
                    "command": "gcode_line",
                    "param": f"M106 P{p_map[cmd]} S{pwm}\n",
                }
            }
        elif cmd == "home":
            with self._lock:
                gstate = str(self._state.get("gcode_state") or "").upper()
            if gstate in ("RUNNING", "PREPARE"):
                raise HTTPException(status_code=409, detail="Homing blocked while printing")
            payload = {
                "print": {
                    "sequence_id": seq,
                    "command": "gcode_line",
                    "param": "G28\n",
                }
            }
        elif cmd in ("jog_x", "jog_y", "jog_z"):
            with self._lock:
                gstate = str(self._state.get("gcode_state") or "").upper()
            if gstate in ("RUNNING", "PREPARE"):
                raise HTTPException(status_code=409, detail="Jogging blocked while printing")
            if value is None or value < -100 or value > 100 or value == 0:
                raise HTTPException(
                    status_code=400, detail="jog distance must be non-zero integer -100..100 mm"
                )
            axis = cmd[-1].upper()
            feed = 600 if axis == "Z" else 3000
            payload = {
                "print": {
                    "sequence_id": seq,
                    "command": "gcode_line",
                    "param": f"G91\nG1 {axis}{value} F{feed}\nG90\n",
                }
            }
        elif cmd == "bed_temp":
            if value is None or value < 0 or value > 110:
                raise HTTPException(
                    status_code=400, detail="bed_temp must be an integer 0..110 C"
                )
            payload = {
                "print": {
                    "sequence_id": seq,
                    "command": "gcode_line",
                    "param": f"M140 S{value}\n",
                }
            }
        elif cmd == "nozzle_temp":
            if value is None or value < 0 or value > 300:
                raise HTTPException(
                    status_code=400, detail="nozzle_temp must be an integer 0..300 C"
                )
            payload = {
                "print": {
                    "sequence_id": seq,
                    "command": "gcode_line",
                    "param": f"M104 S{value}\n",
                }
            }
        else:
            raise HTTPException(
                status_code=400,
                detail=(
                    f"Unsupported command '{command}'. "
                    "Allowed: pause, resume, stop, light_on, light_off, speed, "
                    "fan_part, fan_aux, fan_chamber, home, jog_x, jog_y, jog_z, bed_temp, nozzle_temp"
                ),
            )

        info = self._client.publish(REQUEST_TOPIC, json.dumps(payload), qos=0)
        if info.rc != mqtt.MQTT_ERR_SUCCESS:
            raise HTTPException(status_code=502, detail=f"MQTT publish failed (rc={info.rc})")

        logger.info("Sent command '%s' (value=%s) -> %s", cmd, value, REQUEST_TOPIC)
        return {"ok": True, "command": cmd, "value": value, "payload": payload}


camera = CameraManager()
bridge = BambuBridge()


# ---------------------------------------------------------------------------
# FastAPI App
# ---------------------------------------------------------------------------
@asynccontextmanager
async def lifespan(app: FastAPI):
    bridge.start()
    try:
        yield
    finally:
        camera.stop()
        bridge.stop()


app = FastAPI(title="Bambu X1C HTC Bridge", lifespan=lifespan)


class CommandRequest(BaseModel):
    command: str
    value: Optional[int] = None


@app.get("/")
def serve_index():
    if not INDEX_FILE.exists():
        raise HTTPException(status_code=404, detail="index.html not found")
    return FileResponse(
        path=str(INDEX_FILE),
        media_type="text/html; charset=utf-8",
        headers={
            "Cache-Control": "no-store, no-cache, must-revalidate, max-age=0",
            "Pragma": "no-cache",
        },
    )


@app.get("/favicon.ico")
def favicon():
    return Response(status_code=204)


@app.get("/api/status")
def api_status():
    return JSONResponse(
        content=bridge.get_status(),
        headers={
            "Cache-Control": "no-store, no-cache, must-revalidate, max-age=0",
            "Pragma": "no-cache",
        },
    )


@app.get("/api/camera.jpg")
def api_camera_jpg():
    frame, age, seq = camera.get_frame()
    return Response(
        content=frame,
        media_type="image/jpeg",
        headers={
            "Cache-Control": "no-store, no-cache, must-revalidate, max-age=0",
            "Pragma": "no-cache",
            "X-Camera-Age": f"{age:.1f}",
            "X-Frame-Seq": str(seq),
        },
    )


@app.get("/api/camera.mjpeg")
async def api_camera_mjpeg(request: Request, sid: str = "default"):
    if not camera.available:
        raise HTTPException(status_code=503, detail="ffmpeg not installed on bridge host")

    camera.register_stream(sid)
    logger.info("MJPEG client connected (sid=%s)", sid)

    async def frame_stream():
        last_seq = 0
        sent = 0
        try:
            while camera.is_stream_active(sid):
                if await request.is_disconnected():
                    break
                item = camera.get_latest_if_newer(last_seq)
                if item is None:
                    camera.touch()
                    await asyncio.sleep(0.025)
                    continue
                frame, last_seq = item
                camera.touch()
                sent += 1
                header = (
                    b"--frame\r\n"
                    b"Content-Type: image/jpeg\r\n"
                    + f"Content-Length: {len(frame)}\r\n\r\n".encode("ascii")
                )
                yield header + frame + b"\r\n"
        except asyncio.CancelledError:
            pass
        finally:
            logger.info("MJPEG client disconnected (sid=%s, frames=%d)", sid, sent)

    return StreamingResponse(
        frame_stream(),
        media_type="multipart/x-mixed-replace; boundary=frame",
        headers={
            "Cache-Control": "no-store, no-cache, must-revalidate, max-age=0",
            "Pragma": "no-cache",
            "Connection": "close",
        },
    )


@app.get("/api/camera/stop")
def api_camera_stop(sid: Optional[str] = None):
    camera.stop_stream(sid)
    return JSONResponse(
        content={"ok": True},
        headers={"Cache-Control": "no-store"},
    )


@app.post("/api/command")
def api_command(req: CommandRequest):
    result = bridge.send_command(req.command, req.value)
    return JSONResponse(
        content=result,
        headers={
            "Cache-Control": "no-store, no-cache, must-revalidate, max-age=0",
        },
    )


if __name__ == "__main__":
    import uvicorn

    if sys.stdout is None:
        sys.stdout = open(str(LOG_FILE), "a", encoding="utf-8")
    if sys.stderr is None:
        sys.stderr = open(str(LOG_FILE), "a", encoding="utf-8")

    # Keep bridge.log clean: skip high-frequency poll/snapshot access logs
    class _QuietPollFilter(logging.Filter):
        def filter(self, record: logging.LogRecord) -> bool:
            msg = record.getMessage()
            return ("/api/status" not in msg) and ("/api/camera.jpg" not in msg)

    logging.getLogger("uvicorn.access").addFilter(_QuietPollFilter())

    uvicorn.run(
        app,
        host=BRIDGE_HOST,
        port=BRIDGE_PORT,
        log_config=None,
        access_log=True,
    )
