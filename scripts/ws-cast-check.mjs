/**
 * 不依赖浏览器的观看端验证：直连 OmniLink 的 WebSocket，把 fMP4 分片原样落盘或管道给 ffmpeg。
 *
 * 用途：
 * - 验证「观看端实际收到的码流」是否含可见运动画面（黑帧 / 重复帧必须让测试失败）；
 * - 在无头浏览器受沙箱限制、无法用 CDP 驱动时，作为浏览器前的码流级验证。
 *
 * 协议：连接 /ws 后先收到 text 元信息，再收到 binary 的 ftyp+moov，之后逐帧 moof+mdat。
 *
 * 用法：
 *   node scripts/ws-cast-check.mjs --host 127.0.0.1 --port 18766 --seconds 8 --out /tmp/cast.mp4
 */

import net from 'node:net';
import crypto from 'node:crypto';
import { writeFileSync, createWriteStream } from 'node:fs';
import { spawn } from 'node:child_process';

const args = Object.fromEntries(
  process.argv.slice(2).join(' ').split('--').filter(Boolean).map(s => {
    const [k, ...v] = s.trim().split(/\s+/);
    return [k, v.join(' ') || 'true'];
  })
);
const host = args.host || '127.0.0.1';
const port = Number(args.port || 8766);
const seconds = Number(args.seconds || 8);
const key = args.key || '';
const outFile = args.out || '';
const ffmpeg = args.ffmpeg || '/Applications/Downie 4.app/Contents/Resources/ffmpeg';

const path = key ? `/ws?k=${encodeURIComponent(key)}` : '/ws';
const wsKey = crypto.randomBytes(16).toString('base64');

const sock = net.connect(port, host);
let upgraded = false;
let buf = Buffer.alloc(0);
let meta = null;
const fragments = [];
const videoFragments = [];
const audioFragments = [];
const videoSamples = [];
let firstVideoAt = 0;
let skippedCacheFragments = 0;
let collecting = false;
// ADB 模式连接后会先补发 GOP 缓存，其中包含实时流里还会再出现一遍的同一批帧。
// 不依赖时间窗口（关键帧间隔可超过窗口，导致迟迟收不到起点），改用 tfdt 去重：
// 从第一个关键帧开始收集，同一 (trackId, tfdt) 只保留第一次出现。
const seenSamples = new Set();
// 仅用于把分片归类为「GOP 缓存」或「实时」，不参与收集判定。
const CACHE_WINDOW_MS = 1500;
let initSegment = null;
let totalBytes = 0;

function sendFrame(text) {
  const p = Buffer.from(text);
  const mask = crypto.randomBytes(4);
  const header = Buffer.alloc(2);
  header[0] = 0x81;
  header[1] = 0x80 | p.length;
  const masked = Buffer.alloc(p.length);
  for (let i = 0; i < p.length; i++) masked[i] = p[i] ^ mask[i & 3];
  sock.write(Buffer.concat([header, mask, masked]));
}

sock.on('connect', () => {
  sock.write(
    `GET ${path} HTTP/1.1\r\nHost: ${host}:${port}\r\nUpgrade: websocket\r\n` +
    `Connection: Upgrade\r\nSec-WebSocket-Key: ${wsKey}\r\nSec-WebSocket-Version: 13\r\n\r\n`
  );
});

sock.on('data', d => {
  buf = Buffer.concat([buf, d]);
  if (!upgraded) {
    const i = buf.indexOf('\r\n\r\n');
    if (i < 0) return;
    const head = buf.slice(0, i).toString();
    if (!head.includes('101')) {
      console.log(JSON.stringify({ result: 'FAIL', failures: ['握手失败: ' + head.split('\r\n')[0]] }));
      process.exit(1);
    }
    upgraded = true;
    buf = buf.slice(i + 4);
  }
  while (buf.length >= 2) {
    const op = buf[0] & 0x0f;
    const masked = (buf[1] & 0x80) !== 0;
    let len = buf[1] & 0x7f;
    let off = 2;
    if (len === 126) { len = buf.readUInt16BE(2); off = 4; }
    else if (len === 127) { len = Number(buf.readBigUInt64BE(2)); off = 10; }
    if (masked) off += 4;
    if (buf.length < off + len) break;
    let payload = buf.slice(off, off + len);
    if (masked) {
      const mask = buf.slice(off - 4, off);
      payload = Buffer.from(payload);
      for (let i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
    }
    buf = buf.slice(off + len);
    if (op === 0x8) { sock.end(); return; }
    if (op === 0x1) { try { meta = JSON.parse(payload.toString()); } catch {} }
    else if (op === 0x2) {
      if (!initSegment) { initSegment = payload; return; }
      // 一个二进制消息可能含多个分片，逐个解析。
      for (const f of parseFragments(payload)) {
        const entry = { at: Date.now(), size: f.size, trackId: f.trackId, key: f.key };
        if (f.trackId === 2) {
          audioFragments.push(entry);
        } else {
          videoFragments.push(entry);
          if (firstVideoAt === 0) firstVideoAt = Date.now();
          if (!collecting && !f.key) {
            // 关键帧之前的历史分片无法独立解码，直接跳过。
            skippedCacheFragments++;
          } else {
            collecting = true;
            const sampleKey = `${f.trackId}:${f.tfdt}`;
            if (seenSamples.has(sampleKey)) {
              skippedCacheFragments++;
            } else {
              seenSamples.add(sampleKey);
              // 记录到达时间：GOP 缓存里的历史帧不代表当前投屏质量，
              // 黑帧断言只应对实时帧生效，否则启动瞬间的旧帧会误判。
              videoSamples.push({
                buf: payload.slice(f.offset, f.offset + f.size),
                at: entry.at,
                key: f.key
              });
            }
          }
        }
        fragments.push(entry);
      }
      totalBytes += payload.length;
    }
  }
});

// 在给定区间内按盒子结构定位指定类型。
function findBox(b, type, from = 0, end = b.length) {
  let i = from;
  while (i + 8 <= end) {
    const size = b.readUInt32BE(i);
    if (size < 8 || i + size > end) return -1;
    if (b.toString('latin1', i + 4, i + 8) === type) return i;
    i += size;
  }
  return -1;
}

// tfhd 是 fullbox：size(4) type(4) version/flags(4) track_ID(4)。
// 实测 Quest 3 上写出的 tfhd 为 16 字节，flags=0x00020000（default-base-is-moof）。
function readTrackIdAt(b, tfhd) {
  if (tfhd < 0 || tfhd + 16 > b.length) return 0;
  return b.readUInt32BE(tfhd + 12);
}

// tfdt 是 fullbox：size(4) type(4) version/flags(4) baseMediaDecodeTime。
// version 在 tfdt+8 的最高字节；version=1 用 8 字节时间，version=0 用 4 字节。
// Fmp4Muxer 写的是 version=1。
function readTfdtAt(b, tfdt) {
  if (tfdt < 0 || tfdt + 12 > b.length) return -1n;
  const version = b.readUInt32BE(tfdt + 8) >>> 24;
  if (version === 1) {
    if (tfdt + 20 > b.length) return -1n;
    return b.readBigUInt64BE(tfdt + 12);
  }
  return BigInt(b.readUInt32BE(tfdt + 12));
}

// trun 是 fullbox：size(4) type(4) version/flags(4) sample_count(4) data_offset(4)
// duration(4) size(4) sample_flags(4)。实测 sample_flags 在 trun+28，
// 0x02000000 表示关键帧，0x01010000 表示非关键帧（与 Fmp4Muxer 一致）。
function isKeyFrameAt(b, trun) {
  if (trun < 0 || trun + 32 > b.length) return false;
  return (b.readUInt32BE(trun + 28) & 0x02000000) !== 0;
}

/**
 * 一个 WebSocket 二进制消息可能包含多个 moof+mdat（例如 GOP 缓存批量补发）。
 * 逐个解析出每个分片的 trackId 与关键帧标志。
 *
 * 落盘范围必须同时包含 moof 与紧随其后的 mdat：只切 moof 会让 ffmpeg 把
 * trun/sample 数据当成 NAL 头，报 "Invalid NAL unit size"。
 */
function parseFragments(b) {
  const out = [];
  let i = 0;
  while (i + 8 <= b.length) {
    const size = b.readUInt32BE(i);
    const type = b.toString('latin1', i + 4, i + 8);
    if (size < 8 || i + size > b.length) break;
    if (type === 'moof') {
      const traf = findBox(b, 'traf', i + 8, i + size);
      const tfhd = traf >= 0 ? findBox(b, 'tfhd', traf + 8, traf + b.readUInt32BE(traf)) : -1;
      const trun = traf >= 0 ? findBox(b, 'trun', traf + 8, traf + b.readUInt32BE(traf)) : -1;
      const tfdt = traf >= 0 ? findBox(b, 'tfdt', traf + 8, traf + b.readUInt32BE(traf)) : -1;
      // 紧跟 moof 的就是本分片的 mdat，两者合起来才是可独立解码的一个样本。
      const mdatStart = i + size;
      let mdatSize = 0;
      if (mdatStart + 8 <= b.length && b.toString('latin1', mdatStart + 4, mdatStart + 8) === 'mdat') {
        const s = b.readUInt32BE(mdatStart);
        if (s >= 8 && mdatStart + s <= b.length) mdatSize = s;
      }
      out.push({
        offset: i,
        size: size + mdatSize,
        moofSize: size,
        mdatSize,
        trackId: readTrackIdAt(b, tfhd),
        tfdt: readTfdtAt(b, tfdt),
        key: isKeyFrameAt(b, trun)
      });
    }
    i += size;
  }
  return out;
}

sock.on('error', e => {
  console.log(JSON.stringify({ result: 'FAIL', failures: ['连接错误: ' + e.message] }));
  process.exit(1);
});

setTimeout(async () => {
  sock.end();
  const failures = [];

  // 采集端告警必须纳入判定：编码器在黑屏时仍会照常输出目标帧率，
  // 只看分片速率会把黑帧误判为投屏正常。
  let status = null;
  let statusError = null;
  try {
    const url = `http://${host}:${port}/api/status` + (key ? `?k=${encodeURIComponent(key)}` : '');
    const res = await fetch(url, { cache: 'no-store' });
    if (res.ok) status = await res.json();
    else statusError = `HTTP ${res.status}`;
  } catch (e) {
    statusError = String(e && e.message || e);
  }
  // 拿不到服务端状态就不能声称通过：黑屏告警与实测帧率都来自这个接口。
  if (!status) failures.push('未能读取服务端状态: ' + (statusError || '未知原因'));

  if (!initSegment || fragments.length === 0) {
    console.log(JSON.stringify({
      result: 'FAIL',
      failures: ['未收到媒体分片'],
      meta,
      fragments: fragments.length
    }));
    process.exit(1);
  }

  const rate = list => {
    if (list.length < 2) return 0;
    const span = (list[list.length - 1].at - list[0].at) / 1000;
    return span > 0 ? Number((list.length / span).toFixed(2)) : 0;
  };

  // 把 init + 全部视频分片拼成 fMP4，交给 ffmpeg 解码做亮度与相邻帧差断言。
  // 只保留视频分片，避免音频轨干扰帧数统计。
  const videoChunks = [initSegment];
  for (const s of videoSamples) videoChunks.push(s.buf);
  const mp4Path = outFile || '/tmp/ws-cast-check.mp4';
  writeFileSync(mp4Path, Buffer.concat(videoChunks));

  let decode = null;
  try {
    const ff = spawn(ffmpeg, [
      '-v', 'error', '-i', mp4Path,
      '-vf', 'scale=128:72', '-pix_fmt', 'gray',
      '-fps_mode', 'passthrough', '-f', 'rawvideo', 'pipe:1'
    ], { stdio: ['ignore', 'pipe', 'ignore'] });
    const parts = [];
    for await (const c of ff.stdout) parts.push(c);
    await new Promise(r => ff.on('close', r));
    const data = Buffer.concat(parts);
    const frameSize = 128 * 72;
    if (data.length && data.length % frameSize === 0) {
      let visible = 0, changed = 0, previous = null, peak = 0;
      const deltas = [];
      // 解码顺序与写入顺序一致，因此第 i 帧对应 videoSamples[i]。
      const blackRuns = [];
      let runStart = -1;
      const cacheCut = firstVideoAt + CACHE_WINDOW_MS;
      let liveFrames = 0, liveBlack = 0, cacheFrames = 0, cacheBlack = 0;
      const total = data.length / frameSize;
      for (let s = 0, idx = 0; s < data.length; s += frameSize, idx++) {
        const frame = data.slice(s, s + frameSize);
        let max = 0;
        for (const v of frame) if (v > max) max = v;
        if (max > peak) peak = max;
        const isVisible = max > 16;
        visible += isVisible ? 1 : 0;
        // 连续黑帧段：零星黑帧可能是场景本身，连续段才是采集问题。
        if (!isVisible) {
          if (runStart < 0) runStart = idx;
        } else if (runStart >= 0) {
          blackRuns.push([runStart, idx - 1]);
          runStart = -1;
        }
        const sample = videoSamples[idx];
        const isCache = sample ? sample.at <= cacheCut : false;
        if (isCache) {
          cacheFrames++;
          if (!isVisible) cacheBlack++;
        } else {
          liveFrames++;
          if (!isVisible) liveBlack++;
        }
        if (previous) {
          let sum = 0;
          for (let i = 0; i < frameSize; i++) sum += Math.abs(frame[i] - previous[i]);
          const d = sum / frameSize;
          deltas.push(d);
          changed += d > 0.15 ? 1 : 0;
        }
        previous = frame;
      }
      if (runStart >= 0) blackRuns.push([runStart, total - 1]);
      decode = {
        frames: total,
        visible,
        black: total - visible,
        changed,
        changedRatio: deltas.length ? Number((changed / deltas.length).toFixed(3)) : 0,
        peakLuma: peak,
        meanDelta: deltas.length ? Number((deltas.reduce((a, b) => a + b, 0) / deltas.length).toFixed(3)) : 0,
        liveFrames,
        liveBlack,
        cacheFrames,
        cacheBlack,
        blackRuns: blackRuns.slice(0, 12),
        longestBlackRun: blackRuns.reduce((m, r) => Math.max(m, r[1] - r[0] + 1), 0)
      };
    }
  } catch (e) {
    decode = { error: String(e.message || e) };
  }

  if (status?.blackSuspected) {
    failures.push('服务端判定采集源疑似黑屏: ' + (status.notice || '无详情'));
  }
  if (status?.notice && !status?.blackSuspected) {
    failures.push('服务端告警: ' + status.notice);
  }
  if (!decode) failures.push('解码失败');
  else if (decode.error) failures.push('解码错误: ' + decode.error);
  else {
    // 只对实时帧做黑帧断言：GOP 缓存里的历史帧可能来自投屏启动瞬间。
    if (decode.liveBlack > 0) {
      failures.push(`实时帧中有 ${decode.liveBlack} 帧为黑帧（最长连续 ${decode.longestBlackRun} 帧）`);
    }
    if (decode.liveFrames === 0) failures.push('未收到实时帧，全部为 GOP 缓存帧');
    if (decode.changedRatio < 0.5) failures.push(`仅 ${(decode.changedRatio * 100).toFixed(0)}% 相邻帧有变化，疑似重复帧`);
  }

  // 音视频分片分开统计：混在一起会把 AAC 帧算进视频帧率。
  const result = {
    result: failures.length ? 'FAIL' : 'PASS',
    failures,
    meta,
    status: status ? {
      running: status.running,
      source: status.source,
      width: status.width,
      height: status.height,
      sourceWidth: status.sourceWidth,
      sourceHeight: status.sourceHeight,
      upscaled: status.upscaled,
      fps: status.fps,
      targetFps: status.targetFps,
      meetsTargetFps: status.meetsTargetFps,
      maxFps: status.maxFps,
      audio: status.audio,
      blackSuspected: status.blackSuspected,
      notice: status.notice
    } : null,
    statusError,
    videoFragments: videoFragments.length,
    audioFragments: audioFragments.length,
    collectedFragments: videoSamples.length,
    skippedCacheFragments,
    videoFragmentFps: rate(videoFragments),
    audioFragmentFps: rate(audioFragments),
    decode,
    mp4: mp4Path,
    seconds: Number(((fragments[fragments.length - 1].at - fragments[0].at) / 1000).toFixed(2)),
    note: '分片速率是码流到达速率，不等于浏览器呈现帧率'
  };
  console.log(JSON.stringify(result));
  process.exit(failures.length ? 1 : 0);
}, seconds * 1000);
