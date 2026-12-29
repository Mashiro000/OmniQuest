"""Package built OmniQuest Companion artifacts into UTF-8 ZIP archives."""
from __future__ import annotations
import argparse
import os
from pathlib import Path
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED


def write_zip(zip_path: Path, root: Path, entries: list[Path], archive_prefix: str | None = None) -> None:
    zip_path.parent.mkdir(parents=True, exist_ok=True)
    with ZipFile(zip_path, "w", ZIP_DEFLATED) as archive:
        for entry in entries:
            files = sorted(entry.rglob("*")) if entry.is_dir() else [entry]
            for file in files:
                if file.is_file() and file.name != ".DS_Store":
                    rel = file.relative_to(root).as_posix()
                    arcname = f"{archive_prefix}/{rel}" if archive_prefix else rel
                    info = ZipInfo(arcname)
                    info.compress_type = ZIP_DEFLATED
                    st = file.stat()
                    info.external_attr = (st.st_mode & 0xFFFF) << 16
                    with file.open("rb") as fh:
                        archive.writestr(info, fh.read())


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--macos-app", type=Path, help="Path to built bundle directory (non-.app staging supported)")
    parser.add_argument("--macos-archive-name", type=str, default="OmniQuest 小帮手.app", help="Root .app name inside the macOS ZIP")
    parser.add_argument("--windows-dir", type=Path, help="Path to portable Windows folder")
    args = parser.parse_args()

    if args.macos_app:
        app = args.macos_app.resolve()
        if app.name == args.macos_archive_name:
            write_zip(Path("downloads/OmniQuest-Companion-macOS.zip"), app.parent, [app])
        else:
            write_zip(Path("downloads/OmniQuest-Companion-macOS.zip"), app, [app], archive_prefix=args.macos_archive_name)

    if args.windows_dir:
        win_dir = args.windows_dir.resolve()
        write_zip(Path("downloads/OmniQuest-Companion-Windows.zip"), win_dir.parent, [win_dir])


if __name__ == "__main__":
    main()
