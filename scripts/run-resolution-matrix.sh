#!/bin/bash
# 分辨率矩阵实测：每档重启 ADB 投屏，再用 ws-cast-check 做观看端解码断言。
# 用法：bash scripts/run-resolution-matrix.sh [fps] [refresh]
set -u
PKG=com.mashiro.omniquest.debug
FPS="${1:-60}"
REFRESH="${2:-120}"
OUT=/tmp/wc/matrix
mkdir -p "$OUT"

cd "$(dirname "$0")/.."

for PAIR in "720p:6" "1080p:12" "1440p:16" "2160p:24"; do
  RES="${PAIR%%:*}"
  BR="${PAIR##*:}"
  echo "=== $RES (bitrate ${BR} Mbps, target ${FPS} FPS, refresh ${REFRESH} Hz) ==="

  adb shell "am start -n $PKG/com.omniquest.app.webcast.WebCastAdbTestActivity --ez stop true" >/dev/null 2>&1
  sleep 4
  adb shell "am start -n $PKG/com.omniquest.app.webcast.WebCastAdbTestActivity --es res $RES --ei fps $FPS --ei bitrate $BR --ei refresh $REFRESH --es crop auto" >/dev/null 2>&1
  sleep 14

  node scripts/ws-cast-check.mjs --host 127.0.0.1 --port 18766 --seconds 10 \
    --out "$OUT/$RES.mp4" > "$OUT/$RES.json" 2>"$OUT/$RES.err"
  echo "exit=$?"
  python3 - "$OUT/$RES.json" <<'PY'
import json, sys
try:
    d = json.load(open(sys.argv[1]))
except Exception as e:
    print("  解析失败:", e); raise SystemExit
st = d.get("status") or {}
dec = d.get("decode") or {}
print("  result=%s failures=%s" % (d.get("result"), d.get("failures")))
print("  编码 %sx%s 源 %sx%s 放大=%s 音频=%s crop=%s" % (
    st.get("width"), st.get("height"), st.get("sourceWidth"), st.get("sourceHeight"),
    st.get("upscaled"), st.get("audio"), st.get("crop")))
print("  目标 %s FPS / 服务端编码 %s FPS / 达标=%s / 分片到达 %s FPS" % (
    st.get("targetFps"), st.get("fps"), st.get("meetsTargetFps"), d.get("videoFragmentFps")))
print("  解码 %s 帧 实时 %s 缓存 %s 黑帧 %s 最长连续黑 %s 变化率 %s" % (
    dec.get("frames"), dec.get("liveFrames"), dec.get("cacheFrames"),
    dec.get("liveBlack"), dec.get("longestBlackRun"), dec.get("changedRatio")))
PY
  sleep 3
done

echo
echo "=== 汇总 ==="
python3 - "$OUT" <<'PY'
import json, os, sys
out = sys.argv[1]
rows = []
for res in ["720p", "1080p", "1440p", "2160p"]:
    p = os.path.join(out, res + ".json")
    if not os.path.exists(p):
        rows.append((res, "缺失")); continue
    d = json.load(open(p))
    st = d.get("status") or {}
    dec = d.get("decode") or {}
    rows.append((res, d.get("result"), st.get("targetFps"), st.get("fps"),
                 d.get("videoFragmentFps"), "%sx%s" % (st.get("width"), st.get("height")),
                 "%sx%s" % (st.get("sourceWidth"), st.get("sourceHeight")),
                 st.get("upscaled"), st.get("audio"), dec.get("liveBlack"),
                 dec.get("changedRatio"), "; ".join(d.get("failures") or [])))
hdr = ("档位", "结果", "目标FPS", "编码FPS", "分片到达FPS", "实际分辨率", "源尺寸", "放大", "音频", "实时黑帧", "变化率", "失败原因")
w = [max(len(str(r[i])) for r in rows + [hdr]) for i in range(len(hdr))]
print(" | ".join(str(h).ljust(w[i]) for i, h in enumerate(hdr)))
print("-+-".join("-" * x for x in w))
for r in rows:
    print(" | ".join(str(c).ljust(w[i]) for i, c in enumerate(r)))
PY
