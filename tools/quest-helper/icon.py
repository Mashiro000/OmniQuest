"""Render the OmniQuest Companion app icon into macOS ICNS and Windows ICO assets."""
from pathlib import Path
import shutil
import subprocess
from PIL import Image, ImageDraw

icons_dir = Path("resources/icons")
iconset_dir = Path("build/Companion.iconset")
icons_dir.mkdir(exist_ok=True, parents=True)
iconset_dir.mkdir(exist_ok=True, parents=True)

im = Image.new("RGBA", (1024, 1024), (0, 0, 0, 0))
draw = ImageDraw.Draw(im)

# Apple HIG 824x824 squircle grid (100px margin on 1024x1024 canvas)
draw.rounded_rectangle((100, 100, 924, 924), 185, fill="#0A84FF", outline="#409CFF", width=8)

# Clean white OmniQuest Q glyph
pts = [(43, 32), (65, 32)]
for x1, y1, x2, y2, x3, y3 in [
    (77, 32, 83, 39, 82, 50),
    (81, 61, 74, 68, 63, 68),
    (63, 68, 45, 68, 45, 68),
    (34, 68, 27, 61, 26, 50),
    (25, 39, 31, 32, 43, 32),
]:
    x, y = pts[-1]
    for i in range(1, 101):
        t = i / 100
        u = 1 - t
        pts.append(
            tuple(
                u**3 * a + 3 * u * u * t * b + 3 * u * t * t * c + t**3 * e
                for a, b, c, e in [(x, x1, x2, x3), (y, y1, y2, y3)]
            )
        )

scale = 8.8
offset = 74
for path in (pts, [(65, 62), (77, 74)]):
    draw.line(
        [(round(x * scale + offset), round(y * scale + offset)) for x, y in path],
        fill="#FFFFFF",
        width=68,
        joint="curve",
    )
for x, y in [(65, 62), (77, 74)]:
    cx, cy = round(x * scale + offset), round(y * scale + offset)
    draw.ellipse((cx - 34, cy - 34, cx + 34, cy + 34), fill="#FFFFFF")

# PNG & Windows ICO
im.resize((32, 32), Image.Resampling.LANCZOS).save(icons_dir / "32x32.png")
im.resize((128, 128), Image.Resampling.LANCZOS).save(icons_dir / "128x128.png")
im.resize((256, 256), Image.Resampling.LANCZOS).save(icons_dir / "128x128@2x.png")
im.resize((512, 512), Image.Resampling.LANCZOS).save(icons_dir / "icon.png")
im.save(icons_dir / "icon.ico", sizes=[(n, n) for n in (16, 32, 48, 64, 128, 256)])

# macOS iconset & ICNS
for n in (16, 32, 128, 256, 512):
    for k in (1, 2):
        im.resize((n * k, n * k), Image.Resampling.LANCZOS).save(
            iconset_dir / f"icon_{n}x{n}{'@2x' if k == 2 else ''}.png"
        )

if shutil.which("iconutil"):
    subprocess.run(
        ["iconutil", "-c", "icns", str(iconset_dir), "-o", str(icons_dir / "icon.icns")],
        check=True,
    )
