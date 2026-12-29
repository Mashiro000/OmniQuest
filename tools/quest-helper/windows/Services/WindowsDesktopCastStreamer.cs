using System.Buffers.Binary;
using System.Diagnostics;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;

namespace OmniQuestCompanion.Services;

/// <summary>
/// Per-slot Windows desktop / single-window low-latency video + audio streamer.
/// Wire-compatible with OmniLink Quest DesktopCastWindowActivity:
///   1. Quest connects to streamPort, sends {"type":"stream_auth","deviceId":"...","token":"..."}\n
///   2. Host replies {"type":"stream_ready","width":W,"height":H,"fps":F,"codec":"hevc"|"h264","sampleRate":48000,"channels":2}\n
///   3. Binary packets: [uint32BE len][int64BE ptsUs][uint8 flags][payload]
///      flags bit 0 (0x01) = video keyframe (IDR + VPS/SPS/PPS)
///      flags bit 7 (0x80) = 48kHz stereo 16-bit PCM audio
/// </summary>
public sealed class WindowsDesktopCastStreamer : IDisposable
{
    public sealed record CastInfo(
        int StreamPort,
        int Width,
        int Height,
        int Fps,
        string Codec,
        bool AudioEnabled,
        string AudioMode,
        int DisplayId,
        int WindowId,
        string DisplayName);

    private readonly object _lock = new();
    private TcpListener? _listener;
    private TcpClient? _client;
    private NetworkStream? _stream;
    private readonly SemaphoreSlim _writeLock = new(1, 1);
    private Process? _ffmpegProcess;
    public int ActiveWindowId { get; private set; }
    private WindowsAudioController? _audioController;
    private CancellationTokenSource? _cts;
    private readonly Stopwatch _clock = Stopwatch.StartNew();

    private string _expectedDeviceId = "";
    private string _expectedToken = "";
    private int _targetLeft;
    private int _targetTop;
    private int _targetWidth = 1920;
    private int _targetHeight = 1080;
    private int _outWidth = 1920;
    private int _outHeight = 1080;
    private int _fps = 60;
    private string _activeCodec = "h264";
    private string _audioMode = "headset";
    private bool _running;

    public Action<string>? OnError;

    public async Task<CastInfo> StartAsync(
        string deviceId,
        string token,
        int maxWidth,
        int maxHeight,
        int fps,
        int bitrateMbps,
        string codec,
        bool showCursor,
        string audioMode,
        WindowsDisplayInfo? display,
        WindowsWindowInfo? window)
    {
        Stop();

        var ffmpegPath = FindFfmpegExecutable()
            ?? throw new InvalidOperationException("未找到 ffmpeg.exe。请将 ffmpeg.exe 放到小帮手目录（或 ffmpeg\\ffmpeg.exe）或加入系统 PATH。");

        _expectedDeviceId = deviceId;
        _expectedToken = token;
        _fps = Math.Clamp(fps, 15, 120);
        _audioMode = audioMode;

        string displayName;
        int displayId = 0;
        int windowId = 0;
        if (window is not null)
        {
            _targetLeft = window.Left;
            _targetTop = window.Top;
            _targetWidth = Math.Max(320, window.Width);
            _targetHeight = Math.Max(240, window.Height);
            ActiveWindowId = windowId = window.WindowId;
            displayName = $"{window.AppName} - {window.Title}";
        }
        else if (display is not null)
        {
            _targetLeft = display.Left;
            _targetTop = display.Top;
            _targetWidth = Math.Max(320, display.Width);
            _targetHeight = Math.Max(240, display.Height);
            displayId = display.Id;
            displayName = display.Name;
        }
        else
        {
            _targetLeft = 0;
            _targetTop = 0;
            _targetWidth = 1920;
            _targetHeight = 1080;
            displayName = "Windows 桌面";
        }

        (_outWidth, _outHeight) = ComputeOutputSize(_targetWidth, _targetHeight, maxWidth, maxHeight);
        var (encoderName, resolvedCodec) = SelectBestEncoder(ffmpegPath, codec);
        _activeCodec = resolvedCodec;

        var listener = new TcpListener(IPAddress.Any, 0);
        listener.Start();
        int port = ((IPEndPoint)listener.LocalEndpoint).Port;

        _listener = listener;
        _cts = new CancellationTokenSource();
        _running = true;
        _clock.Restart();

        _ = AcceptAndStreamLoopAsync(
            listener,
            ffmpegPath,
            encoderName,
            resolvedCodec,
            Math.Clamp(bitrateMbps, 4, 40),
            showCursor,
            display,
            window,
            _cts.Token);

        return await Task.FromResult(new CastInfo(
            StreamPort: port,
            Width: _outWidth,
            Height: _outHeight,
            Fps: _fps,
            Codec: resolvedCodec,
            AudioEnabled: audioMode != "computer",
            AudioMode: audioMode,
            DisplayId: displayId,
            WindowId: windowId,
            DisplayName: displayName));
    }

    public void UpdateAudioMode(string mode)
    {
        _audioMode = mode;
        _audioController?.UpdateAudioMode(mode);
    }

    public void InjectPointer(string action, double x, double y, int button, double dx, double dy, bool relative)
    {
        WindowsInputInjector.InjectPointer(
            action, x, y, button, dx, dy, relative,
            _targetLeft, _targetTop, _targetWidth, _targetHeight);
    }

    public void Stop()
    {
        lock (_lock)
        {
            _running = false;
            try { _cts?.Cancel(); } catch { }
            _cts = null;

            try { _audioController?.Stop(); } catch { }
            _audioController = null;

            if (_ffmpegProcess is not null)
            {
                try { if (!_ffmpegProcess.HasExited) _ffmpegProcess.Kill(entireProcessTree: true); } catch { }
                try { _ffmpegProcess.Dispose(); } catch { }
                _ffmpegProcess = null;
            }

            try { _stream?.Close(); } catch { }
            _stream = null;
            try { _client?.Close(); } catch { }
            _client = null;
            try { _listener?.Stop(); } catch { }
            _listener = null;
        }
    }

    public void Dispose() => Stop();

    private async Task AcceptAndStreamLoopAsync(
        TcpListener listener,
        string ffmpegPath,
        string encoderName,
        string codec,
        int bitrateMbps,
        bool showCursor,
        WindowsDisplayInfo? display,
        WindowsWindowInfo? window,
        CancellationToken token)
    {
        try
        {
            var client = await listener.AcceptTcpClientAsync(token);
            client.NoDelay = true;
            client.SendBufferSize = 512 * 1024;
            _client = client;
            var netStream = client.GetStream();
            _stream = netStream;

            // 1. Read stream_auth JSON line
            var authLine = await ReadAsciiLineAsync(netStream, token);
            if (string.IsNullOrEmpty(authLine))
            {
                Stop();
                return;
            }
            using (var doc = JsonDocument.Parse(authLine))
            {
                var root = doc.RootElement;
                var type = root.TryGetProperty("type", out var tp) ? tp.GetString() : "";
                var devId = root.TryGetProperty("deviceId", out var dp) ? dp.GetString() : "";
                var tok = root.TryGetProperty("token", out var kp) ? kp.GetString() : "";
                if (type != "stream_auth" || devId != _expectedDeviceId || tok != _expectedToken)
                {
                    Stop();
                    return;
                }
            }

            // 2. Send stream_ready
            var readyJson = JsonSerializer.Serialize(new Dictionary<string, object?>
            {
                ["type"] = "stream_ready",
                ["width"] = _outWidth,
                ["height"] = _outHeight,
                ["fps"] = _fps,
                ["codec"] = codec,
                ["sampleRate"] = 48000,
                ["channels"] = 2
            }) + "\n";
            var readyBytes = Encoding.UTF8.GetBytes(readyJson);
            await netStream.WriteAsync(readyBytes, token);
            await netStream.FlushAsync(token);

            // 3. Start WASAPI Loopback audio if enabled (slot 0)
            if (_audioMode != "computer")
            {
                var audio = new WindowsAudioController();
                _audioController = audio;
                audio.Start(_audioMode, (pcm, len) =>
                {
                    if (!_running || token.IsCancellationRequested) return;
                    long ptsUs = (long)(_clock.Elapsed.TotalMilliseconds * 1000.0);
                    _ = SendPacketAsync(pcm, len, ptsUs, 0x80, token);
                });
            }

            // 4. Start FFmpeg low-latency hardware capture + encode to stdout Annex-B
            var args = BuildFfmpegArgs(encoderName, codec, bitrateMbps, showCursor, display, window);
            var psi = new ProcessStartInfo
            {
                FileName = ffmpegPath,
                Arguments = args,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                UseShellExecute = false,
                CreateNoWindow = true
            };
            var proc = Process.Start(psi) ?? throw new InvalidOperationException("无法启动 ffmpeg 进程");
            _ffmpegProcess = proc;

            // Drain stderr so FFmpeg never blocks
            _ = Task.Run(async () =>
            {
                try
                {
                    while (!proc.StandardError.EndOfStream && !token.IsCancellationRequested)
                    {
                        await proc.StandardError.ReadLineAsync(token);
                    }
                }
                catch { }
            }, token);

            // 5. Parse Annex-B NALUs from stdout and push framed packets
            await PumpAnnexBStreamAsync(proc.StandardOutput.BaseStream, codec == "hevc", token);
        }
        catch (OperationCanceledException)
        {
        }
        catch (Exception ex)
        {
            if (_running) OnError?.Invoke(ex.Message);
        }
        finally
        {
            Stop();
        }
    }

    private async Task PumpAnnexBStreamAsync(Stream input, bool isHevc, CancellationToken token)
    {
        var readBuf = new byte[128 * 1024];
        var pending = new MemoryStream(256 * 1024);
        var frameBuf = new MemoryStream(256 * 1024);
        bool frameIsKey = false;
        bool frameHasVcl = false;

        while (!token.IsCancellationRequested && _running)
        {
            int n = await input.ReadAsync(readBuf, token);
            if (n <= 0) break;

            pending.Write(readBuf, 0, n);
            var data = pending.GetBuffer();
            int len = (int)pending.Length;

            var startOffsets = FindStartCodes(data, len);
            if (startOffsets.Count < 2) continue;

            for (int i = 0; i < startOffsets.Count - 1; i++)
            {
                int nalStart = startOffsets[i];
                int nalEnd = startOffsets[i + 1];
                int scLen = (nalStart + 3 < nalEnd && data[nalStart] == 0 && data[nalStart + 1] == 0 && data[nalStart + 2] == 0 && data[nalStart + 3] == 1) ? 4 : 3;
                if (nalStart + scLen >= nalEnd) continue;

                byte header = data[nalStart + scLen];
                var (isParamSet, isIdr, isVcl) = ClassifyNal(header, isHevc);

                // If we already accumulated a complete VCL frame and a new frame/param-set starts, flush previous
                if (frameHasVcl && (isParamSet || isVcl))
                {
                    await FlushFrameAsync(frameBuf, frameIsKey, token);
                    frameIsKey = false;
                    frameHasVcl = false;
                }

                frameBuf.Write(data, nalStart, nalEnd - nalStart);
                if (isIdr) frameIsKey = true;
                if (isVcl) frameHasVcl = true;
            }

            // Retain the last incomplete NALU in pending
            int tailStart = startOffsets[^1];
            int tailLen = len - tailStart;
            if (tailStart > 0)
            {
                Buffer.BlockCopy(data, tailStart, data, 0, tailLen);
                pending.SetLength(tailLen);
                pending.Position = tailLen;
            }
        }
    }

    private async Task FlushFrameAsync(MemoryStream frameBuf, bool isKey, CancellationToken token)
    {
        int size = (int)frameBuf.Length;
        if (size <= 0) return;
        var payload = frameBuf.ToArray();
        frameBuf.SetLength(0);
        long ptsUs = (long)(_clock.Elapsed.TotalMilliseconds * 1000.0);
        await SendPacketAsync(payload, size, ptsUs, isKey ? (byte)0x01 : (byte)0x00, token);
    }

    private async Task SendPacketAsync(byte[] payload, int length, long ptsUs, byte flags, CancellationToken token)
    {
        var netStream = _stream;
        if (netStream is null || !_running) return;

        var header = new byte[13];
        BinaryPrimitives.WriteInt32BigEndian(header.AsSpan(0, 4), length);
        BinaryPrimitives.WriteInt64BigEndian(header.AsSpan(4, 8), ptsUs);
        header[12] = flags;

        await _writeLock.WaitAsync(token);
        try
        {
            await netStream.WriteAsync(header, token);
            await netStream.WriteAsync(payload.AsMemory(0, length), token);
        }
        finally
        {
            _writeLock.Release();
        }
    }

    private string BuildFfmpegArgs(
        string encoder,
        string codec,
        int bitrateMbps,
        bool showCursor,
        WindowsDisplayInfo? display,
        WindowsWindowInfo? window)
    {
        int gop = _fps * 6;
        int maxRate = (int)Math.Round(bitrateMbps * 1.4);
        string drawMouse = showCursor ? "1" : "0";

        string inputArgs;
        if (window is not null)
        {
            var escapedTitle = window.Title.Replace("\"", "\\\"");
            inputArgs = $"-f gdigrab -framerate {_fps} -draw_mouse {drawMouse} -i \"title={escapedTitle}\"";
        }
        else
        {
            inputArgs = $"-f gdigrab -framerate {_fps} -draw_mouse {drawMouse} -offset_x {_targetLeft} -offset_y {_targetTop} -video_size {_targetWidth}x{_targetHeight} -i desktop";
        }

        string scaleFilter = (_outWidth != _targetWidth || _outHeight != _targetHeight)
            ? $"-vf \"scale={_outWidth}:{_outHeight}:flags=lanczos,format=nv12\""
            : "-vf \"format=nv12\"";

        string encOpts = encoder switch
        {
            "hevc_nvenc" or "h264_nvenc" =>
                $"-c:v {encoder} -preset p1 -tune ull -rc cbr -b:v {bitrateMbps}M -maxrate {maxRate}M -bufsize {bitrateMbps}M -g {gop} -bf 0 -zerolatency 1",
            "hevc_qsv" or "h264_qsv" =>
                $"-c:v {encoder} -preset veryfast -low_power 1 -b:v {bitrateMbps}M -maxrate {maxRate}M -bufsize {bitrateMbps}M -g {gop} -bf 0",
            "hevc_amf" or "h264_amf" =>
                $"-c:v {encoder} -usage ultralowlatency -quality speed -b:v {bitrateMbps}M -maxrate {maxRate}M -g {gop} -bf 0",
            "hevc_mf" or "h264_mf" =>
                $"-c:v {encoder} -rate_control cbr -b:v {bitrateMbps}M -g {gop}",
            _ =>
                $"-c:v libx264 -preset ultrafast -tune zerolatency -b:v {bitrateMbps}M -maxrate {maxRate}M -bufsize {bitrateMbps}M -g {gop} -bf 0 -pix_fmt yuv420p"
        };

        string outFmt = codec == "hevc" ? "hevc" : "h264";
        return $"-hide_banner -loglevel error -fflags nobuffer -flags low_delay {inputArgs} {scaleFilter} {encOpts} -f {outFmt} pipe:1";
    }

    private static (string encoder, string codec) SelectBestEncoder(string ffmpegPath, string preferredCodec)
    {
        bool wantHevc = string.Equals(preferredCodec, "hevc", StringComparison.OrdinalIgnoreCase);
        var available = QueryEncoders(ffmpegPath);

        if (wantHevc)
        {
            foreach (var enc in new[] { "hevc_nvenc", "hevc_qsv", "hevc_amf", "hevc_mf" })
            {
                if (available.Contains(enc)) return (enc, "hevc");
            }
        }
        foreach (var enc in new[] { "h264_nvenc", "h264_qsv", "h264_amf", "h264_mf", "libx264" })
        {
            if (available.Contains(enc)) return (enc, "h264");
        }
        return ("libx264", "h264");
    }

    private static HashSet<string> _cachedEncoders = new(StringComparer.OrdinalIgnoreCase);

    private static HashSet<string> QueryEncoders(string ffmpegPath)
    {
        if (_cachedEncoders.Count > 0) return _cachedEncoders;
        var found = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        try
        {
            using var p = Process.Start(new ProcessStartInfo
            {
                FileName = ffmpegPath,
                Arguments = "-hide_banner -encoders",
                RedirectStandardOutput = true,
                UseShellExecute = false,
                CreateNoWindow = true
            });
            if (p is not null)
            {
                var output = p.StandardOutput.ReadToEnd();
                p.WaitForExit(3000);
                foreach (var name in new[] { "hevc_nvenc", "h264_nvenc", "hevc_qsv", "h264_qsv", "hevc_amf", "h264_amf", "hevc_mf", "h264_mf", "libx264" })
                {
                    if (output.Contains(name, StringComparison.OrdinalIgnoreCase)) found.Add(name);
                }
            }
        }
        catch { }
        _cachedEncoders = found;
        return found;
    }

    private static string? FindFfmpegExecutable()
    {
        var baseDir = AppContext.BaseDirectory;
        var candidates = new[]
        {
            Path.Combine(baseDir, "ffmpeg.exe"),
            Path.Combine(baseDir, "ffmpeg", "ffmpeg.exe"),
            Path.Combine(baseDir, "resources", "ffmpeg", "ffmpeg.exe")
        };
        foreach (var c in candidates)
        {
            if (File.Exists(c)) return c;
        }
        // Check PATH
        var pathEnv = Environment.GetEnvironmentVariable("PATH") ?? "";
        foreach (var dir in pathEnv.Split(Path.PathSeparator, StringSplitOptions.RemoveEmptyEntries))
        {
            var full = Path.Combine(dir.Trim(), "ffmpeg.exe");
            if (File.Exists(full)) return full;
        }
        return null;
    }

    private static (int w, int h) ComputeOutputSize(int srcW, int srcH, int maxW, int maxH)
    {
        int w = srcW;
        int h = srcH;
        if (maxW > 0 && maxH > 0)
        {
            double scale = Math.Min(1.0, Math.Min((double)maxW / srcW, (double)maxH / srcH));
            w = (int)Math.Round(srcW * scale);
            h = (int)Math.Round(srcH * scale);
        }
        w = Math.Max(320, w & ~1);
        h = Math.Max(240, h & ~1);
        return (w, h);
    }

    private static List<int> FindStartCodes(byte[] buf, int len)
    {
        var list = new List<int>(16);
        int i = 0;
        while (i <= len - 3)
        {
            if (buf[i] == 0 && buf[i + 1] == 0)
            {
                if (buf[i + 2] == 1)
                {
                    list.Add(i);
                    i += 3;
                    continue;
                }
                if (i <= len - 4 && buf[i + 2] == 0 && buf[i + 3] == 1)
                {
                    list.Add(i);
                    i += 4;
                    continue;
                }
            }
            i++;
        }
        return list;
    }

    private static (bool isParamSet, bool isIdr, bool isVcl) ClassifyNal(byte header, bool isHevc)
    {
        if (isHevc)
        {
            int nalType = (header >> 1) & 0x3F;
            bool param = nalType is 32 or 33 or 34; // VPS, SPS, PPS
            bool idr = nalType is 19 or 20 or 21;   // IDR_W_RADL, IDR_N_LP, CRA
            bool vcl = nalType <= 31;
            return (param, idr, vcl);
        }
        else
        {
            int nalType = header & 0x1F;
            bool param = nalType is 7 or 8; // SPS, PPS
            bool idr = nalType == 5;        // IDR slice
            bool vcl = nalType is >= 1 and <= 5;
            return (param, idr, vcl);
        }
    }

    private static async Task<string?> ReadAsciiLineAsync(Stream s, CancellationToken token)
    {
        var sb = new StringBuilder(128);
        var b = new byte[1];
        while (!token.IsCancellationRequested)
        {
            int n = await s.ReadAsync(b, token);
            if (n <= 0) return sb.Length == 0 ? null : sb.ToString();
            if (b[0] == (byte)'\n') return sb.ToString();
            if (b[0] != (byte)'\r') sb.Append((char)b[0]);
            if (sb.Length > 8192) return sb.ToString();
        }
        return null;
    }
}
