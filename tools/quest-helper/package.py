from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED

# Mark Chinese filenames as UTF-8 for Windows Explorer and Archive Utility.
for system, root, entries in [
    ("Windows", Path("build/windows"), ["OmniQuest 安装卸载助手.exe", "NOTICE.txt"]),
    ("macOS", Path("build"), ["OmniQuest 安装卸载助手.app"])
]:
    with ZipFile(f"downloads/OmniQuest-Helper-{system}.zip", "w", ZIP_DEFLATED) as archive:
        for name in entries:
            entry = root / name
            files = sorted(entry.rglob("*")) if entry.is_dir() else [entry]
            for file in files:
                if file.is_file() and file.name != ".DS_Store":
                    archive.write(file, file.relative_to(root))
