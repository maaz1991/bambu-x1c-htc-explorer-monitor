# Step-by-Step HTC Explorer / Pico (`A310e`) Prep & Modding Guide

This guide walks through every hardware and software modification needed to turn a stock **2011 HTC Explorer (`A310e`, codename `pico`)** into a dedicated, 24/7 **Bambu Lab X1C touchscreen status monitor and remote controller**.

---

## Why Mod the Stock HTC Explorer First?

Out of the box, the HTC Explorer ships with **Android 2.3.5 Gingerbread (HTC Sense 3.5, API 10)** on a `600 MHz` Qualcomm Snapdragon S1 (`MSM7225A`, ARMv7-A), `384 MB` RAM, and `512 MB` raw NAND (`~90 MB` user `/data`).

Stock Gingerbread + HTC Sense has three blockers for modern IoT / Bambu Lab X1C control:
1. **API Level & UI Rendering:** Android 2.3 lacks modern `SurfaceView` / Canvas behaviors and hardware-accelerated ICS views targeted by `X1C App` (`minSdkVersion 15`).
2. **RAM & NAND Exhaustion:** HTC Sense 3.5 consumes nearly all free RAM and `/data` storage.
3. **Outdated Cryptography & Root Kiosk Control:** Flashing **CyanogenMod 9 (`cm-9.1.0-pico` / Android 4.0.4 Ice Cream Sandwich, API 15)** gives you a lightweight, bloat-free AOSP environment with built-in root (`su`), `sqlite3`, Wi-Fi ADB, and plenty of free RAM—while our native `X1C App` supplies its own **R8-relocated BouncyCastle 1.70 TLS 1.2 stack (`x1c.bc.*`)** so the phone connects directly to the Bambu Lab X1C on port `8883` over TLS 1.2!

---

## Prerequisites Checklist

- **Phone:** HTC Explorer `A310e` (`pico`) with battery + MicroSD card (`2 GB–32 GB` FAT32)
- **Cable:** Data-capable **Micro-USB** cable (90° right-angle or standard plug fits the 3D-printed stand)
- **PC Tools:** Android `adb` and `fastboot` ([Android SDK Platform-Tools](https://developer.android.com/tools/releases/platform-tools))
- **ROM & Recovery Files (for `pico`):**
  - Custom Recovery: **TWRP 2.7/2.8 for `pico`** or **ClockworkMod Recovery `5.0.2.8-pico` (`recovery.img`)**
  - Custom ROM: **CyanogenMod 9 (`cm-9.1.0-pico.zip` / Unofficial CM9 Android 4.0.4 for HTC Explorer `pico`)**
  - **Do NOT flash GApps!** Skipping Google Apps saves `~90 MB` of internal storage and `60+ MB` of background RAM, making the phone cold-boot fast and run rock-solid 24/7 as a dedicated hardware display.

---

## Phase 1: Unlock the HTC Bootloader (`HBOOT`)

> Skip to **Phase 2** if the top line of your phone's white bootloader screen already says **`*** UNLOCKED ***`**.

1. Power off the HTC Explorer completely. Remove the battery for 3 seconds, reinsert it, then hold **`Volume Down + Power`** for ~4 seconds until the white **`HBOOT`** bootloader screen appears.
2. Press **`Power`** once to select **`FASTBOOT`**, and plug the phone into your PC via Micro-USB (screen changes to **`FASTBOOT USB`**).
3. Create a free account at [HTCDev.com](https://www.htcdev.com/bootloader/) → **Unlock Bootloader** → choose *All Other Supported Models*, and run:
   ```bash
   fastboot oem get_identifier_token
   ```
4. Copy the block from `<<<< Identifier Token Start >>>>` to `<<<<< Identifier Token End >>>>>` into HTCDev to receive your `Unlock_code.bin`, then flash it:
   ```bash
   fastboot flash unlocktoken Unlock_code.bin
   ```
5. On the phone screen, press **`Volume Up`** to highlight **Yes** and press **`Power`** to confirm unlocking.

---

## Phase 2: Flash Custom Recovery & CyanogenMod 9 (Android 4.0.4)

1. Copy **`cm-9.1.0-pico.zip`** onto the root of your phone's **MicroSD card**.
2. Boot back into **`FASTBOOT USB`** (`Volume Down + Power` → `FASTBOOT`) and flash your `pico` recovery image:
   ```bash
   fastboot flash recovery recovery-pico.img
   fastboot reboot-bootloader
   ```
3. On the phone, use **`Volume Down`** to highlight **`RECOVERY`** and press **`Power`**.
4. Inside ClockworkMod / TWRP Recovery:
   - Run **Wipe data / factory reset**
   - Run **Wipe cache partition**
   - Run **Advanced → Wipe Dalvik Cache** *(and `format /system` if migrating from stock HTC Sense)*
   - Select **Install zip from sdcard → choose zip from sdcard → `cm-9.1.0-pico.zip`**
   - Select **Reboot system now** *(first boot takes ~2–3 minutes)*.

---

## Phase 3: Configure Android 4.0.4 Settings on the Phone

Once CyanogenMod 9 boots to the home screen, connect to your **2.4 GHz home Wi-Fi** (the same LAN/VLAN as your Bambu Lab X1C) and adjust four system settings:

1. **Keep Wi-Fi Always Connected:**
   - Open **Settings → Wi-Fi** → press the capacitive **Menu (`≡`)** key → **Advanced**
   - Set **Keep Wi-Fi on during sleep** → **`Always`**
2. **Allow APK Installation:**
   - Open **Settings → Security**
   - Check **`Unknown sources`**
3. **Enable Root + USB & Network ADB:**
   - Open **Settings → Developer options**
   - Set **Root access** → **`Apps and ADB`**
   - Check **`Android debugging`**
   - *(Recommended)* Check **`ADB over network`** — note the IP address shown underneath (e.g., `192.168.1.120:5555`). Because modern ADB (`v35+`) sometimes marks vintage 2011 USB gadget descriptors as `offline`, **ADB over Wi-Fi (`adb connect <PHONE_IP>:5555`)** works 100% reliably!
4. **Prevent Screen Timeout While Plugged In:**
   - Still in **Developer options**, check **`Stay awake`** *(Screen will never sleep while charging)*.

---

## Phase 4: Automated Kiosk Tuning (Optional 1-Click Script)

With the phone reachable over ADB (`adb connect <PHONE_IP>:5555`), run our automated kiosk script from PowerShell:

```powershell
.\setup_htc.ps1 -Device "<PHONE_IP>:5555" -BridgeUrl "http://<BRIDGE_PC_IP>:8080"
```

Or run the equivalent manual ADB commands from any OS:

```bash
adb connect <PHONE_IP>:5555
# Keep display awake whenever powered over Micro-USB
adb shell svc power stayon usb
# Dim backlight to ~35% (90/255) so battery and LCD run cool 24/7
adb shell "su -c 'echo 90 > /sys/class/leds/lcd-backlight/brightness'"
# Disable slide lockscreen so the phone boots straight to the UI after power outages
adb shell "su -c 'sqlite3 /data/data/com.android.providers.settings/databases/settings.db \"INSERT OR REPLACE INTO secure (name, value) VALUES (\x27lockscreen.disabled\x27, \x271\x27);\"'"
```

> **Note on `/sdcard` over ADB:** If the phone's MicroSD card is USB-mass-storage mounted, `/sdcard` is read-only to Android shell processes. Stage temporary files in `/data/local/tmp/` instead.

---

## Phase 5: Get Your Bambu Lab X1C LAN Credentials

On your **Bambu Lab X1C** touchscreen:
1. Tap the **Settings (gear/nut icon)** → **Network / WLAN**:
   - Note your **Printer IP Address** (e.g., `192.168.1.100` — assigning a DHCP reservation on your router is recommended so it never changes).
   - Note your **8-character Access Code** (e.g., `1a2b3c4d`).
2. Tap **Settings → Device** (or **General**):
   - Note your **15-character Printer Serial Number** (e.g., `00M09XXXXXXXXXX`).

*(You do **not** have to give up Bambu Handy cloud features on the X1C—local TLS 1.2 MQTT on port `8883` and RTSPS camera on port `322` work even while Cloud mode is active, or in LAN-Only Mode!)*

---

## Phase 6: Install `X1C App` on the HTC Explorer

Download **`x1c-htc-monitor-v1.0.0.apk`** from the [GitHub Releases page](https://github.com/maaz1991/bambu-x1c-htc-explorer-monitor/releases/latest) (or from `x1c-htc-monitor-v1.0.0-complete-bundle.zip`) and install it:

### Option A — Install via ADB (Fastest)
```bash
adb connect <PHONE_IP>:5555
adb install -r x1c-htc-monitor-v1.0.0.apk
adb shell am start -n com.bambu.x1cmonitor/.MainActivity
```

### Option B — Install without a PC (MicroSD Card)
Copy `x1c-htc-monitor-v1.0.0.apk` onto the phone's MicroSD card, open the built-in **File Manager** (or browser) on CyanogenMod 9, and tap the APK to install.

### First-Launch Setup Inside `X1C App`
1. On first launch, the **X1C App Settings (`CFG`)** dialog opens automatically (you can reopen it anytime via **`CFG`** in the top-right corner).
2. Choose your **Connection Mode**:
   - **`Auto (Direct X1C default + NUC fallback)`** *(Recommended)* — Connects directly from the phone to the Bambu Lab X1C over TLS 1.2 MQTT (`port 8883`) for instant zero-middleman telemetry & controls, and uses your optional Bridge PC URL when you switch to the **`LIVE`** camera tab!
   - **`Direct X1C Only (TLS 1.2 MQTT)`** — 100% standalone phone-to-printer operation anywhere on your Wi-Fi with no PC/server required.
   - **`NUC Wi-Fi Bridge Only`** — Polls everything over plain HTTP from `server.py`.
3. Enter your **X1C Printer IP**, **X1C Access Code**, **X1C Serial**, and *(if using Live Camera)* your **Bridge URL** (`http://<HOST_IP>:8080`), then tap **`Save & Apply`**.

---

## Phase 7: (Optional) Run the Python 15 FPS Live Camera & Web Bridge

Because the Bambu X1C streams `1080p` H.264 video over RTSPS (`port 322`), a 2011 `600 MHz` single-core phone cannot decode `1080p` H.264 TLS video in real time on its own. Running `server.py` on any always-on PC, mini-PC (NUC), NAS, or Raspberry Pi transcodes the X1C camera **strictly on-demand** (0% CPU when the `LIVE` tab isn't open!) into a crisp `310×176 @ 15 FPS` MJPEG stream—and also serves a pure-ES5 browser UI at `http://<HOST_IP>:8080`.

1. Install **Python 3.10+** and **FFmpeg** (`winget install Gyan.FFmpeg` on Windows, or `sudo apt install ffmpeg` on Linux/Raspberry Pi).
2. Copy `.env.example` to `.env` and fill in `X1C_IP`, `X1C_ACCESS_CODE`, and `X1C_SERIAL`.
3. Create a virtual environment and start the bridge:
   - **Windows (PowerShell):**
     ```powershell
     python -m venv .venv
     .\.venv\Scripts\pip install -r requirements.txt
     .\run_bridge.ps1 -Background
     ```
   - **Linux / macOS / Raspberry Pi:**
     ```bash
     python3 -m venv .venv
     .venv/bin/pip install -r requirements.txt
     ./run_bridge.sh
     ```

---

## Phase 8: 3D-Print & Snap Together the Desk Stand Enclosure

1. Download the print-ready `.3mf` / `.step` / `.stl` files from **[MakerWorld (#3815849)](https://makerworld.com/en/models/3815849-bambu-x1c-monitor-stand-case-htc-explorer-a310e)** (also included inside `enclosure-cad/` and the GitHub Release ZIP).
2. Slice in **Bambu Studio** (`0.20 mm Standard`, `PLA`, `3 walls`, `15% Gyroid infill`, `Textured PEI Plate`):
   - **`Part 1 (Rear Stand Housing)`:** Prints upright on its flat base with `Tree (Auto) — On build plate only`.
   - **`Part 2 (Front Bezel Cover)`:** Pre-oriented face-down flat on the bed (**0 supports**).
3. Drop the HTC Explorer into the rear housing, snap the front bezel flush around all 4 edges, plug in your Micro-USB charging cable on the lower-left flank, and clip the cord into the rear stand C-clip!
