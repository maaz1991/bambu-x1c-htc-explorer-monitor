#!/usr/bin/env python3
"""
Generate a crisp 48x48 MDPI Android app icon PNG for Bambu Lab X1C Monitor
and idempotently insert a home screen shortcut into CM9 Trebuchet launcher.db.
"""

from __future__ import annotations

import math
import sqlite3
import struct
import sys
import zlib
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent
ICON_PATH = BASE_DIR / "x1c_icon.png"

import os

SHORTCUT_TITLE = "X1C Monitor"
SHORTCUT_URL = os.environ.get("BRIDGE_URL", "http://192.168.1.50:8080")
SHORTCUT_INTENT = (
    f"{SHORTCUT_URL}#Intent;"
    "action=android.intent.action.VIEW;"
    "category=android.intent.category.BROWSABLE;"
    "launchFlags=0x10000000;"
    "component=com.android.browser/.BrowserActivity;"
    "S.com.android.browser.application_id=x1c_dashboard;"
    "end"
)

# 5x7 crisp bitmap font for X, 1, C
GLYPHS = {
    "X": [
        "10001",
        "10001",
        "01010",
        "00100",
        "01010",
        "10001",
        "10001",
    ],
    "1": [
        "00100",
        "01100",
        "00100",
        "00100",
        "00100",
        "00100",
        "01110",
    ],
    "C": [
        "01110",
        "10001",
        "10000",
        "10000",
        "10000",
        "10001",
        "01110",
    ],
}


def _png_chunk(chunk_type: bytes, data: bytes) -> bytes:
    crc = zlib.crc32(chunk_type + data) & 0xFFFFFFFF
    return struct.pack(">I", len(data)) + chunk_type + data + struct.pack(">I", crc)


def _write_png_rgba(path: Path, width: int, height: int, rgba: bytearray) -> None:
    raw = bytearray()
    stride = width * 4
    for y in range(height):
        raw.append(0)  # filter type 0 (None)
        raw.extend(rgba[y * stride : (y + 1) * stride])
    ihdr = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    png = (
        b"\x89PNG\r\n\x1a\n"
        + _png_chunk(b"IHDR", ihdr)
        + _png_chunk(b"IDAT", zlib.compress(bytes(raw), 9))
        + _png_chunk(b"IEND", b"")
    )
    path.write_bytes(png)


def _rounded_rect_sdf(px: float, py: float, x0: float, y0: float, x1: float, y1: float, r: float) -> float:
    cx = (x0 + x1) * 0.5
    cy = (y0 + y1) * 0.5
    hx = (x1 - x0) * 0.5 - r
    hy = (y1 - y0) * 0.5 - r
    dx = abs(px - cx) - hx
    dy = abs(py - cy) - hy
    return math.hypot(max(dx, 0.0), max(dy, 0.0)) + min(max(dx, dy), 0.0) - r


def generate_icon_png(path: Path, size: int = 48) -> bytes:
    """Render an anti-aliased 48x48 MDPI Bambu Lab X1C launcher icon (4x supersampled)."""
    ss = 4
    W = H = size * ss
    buf = bytearray(W * H * 4)

    def blend(x: int, y: int, r: int, g: int, b: int, a: float) -> None:
        if x < 0 or x >= W or y < 0 or y >= H or a <= 0.0:
            return
        idx = (y * W + x) * 4
        if a >= 1.0:
            buf[idx] = r
            buf[idx + 1] = g
            buf[idx + 2] = b
            buf[idx + 3] = 255
            return
        oa = buf[idx + 3] / 255.0
        out_a = a + oa * (1.0 - a)
        if out_a <= 0.0:
            return
        buf[idx] = int(round((r * a + buf[idx] * oa * (1.0 - a)) / out_a))
        buf[idx + 1] = int(round((g * a + buf[idx + 1] * oa * (1.0 - a)) / out_a))
        buf[idx + 2] = int(round((b * a + buf[idx + 2] * oa * (1.0 - a)) / out_a))
        buf[idx + 3] = int(round(out_a * 255.0))

    # Draw rounded carbon-black tile with Bambu Green border & subtle vertical sheen
    pad = 2.5 * ss
    rad = 8.5 * ss
    border_w = 2.0 * ss
    for y in range(H):
        fy = y + 0.5
        t = (fy - pad) / (H - 2 * pad)
        t = max(0.0, min(1.0, t))
        for x in range(W):
            fx = x + 0.5
            d = _rounded_rect_sdf(fx, fy, pad, pad, W - pad, H - pad, rad)
            if d > 1.5:
                continue
            cov = max(0.0, min(1.0, 0.5 - d))
            if d > -border_w:
                # Vivid Bambu Green border (#00E676 -> #00AE42)
                br = 0
                bg = int(224 - 44 * t)
                bb = int(112 - 42 * t)
                blend(x, y, br, bg, bb, cov)
            else:
                # Deep OLED charcoal gradient (#1E242B -> #0A0D10)
                cr = int(30 - 20 * t)
                cg = int(36 - 23 * t)
                cb = int(43 - 27 * t)
                # Subtle top gloss highlight
                if t < 0.22:
                    g_amt = (0.22 - t) * 0.45
                    cr = min(255, int(cr + 45 * g_amt))
                    cg = min(255, int(cg + 55 * g_amt))
                    cb = min(255, int(cb + 50 * g_amt))
                blend(x, y, cr, cg, cb, cov)

    # Top Bambu Green status bar pill inside tile
    bar_x0, bar_y0 = 10.0 * ss, 8.5 * ss
    bar_x1, bar_y1 = 38.0 * ss, 12.0 * ss
    for y in range(int(bar_y0) - 2, int(bar_y1) + 3):
        for x in range(int(bar_x0) - 2, int(bar_x1) + 3):
            d = _rounded_rect_sdf(x + 0.5, y + 0.5, bar_x0, bar_y0, bar_x1, bar_y1, 1.7 * ss)
            if d < 1.0:
                blend(x, y, 0, 230, 118, max(0.0, min(1.0, 0.5 - d)))

    # Bold "X1C" bitmap glyphs centered in middle-lower tile
    scale = 2.0 * ss  # each font pixel = 2x2 final px -> 5*2=10px wide, 7*2=14px tall
    char_w = 5 * scale
    gap = 2.2 * ss
    total_w = 3 * char_w + 2 * gap
    start_x = (W - total_w) * 0.5
    start_y = 16.5 * ss

    for ci, ch in enumerate("X1C"):
        glyph = GLYPHS[ch]
        gx0 = start_x + ci * (char_w + gap)
        # "1" highlighted in Bambu green, X and C crisp white
        col = (0, 230, 118) if ch == "1" else (248, 250, 252)
        for row_idx, row in enumerate(glyph):
            for col_idx, bit in enumerate(row):
                if bit != "1":
                    continue
                rx0 = gx0 + col_idx * scale
                ry0 = start_y + row_idx * scale
                rx1 = rx0 + scale + 0.35 * ss
                ry1 = ry0 + scale + 0.35 * ss
                for y in range(int(ry0) - 1, int(ry1) + 2):
                    for x in range(int(rx0) - 1, int(rx1) + 2):
                        d = _rounded_rect_sdf(x + 0.5, y + 0.5, rx0, ry0, rx1, ry1, 0.45 * ss)
                        if d < 1.0:
                            blend(x, y, col[0], col[1], col[2], max(0.0, min(1.0, 0.5 - d)))

    # Stylized 3D printer build-plate + progress bar accent at bottom
    pl_x0, pl_y0 = 11.0 * ss, 35.5 * ss
    pl_x1, pl_y1 = 37.0 * ss, 38.5 * ss
    for y in range(int(pl_y0) - 2, int(pl_y1) + 3):
        for x in range(int(pl_x0) - 2, int(pl_x1) + 3):
            d = _rounded_rect_sdf(x + 0.5, y + 0.5, pl_x0, pl_y0, pl_x1, pl_y1, 1.4 * ss)
            if d < 1.0:
                blend(x, y, 79, 195, 247, max(0.0, min(1.0, 0.5 - d)))

    # Downsample 4x4 -> 48x48
    out = bytearray(size * size * 4)
    for y in range(size):
        for x in range(size):
            sr = sg = sb = sa = 0.0
            for dy in range(ss):
                for dx in range(ss):
                    idx = ((y * ss + dy) * W + (x * ss + dx)) * 4
                    a = buf[idx + 3] / 255.0
                    sr += buf[idx] * a
                    sg += buf[idx + 1] * a
                    sb += buf[idx + 2] * a
                    sa += a
            avg_a = sa / (ss * ss)
            oidx = (y * size + x) * 4
            if avg_a > 0.001:
                out[oidx] = int(round(sr / sa))
                out[oidx + 1] = int(round(sg / sa))
                out[oidx + 2] = int(round(sb / sa))
                out[oidx + 3] = int(round(avg_a * 255.0))
            else:
                out[oidx : oidx + 4] = b"\x00\x00\x00\x00"

    _write_png_rgba(path, size, size, out)
    return path.read_bytes()


def patch_launcher_db(db_path: Path, icon_bytes: bytes, screen: int = 2, cell_x: int = 1, cell_y: int = 3) -> None:
    conn = sqlite3.connect(str(db_path))
    try:
        cur = conn.cursor()
        # Remove any existing X1C Monitor shortcut so re-running is idempotent
        cur.execute(
            "DELETE FROM favorites WHERE title = ? OR intent LIKE ?",
            (SHORTCUT_TITLE, "%x1c_dashboard%"),
        )

        # Ensure target cell is free; if occupied, find first open cell on target screen
        cur.execute(
            "SELECT cellX, cellY, spanX, spanY FROM favorites WHERE container = -100 AND screen = ?",
            (screen,),
        )
        occupied = set()
        for cx, cy, sx, sy in cur.fetchall():
            for dx in range(sx or 1):
                for dy in range(sy or 1):
                    occupied.add((cx + dx, cy + dy))

        if (cell_x, cell_y) in occupied:
            found = False
            for cy in (3, 2, 1, 0):
                for cx in (1, 2, 0, 3):
                    if (cx, cy) not in occupied:
                        cell_x, cell_y = cx, cy
                        found = True
                        break
                if found:
                    break

        cur.execute(
            """
            INSERT INTO favorites (
                title, intent, container, screen, cellX, cellY,
                spanX, spanY, itemType, appWidgetId, isShortcut,
                iconType, iconPackage, iconResource, icon, uri, displayMode
            ) VALUES (?, ?, -100, ?, ?, ?, 1, 1, 1, -1, NULL, 1, NULL, NULL, ?, NULL, NULL)
            """,
            (SHORTCUT_TITLE, SHORTCUT_INTENT, screen, cell_x, cell_y, sqlite3.Binary(icon_bytes)),
        )
        conn.commit()
        new_id = cur.lastrowid
        print(
            f"Inserted shortcut _id={new_id} '{SHORTCUT_TITLE}' on screen={screen} "
            f"cell=({cell_x},{cell_y}) icon={len(icon_bytes)} bytes"
        )
    finally:
        conn.close()


if __name__ == "__main__":
    icon_data = generate_icon_png(ICON_PATH, size=48)
    print(f"Generated icon: {ICON_PATH} ({len(icon_data)} bytes)")
    if len(sys.argv) >= 2:
        patch_launcher_db(Path(sys.argv[1]), icon_data)
