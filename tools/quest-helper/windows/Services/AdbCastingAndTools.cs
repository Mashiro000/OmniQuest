using System.Text.RegularExpressions;
using OmniQuestCompanion.Models;

namespace OmniQuestCompanion.Services;

public sealed partial class AdbService
{
    // MARK: - Phase 4: USB Wired WebCast Tunnel (127.0.0.1 only)

    public async Task<int?> DetectWebCastPortAsync(string serial, int preferredPort = 8765)
    {
        var outText = await TryShellAsync(serial, "ss -ltn 2>/dev/null || cat /proc/net/tcp /proc/net/tcp6 2>/dev/null", 5) ?? "";
        for (int p = preferredPort; p < preferredPort + 20; p++)
        {
            if (outText.Contains($":{p} ", StringComparison.Ordinal) || outText.Contains($":{p:X4} ", StringComparison.Ordinal))
                return p;
        }
        return null;
    }

    public async Task<WebCastLiveStatus> QueryWebCastStatusAsync(string serial)
    {
        var outText = await TryShellAsync(serial, $"content call --uri {ShizukuProvider} --method webCastStatus", 5);
        if (!string.IsNullOrEmpty(outText) && outText.Contains("webCastRunning=", StringComparison.Ordinal))
        {
            bool running = outText.Contains("webCastRunning=true", StringComparison.Ordinal);
            int? port = null;
            var pm = Regex.Match(outText, @"webCastPort=(\d+)");
            if (pm.Success && int.TryParse(pm.Groups[1].Value, out var p) && p > 0) port = p;
            string? code = null;
            var cm = Regex.Match(outText, @"webCastCode=([^,\}\s]+)");
            if (cm.Success && !string.IsNullOrEmpty(cm.Groups[1].Value) && cm.Groups[1].Value != "null")
                code = cm.Groups[1].Value;
            string? url = null;
            var um = Regex.Match(outText, @"webCastUrl=([^,\}\s]+)");
            if (um.Success && !string.IsNullOrEmpty(um.Groups[1].Value) && um.Groups[1].Value != "null")
                url = um.Groups[1].Value;
            if (running || port.HasValue)
                return new WebCastLiveStatus(running, port, code, url);
        }
        var detected = await DetectWebCastPortAsync(serial);
        if (detected.HasValue)
            return new WebCastLiveStatus(true, detected, null, null);
        return new WebCastLiveStatus(false, null, null, null);
    }

    public async Task<(bool Started, WebCastLiveStatus Status, string Message)> StartQuestWebCastAsync(DeviceInfo device)
    {
        await ConfirmDeviceAsync(device);
        var existing = await QueryWebCastStatusAsync(device.Serial);
        if (existing.Running && existing.Port.HasValue)
            return (true, existing, $"头显投屏已在运行中（端口 {existing.Port.Value}）。");
        if (!device.Installed)
            throw new AdbException("未安装头显端 OmniQuest", "请先在「设备概览」安装 OmniQuest，再开启头显投屏。", "安装并激活后即可一键开启头显投屏。");
        var outText = await TryShellAsync(device.Serial, $"content call --uri {ShizukuProvider} --method startWebCastAdb", 8) ?? "";
        if (outText.Contains("webCastRunning=", StringComparison.Ordinal))
        {
            for (int i = 0; i < 12; i++)
            {
                await Task.Delay(500);
                var st = await QueryWebCastStatusAsync(device.Serial);
                if (st.Running && st.Port.HasValue)
                    return (true, st, $"已开启头显投屏（端口 {st.Port.Value}），现在可以直接观看。");
            }
            return (false, await QueryWebCastStatusAsync(device.Serial), "已发送开启指令，若未自动启动请在头显内确认授权。");
        }
        await RunRawAsync(["-s", device.Serial, "shell", $"am start -n {OmniPackageName}/com.omniquest.app.MainActivity"], 8);
        return (false, new WebCastLiveStatus(false, null, null, null), "已在头显打开 OmniQuest。请在头显「OmniLink → 网页投屏」点击开始投屏，开启后此处会自动识别。");
    }

    public async Task<string> StopQuestWebCastAsync(DeviceInfo device)
    {
        await ConfirmDeviceAsync(device);
        var outText = await TryShellAsync(device.Serial, $"content call --uri {ShizukuProvider} --method stopWebCast", 6) ?? "";
        if (outText.Contains("webCastRunning=", StringComparison.Ordinal))
            return "已停止头显投屏。";
        throw new AdbException("请在头显端停止", "当前头显 OmniQuest 版本暂不支持远程停止投屏。", "请在头显 OmniLink 面板中点击停止投屏。", outText);
    }

    public async Task<UsbWebCastTunnel> StartUsbWebCastTunnelAsync(DeviceInfo device, int remotePort, int localPort = 18765)
    {
        if (device.IsWireless)
            throw new AdbException("当前为无线 ADB 连接", "USB 有线投屏隧道仅适用于 USB 数据线连接。", "请插入 USB 数据线并切换到 USB 通道，或直接使用局域网浏览器观看。", device.Serial);
        await ConfirmDeviceAsync(device);
        await RunAsync(["-s", device.Serial, "forward", $"tcp:{localPort}", $"tcp:{remotePort}"], 8);
        return new UsbWebCastTunnel(device.Serial, localPort, remotePort);
    }

    public async Task StopUsbWebCastTunnelAsync(UsbWebCastTunnel tunnel)
    {
        await RunRawAsync(["-s", tunnel.Serial, "forward", "--remove", $"tcp:{tunnel.LocalPort}"], 5);
    }

    public async Task<string> OpenUrlOnQuestAsync(DeviceInfo device, string urlString)
    {
        await ConfirmDeviceAsync(device);
        var trimmed = (urlString ?? "").Trim();
        if (!Uri.TryCreate(trimmed, UriKind.Absolute, out var uri) || (uri.Scheme != "http" && uri.Scheme != "https"))
            throw new AdbException("网址无效", "仅支持 http:// 或 https:// 开头的网址。", "请检查输入内容。", trimmed);
        await ShellAsync(device.Serial, $"am start --user {device.AppScope.User} -a android.intent.action.VIEW -d {EscapeShellArg(trimmed)}", 10);
        return "已在头显中请求打开网址。";
    }

    public async Task<string> PullClipboardFromQuestAsync(DeviceInfo device)
    {
        await ConfirmDeviceAsync(device);
        const string path = "/sdcard/Download/OmniQuest-Clipboard.txt";
        if (!await RemotePathExistsAsync(device.Serial, path))
            throw new AdbException("未找到头显剪贴板文件", "头显尚未保存剪贴板同步文件（Download/OmniQuest-Clipboard.txt）。", "请先在头显端复制或导出文本。", path);
        return await ShellAsync(device.Serial, $"head -c 65536 {EscapeShellArg(path)}", 8);
    }

    // MARK: - Phase 5: OmniBoost Capability Probe & Tuning

    public async Task<BoostCapabilityProbe> ProbeBoostCapabilitiesAsync(DeviceInfo device)
    {
        await ConfirmDeviceAsync(device);
        string[] props =
        [
            "debug.oculus.textureWidth", "debug.oculus.textureHeight", "debug.oculus.refreshRate",
            "debug.oculus.cpuLevel", "debug.oculus.gpuLevel", "debug.oculus.foveation.level", "debug.oculus.foveation.dynamic"
        ];
        var cmd = string.Join("; ", props.Select(p => $"echo \"{p}=$(getprop {p})\""));
        var outText = await TryShellAsync(device.Serial, cmd, 8) ?? "";
        var map = new Dictionary<string, string>();
        foreach (var line in outText.Split('\n', StringSplitOptions.RemoveEmptyEntries))
        {
            var parts = line.Split('=', 2);
            if (parts.Length == 2) map[parts[0].Trim()] = parts[1].Trim();
        }
        var screenOff = (await TryShellAsync(device.Serial, "settings get system screen_off_timeout", 5) ?? "").Trim();
        var stayOn = (await TryShellAsync(device.Serial, "settings get global stay_on_while_plugged_in", 5) ?? "").Trim();
        string Disp(string k) => map.TryGetValue(k, out var v) && !string.IsNullOrEmpty(v) ? v : "系统默认";

        return new BoostCapabilityProbe(
            Disp("debug.oculus.textureWidth"),
            Disp("debug.oculus.textureHeight"),
            Disp("debug.oculus.refreshRate"),
            Disp("debug.oculus.cpuLevel"),
            Disp("debug.oculus.gpuLevel"),
            Disp("debug.oculus.foveation.level"),
            Disp("debug.oculus.foveation.dynamic"),
            string.IsNullOrEmpty(screenOff) || screenOff == "null" ? "未知" : screenOff,
            string.IsNullOrEmpty(stayOn) || stayOn == "null" ? "未知" : stayOn);
    }

    public async Task<string> ApplyBoostProfileAsync(DeviceInfo device, BoostProfileDraft profile)
    {
        await ConfirmDeviceAsync(device);
        var cmds = new List<string>();
        if (profile.TextureWidth is >= 512 and <= 4096) cmds.Add($"setprop debug.oculus.textureWidth {profile.TextureWidth}");
        if (profile.TextureHeight is >= 512 and <= 4096) cmds.Add($"setprop debug.oculus.textureHeight {profile.TextureHeight}");
        if (profile.RefreshRateHz is 60 or 72 or 80 or 90 or 120) cmds.Add($"setprop debug.oculus.refreshRate {profile.RefreshRateHz}");
        if (profile.CpuLevel is >= 0 and <= 5) cmds.Add($"setprop debug.oculus.cpuLevel {profile.CpuLevel}");
        if (profile.GpuLevel is >= 0 and <= 5) cmds.Add($"setprop debug.oculus.gpuLevel {profile.GpuLevel}");
        if (profile.FfrLevel is >= 0 and <= 4) cmds.Add($"setprop debug.oculus.foveation.level {profile.FfrLevel}");
        if (profile.DynamicFfr.HasValue) cmds.Add($"setprop debug.oculus.foveation.dynamic {(profile.DynamicFfr.Value ? 1 : 0)}");
        if (cmds.Count == 0) return "未指定需要覆写的参数。";
        await ShellAsync(device.Serial, string.Join(" && ", cmds), 10);
        return $"已应用 {cmds.Count} 项性能调节参数，请刷新回读确认。";
    }

    public async Task<string> RestoreBoostDefaultsAsync(DeviceInfo device)
    {
        await ConfirmDeviceAsync(device);
        string[] cmds =
        [
            "setprop debug.oculus.textureWidth ''", "setprop debug.oculus.textureHeight ''",
            "setprop debug.oculus.refreshRate ''", "setprop debug.oculus.cpuLevel ''",
            "setprop debug.oculus.gpuLevel ''", "setprop debug.oculus.foveation.level ''",
            "setprop debug.oculus.foveation.dynamic ''"
        ];
        await ShellAsync(device.Serial, string.Join("; ", cmds), 10);
        return "已清除性能参数覆写，恢复为系统默认。";
    }

    public async Task<string> SetDisplayPowerSettingsAsync(DeviceInfo device, bool? stayOnWhilePlugged, int? screenOffTimeoutMs)
    {
        await ConfirmDeviceAsync(device);
        var cmds = new List<string>();
        if (stayOnWhilePlugged.HasValue) cmds.Add($"settings put global stay_on_while_plugged_in {(stayOnWhilePlugged.Value ? 3 : 0)}");
        if (screenOffTimeoutMs is >= 15000) cmds.Add($"settings put system screen_off_timeout {screenOffTimeoutMs}");
        if (cmds.Count == 0) return "无变更。";
        await ShellAsync(device.Serial, string.Join(" && ", cmds), 8);
        return "已更新保持唤醒与息屏设置。";
    }

    // MARK: - Phase 5: Toolbox (Logcat, Scoped Terminal, Pairing, Reboot)

    public async Task<string> FetchLogcatSnapshotAsync(string serial, string filterTag, string minLevel, int maxLines = 300)
    {
        var level = minLevel is "V" or "D" or "I" or "W" or "E" ? minLevel : "I";
        var tag = (filterTag ?? "").Trim();
        var filterSpec = string.IsNullOrEmpty(tag) ? $"*:{level}" : $"{EscapeShellArg(tag)}:{level} *:S";
        return await ShellAsync(serial, $"logcat -d -t {Math.Clamp(maxLines, 50, 2000)} -v time {filterSpec}", 15);
    }

    public static string SanitizeLogText(string raw, string? serial = null)
    {
        var text = raw ?? "";
        if (!string.IsNullOrEmpty(serial)) text = text.Replace(serial, "[REDACTED_SERIAL]", StringComparison.Ordinal);
        text = Regex.Replace(text, @"\b(?!127\.0\.0\.1\b)(?:\d{1,3}\.){3}\d{1,3}\b", "[REDACTED_IP]");
        text = Regex.Replace(text, @"(?i)(token|password|secret|code)\s*[:=]\s*[^\s,;""']+", "$1=[REDACTED]");
        return text;
    }

    public async Task<string> PairWirelessAsync(string endpoint, string code)
    {
        var ep = (endpoint ?? "").Trim();
        var pin = (code ?? "").Trim();
        if (string.IsNullOrEmpty(ep) || string.IsNullOrEmpty(pin))
            throw new AdbException("参数不完整", "请填写头显无线配对 IP:端口 与 6 位配对码。", "在头显无线调试页面查看配对信息。");
        var outText = await RunAsync(["pair", ep, pin], 15);
        if (outText.Contains("Successfully paired", StringComparison.OrdinalIgnoreCase))
            return $"配对成功（{ep}）。接下来请输入连接端口点击「连接」。";
        throw new AdbException("无线配对失败", outText, "请确认配对码未过期且头显与电脑在同一局域网。", outText);
    }

    public async Task<string> RunScopedAdbCommandAsync(DeviceInfo device, string rawCommand)
    {
        await ConfirmDeviceAsync(device);
        var trimmed = (rawCommand ?? "").Trim();
        if (string.IsNullOrEmpty(trimmed)) return "";
        var cleaned = trimmed.StartsWith("adb ", StringComparison.OrdinalIgnoreCase) ? trimmed[4..].Trim() : trimmed;
        var shellCmd = cleaned.StartsWith("shell ", StringComparison.OrdinalIgnoreCase) ? cleaned[6..] : cleaned;
        var (ok, output) = await RunRawAsync(["-s", device.Serial, "shell", shellCmd], 30);
        return ok ? output : $"[退出非零]\n{output}";
    }

    public async Task<string> RebootDeviceAsync(DeviceInfo device, string? mode = null)
    {
        await ConfirmDeviceAsync(device);
        var args = new List<string> { "-s", device.Serial, "reboot" };
        if (!string.IsNullOrWhiteSpace(mode)) args.Add(mode);
        await RunAsync(args, 10);
        return string.IsNullOrWhiteSpace(mode) ? "已向头显发送重启指令。" : $"已向头显发送重启至 {mode} 指令。";
    }
}
