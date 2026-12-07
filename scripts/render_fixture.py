"""Render the actual Java engine fixture, not a Minecraft screenshot."""
import csv
from pathlib import Path
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[1]
source = ROOT / "build/verification/diagonal-road.csv"
rows = [{k: int(v) for k, v in row.items()} for row in csv.DictReader(source.open())]
scale = 8
min_x, max_x = min(r["x"] for r in rows), max(r["x"] for r in rows)
min_z, max_z = min(r["z"] for r in rows), max(r["z"] for r in rows)
w, h = (max_x - min_x + 1) * scale, (max_z - min_z + 1) * scale
canvas = Image.new("RGB", (w * 2 + 72, h + 70), "#19232c")
draw = ImageDraw.Draw(canvas)
colors = {1: "#454d55", 2: "#f1f4f6", 3: "#51cee1", 4: "#edc950"}
draw.text((20, 16), "Road surface (y = 0)", fill="white")
draw.text((w + 48, 16), "Poles + lamp arms (projected, y > 0)", fill="white")
for panel in range(2):
    left = 20 + panel * (w + 28)
    for row in rows:
        if (row["y"] == 0) != (panel == 0):
            continue
        x = left + (row["x"] - min_x) * scale
        y = 45 + (row["z"] - min_z) * scale
        draw.rectangle((x, y, x + scale - 1, y + scale - 1), fill=colors[row["state"]], outline="#24313c")
target = ROOT / "build/verification/diagonal-road.png"
canvas.save(target)
print(target)
