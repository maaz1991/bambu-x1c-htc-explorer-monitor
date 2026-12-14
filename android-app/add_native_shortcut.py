#!/usr/bin/env python3
"""
Idempotently add the native 'X1C App' launcher icon to CM9 Trebuchet main home screen
at cell (2, 3) alongside the existing 'X1C Monitor' browser shortcut at cell (1, 3).
"""

from __future__ import annotations

import sqlite3
import sys
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent
ICON_PATH = BASE_DIR / "res" / "drawable-mdpi" / "ic_launcher.png"

APP_TITLE = "X1C App"
APP_INTENT = (
    "#Intent;"
    "action=android.intent.action.MAIN;"
    "category=android.intent.category.LAUNCHER;"
    "launchFlags=0x10200000;"
    "component=com.bambu.x1cmonitor/.MainActivity;"
    "end"
)


def patch_db(db_path: Path, screen: int = 2, cell_x: int = 2, cell_y: int = 3) -> None:
    icon_bytes = ICON_PATH.read_bytes()
    conn = sqlite3.connect(str(db_path))
    try:
        cur = conn.cursor()
        # Only remove previous native X1C App entry; leave 'X1C Monitor' browser shortcut untouched!
        cur.execute(
            "DELETE FROM favorites WHERE title = ? OR intent LIKE ?",
            (APP_TITLE, "%com.bambu.x1cmonitor%"),
        )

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
                for cx in (2, 1, 0, 3):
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
            ) VALUES (?, ?, -100, ?, ?, ?, 1, 1, 0, -1, NULL, 1, NULL, NULL, ?, NULL, NULL)
            """,
            (APP_TITLE, APP_INTENT, screen, cell_x, cell_y, sqlite3.Binary(icon_bytes)),
        )
        conn.commit()
        print(
            f"Placed native '{APP_TITLE}' icon (_id={cur.lastrowid}) on screen={screen} "
            f"cell=({cell_x},{cell_y}) alongside existing 'X1C Monitor' browser shortcut"
        )
    finally:
        conn.close()


if __name__ == "__main__":
    patch_db(Path(sys.argv[1]))
