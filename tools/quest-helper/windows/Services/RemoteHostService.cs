using System.Collections.Concurrent;
using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Security.Principal;
using System.Text;
using System.Text.Json;

namespace OmniQuestCompanion.Services;

public sealed class RemoteHostService
{
    private const int DiscoveryUdpPort = 45881;

    private sealed class TrustedDeviceRecord
    {
        public string DeviceId { get; set; } = "";
        public string DeviceName { get; set; } = "Quest 头显";
        public string Token { get; set; } = "";
        public long PairedAtMs { get; set; }
    }

    private sealed class PersistedState
    {
        public string HostId { get; set; } = "";
        public bool AutoBroadcast { get; set; } = true;
        public List<TrustedDeviceRecord> TrustedDevices { get; set; } = new();
    }

    private sealed class PeerSession
    {
        public Guid Id { get; } = Guid.NewGuid();
        public TcpClient Client { get; }
        public StreamWriter Writer { get; }
        public SemaphoreSlim WriteLock { get; } = new(1, 1);
        public string DeviceId { get; set; } = "";
        public string DeviceName { get; set; } = "Quest 头显";
        public bool IsPaired { get; set; }
        public WindowsDesktopCastStreamer? MainCast;

        public PeerSession(TcpClient client)
        {
            Client = client;
            Writer = new StreamWriter(client.GetStream(), new UTF8Encoding(false))
            {
                AutoFlush = true,
                NewLine = "\n"
            };
        }
    }

    public bool IsBroadcasting { get; private set; }
    public int Port { get; private set; } = 45880;
    public string PairingCode { get; private set; } = GenerateCode();
    public string LocalIp { get; private set; } = DetectLocalIp();
    public string HostName { get; } = Environment.MachineName;
    public string HostId { get; }
    public string OsVersion { get; } = Environment.OSVersion.VersionString;
    public bool IsElevated { get; } = DetectIsElevated();
    public string StatusText { get; private set; } = "未开启局域网广播";

    private readonly string _statePath;
    private readonly object _storeLock = new();
    private readonly Dictionary<string, TrustedDeviceRecord> _trustedDevices = new();
    private readonly ConcurrentDictionary<Guid, PeerSession> _peers = new();
    private readonly ConcurrentDictionary<int, WindowsDesktopCastStreamer> _castStreamers = new();
    private readonly WindowsVirtualDisplayManager _virtualDisplayManager = new();
    private WindowsMicReceiver? _micReceiver;
    private int _lastActiveSlot;
    private bool _autoBroadcast = true;

    private TcpListener? _listener;
    private UdpClient? _udpDiscovery;
    private CancellationTokenSource? _cts;

    public event Action? StateChanged;

    public RemoteHostService()
    {
        var appData = Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData);
        var dir = Path.Combine(appData, "OmniQuestCompanion");
        Directory.CreateDirectory(dir);
        _statePath = Path.Combine(dir, "trusted_devices.json");

        var loaded = LoadState(_statePath);
        if (string.IsNullOrWhiteSpace(loaded.HostId))
        {
            loaded.HostId = Guid.NewGuid().ToString();
            SaveState(_statePath, loaded);
        }
        HostId = loaded.HostId;
        _autoBroadcast = loaded.AutoBroadcast;
        foreach (var rec in loaded.TrustedDevices)
        {
            if (!string.IsNullOrWhiteSpace(rec.DeviceId) && !string.IsNullOrWhiteSpace(rec.Token))
            {
                _trustedDevices[rec.DeviceId] = rec;
            }
        }
        if (_autoBroadcast)
        {
            Start(persistPreference: false);
        }
    }

    public void RefreshNetwork()
    {
        LocalIp = DetectLocalIp();
        StateChanged?.Invoke();
    }

    public void RegenerateCode()
    {
        PairingCode = GenerateCode();
        StateChanged?.Invoke();
    }

    public void RevokeAllTrustedDevices()
    {
        lock (_storeLock)
        {
            _trustedDevices.Clear();
            PersistLocked();
        }
        foreach (var peer in _peers.Values)
        {
            try { peer.Client.Close(); } catch { }
        }
        _peers.Clear();
        SyncStatusText();
    }

    public void Start() => Start(persistPreference: true);

    public void Start(bool persistPreference)
    {
        if (persistPreference)
        {
            lock (_storeLock) { _autoBroadcast = true; PersistLocked(); }
        }
        if (IsBroadcasting) return;
        RefreshNetwork();

        try
        {
            _listener = new TcpListener(IPAddress.Any, Port);
            _listener.Start();
            Port = ((IPEndPoint)_listener.LocalEndpoint).Port;
            IsBroadcasting = true;
            StatusText = "正在监听局域网连接 · 等待头显发现";
            _cts = new CancellationTokenSource();
            _ = AcceptLoopAsync(_listener, _cts.Token);
            StartUdpDiscovery(_cts.Token);
        }
        catch (Exception ex)
        {
            IsBroadcasting = false;
            StatusText = $"启动监听失败：{ex.Message}";
        }
        StateChanged?.Invoke();
    }

    public void Stop() => Stop(persistPreference: true);

    public void Stop(bool persistPreference)
    {
        if (persistPreference)
        {
            lock (_storeLock) { _autoBroadcast = false; PersistLocked(); }
        }
        _cts?.Cancel();
        _cts = null;
        try { _listener?.Stop(); } catch { }
        _listener = null;
        try { _udpDiscovery?.Close(); } catch { }
        _udpDiscovery = null;
        foreach (var peer in _peers.Values)
        {
            try { peer.Client.Close(); } catch { }
        }
        _peers.Clear();
        StopCasting(null);
        _micReceiver?.Dispose();
        _micReceiver = null;
        _virtualDisplayManager.DestroyAll();
        IsBroadcasting = false;
        StatusText = "已停止局域网广播";
        StateChanged?.Invoke();
    }

    private void StartUdpDiscovery(CancellationToken token)
    {
        try
        {
            _udpDiscovery = new UdpClient();
            _udpDiscovery.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
            _udpDiscovery.Client.Bind(new IPEndPoint(IPAddress.Any, DiscoveryUdpPort));
            _ = UdpDiscoveryLoopAsync(_udpDiscovery, token);
        }
        catch
        {
            // UDP 发现端口冲突时不影响 TCP 45880 手动连接
        }
    }

    private async Task UdpDiscoveryLoopAsync(UdpClient udp, CancellationToken token)
    {
        while (!token.IsCancellationRequested)
        {
            try
            {
                var result = await udp.ReceiveAsync(token);
                using var doc = JsonDocument.Parse(result.Buffer);
                if (doc.RootElement.TryGetProperty("type", out var typeProp) &&
                    string.Equals(typeProp.GetString(), "discover", StringComparison.Ordinal))
                {
                    var reply = JsonSerializer.SerializeToUtf8Bytes(new Dictionary<string, object?>
                    {
                        ["type"] = "announce",
                        ["hostId"] = HostId,
                        ["hostName"] = HostName,
                        ["os"] = "windows",
                        ["osVersion"] = OsVersion,
                        ["port"] = Port,
                        ["v"] = 1
                    });
                    await udp.SendAsync(reply, result.RemoteEndPoint, token);
                }
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch
            {
                if (token.IsCancellationRequested) break;
            }
        }
    }

    private async Task AcceptLoopAsync(TcpListener listener, CancellationToken token)
    {
        while (!token.IsCancellationRequested)
        {
            try
            {
                var client = await listener.AcceptTcpClientAsync(token);
                client.NoDelay = true;
                var peer = new PeerSession(client);
                _peers[peer.Id] = peer;
                _ = HandlePeerAsync(peer, token);
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch
            {
                if (token.IsCancellationRequested) break;
            }
        }
    }

    private async Task HandlePeerAsync(PeerSession peer, CancellationToken token)
    {
        try
        {
            using var reader = new StreamReader(peer.Client.GetStream(), Encoding.UTF8, false, 4096, leaveOpen: true);
            while (!token.IsCancellationRequested)
            {
                var line = await reader.ReadLineAsync(token);
                if (line is null) break;
                if (string.IsNullOrWhiteSpace(line)) continue;
                await HandleMessageAsync(peer, line);
            }
        }
        catch
        {
            // Connection closed or reset
        }
        finally
        {
            _peers.TryRemove(peer.Id, out _);
            try { peer.Client.Close(); } catch { }
            if (!_peers.Values.Any(p => p.IsPaired))
            {
                StopCasting(null);
            }
            SyncStatusText();
        }
    }

    private async Task HandleMessageAsync(PeerSession peer, string line)
    {
        JsonDocument? doc = null;
        try
        {
            doc = JsonDocument.Parse(line);
            var root = doc.RootElement;
            if (!root.TryGetProperty("type", out var typeEl)) return;
            var type = typeEl.GetString() ?? "";

            switch (type)
            {
                case "pair":
                {
                    var code = GetString(root, "code").Trim();
                    var deviceId = GetString(root, "deviceId").Trim();
                    if (string.IsNullOrEmpty(deviceId)) deviceId = Guid.NewGuid().ToString();
                    var deviceName = GetString(root, "deviceName").Trim();
                    if (!string.IsNullOrEmpty(deviceName)) peer.DeviceName = deviceName;

                    if (string.Equals(code, PairingCode, StringComparison.Ordinal))
                    {
                        var authToken = GenerateAuthToken();
                        lock (_storeLock)
                        {
                            _trustedDevices[deviceId] = new TrustedDeviceRecord
                            {
                                DeviceId = deviceId,
                                DeviceName = peer.DeviceName,
                                Token = authToken,
                                PairedAtMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
                            };
                            PersistLocked();
                        }
                        peer.DeviceId = deviceId;
                        peer.IsPaired = true;
                        SyncStatusText();

                        await SendAsync(peer, BuildPayload("pair_result", new Dictionary<string, object?>
                        {
                            ["ok"] = true,
                            ["token"] = authToken,
                            ["message"] = "配对成功"
                        }));
                        await SendAsync(peer, BuildPayload("status"));
                        await SendDisplayListAsync(peer);
                        await SendWindowListAsync(peer);
                    }
                    else
                    {
                        peer.IsPaired = false;
                        await SendAsync(peer, new Dictionary<string, object?>
                        {
                            ["type"] = "pair_result",
                            ["ok"] = false,
                            ["message"] = "配对码不正确，请在 Windows 小帮手中核对 6 位配对码"
                        });
                    }
                    break;
                }

                case "auth":
                {
                    var deviceId = GetString(root, "deviceId").Trim();
                    var authToken = GetString(root, "token").Trim();
                    var deviceName = GetString(root, "deviceName").Trim();
                    if (!string.IsNullOrEmpty(deviceName)) peer.DeviceName = deviceName;

                    bool valid;
                    lock (_storeLock)
                    {
                        valid = !string.IsNullOrEmpty(deviceId) &&
                                _trustedDevices.TryGetValue(deviceId, out var saved) &&
                                string.Equals(saved.Token, authToken, StringComparison.Ordinal);
                        if (valid && _trustedDevices.TryGetValue(deviceId, out var rec))
                        {
                            rec.DeviceName = peer.DeviceName;
                            PersistLocked();
                        }
                    }

                    if (valid)
                    {
                        peer.DeviceId = deviceId;
                        peer.IsPaired = true;
                        SyncStatusText();
                        await SendAsync(peer, BuildPayload("auth_result", new Dictionary<string, object?>
                        {
                            ["ok"] = true,
                            ["message"] = "免码重连成功"
                        }));
                        await SendAsync(peer, BuildPayload("status"));
                        await SendDisplayListAsync(peer);
                        await SendWindowListAsync(peer);
                    }
                    else
                    {
                        peer.IsPaired = false;
                        await SendAsync(peer, new Dictionary<string, object?>
                        {
                            ["type"] = "auth_result",
                            ["ok"] = false,
                            ["reason"] = "TOKEN_INVALID",
                            ["message"] = "配对凭证已失效，请重新输入 6 位配对码"
                        });
                    }
                    break;
                }

                case "unpair":
                {
                    var deviceId = GetString(root, "deviceId").Trim();
                    if (string.IsNullOrEmpty(deviceId)) deviceId = peer.DeviceId;
                    var authToken = GetString(root, "token").Trim();
                    lock (_storeLock)
                    {
                        if (!string.IsNullOrEmpty(deviceId) &&
                            (peer.IsPaired || (_trustedDevices.TryGetValue(deviceId, out var rec) && rec.Token == authToken)))
                        {
                            _trustedDevices.Remove(deviceId);
                            PersistLocked();
                        }
                    }
                    peer.IsPaired = false;
                    await SendAsync(peer, new Dictionary<string, object?>
                    {
                        ["type"] = "unpair_result",
                        ["ok"] = true
                    });
                    SyncStatusText();
                    break;
                }

                case "ping":
                {
                    long t = root.TryGetProperty("t", out var tEl) && tEl.TryGetInt64(out var tv) ? tv : 0;
                    await SendAsync(peer, new Dictionary<string, object?>
                    {
                        ["type"] = "pong",
                        ["t"] = t
                    });
                    break;
                }

                case "refresh_status":
                {
                    if (!peer.IsPaired) return;
                    await SendAsync(peer, BuildPayload("status"));
                    await SendDisplayListAsync(peer);
                    break;
                }

                case "list_displays":
                {
                    if (!peer.IsPaired) return;
                    await SendDisplayListAsync(peer);
                    break;
                }

                case "list_windows":
                {
                    if (!peer.IsPaired) return;
                    await SendWindowListAsync(peer);
                    break;
                }

                case "set_virtual_display":
                {
                    if (!peer.IsPaired) return;
                    bool enabled = root.TryGetProperty("enabled", out var en) && en.ValueKind == JsonValueKind.True;
                    int slot = GetInt(root, "slot", 1);
                    int w = GetInt(root, "width", 2560);
                    int h = GetInt(root, "height", 1440);
                    int fps = GetInt(root, "fps", 60);
                    if (enabled)
                    {
                        var (_, _, msg) = _virtualDisplayManager.CreateVirtualSlot(slot, w, h, fps);
                        await SendDisplayListAsync(peer, msg);
                    }
                    else
                    {
                        StopCasting(slot);
                        _virtualDisplayManager.DestroySlot(slot);
                        await SendDisplayListAsync(peer, $"已关闭虚拟屏 {slot}");
                    }
                    break;
                }

                case "create_virtual_screen":
                {
                    if (!peer.IsPaired) return;
                    int slot = GetInt(root, "slot", 1);
                    int w = GetInt(root, "width", 1920);
                    int h = GetInt(root, "height", 1080);
                    int fps = GetInt(root, "fps", 60);
                    var (ok, dispId, msg) = _virtualDisplayManager.CreateVirtualSlot(slot, w, h, fps);
                    await SendAsync(peer, new Dictionary<string, object?>
                    {
                        ["type"] = "virtual_screen_result",
                        ["ok"] = ok,
                        ["slot"] = slot,
                        ["displayId"] = dispId,
                        ["width"] = w,
                        ["height"] = h,
                        ["message"] = msg
                    });
                    await SendDisplayListAsync(peer);
                    break;
                }

                case "destroy_virtual_screen":
                {
                    if (!peer.IsPaired) return;
                    int slot = GetInt(root, "slot", 1);
                    StopCasting(slot);
                    _virtualDisplayManager.DestroySlot(slot);
                    await SendDisplayListAsync(peer, $"已销毁虚拟扩展屏 {slot}");
                    break;
                }

                case "list_installed_apps":
                {
                    if (!peer.IsPaired) return;
                    var apps = DesktopApps.Catalog().Select(a => new
                    {
                        bundleId = a.Key, name = Path.GetFileNameWithoutExtension(a.Value),
                        path = "", iconBase64 = ""
                    }).OrderBy(a => a.name).ToArray();
                    await SendAsync(peer, new Dictionary<string, object?>
                    {
                        ["type"] = "installed_apps_result", ["apps"] = apps
                    });
                    break;
                }

                case "launch_app":
                case "resize_window":
                case "start_cast":
                {
                    if (!peer.IsPaired) return;
                    int slot = GetInt(root, "slot", 0);
                    int maxW = GetInt(root, "maxWidth", 1920);
                    int maxH = GetInt(root, "maxHeight", 1080);
                    int fps = GetInt(root, "fps", 60);
                    int bitrateMbps = GetInt(root, "bitrateMbps", 14);
                    string codec = GetString(root, "codec");
                    if (string.IsNullOrEmpty(codec)) codec = "hevc";
                    bool showCursor = !root.TryGetProperty("showCursor", out var sc) || sc.ValueKind != JsonValueKind.False;
                    string reqAudio = GetString(root, "audioMode");
                    if (string.IsNullOrEmpty(reqAudio)) reqAudio = "headset";
                    string audioMode = slot == 0 ? reqAudio : "computer";
                    int displayId = GetInt(root, "displayId", 0);
                    int windowId = GetInt(root, "windowId", 0);
                    if (type == "launch_app")
                    {
                        slot = 0;
                        windowId = 0;
                        try
                        {
                            if (!IsElevated)
                                windowId = await DesktopApps.LaunchAsync(GetString(root, "bundleId"), _virtualDisplayManager);
                        }
                        catch (Exception ex) when (ex is System.ComponentModel.Win32Exception or IOException or InvalidOperationException) { }
                        if (windowId <= 0)
                        {
                            await SendAsync(peer, new Dictionary<string, object?>
                            {
                                ["type"] = "start_cast_result", ["slot"] = 0, ["ok"] = false,
                                ["message"] = IsElevated ? "请以普通用户身份运行小帮手后启动应用" : "未找到应用窗口，请在电脑打开应用后选择窗口投屏"
                            });
                            return;
                        }
                    }
                    if (type == "resize_window")
                    {
                        slot = 0;
                        if (!_castStreamers.TryGetValue(0, out var active) || active != peer.MainCast ||
                            active.ActiveWindowId != windowId ||
                            !_virtualDisplayManager.EnumerateWindows().Any(w => w.WindowId == windowId) ||
                            !DesktopApps.Resize(windowId, GetInt(root, "width", 0), GetInt(root, "height", 0))) return;
                    }
                    await StartCastForPeerAsync(peer, slot, maxW, maxH, fps, bitrateMbps, codec, showCursor, audioMode, displayId, windowId);
                    break;
                }

                case "set_audio_mode":
                {
                    if (!peer.IsPaired) return;
                    string mode = GetString(root, "audioMode");
                    if (string.IsNullOrEmpty(mode)) mode = "headset";
                    if (_castStreamers.TryGetValue(0, out var mainStreamer))
                    {
                        mainStreamer.UpdateAudioMode(mode);
                    }
                    await SendAsync(peer, new Dictionary<string, object?>
                    {
                        ["type"] = "audio_mode_result",
                        ["ok"] = true,
                        ["audioMode"] = mode
                    });
                    break;
                }

                case "set_pc_input":
                {
                    if (!peer.IsPaired) return;
                    bool enabled = root.TryGetProperty("enabled", out var en) && en.ValueKind == JsonValueKind.True;
                    string edge = GetString(root, "edge");
                    if (string.IsNullOrEmpty(edge)) edge = "right";
                    await SendAsync(peer, new Dictionary<string, object?>
                    {
                        ["type"] = "pc_input_ack",
                        ["enabled"] = enabled,
                        ["edge"] = edge
                    });
                    break;
                }

                case "quest_input_return":
                {
                    if (!peer.IsPaired) return;
                    break;
                }

                case "start_mic_upload":
                {
                    if (!peer.IsPaired) return;
                    int sampleRate = GetInt(root, "sampleRate", 48000);
                    int channels = GetInt(root, "channels", 1);
                    _micReceiver?.Dispose();
                    var receiver = new WindowsMicReceiver((devId, tok) =>
                    {
                        lock (_storeLock)
                        {
                            return _trustedDevices.TryGetValue(devId, out var rec) && rec.Token == tok;
                        }
                    });
                    _micReceiver = receiver;
                    try
                    {
                        var res = await receiver.StartAsync(sampleRate, channels);
                        await SendAsync(peer, new Dictionary<string, object?>
                        {
                            ["type"] = "mic_upload_result",
                            ["ok"] = true,
                            ["micPort"] = res.Port,
                            ["outputDevice"] = res.OutputDeviceName,
                            ["hasVirtualMic"] = res.HasVirtualMic,
                            ["message"] = res.Message
                        });
                    }
                    catch (Exception ex)
                    {
                        _micReceiver?.Dispose();
                        _micReceiver = null;
                        await SendAsync(peer, new Dictionary<string, object?>
                        {
                            ["type"] = "mic_upload_result",
                            ["ok"] = false,
                            ["hasVirtualMic"] = false,
                            ["message"] = ex.Message
                        });
                    }
                    break;
                }

                case "stop_mic_upload":
                {
                    if (!peer.IsPaired) return;
                    _micReceiver?.Dispose();
                    _micReceiver = null;
                    await SendAsync(peer, new Dictionary<string, object?> { ["type"] = "mic_upload_stopped", ["ok"] = true });
                    break;
                }

                case "stop_cast":
                {
                    if (!peer.IsPaired) return;
                    int slot = GetInt(root, "slot", -1);
                    if (slot >= 0)
                    {
                        StopCasting(slot);
                        await SendAsync(peer, new Dictionary<string, object?> { ["type"] = "cast_stopped", ["slot"] = slot });
                    }
                    else
                    {
                        StopCasting(null);
                        await SendAsync(peer, new Dictionary<string, object?> { ["type"] = "cast_stopped", ["slot"] = -1 });
                    }
                    SyncStatusText();
                    break;
                }

                case "pointer":
                {
                    if (!peer.IsPaired) return;
                    int slot = GetInt(root, "slot", 0);
                    string action = GetString(root, "action");
                    double x = GetDouble(root, "x", 0.5);
                    double y = GetDouble(root, "y", 0.5);
                    int button = GetInt(root, "button", 0);
                    double dx = GetDouble(root, "dx", 0.0);
                    double dy = GetDouble(root, "dy", 0.0);
                    bool relative = root.TryGetProperty("relative", out var rel) && rel.ValueKind == JsonValueKind.True;
                    _lastActiveSlot = slot;
                    if (_castStreamers.TryGetValue(slot, out var s) ||
                        _castStreamers.TryGetValue(0, out s) ||
                        (s = _castStreamers.Values.FirstOrDefault()) is not null)
                    {
                        s.InjectPointer(action, x, y, button, dx, dy, relative);
                    }
                    break;
                }

                case "key_text":
                {
                    if (!peer.IsPaired) return;
                    WindowsInputInjector.InjectText(GetString(root, "text"));
                    break;
                }

                case "key_event":
                {
                    if (!peer.IsPaired) return;
                    string code = GetString(root, "code");
                    bool down = !root.TryGetProperty("down", out var dEl) || dEl.ValueKind != JsonValueKind.False;
                    var mods = new List<string>();
                    if (root.TryGetProperty("modifiers", out var mEl) && mEl.ValueKind == JsonValueKind.Array)
                    {
                        foreach (var item in mEl.EnumerateArray())
                        {
                            var ms = item.GetString();
                            if (!string.IsNullOrEmpty(ms)) mods.Add(ms);
                        }
                    }
                    WindowsInputInjector.InjectKeyEvent(code, down, mods);
                    break;
                }

                case "key_special":
                {
                    if (!peer.IsPaired) return;
                    WindowsInputInjector.InjectSpecialKey(GetString(root, "key"));
                    break;
                }

                case "clipboard_set":
                {
                    if (!peer.IsPaired) return;
                    var text = GetString(root, "text");
                    bool ok = WindowsInputInjector.SetClipboardText(text);
                    await SendAsync(peer, new Dictionary<string, object?> { ["type"] = "clipboard_ack", ["ok"] = ok });
                    break;
                }

                case "clipboard_get":
                {
                    if (!peer.IsPaired) return;
                    var text = WindowsInputInjector.GetClipboardText();
                    await SendAsync(peer, new Dictionary<string, object?>
                    {
                        ["type"] = "clipboard_result",
                        ["ok"] = true,
                        ["text"] = text
                    });
                    break;
                }
            }
        }
        catch
        {
            // Ignore malformed JSON
        }
        finally
        {
            doc?.Dispose();
        }
    }

    private Dictionary<string, object?> BuildPayload(string type, Dictionary<string, object?>? extra = null)
    {
        var payload = new Dictionary<string, object?>
        {
            ["type"] = type,
            ["hostId"] = HostId,
            ["hostName"] = HostName,
            ["os"] = "windows",
            ["osVersion"] = OsVersion,
            ["screenRecordingGranted"] = true,
            ["accessibilityGranted"] = true,
            ["isElevated"] = IsElevated,
            ["canCastDesktop"] = true,
            ["isCasting"] = !_castStreamers.IsEmpty,
            ["virtualDisplayActive"] = _virtualDisplayManager.IsActive,
            ["timestamp"] = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
        };
        if (extra is not null)
        {
            foreach (var kv in extra)
            {
                payload[kv.Key] = kv.Value;
            }
        }
        return payload;
    }

    private static async Task SendAsync(PeerSession peer, Dictionary<string, object?> payload)
    {
        var json = JsonSerializer.Serialize(payload);
        await peer.WriteLock.WaitAsync();
        try
        {
            await peer.Writer.WriteLineAsync(json);
        }
        catch { }
        finally
        {
            peer.WriteLock.Release();
        }
    }

    private void SyncStatusText()
    {
        if (!IsBroadcasting) return;
        var pairedCount = _peers.Values.Count(p => p.IsPaired);
        StatusText = pairedCount > 0
            ? $"已连接 {pairedCount} 台头显 · 正在同步状态"
            : "正在监听局域网连接 · 等待头显发现";
        StateChanged?.Invoke();
    }

    private void PersistLocked()
    {
        SaveState(_statePath, new PersistedState
        {
            HostId = HostId,
            AutoBroadcast = _autoBroadcast,
            TrustedDevices = _trustedDevices.Values.ToList()
        });
    }

    private static PersistedState LoadState(string path)
    {
        try
        {
            if (File.Exists(path))
            {
                var raw = File.ReadAllText(path, Encoding.UTF8);
                return JsonSerializer.Deserialize<PersistedState>(raw) ?? new PersistedState();
            }
        }
        catch { }
        return new PersistedState();
    }

    private static void SaveState(string path, PersistedState state)
    {
        try
        {
            var raw = JsonSerializer.Serialize(state, new JsonSerializerOptions { WriteIndented = true });
            File.WriteAllText(path, raw, Encoding.UTF8);
        }
        catch { }
    }

    private async Task StartCastForPeerAsync(
        PeerSession peer,
        int slot,
        int maxWidth,
        int maxHeight,
        int fps,
        int bitrateMbps,
        string codec,
        bool showCursor,
        string audioMode,
        int displayId,
        int windowId)
    {
        string token = "";
        lock (_storeLock)
        {
            if (_trustedDevices.TryGetValue(peer.DeviceId, out var rec)) token = rec.Token;
        }
        if (string.IsNullOrEmpty(token))
        {
            await SendAsync(peer, new Dictionary<string, object?>
            {
                ["type"] = "start_cast_result",
                ["slot"] = slot,
                ["ok"] = false,
                ["message"] = "未找到有效配对凭证，请重新配对"
            });
            return;
        }

        StopCasting(slot);
        int effectiveBitrate = (_castStreamers.Count >= 1 && slot > 0) ? Math.Min(bitrateMbps, 14) : bitrateMbps;

        WindowsWindowInfo? targetWindow = null;
        WindowsDisplayInfo? targetDisplay = null;
        if (windowId > 0)
        {
            targetWindow = _virtualDisplayManager.EnumerateWindows().FirstOrDefault(w => w.WindowId == windowId);
        }
        if (windowId > 0 && targetWindow is null)
        {
            await SendAsync(peer, new Dictionary<string, object?>
            {
                ["type"] = "start_cast_result", ["slot"] = slot, ["ok"] = false,
                ["message"] = "窗口已关闭，请重新选择"
            });
            return;
        }
        if (targetWindow is null)
        {
            var displays = _virtualDisplayManager.EnumerateDisplays();
            targetDisplay = (displayId > 0 ? displays.FirstOrDefault(d => d.Id == displayId) : null)
                ?? displays.FirstOrDefault(d => d.IsMain)
                ?? displays.FirstOrDefault();
        }

        var streamer = new WindowsDesktopCastStreamer();
        streamer.OnError = err =>
        {
            _ = SendAsync(peer, new Dictionary<string, object?>
            {
                ["type"] = "cast_error",
                ["slot"] = slot,
                ["message"] = err
            });
        };

        try
        {
            var info = await streamer.StartAsync(
                peer.DeviceId, token, maxWidth, maxHeight, fps, effectiveBitrate, codec, showCursor, audioMode, targetDisplay, targetWindow);
            _castStreamers[slot] = streamer;
            if (slot == 0) peer.MainCast = streamer;
            SyncStatusText();
            await SendAsync(peer, new Dictionary<string, object?>
            {
                ["type"] = "start_cast_result",
                ["slot"] = slot,
                ["ok"] = true,
                ["streamPort"] = info.StreamPort,
                ["width"] = info.Width,
                ["height"] = info.Height,
                ["fps"] = info.Fps,
                ["codec"] = info.Codec,
                ["audioEnabled"] = info.AudioEnabled,
                ["audioMode"] = info.AudioMode,
                ["displayId"] = info.DisplayId,
                ["windowId"] = info.WindowId,
                ["displayName"] = info.DisplayName
            });
        }
        catch (Exception ex)
        {
            streamer.Dispose();
            await SendAsync(peer, new Dictionary<string, object?>
            {
                ["type"] = "start_cast_result",
                ["slot"] = slot,
                ["ok"] = false,
                ["message"] = ex.Message
            });
        }
    }

    private void StopCasting(int? slot)
    {
        if (slot is int s)
        {
            if (_castStreamers.TryRemove(s, out var streamer))
            {
                streamer.Stop();
                streamer.Dispose();
            }
        }
        else
        {
            foreach (var key in _castStreamers.Keys.ToList())
            {
                if (_castStreamers.TryRemove(key, out var streamer))
                {
                    streamer.Stop();
                    streamer.Dispose();
                }
            }
        }
    }

    private async Task SendDisplayListAsync(PeerSession peer, string? extraMessage = null)
    {
        var displays = _virtualDisplayManager.EnumerateDisplays();
        var slotMap = _virtualDisplayManager.SlotDisplayMap();
        var slotDict = slotMap.ToDictionary(kv => kv.Key.ToString(), kv => kv.Value);
        var list = displays.Select(d => new Dictionary<string, object?>
        {
            ["id"] = d.Id,
            ["name"] = d.Name,
            ["width"] = d.Width,
            ["height"] = d.Height,
            ["physicalWidth"] = d.Width,
            ["physicalHeight"] = d.Height,
            ["refreshRate"] = d.RefreshRate,
            ["isMain"] = d.IsMain,
            ["isVirtual"] = d.IsVirtual
        }).ToList();

        var payload = new Dictionary<string, object?>
        {
            ["type"] = "displays_result",
            ["displays"] = list,
            ["virtualDisplayActive"] = slotMap.Count > 0,
            ["virtualDisplaySlots"] = slotDict
        };
        if (!string.IsNullOrEmpty(extraMessage)) payload["message"] = extraMessage;
        await SendAsync(peer, payload);
    }

    private async Task SendWindowListAsync(PeerSession peer)
    {
        var windows = _virtualDisplayManager.EnumerateWindows();
        var list = windows.Select(w => new Dictionary<string, object?>
        {
            ["windowId"] = w.WindowId,
            ["pid"] = w.Pid,
            ["bundleId"] = w.BundleId,
            ["appName"] = w.AppName,
            ["title"] = w.Title,
            ["width"] = w.Width,
            ["height"] = w.Height,
            ["iconBase64"] = ""
        }).ToList();

        await SendAsync(peer, new Dictionary<string, object?>
        {
            ["type"] = "windows_result",
            ["windows"] = list
        });
    }

    private static string GetString(JsonElement root, string name) =>
        root.TryGetProperty(name, out var el) && el.ValueKind == JsonValueKind.String
            ? el.GetString() ?? ""
            : "";

    private static int GetInt(JsonElement root, string name, int fallback) =>
        root.TryGetProperty(name, out var el) && el.TryGetInt32(out var v) ? v : fallback;

    private static double GetDouble(JsonElement root, string name, double fallback) =>
        root.TryGetProperty(name, out var el) && el.TryGetDouble(out var v) ? v : fallback;

    private static string GenerateCode() =>
        Random.Shared.Next(0, 1_000_000).ToString("D6");

    private static string GenerateAuthToken() =>
        Convert.ToHexString(RandomNumberGenerator.GetBytes(32)).ToLowerInvariant();

    private static bool DetectIsElevated()
    {
        try
        {
            using var identity = WindowsIdentity.GetCurrent();
            var principal = new WindowsPrincipal(identity);
            return principal.IsInRole(WindowsBuiltInRole.Administrator);
        }
        catch
        {
            return false;
        }
    }

    private static string DetectLocalIp()
    {
        try
        {
            foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up) continue;
                if (ni.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;

                foreach (var ua in ni.GetIPProperties().UnicastAddresses)
                {
                    if (ua.Address.AddressFamily == AddressFamily.InterNetwork && !IPAddress.IsLoopback(ua.Address))
                    {
                        var text = ua.Address.ToString();
                        if (!text.StartsWith("169.254.", StringComparison.Ordinal))
                            return text;
                    }
                }
            }
        }
        catch { }
        return "未获取局域网 IP";
    }
}
