# Bambu Lab X1C Desk Status Monitor & Remote Controller (HTC Explorer A310e)

[![GitHub Release](https://img.shields.io/badge/Release-v1.0.0_(APK_%2B_Bridge_%2B_CAD_ZIP)-00AE42?style=for-the-badge&logo=github)](https://github.com/maaz1991/bambu-x1c-htc-explorer-monitor/releases/latest)
[![MakerWorld 3D Model](https://img.shields.io/badge/MakerWorld-3D_Printable_Stand_%26_Enclosure-00E676?style=for-the-badge&logo=bambulab)](https://makerworld.com/en/models/3815849-bambu-x1c-monitor-stand-case-htc-explorer-a310e)
[![Android 4.0.4+](https://img.shields.io/badge/Android-4.0.4%2B_(API_15_%2F_CM9)-3DDC84?style=for-the-badge&logo=android)](docs/HTC_EXPLORER_PREP_GUIDE.md)

Turn a vintage **2011 HTC Explorer / Pico (`A310e`)** running **CyanogenMod 9 (Android 4.0.4)** into a dedicated, permanently powered **Bambu Lab X1C touchscreen status monitor, manual toolhead controller, and 15 FPS live camera viewer**—housed inside a custom **FreeCAD 1.1 two-piece snap-fit 3D-printed desk stand**.

![Real 3D-Printed Black PLA Stand Enclosure on Desk Running Native X1C App](docs/images/hero_desk_setup.jpg)

---

## End-to-End Project Downloads

| Component | Link | What's Inside |
|---|---|---|
| **Complete Ready-to-Run Release Bundle (`.zip`) & Signed APK** | **[GitHub Release `v1.0.0`](https://github.com/maaz1991/bambu-x1c-htc-explorer-monitor/releases/latest)** | Prebuilt signed `x1c-htc-monitor-v1.0.0.apk`, Python MQTT/RTSPS camera bridge (`server.py` + ES5 web UI), ADB kiosk scripts, print-ready `.3mf`/`.stl`/`.step` CAD files, and full setup docs |
| **3D-Printable Snap-Fit Stand & Enclosure** | **[MakerWorld Model `#3815849`](https://makerworld.com/en/models/3815849-bambu-x1c-monitor-stand-case-htc-explorer-a310e)** | `Part1_Rear_Stand_Housing`, `Part2_Front_Bezel_Cover`, combined Bambu X1C `.3mf`/`.step` build plate, and native parametric **FreeCAD 1.1 (`.FCStd`)** source |
| **HTC Explorer (`A310e`) Modding & Prep Guide** | **[`docs/HTC_EXPLORER_PREP_GUIDE.md`](docs/HTC_EXPLORER_PREP_GUIDE.md)** | Step-by-step Bootloader unlock (`HBOOT`), Custom Recovery, CyanogenMod 9 (Android 4.0.4) flashing, root/ADB kiosk tuning, and X1C LAN setup |

---

## What It Does

### 1. Native Standalone Android 4.0.4 App (`X1C App`, `408 KB` APK)
Built specifically for the `320×480` `3.2"` HVGA screen (`API 15`) with high-contrast OLED-dark UI, large glanceable typography, `FLAG_KEEP_SCREEN_ON`, and a periodic 5-minute `1–2 px` pixel shift to prevent LCD image retention:

| `STATUS` (Direct TLS 1.2 MQTT) | `CTRL` (Print, Light, Speed & Fans) | `MANUAL` (XY/Z Jog & Preheat) | `LIVE` (15.3 FPS Native MJPEG) | `CFG` (On-Device Settings) |
|---|---|---|---|---|
| ![Status](docs/images/ui_status.png) | ![Controls](docs/images/ui_controls.png) | ![Manual](docs/images/ui_manual.png) | ![Live](docs/images/ui_live.png) | ![Settings](docs/images/ui_settings.png) |

- **Direct-to-X1C TLS 1.2 MQTT (Zero PC Dependency for Status & Controls):**
  - Stock Android 4.0.4 lacks usable TLS 1.2 sockets and includes an old system `org.bouncycastle` in `/system/framework/bouncycastle.jar` that breaks standard crypto libraries via `BootClassLoader` collisions.
  - `X1C App` bundles a pure-Java **MQTT 3.1.1 client (`MiniMqttClient`)** layered over **BouncyCastle 1.70 `TlsClientProtocol`**, shrunk and package-relocated via R8 (`org.bouncycastle.*` → `x1c.bc.*`, verified `0` colliding `org/bouncycastle` classes in `classes.dex`). The phone connects **straight to `<X1C_IP>:8883`** over home Wi-Fi!
- **4-Tab Touchscreen Interface + `CFG`:**
  - **`STATUS`:** Print state, Direct/Bridge badge, layer counter (`L 42/210`), large `%` & ETA (`Xh Ym`), job & stage name, Nozzle/Bed/Chamber temperatures (`device.ctc.info.temp` + `chamber_temper`), and color-coded **AMS + AMS HT** filament slots highlighting the active spool.
  - **`CTRL`:** Pause/Resume, **2-tap armed Stop** (auto-disarms after 4s to prevent accidental cancels), 4 speed profiles (`Silent` / `Standard` / `Sport` / `Ludicrous`), Chamber Light toggle, and live Part/Aux/Chamber fan readouts.
  - **`MANUAL`:** 3×3 XY toolhead D-Pad + `HOME (G28)`, labeled Z bed axis (`BED UP Z-` / `BED DN Z+`), selectable jog step (`1mm` / `10mm` / `50mm`), Bed Preheat (`0–110°C` presets & `±5°`), Nozzle Preheat (`0–300°C` presets & `±10°`), and an automatic **Print-Active Safety Lock** that disables motion commands whenever a print is running.
  - **`LIVE`:** Custom `NativeMjpegPlayer` decoding `multipart/x-mixed-replace` frames into `RGB_565` bitmaps directly onto a `SurfaceView` canvas at a locked **15.0–15.3 FPS** (2.5× faster than Android 4.0.4 WebKit), automatically shutting down the FFmpeg camera worker when you leave the tab.

### 2. Optional Python MQTT-to-HTTP & On-Demand RTSPS Camera Bridge (`server.py`)
- Connects to `<X1C_IP>:8883` (MQTT) and `<X1C_IP>:322` (RTSPS H.264 camera via FFmpeg **on-demand only** when a client views `/api/camera.mjpeg`).
- Provides automatic fallback HTTP telemetry (`/api/status`, `/api/command`) plus a **100% pure-ES5 browser dashboard (`index.html`)** compatible with vintage Android 4.0.4 stock WebKit (`http://<HOST_IP>:8080`).

### 3. Parametric FreeCAD 1.1 Two-Piece Snap-Fit Stand Enclosure (`enclosure-cad/`)
- Calibrated around the `102.8 × 57.2 × 12.9 mm` HTC Explorer `A310e` chassis (`+0.40 mm`/side pocket clearance, `0.000 mm³` boolean interference).
- **`18°` upright desk tilt** with twin rear triangular buttresses, 6 vertical convection cooling vents, rear camera/speaker cutouts, internal right-wall volume button relief channel, top Power & 3.5mm access, lower-left Micro-USB plug-boot pocket (`21.3 mm` from bottom), and an **integrated base C-clip cable guide**.

| Exploded FreeCAD Assembly & Bambu X1C Plate | Right-Angle Micro-USB & Base Cable C-Clip |
|---|---|
| ![CAD Exploded](docs/images/cad_exploded_plate.png) | ![Cable Routing](docs/images/side_usb_cable_clip.jpg) |

---

## Quick Start (End-to-End)

### Step 1 — Prep & Mod the HTC Explorer (`A310e`)
Follow the complete step-by-step bootloader, recovery, **CyanogenMod 9 (Android 4.0.4)**, and ADB kiosk setup guide in **[`docs/HTC_EXPLORER_PREP_GUIDE.md`](docs/HTC_EXPLORER_PREP_GUIDE.md)**.

### Step 2 — Install the Prebuilt Android App (`X1C App`)
Grab **`x1c-htc-monitor-v1.0.0.apk`** (or **`x1c-htc-monitor-v1.0.0-complete-bundle.zip`**) from **[Releases](https://github.com/maaz1991/bambu-x1c-htc-explorer-monitor/releases/latest)**:

```bash
adb connect <HTC_PHONE_IP>:5555
adb install -r x1c-htc-monitor-v1.0.0.apk
adb shell am start -n com.bambu.x1cmonitor/.MainActivity
```

Tap **`CFG`**, enter your **X1C Printer IP**, **8-character LAN Access Code**, and **15-character Serial Number** (found on your printer under `Settings → WLAN` and `Settings → Device`), and tap **`Save & Apply`**.

### Step 3 — (Optional) Start the Python Bridge for 15 FPS Live Camera View
Requires **Python 3.10+** and **FFmpeg** on any PC / NUC / Raspberry Pi on your LAN:

```bash
cp .env.example .env
# Edit .env with your X1C_IP, X1C_ACCESS_CODE, and X1C_SERIAL
python -m venv .venv
```

- **Windows PowerShell:**
  ```powershell
  .\.venv\Scripts\pip install -r requirements.txt
  .\run_bridge.ps1 -Background
  ```
- **Linux / macOS / Raspberry Pi:**
  ```bash
  .venv/bin/pip install -r requirements.txt
  ./run_bridge.sh
  ```

Then set **NUC Bridge URL** in the phone's `CFG` dialog to `http://<BRIDGE_HOST_IP>:8080`.

### Step 4 — 3D-Print the Desk Stand Enclosure
Download the print files from **[MakerWorld (`#3815849`)](https://makerworld.com/en/models/3815849-bambu-x1c-monitor-stand-case-htc-explorer-a310e)** or [`enclosure-cad/`](enclosure-cad/) and print in **PLA** (`0.20 mm` layer height, `3 walls`, `15% Gyroid`, `Textured PEI Plate`; `Tree Auto - On build plate only` for `Part 1`, `0 supports` for `Part 2`).

---

## Repository Structure

```text
├── android-app/                  # Native Android 4.0.4 (API 15) 'X1C App' source & R8 build pipeline
│   ├── src/com/bambu/x1cmonitor/ # MainActivity, Direct TLS 1.2 MQTT, Native 15 FPS SurfaceView MJPEG
│   ├── res/                      # 320x480 HVGA layout & MDPI/HDPI launcher icons
│   ├── proguard-rules.pro        # R8 rules relocating org.bouncycastle.* -> x1c.bc.*
│   └── build_and_install.ps1     # Automated JDK17 + aapt2 + R8 + apksigner (V1+V2) build script
├── enclosure-cad/                # Parametric FreeCAD 1.1 two-piece stand enclosure & STEP/STL exports
│   ├── HTC_Explorer_Stand_Enclosure.FCStd
│   ├── generate_htc_explorer_enclosure.py
│   └── Bambu_X1C_BuildPlate_BothParts.step / .stl
├── docs/
│   ├── HTC_EXPLORER_PREP_GUIDE.md # Step-by-step HTC Explorer A310e CM9 modding & kiosk prep guide
│   └── images/                    # Real PLA build photos, CAD diagrams & UI screenshots
├── server.py                     # FastAPI MQTT-to-HTTP bridge + on-demand FFmpeg RTSPS-to-MJPEG streamer
├── index.html                    # Pure-ES5 Android 4.0.4 WebKit multi-tab browser fallback UI
├── setup_htc.ps1                 # Automated ADB kiosk configuration script (stay-on, backlight, lockscreen)
├── run_bridge.ps1 / run_bridge.sh # Cross-platform bridge launchers (auto-loads .env)
└── .env.example                  # Printer IP / Access Code / Serial configuration template
```

---

## Building the Android 4.0.4 APK from Source

`android-app/build_and_install.ps1` compiles the APK without needing full Android Studio or old Gradle plugins—using **JDK 17**, Android SDK **`platforms/android-15`**, and **`build-tools/34.0.0`** (`aapt2`, `R8`, `zipalign`, `apksigner` with V1 JAR signing enabled for Android 4.0.4). It automatically fetches BouncyCastle `1.70` (`bcprov`, `bcutil`, `bctls`) from Maven Central on first build:

```powershell
.\android-app\build_and_install.ps1 -BuildOnly
```

---

## License

Released under the [MIT License](LICENSE). 3D enclosure files are also available on [MakerWorld](https://makerworld.com/en/models/3815849-bambu-x1c-monitor-stand-case-htc-explorer-a310e).
