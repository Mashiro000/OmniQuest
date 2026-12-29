using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;
using NAudio.CoreAudioApi;
using NAudio.Wave;

namespace OmniQuestCompanion.Services;

/// <summary>
/// Receives 48kHz mono 16-bit PCM microphone audio from Quest 3 over TCP
/// and routes it to a virtual audio loopback render device (e.g., VB-Cable "CABLE Input" / VoiceMeeter)
/// so Windows apps can select "CABLE Output" as a real system microphone.
/// </summary>
public sealed class WindowsMicReceiver : IDisposable
{
    public sealed record StartResult(int Port, string OutputDeviceName, bool HasVirtualMic, string Message);

    private readonly Func<string, string, bool> _tokenValidator;
    private TcpListener? _listener;
    private TcpClient? _client;
    private CancellationTokenSource? _cts;
    private WasapiOut? _wasapiOut;
    private BufferedWaveProvider? _waveBuffer;

    public WindowsMicReceiver(Func<string, string, bool> tokenValidator)
    {
        _tokenValidator = tokenValidator;
    }

    public Task<StartResult> StartAsync(int sampleRate = 48000, int channels = 1)
    {
        Stop();

        var virtualDevice = FindVirtualAudioOutputDevice();
        bool hasVirtual = virtualDevice is not null;
        string devName = virtualDevice?.FriendlyName ?? "未检测到虚拟声卡";

        if (virtualDevice is not null)
        {
            var format = new WaveFormat(sampleRate, 16, Math.Clamp(channels, 1, 2));
            _waveBuffer = new BufferedWaveProvider(format)
            {
                BufferDuration = TimeSpan.FromMilliseconds(200),
                DiscardOnBufferOverflow = true
            };
            _wasapiOut = new WasapiOut(virtualDevice, AudioClientShareMode.Shared, true, 25);
            _wasapiOut.Init(_waveBuffer);
            _wasapiOut.Play();
        }

        var listener = new TcpListener(IPAddress.Any, 0);
        listener.Start();
        int port = ((IPEndPoint)listener.LocalEndpoint).Port;
        _listener = listener;
        _cts = new CancellationTokenSource();
        _ = AcceptLoopAsync(listener, _cts.Token);

        string msg = hasVirtual
            ? $"已启用头显麦克风 → {devName}（在通话/系统设置输入选择对应虚拟麦克风即可）"
            : "已建立麦克风通道，但 Windows 尚未安装虚拟声卡（推荐安装 VB-Cable 后重启小帮手）";

        return Task.FromResult(new StartResult(port, devName, hasVirtual, msg));
    }

    public void Stop()
    {
        try { _cts?.Cancel(); } catch { }
        _cts = null;
        try { _client?.Close(); } catch { }
        _client = null;
        try { _listener?.Stop(); } catch { }
        _listener = null;
        try { _wasapiOut?.Stop(); } catch { }
        try { _wasapiOut?.Dispose(); } catch { }
        _wasapiOut = null;
        _waveBuffer = null;
    }

    public void Dispose() => Stop();

    private async Task AcceptLoopAsync(TcpListener listener, CancellationToken token)
    {
        try
        {
            var client = await listener.AcceptTcpClientAsync(token);
            client.NoDelay = true;
            _client = client;
            using var stream = client.GetStream();

            var authLine = await ReadAsciiLineAsync(stream, token);
            if (string.IsNullOrEmpty(authLine)) return;
            using (var doc = JsonDocument.Parse(authLine))
            {
                var root = doc.RootElement;
                var type = root.TryGetProperty("type", out var tp) ? tp.GetString() : "";
                var devId = root.TryGetProperty("deviceId", out var dp) ? dp.GetString() ?? "" : "";
                var tok = root.TryGetProperty("token", out var kp) ? kp.GetString() ?? "" : "";
                if (type != "mic_auth" || !_tokenValidator(devId, tok)) return;
            }

            var okBytes = Encoding.UTF8.GetBytes("{\"type\":\"mic_ready\"}\n");
            await stream.WriteAsync(okBytes, token);
            await stream.FlushAsync(token);

            var buf = new byte[4096];
            while (!token.IsCancellationRequested)
            {
                int n = await stream.ReadAsync(buf, token);
                if (n <= 0) break;
                _waveBuffer?.AddSamples(buf, 0, n);
            }
        }
        catch { }
    }

    private static MMDevice? FindVirtualAudioOutputDevice()
    {
        try
        {
            using var enumerator = new MMDeviceEnumerator();
            var keywords = new[] { "cable input", "vb-audio", "voicemeeter", "virtual", "omniquest" };
            foreach (var dev in enumerator.EnumerateAudioEndPoints(DataFlow.Render, DeviceState.Active))
            {
                var lower = dev.FriendlyName.ToLowerInvariant();
                if (keywords.Any(k => lower.Contains(k)))
                {
                    return dev;
                }
            }
        }
        catch { }
        return null;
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
            if (sb.Length > 4096) return sb.ToString();
        }
        return null;
    }
}
