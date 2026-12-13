"""Check shell screenrecord on a moving test scene. Requires adb and ffmpeg on PATH."""
import argparse
import subprocess
import sys

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--adb", default="adb")
parser.add_argument("--ffmpeg", default="ffmpeg")
parser.add_argument("--serial", required=True)
args = parser.parse_args()

# Keep video in pipes. Only aggregate pixel statistics leave this process.
with subprocess.Popen(
    [args.adb, "-s", args.serial, "exec-out", "screenrecord", "--size", "1280x720",
     "--time-limit", "4", "--output-format=h264", "-"], stdout=subprocess.PIPE
) as capture:
    decoded = subprocess.run(
        [args.ffmpeg, "-v", "error", "-f", "h264", "-i", "pipe:0", "-vf", "scale=64:36",
         "-pix_fmt", "gray", "-fps_mode", "passthrough", "-f", "rawvideo", "pipe:1"],
        stdin=capture.stdout, stdout=subprocess.PIPE, timeout=20, check=True
    ).stdout
    if capture.wait(timeout=5):
        sys.exit("screenrecord failed")

size = 64 * 36
if not decoded or len(decoded) % size:
    sys.exit("Missing or incomplete decoded frames")
visible = changed = 0
previous = None
for start in range(0, len(decoded), size):
    frame = decoded[start:start + size]
    visible += max(frame) > 8
    if previous is not None:
        changed += sum(abs(a - b) for a, b in zip(previous, frame)) > size
    previous = frame
print(f"frames={len(decoded) // size} visible={visible} changed={changed}")
if not visible or not changed:
    sys.exit("FAIL: no visible motion in the shell capture")
