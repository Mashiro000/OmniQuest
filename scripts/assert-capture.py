"""Quest 投屏验收的采集断言。

对一段 Annex-B H.264 码流（或屏幕截图）解码后统计：
- 可见帧数：缩略图最大亮度超过阈值，低于阈值的帧一律视为黑帧；
- 变化帧数：与上一帧的平均绝对差超过阈值，用于确认是真实新帧而非重复帧；
- 逐帧差分序列，用于估计真实源帧率。

输入和解码图像只经过管道，只输出聚合统计，不保留任何用户画面。

用法：
  python3 scripts/assert-capture.py --mode h264 < pipe
  python3 scripts/assert-capture.py --mode png < shot.png
  python3 scripts/assert-capture.py --mode h264 --duration 4 --expect-fps 60 < pipe

退出码：0 表示通过，1 表示断言失败（黑帧、重复帧或帧率不足）。
"""

import argparse
import json
import subprocess
import sys

FFMPEG_DEFAULT = "/Applications/Downie 4.app/Contents/Resources/ffmpeg"
THUMB_W, THUMB_H = 128, 72


def decode_gray(args, source):
    """把输入解码成 THUMB_W x THUMB_H 的灰度原始帧序列。"""
    cmd = [args.ffmpeg, "-v", "error"]
    if args.mode == "h264":
        cmd += ["-f", "h264", "-i", "pipe:0"]
    else:
        cmd += ["-f", "image2pipe", "-i", "pipe:0"]
    cmd += ["-vf", f"scale={THUMB_W}:{THUMB_H}", "-pix_fmt", "gray",
            "-fps_mode", "passthrough", "-f", "rawvideo", "pipe:1"]
    return subprocess.run(cmd, stdin=source, stdout=subprocess.PIPE,
                          timeout=args.timeout, check=True).stdout


def analyse(data, black_threshold, motion_threshold):
    frame_size = THUMB_W * THUMB_H
    if not data or len(data) % frame_size:
        raise SystemExit(f"FAIL: 解码结果缺失或不完整（{len(data)} 字节）")
    visible = changed = 0
    previous = None
    deltas = []
    peaks = []
    for start in range(0, len(data), frame_size):
        frame = data[start:start + frame_size]
        peak = max(frame)
        peaks.append(peak)
        visible += peak > black_threshold
        if previous is not None:
            delta = sum(abs(a - b) for a, b in zip(previous, frame)) / frame_size
            deltas.append(delta)
            changed += delta > motion_threshold
        previous = frame
    return {
        "frames": len(data) // frame_size,
        "visible": visible,
        "black": len(data) // frame_size - visible,
        "changed": changed,
        "maxLuma": max(peaks),
        "meanMaxLuma": round(sum(peaks) / len(peaks), 2),
        "meanDelta": round(sum(deltas) / len(deltas), 3) if deltas else 0.0,
        "minDelta": round(min(deltas), 3) if deltas else 0.0,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mode", choices=["h264", "png"], default="h264")
    parser.add_argument("--ffmpeg", default=FFMPEG_DEFAULT)
    parser.add_argument("--black-threshold", type=int, default=16,
                        help="缩略图最大亮度不超过该值即判为黑帧")
    parser.add_argument("--motion-threshold", type=float, default=0.15,
                        help="相邻帧平均绝对亮度差低于该值即判为重复帧")
    parser.add_argument("--duration", type=float, default=0.0,
                        help="采集时长（秒），用于换算帧率。0 表示不换算")
    parser.add_argument("--expect-fps", type=float, default=0.0,
                        help="期望帧率；低于该值的 90% 判为失败。0 表示不检查")
    parser.add_argument("--min-changed-ratio", type=float, default=0.5,
                        help="变化帧占比下限，防止重复帧被算成新帧")
    parser.add_argument("--timeout", type=int, default=180)
    args = parser.parse_args()

    stats = analyse(decode_gray(args, sys.stdin.buffer),
                    args.black_threshold, args.motion_threshold)

    failures = []
    if stats["frames"] > 1:
        ratio = stats["changed"] / (stats["frames"] - 1)
        stats["changedRatio"] = round(ratio, 3)
        if ratio < args.min_changed_ratio:
            failures.append(f"仅 {ratio:.1%} 的相邻帧有变化，疑似重复帧")
    if args.duration > 0:
        fps = stats["frames"] / args.duration
        stats["fps"] = round(fps, 2)
        if args.expect_fps > 0 and fps < args.expect_fps * 0.9:
            failures.append(f"实测 {fps:.1f} FPS 低于期望 {args.expect_fps} FPS 的 90%")

    if stats["visible"] == 0:
        failures.append("全部帧为黑帧")
    elif stats["black"] > 0:
        failures.append(f"{stats['black']} 帧为黑帧")

    stats["result"] = "PASS" if not failures else "FAIL"
    stats["failures"] = failures
    print(json.dumps(stats, ensure_ascii=False))
    sys.exit(0 if not failures else 1)


if __name__ == "__main__":
    main()
