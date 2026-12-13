/**
 * 用无头 Chromium/Edge 打开 OmniLink 观看页，测量浏览器侧的真实表现。
 *
 * 测量项（都不依赖网页自己上报的目标值）：
 * - 呈现帧数：video.getVideoPlaybackQuality() 的 totalVideoFrames 增量；
 * - 丢帧：droppedVideoFrames；
 * - 缓冲：video.buffered 末端与 currentTime 的差；
 * - 画面亮度：把当前帧画到 canvas 取缩略图最大亮度，黑帧即判失败；
 * - 画面变化：相邻两次采样的缩略图平均绝对差，确认是真实运动而非重复帧。
 *
 * 用法：
 *   node scripts/browser-cast-check.mjs --url http://127.0.0.1:18766 --seconds 10
 */

import { spawn } from 'node:child_process';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const args = Object.fromEntries(
  process.argv.slice(2).join(' ').split('--').filter(Boolean).map(s => {
    const [k, ...v] = s.trim().split(/\s+/);
    return [k, v.join(' ') || 'true'];
  })
);
const url = args.url || 'http://127.0.0.1:18766';
const seconds = Number(args.seconds || 10);
const browserPath = args.browser ||
  '/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge';
const port = Number(args.port || 9333);

const profile = mkdtempSync(join(tmpdir(), 'castcheck-'));
const browser = spawn(browserPath, [
  '--headless=new',
  `--remote-debugging-port=${port}`,
  `--user-data-dir=${profile}`,
  '--no-first-run',
  '--autoplay-policy=no-user-gesture-required',
  '--disable-background-timer-throttling',
  '--disable-renderer-backgrounding',
  '--disable-backgrounding-occluded-windows',
  '--window-size=1600,900',
  'about:blank'
], { stdio: 'ignore' });

const sleep = ms => new Promise(r => setTimeout(r, ms));

async function findTarget() {
  for (let i = 0; i < 60; i++) {
    try {
      const res = await fetch(`http://127.0.0.1:${port}/json/list`);
      const targets = await res.json();
      const page = targets.find(t => t.type === 'page');
      if (page) return page;
    } catch { /* 浏览器还没起来 */ }
    await sleep(250);
  }
  throw new Error('无法连接浏览器调试端口');
}

async function main() {
  const target = await findTarget();
  const ws = new WebSocket(target.webSocketDebuggerUrl);
  await new Promise((res, rej) => { ws.onopen = res; ws.onerror = rej; });

  let nextId = 1;
  const pending = new Map();
  ws.onmessage = ev => {
    const msg = JSON.parse(ev.data);
    if (msg.id && pending.has(msg.id)) {
      const resolve = pending.get(msg.id);
      pending.delete(msg.id);
      resolve(msg);
    }
  };
  // 每个调用都带超时：页面导航或媒体卡住时不能让整条测量挂死。
  const send = (method, params = {}, timeoutMs = 15000) => new Promise((resolve, reject) => {
    const id = nextId++;
    const timer = setTimeout(() => {
      pending.delete(id);
      reject(new Error(`${method} 超时 ${timeoutMs}ms`));
    }, timeoutMs);
    pending.set(id, msg => {
      clearTimeout(timer);
      resolve(msg);
    });
    ws.send(JSON.stringify({ id, method, params }));
  });
  const evaluate = async expression => {
    const r = await send('Runtime.evaluate',
      { expression, returnByValue: true, awaitPromise: true }, 8000);
    if (r.result?.exceptionDetails) {
      throw new Error(r.result.exceptionDetails.exception?.description || 'evaluate failed');
    }
    return r.result?.result?.value;
  };

  await send('Page.enable');
  await send('Runtime.enable');
  await send('Page.navigate', { url });
  await sleep(2500);

  // 采样函数：返回呈现帧数、丢帧、缓冲、亮度与缩略图（供相邻帧差分）。
  const probe = `
    (async () => {
      const v = document.querySelector('video');
      if (!v) return { error: 'no video element' };
      const q = v.getVideoPlaybackQuality();
      const c = document.createElement('canvas');
      c.width = 128; c.height = 72;
      const ctx = c.getContext('2d', { willReadFrequently: true });
      let thumb = null, peak = 0;
      try {
        ctx.drawImage(v, 0, 0, 128, 72);
        const d = ctx.getImageData(0, 0, 128, 72).data;
        thumb = [];
        for (let i = 0; i < d.length; i += 4) {
          const y = (d[i] * 299 + d[i + 1] * 587 + d[i + 2] * 114) / 1000;
          thumb.push(y);
          if (y > peak) peak = y;
        }
      } catch (e) { return { error: 'drawImage failed: ' + e.message }; }
      const end = v.buffered.length ? v.buffered.end(v.buffered.length - 1) : 0;
      return {
        frames: q.totalVideoFrames,
        dropped: q.droppedVideoFrames,
        currentTime: v.currentTime,
        bufferMs: Math.round((end - v.currentTime) * 1000),
        readyState: v.readyState,
        paused: v.paused,
        width: v.videoWidth,
        height: v.videoHeight,
        peak: Math.round(peak),
        thumb
      };
    })()
  `;

  const samples = [];
  const probeErrors = [];
  const started = Date.now();
  while (Date.now() - started < seconds * 1000) {
    try {
      const s = await evaluate(probe);
      if (s && !s.error) samples.push({ ...s, at: Date.now() });
      else if (s?.error) probeErrors.push(s.error);
    } catch (e) {
      // 单次采样失败（页面导航、媒体元素尚未就绪）不应中断整轮测量。
      probeErrors.push(String(e.message || e));
    }
    await sleep(500);
  }

  ws.close();
  browser.kill();
  try { rmSync(profile, { recursive: true, force: true }); } catch {}

  if (samples.length < 2) {
    const text = JSON.stringify({
      result: 'FAIL',
      failures: ['浏览器未取到视频帧'],
      samples: samples.length,
      probeErrors: probeErrors.slice(0, 5)
    });
    if (args.out) {
      const { writeFileSync } = await import('node:fs');
      writeFileSync(args.out, text + '\n');
    }
    process.stdout.write(text + '\n', () => process.exit(1));
    return;
  }

  const first = samples[0];
  const last = samples[samples.length - 1];
  const elapsed = (last.at - first.at) / 1000;
  const presentedFps = (last.frames - first.frames) / elapsed;
  const droppedFps = (last.dropped - first.dropped) / elapsed;
  const buffers = samples.map(s => s.bufferMs);
  const peaks = samples.map(s => s.peak);
  const darkSamples = peaks.filter(p => p <= 16).length;

  // 相邻采样的缩略图差分：确认画面确实在动，而不是重复帧。
  const deltas = [];
  for (let i = 1; i < samples.length; i++) {
    const a = samples[i - 1].thumb, b = samples[i].thumb;
    if (!a || !b) continue;
    let sum = 0;
    for (let k = 0; k < a.length; k++) sum += Math.abs(a[k] - b[k]);
    deltas.push(sum / a.length);
  }
  const changedSamples = deltas.filter(d => d > 0.15).length;

  const failures = [];
  if (darkSamples > 0) failures.push(`${darkSamples}/${samples.length} 次采样为黑帧`);
  if (deltas.length && changedSamples / deltas.length < 0.5) {
    failures.push(`仅 ${(changedSamples / deltas.length * 100).toFixed(0)}% 的相邻采样有变化，疑似重复帧`);
  }
  if (presentedFps < 1) failures.push('浏览器未呈现新帧');

  const result = {
    result: failures.length ? 'FAIL' : 'PASS',
    failures,
    url,
    seconds: Number(elapsed.toFixed(2)),
    videoSize: `${last.width}x${last.height}`,
    presentedFps: Number(presentedFps.toFixed(2)),
    droppedFps: Number(droppedFps.toFixed(2)),
    framesPresented: last.frames - first.frames,
    bufferMsMin: Math.min(...buffers),
    bufferMsMax: Math.max(...buffers),
    bufferMsMean: Math.round(buffers.reduce((a, b) => a + b, 0) / buffers.length),
    peakLumaMin: Math.min(...peaks),
    changedSampleRatio: deltas.length ? Number((changedSamples / deltas.length).toFixed(2)) : 0,
    samples: samples.length
  };
  const text = JSON.stringify(result, null, 2);
  if (args.out) {
    const { writeFileSync } = await import('node:fs');
    writeFileSync(args.out, text + '\n');
  }
  process.stdout.write(text + '\n', () => process.exit(failures.length ? 1 : 0));
}

main().catch(async err => {
  const text = JSON.stringify({ result: 'FAIL', failures: [String(err.message || err)] });
  if (args.out) {
    try {
      const { writeFileSync } = await import('node:fs');
      writeFileSync(args.out, text + '\n');
    } catch {}
  }
  try { browser.kill(); } catch {}
  try { rmSync(profile, { recursive: true, force: true }); } catch {}
  process.stdout.write(text + '\n', () => process.exit(1));
});
