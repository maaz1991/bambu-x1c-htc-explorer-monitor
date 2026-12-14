#!/usr/bin/env python3
"""
Generate visually distinct native Android launcher icons (mdpi 48x48 & hdpi 72x72)
for 'X1C App': solid Bambu-green rounded badge with crisp white 3D-printer/X1C emblem,
immediately distinguishable from the dark-carbon 'X1C Monitor' browser shortcut.
"""

from __future__ import annotations

import math
import struct
import zlib
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent
RES_DIR = BASE_DIR / "res"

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
    path.parent.mkdir(parents=True, exist_ok=True)
    raw = bytearray()
    stride = width * 4
    for y in range(height):
        raw.append(0)
        raw.extend(rgba[y * stride : (y + 1) * stride])
    ihdr = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    png = (
        b"\x89PNG\r\n\x1a\n"
        + _png_chunk(b"IHDR", ihdr)
        + _png_chunk(b"IDAT", zlib.compress(bytes(raw), 9))
        + _png_chunk(b"IEND", b"")
    )
    path.write_bytes(png)


def _rrect_sdf(px: float, py: float, x0: float, y0: float, x1: float, y1: float, r: float) -> float:
    cx = (x0 + x1) * 0.5
    cy = (y0 + y1) * 0.5
    hx = (x1 - x0) * 0.5 - r
    hy = (y1 - y0) * 0.5 - r
    dx = abs(px - cx) - hx
    dy = abs(py - cy) - hy
    return math.hypot(max(dx, 0.0), max(dy, 0.0)) + min(max(dx, dy), 0.0) - r


def render_native_icon(path: Path, size: int) -> None:
    ss = 4
    W = H = size * ss
    s = W / 48.0  # normalized to 48-unit design space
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

    # 1. Solid vivid Bambu Green rounded squircle with crisp white inner highlight rim
    pad = 2.0 * s
    rad = 10.0 * s
    rim = 1.6 * s
    for y in range(H):
        fy = y + 0.5
        t = max(0.0, min(1.0, (fy - pad) / (H - 2 * pad)))
        for x in range(W):
            fx = x + 0.5
            d = _rrect_sdf(fx, fy, pad, pad, W - pad, H - pad, rad)
            if d > 1.5:
                continue
            cov = max(0.0, min(1.0, 0.5 - d))
            if d > -rim:
                # Crisp bright mint/white outer bevel
                blend(x, y, 220, 255, 232, cov)
            else:
                # Vibrant Bambu green gradient (#00D856 -> #007E33)
                gr = int(0 + 4 * (1.0 - t))
                gg = int(218 - 88 * t)
                gb = int(96 - 44 * t)
                if t < 0.25:
                    sh = (0.25 - t) * 0.65
                    gr = min(255, int(gr + 90 * sh))
                    gg = min(255, int(gg + 60 * sh))
                    gb = min(255, int(gb + 80 * sh))
                blend(x, y, gr, gg, gb, cov)

    # 2. Stylized 3D printer gantry + nozzle silhouette in top area (dark charcoal)
    # Gantry bar
    for y in range(int(7.5 * s), int(12.5 * s)):
        for x in range(int(9.0 * s), int(39.0 * s)):
            d = _rrect_sdf(x + 0.5, y + 0.5, 9.5 * s, 8.5 * s, 38.5 * s, 11.5 * s, 1.3 * s)
            if d < 1.0:
                blend(x, y, 10, 28, 16, max(0.0, min(1.0, 0.5 - d)))
    # Toolhead + tapered nozzle pointing down at center
    for y in range(int(8.0 * s), int(17.5 * s)):
        fy = (y + 0.5) / s
        for x in range(int(18.0 * s), int(30.0 * s)):
            fx = (x + 0.5) / s
            if 8.5 <= fy <= 14.0:
                d = _rrect_sdf(fx * s, fy * s, 19.5 * s, 8.5 * s, 28.5 * s, 14.0 * s, 1.2 * s)
                if d < 1.0:
                    blend(x, y, 255, 255, 255, max(0.0, min(1.0, 0.5 - d)))
            elif 14.0 < fy <= 17.0:
                half_w = 2.6 * (1.0 - (fy - 14.0) / 3.2)
                if abs(fx - 24.0) <= half_w:
                    blend(x, y, 255, 255, 255, 1.0)

    # 3. Bold dark-navy rounded inner badge holding crisp white "X1C"
    bx0, by0, bx1, by1 = 7.5 * s, 18.5 * s, 40.5 * s, 38.5 * s
    for y in range(int(by0) - 2, int(by1) + 3):
        for x in range(int(bx0) - 2, int(bx1) + 3):
            d = _rrect_sdf(x + 0.5, y + 0.5, bx0, by0, bx1, by1, 4.5 * s)
            if d < 1.0:
                blend(x, y, 10, 20, 15, max(0.0, min(1.0, 0.5 - d)) * 0.92)

    # Bold crisp white "X1C" glyphs inside dark badge
    scale = 1.85 * s
    char_w = 5 * scale
    gap = 2.0 * s
    total_w = 3 * char_w + 2 * gap
    start_x = (W - total_w) * 0.5
    start_y = 22.0 * s
    for ci, ch in enumerate("X1C"):
        glyph = GLYPHS[ch]
        gx0 = start_x + ci * (char_w + gap)
        col = (255, 255, 255)
        for row_idx, row in enumerate(glyph):
            for col_idx, bit in enumerate(row):
                if bit != "1":
                    continue
                rx0 = gx0 + col_idx * scale
                ry0 = start_y + row_idx * scale
                rx1 = rx0 + scale + 0.35 * s
                ry1 = ry0 + scale + 0.35 * s
                for y in range(int(ry0) - 1, int(ry1) + 2):
                    for x in range(int(rx0) - 1, int(rx1) + 2):
                        d = _rrect_sdf(x + 0.5, y + 0.5, rx0, ry0, rx1, ry1, 0.4 * s)
                        if d < 1.0:
                            blend(x, y, col[0], col[1], col[2], max(0.0, min(1.0, 0.5 - d)))

    # 4. Crisp white bottom indicator bar (represents native build plate)
    for y in range(int(40.0 * s), int(44.0 * s)):
        for x in range(int(12.0 * s), int(36.0 * s)):
            d = _rrect_sdf(x + 0.5, y + 0.5, 13.0 * s, 40.5 * s, 35.0 * s, 43.0 * s, 1.2 * s)
            if d < 1.0:
                blend(x, y, 255, 255, 255, max(0.0, min(1.0, 0.5 - d)) * 0.95)

    # Downsample 4x4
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
    print(f"Generated {path} ({path.stat().st_size} bytes)")


if __name__ == "__main__":
    render_native_icon(RES_DIR / "drawable-mdpi" / "ic_launcher.png", 48)
    render_native_icon(RES_DIR / "drawable-hdpi" / "ic_launcher.png", 72)
