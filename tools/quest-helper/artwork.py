"""Prepare the same offline artwork as Quest Home. No package names leave the computer."""
from pathlib import Path
from PIL import Image
import shutil

source = Path(__file__).resolve().parents[2] / "app/src/main/assets/store_artwork"
target = Path("build/artwork")
target.mkdir(parents=True, exist_ok=True)
for path in target.glob("*.png"):
    path.unlink()
covers = {p.stem: p for p in (source / "catalog").glob("*.webp")}
covers.update({p.parent.name: p for p in source.glob("*/icon.png")})
for package, path in covers.items():
    with Image.open(path) as image:
        image.thumbnail((144, 144), Image.Resampling.LANCZOS)
        image.save(target / (package + ".png"))
if (source / "SOURCES.txt").exists():
    shutil.copyfile(source / "SOURCES.txt", target / "SOURCES.txt")
print(f"Prepared {len(covers)} offline app covers")
