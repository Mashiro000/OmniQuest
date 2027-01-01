using System.Diagnostics;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using OmniQuestCompanion.Models;

namespace OmniQuestCompanion.Services;

public sealed partial class AdbService
{
    public const string OmniPackageName = "com.mashiro.omniquest";
    public const string ShizukuProvider = "content://com.mashiro.omniquest.shizuku";
    public const int MinCompanionVersion = 4;
    private const string RepoReleasesApi = "https://api.github.com/repos/Mashiro000/OmniQuest/releases?per_page=50";
    private const string ReleasePageBase = "https://github.com/Mashiro000/OmniQuest/releases";
    private const string AllowedDownloadPrefix = "https://github.com/Mashiro000/OmniQuest/releases/download/";

    private static readonly HttpClient Http = CreateHttpClient();

    private static HttpClient CreateHttpClient()
    {
        var client = new HttpClient { Timeout = TimeSpan.FromMinutes(5) };
        client.DefaultRequestHeaders.UserAgent.ParseAdd("OmniQuest-Companion/2.1");
        client.DefaultRequestHeaders.CacheControl = new CacheControlHeaderValue { NoCache = true, NoStore = true };
        return client;
    }

    public string ResolveAdbPath()
    {
        var baseDir = AppContext.BaseDirectory;
        string[] candidates =
        [
            Path.Combine(baseDir, "resources", "adb", "adb.exe"),
            Path.Combine(baseDir, "adb", "adb.exe"),
            Path.Combine(baseDir, "adb.exe"),
            Path.GetFullPath(Path.Combine(baseDir, "..", "resources", "adb", "adb.exe")),
            Path.GetFullPath(Path.Combine(Directory.GetCurrentDirectory(), "..", "resources", "adb", "adb.exe"))
        ];

        foreach (var path in candidates)
        {
            if (File.Exists(path)) return path;
        }

        throw new AdbException(
            "未找到内置 ADB",
            "应用目录内缺少 adb.exe 组件，无法连接 Quest。",
            "请确认已完整解压 ZIP 压缩包后再打开小帮手。");
    }

    private byte[] ResolveVerifierBytes()
    {
        var baseDir = AppContext.BaseDirectory;
        string[] candidates =
        [
            Path.Combine(baseDir, "resources", "QuestVerifier.dex"),
            Path.Combine(baseDir, "QuestVerifier.dex"),
            Path.GetFullPath(Path.Combine(baseDir, "..", "verifier", "QuestVerifier.dex")),
            Path.GetFullPath(Path.Combine(Directory.GetCurrentDirectory(), "..", "verifier", "QuestVerifier.dex"))
        ];

        foreach (var path in candidates)
        {
            if (File.Exists(path)) return File.ReadAllBytes(path);
        }

        throw new AdbException(
            "缺少安全校验组件",
            "未找到 QuestVerifier.dex，已停止安装与激活。",
            "请确认已完整解压官方压缩包。");
    }

    public string ReadNoticeText()
    {
        var baseDir = AppContext.BaseDirectory;
        string[] candidates =
        [
            Path.Combine(baseDir, "resources", "NOTICE.txt"),
            Path.Combine(baseDir, "NOTICE.txt"),
            Path.GetFullPath(Path.Combine(baseDir, "..", "resources", "NOTICE.txt"))
        ];

        foreach (var path in candidates)
        {
            if (File.Exists(path))
            {
                try { return File.ReadAllText(path, Encoding.UTF8); } catch { }
            }
        }
        return "本工具内置 Android SDK Platform-Tools (ADB)，其原始许可声明随分发包中的 NOTICE.txt 一并提供。";
    }

    public async Task<(bool Ok, string Output)> RunRawAsync(IReadOnlyList<string> args, int timeoutSeconds = 15)
    {
        string adbPath;
        try
        {
            adbPath = ResolveAdbPath();
        }
        catch (Exception ex)
        {
            return (false, ex.Message);
        }

        var psi = new ProcessStartInfo
        {
            FileName = adbPath,
            WorkingDirectory = Path.GetDirectoryName(adbPath) ?? AppContext.BaseDirectory,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            UseShellExecute = false,
            CreateNoWindow = true,
            StandardOutputEncoding = Encoding.UTF8,
            StandardErrorEncoding = Encoding.UTF8
        };
        foreach (var arg in args)
        {
            psi.ArgumentList.Add(arg);
        }

        using var proc = new Process { StartInfo = psi };
        try
        {
            proc.Start();
        }
        catch (Exception ex)
        {
            return (false, ex.Message);
        }

        var stdoutTask = proc.StandardOutput.ReadToEndAsync();
        var stderrTask = proc.StandardError.ReadToEndAsync();

        using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(timeoutSeconds));
        try
        {
            await proc.WaitForExitAsync(cts.Token);
        }
        catch (OperationCanceledException)
        {
            try { proc.Kill(entireProcessTree: true); } catch { }
            return (false, $"命令超时（{timeoutSeconds} 秒）");
        }

        var stdout = (await stdoutTask).Trim();
        var stderr = (await stderrTask).Trim();
        string combined;
        if (!string.IsNullOrEmpty(stderr) && !string.IsNullOrEmpty(stdout))
        {
            combined = proc.ExitCode == 0 ? stdout : $"{stderr}\n{stdout}";
        }
        else
        {
            combined = string.IsNullOrEmpty(stdout) ? stderr : stdout;
        }
        return (proc.ExitCode == 0, combined);
    }

    public async Task<string> RunAsync(IReadOnlyList<string> args, int timeoutSeconds = 15)
    {
        var (ok, output) = await RunRawAsync(args, timeoutSeconds);
        if (ok) return output;
        throw AdbException.Translated(output);
    }

    private Task<string> ShellAsync(string serial, string command, int timeoutSeconds = 15) =>
        RunAsync(["-s", serial, "shell", command], timeoutSeconds);

    private static string EscapeShellArg(string value) =>
        "'" + value.Replace("'", "'\"'\"'") + "'";

    /// Streams `adb track-devices` so USB plug/unplug and authorization changes trigger immediate detection.
    public Task StartDeviceTracker(Action onChange, CancellationToken token)
    {
        return Task.Run(async () =>
        {
            while (!token.IsCancellationRequested)
            {
                string adbPath;
                try { adbPath = ResolveAdbPath(); }
                catch
                {
                    try { await Task.Delay(2000, token); } catch { break; }
                    continue;
                }

                var psi = new ProcessStartInfo
                {
                    FileName = adbPath,
                    WorkingDirectory = Path.GetDirectoryName(adbPath) ?? AppContext.BaseDirectory,
                    RedirectStandardOutput = true,
                    RedirectStandardError = true,
                    UseShellExecute = false,
                    CreateNoWindow = true
                };
                psi.ArgumentList.Add("track-devices");

                using var proc = new Process { StartInfo = psi };
                try
                {
                    proc.Start();
                    using var reg = token.Register(() => { try { if (!proc.HasExited) proc.Kill(true); } catch { } });
                    var buf = new byte[1024];
                    var stream = proc.StandardOutput.BaseStream;
                    while (!token.IsCancellationRequested)
                    {
                        int n = await stream.ReadAsync(buf, token);
                        if (n <= 0) break;
                        onChange();
                    }
                }
                catch { }

                if (!token.IsCancellationRequested)
                {
                    try { await Task.Delay(1500, token); } catch { break; }
                }
            }
        }, token);
    }

    public async Task<List<DeviceInfo>> DetectDevicesAsync()
    {
        var list = await RunAsync(["devices"], 8);
        var ready = new List<string>();
        bool unauthorized = false;

        foreach (var line in list.Split('\n', StringSplitOptions.RemoveEmptyEntries))
        {
            var trimmed = line.Trim();
            if (trimmed.StartsWith("List of devices", StringComparison.OrdinalIgnoreCase)) continue;
            var parts = trimmed.Split([' ', '\t'], StringSplitOptions.RemoveEmptyEntries);
            if (parts.Length >= 2)
            {
                if (parts[1] == "device") ready.Add(parts[0]);
                else if (parts[1] == "unauthorized") unauthorized = true;
            }
        }

        if (ready.Count == 0)
        {
            if (unauthorized)
                throw new AdbException("电脑尚未授权", "请在头显内允许这台电脑进行 USB 调试。", "戴上头显，在弹窗中勾选「一律允许」并点击允许。");
            throw new AdbException("未连接 Quest", "请用 USB 数据线连接头显，或先开启无线调试。", "确认手机 Meta Horizon App 已开启头显开发者模式。");
        }

        var byHardware = new Dictionary<string, (string Primary, List<DeviceTransport> Transports)>();
        var nonQuest = new List<string>();
        foreach (var serial in ready)
        {
            var model = (await TryShellAsync(serial, "getprop ro.product.model", 5)) ?? "";
            var manufacturer = (await TryShellAsync(serial, "getprop ro.product.manufacturer", 5)) ?? "";
            var makerLower = manufacturer.ToLowerInvariant();
            var modelLower = model.ToLowerInvariant();
            if ((makerLower != "oculus" && makerLower != "meta") || !modelLower.Contains("quest"))
            {
                nonQuest.Add(string.IsNullOrEmpty(model) ? serial : model);
                continue;
            }
            var hw = (await TryShellAsync(serial, "getprop ro.serialno", 5))?.Trim();
            var hwKey = string.IsNullOrEmpty(hw) ? serial : hw;
            var transport = new DeviceTransport(serial, serial.Contains(':'));
            if (byHardware.TryGetValue(hwKey, out var existing))
            {
                existing.Transports.Add(transport);
                var primary = (!transport.IsWireless && existing.Primary.Contains(':')) ? serial : existing.Primary;
                byHardware[hwKey] = (primary, existing.Transports);
            }
            else
            {
                byHardware[hwKey] = (serial, [transport]);
            }
        }

        if (byHardware.Count == 0)
            throw new AdbException("当前设备不是 Meta Quest", $"检测到「{string.Join(", ", nonQuest)}」，为安全起见未执行操作。", "请连接 Meta Quest 头显。", string.Join(", ", nonQuest));

        var devices = new List<DeviceInfo>();
        foreach (var entry in byHardware.OrderBy(k => k.Key, StringComparer.Ordinal))
        {
            try { devices.Add(await InspectDeviceAsync(entry.Value.Primary, entry.Value.Transports)); }
            catch { }
        }
        if (devices.Count == 0)
            throw new AdbException("设备信息读取失败", "无法获取已连接 Quest 的状态信息。", "请重新插拔数据线或重启 ADB 服务。");
        return devices;
    }

    public async Task<DeviceInfo> InspectDeviceAsync(string serial, IReadOnlyList<DeviceTransport>? transports = null)
    {
        var model = (await TryShellAsync(serial, "getprop ro.product.model", 6)) ?? "Quest";
        var manufacturer = (await TryShellAsync(serial, "getprop ro.product.manufacturer", 6)) ?? "";
        var modelLower = model.ToLowerInvariant();
        var friendly = modelLower.StartsWith("meta ") ? model : (modelLower.StartsWith("quest") ? $"Meta {model}" : model);
        var androidVersion = (await TryShellAsync(serial, "getprop ro.build.version.release", 5)) ?? "";
        int? sdkInt = int.TryParse(await TryShellAsync(serial, "getprop ro.build.version.sdk", 5), out var sVal) ? sVal : null;
        var cpuAbi = (await TryShellAsync(serial, "getprop ro.product.cpu.abi", 4))?.Trim();

        int? batteryLevel = null;
        bool batteryCharging = false;
        double? batteryTempC = null;
        var battOut = await TryShellAsync(serial, "dumpsys battery", 5);
        if (!string.IsNullOrEmpty(battOut))
        {
            foreach (var rawLine in battOut.Split('\n'))
            {
                var t = rawLine.Trim();
                if (t.StartsWith("level:") && int.TryParse(t["level:".Length..].Trim(), out var lv)) batteryLevel = lv;
                else if (t.StartsWith("status:")) { var st = t["status:".Length..].Trim(); batteryCharging = st is "2" or "5"; }
                else if (t.StartsWith("temperature:") && double.TryParse(t["temperature:".Length..].Trim(), out var tv)) batteryTempC = tv / 10.0;
            }
        }

        string? uptimeText = null;
        var upOut = await TryShellAsync(serial, "cat /proc/uptime", 4);
        if (!string.IsNullOrEmpty(upOut) && double.TryParse(upOut.Split(' ', StringSplitOptions.RemoveEmptyEntries).FirstOrDefault(), System.Globalization.CultureInfo.InvariantCulture, out var secs))
        {
            var mins = (int)(secs / 60);
            uptimeText = mins >= 60 ? $"{mins / 60} 小时 {mins % 60} 分钟" : $"{mins} 分钟";
        }

        long? totalRam = null, availRam = null;
        var memOut = await TryShellAsync(serial, "grep -E 'MemTotal:|MemAvailable:' /proc/meminfo", 4);
        if (!string.IsNullOrEmpty(memOut))
        {
            foreach (var line in memOut.Split('\n'))
            {
                var cols = line.Split([' ', '\t'], StringSplitOptions.RemoveEmptyEntries);
                if (cols.Length >= 2 && long.TryParse(cols[1], out var kb))
                {
                    if (line.StartsWith("MemTotal:")) totalRam = kb * 1024L;
                    if (line.StartsWith("MemAvailable:")) availRam = kb * 1024L;
                }
            }
        }

        double? refreshHz = double.TryParse((await TryShellAsync(serial, "getprop debug.oculus.refreshRate", 4))?.Trim(), System.Globalization.CultureInfo.InvariantCulture, out var hz) && hz > 0 ? hz : null;

        long? storageTotal = null, storageUsed = null;
        var dfOut = await TryShellAsync(serial, "df -k /data | tail -n 1", 5);
        if (!string.IsNullOrEmpty(dfOut))
        {
            var cols = dfOut.Split([' ', '\t'], StringSplitOptions.RemoveEmptyEntries);
            if (cols.Length >= 4 && long.TryParse(cols[1], out var totalKb) && long.TryParse(cols[2], out var usedKb))
            {
                storageTotal = totalKb * 1024L;
                storageUsed = usedKb * 1024L;
            }
        }

        string? wifiIp = null;
        var routeOut = await TryShellAsync(serial, "ip route | grep wlan0 | head -n 1", 4);
        if (!string.IsNullOrEmpty(routeOut))
        {
            var parts = routeOut.Split([' ', '\t'], StringSplitOptions.RemoveEmptyEntries);
            var srcIdx = Array.IndexOf(parts, "src");
            if (srcIdx >= 0 && srcIdx + 1 < parts.Length) wifiIp = parts[srcIdx + 1];
        }

        var pkgListOut = (await TryShellAsync(serial, "pm list packages -3", 6)) ?? "";
        var userPkgs = pkgListOut.Split('\n', StringSplitOptions.RemoveEmptyEntries).Where(l => l.StartsWith("package:")).ToList();
        var targetLine = $"package:{OmniPackageName}";
        bool installed = userPkgs.Any(l => l.Trim() == targetLine);

        string? installedVersion = null;
        int? installedVersionCode = null;
        bool? serviceActive = null;

        if (installed)
        {
            var dump = await TryShellAsync(serial, $"dumpsys package {OmniPackageName}", 6);
            if (!string.IsNullOrEmpty(dump))
            {
                var vMatch = Regex.Match(dump, @"versionName=([^\s]+)");
                if (vMatch.Success) installedVersion = vMatch.Groups[1].Value;
                var cMatch = Regex.Match(dump, @"versionCode=(\d+)");
                if (cMatch.Success && int.TryParse(cMatch.Groups[1].Value, out var vc)) installedVersionCode = vc;
            }
            try
            {
                var uid = await QueryCompanionUidAsync(serial);
                serviceActive = uid == 2000;
            }
            catch
            {
                serviceActive = null;
            }
        }

        var resolvedTransports = transports is { Count: > 0 } ? transports : [new DeviceTransport(serial, serial.Contains(':'))];
        return new DeviceInfo(
            Serial: serial,
            AppScope: await ScopeAsync(serial),
            Model: model,
            FriendlyModel: friendly,
            Manufacturer: manufacturer,
            AndroidVersion: androidVersion,
            SdkInt: sdkInt,
            BatteryLevel: batteryLevel,
            BatteryCharging: batteryCharging,
            StorageTotalBytes: storageTotal,
            StorageUsedBytes: storageUsed,
            WifiIp: wifiIp,
            IsWireless: serial.Contains(':'),
            Installed: installed,
            InstalledVersion: installedVersion,
            InstalledVersionCode: installedVersionCode,
            ServiceActive: serviceActive,
            BatteryTempC: batteryTempC,
            UptimeText: uptimeText,
            CpuAbi: string.IsNullOrEmpty(cpuAbi) ? null : cpuAbi,
            TotalRamBytes: totalRam,
            AvailRamBytes: availRam,
            RefreshRateHz: refreshHz,
            WifiSsid: null,
            InstalledAppCount: userPkgs.Count,
            Transports: resolvedTransports);
    }

    public async Task<DeviceInfo> DetectDeviceAsync()
    {
        var all = await DetectDevicesAsync();
        return all[0];
    }

    private async Task<string?> TryShellAsync(string serial, string cmd, int timeoutSeconds)
    {
        try { return await ShellAsync(serial, cmd, timeoutSeconds); }
        catch { return null; }
    }

    private async Task<int> QueryCompanionUidAsync(string serial)
    {
        var output = await ShellAsync(serial, $"content call --uri {ShizukuProvider} --method companionStatus", 5);
        var idx = output.IndexOf("omniquestShellUid=", StringComparison.Ordinal);
        if (idx < 0)
        {
            throw new AdbException("服务状态不可用", "未收到正式版激活接口响应。", "请确认已安装 OmniQuest 正式版。", output);
        }
        var tail = output[(idx + "omniquestShellUid=".Length)..];
        var numChars = new string(tail.TakeWhile(c => char.IsDigit(c) || c == '-').ToArray());
        if (!int.TryParse(numChars, out var uid))
        {
            throw new AdbException("服务状态不可用", "无法解析激活状态。", "请重试。", output);
        }
        return uid;
    }

    private static bool IsSafeDevicePath(string path)
    {
        if (string.IsNullOrEmpty(path) || path.Contains("..")) return false;
        return path.All(c => c < 128 && (char.IsLetterOrDigit(c) || "/._~+=-".Contains(c)));
    }

    private async Task<(int Version, string BaseApk, string LibDir)> VerifyApkAsync(string serial, string? remoteApkPath)
    {
        var dexBytes = ResolveVerifierBytes();
        var name = $"oq-{Guid.NewGuid()}.dex";
        var localPath = Path.Combine(Path.GetTempPath(), name);
        var remoteDex = $"/data/local/tmp/{name}";
        await File.WriteAllBytesAsync(localPath, dexBytes);

        try
        {
            await RunAsync(["-s", serial, "push", localPath, remoteDex], 20);
            var arg = string.IsNullOrEmpty(remoteApkPath) ? "" : $" {remoteApkPath}";
            var cmd = $"CLASSPATH={remoteDex} app_process /system/bin QuestVerifier none{arg}";
            var (ok, reply) = await RunRawAsync(["-s", serial, "shell", cmd], 25);
            await RunRawAsync(["-s", serial, "shell", $"rm -f {remoteDex}"], 6);

            if (!ok)
            {
                if (reply.Contains("SIGNATURE_CONFLICT") || reply.Contains("INSTALLED_SIGNER"))
                    throw new AdbException("签名不一致", "已保留原有应用及其数据，请使用相同签名的正式版。", "不要混装调试版与正式版。", reply);
                if (reply.Contains("VERSION_DOWNGRADE"))
                    throw new AdbException("版本过低", "保留头显上已安装的新版本。", "请选择更高版本。", reply);
                throw new AdbException("无法验证正式版身份", "包名或签名不匹配、版本过低，或头显无法完成校验。", "请选择本项目签名的 OmniQuest 正式版。", reply);
            }

            string ReadField(string prefix) =>
                reply.Split('\n')
                    .Select(l => l.Trim())
                    .FirstOrDefault(l => l.StartsWith(prefix, StringComparison.Ordinal))?[prefix.Length..] ?? "";

            if (!int.TryParse(ReadField("OQ_VERIFIED "), out var ver))
            {
                throw new AdbException("无法验证正式版身份", "校验输出异常。", "请重试。", reply);
            }

            var baseApk = ReadField("OQ_BASE ");
            var libDir = ReadField("OQ_LIB ");
            if (remoteApkPath is null)
            {
                if (!baseApk.EndsWith("/base.apk", StringComparison.Ordinal) ||
                    !baseApk.StartsWith("/data/app/", StringComparison.Ordinal) ||
                    !baseApk.Contains($"/{OmniPackageName}-", StringComparison.Ordinal) ||
                    !IsSafeDevicePath(baseApk))
                {
                    throw new AdbException("无法验证正式版路径", "已安装路径不符合安全要求。", "请重新安装正式版。", baseApk);
                }
                var dir = baseApk[..^"/base.apk".Length];
                if (libDir != $"{dir}/lib/arm64")
                {
                    throw new AdbException("无法验证正式版组件路径", "原生库目录校验未通过。", "请重新安装正式版。", libDir);
                }
            }
            return (ver, baseApk, libDir);
        }
        finally
        {
            try { File.Delete(localPath); } catch { }
            await RunRawAsync(["-s", serial, "shell", $"rm -f {remoteDex}"], 6);
        }
    }

    public async Task<string> ActivateAsync(string serial)
    {
        var verified = await VerifyApkAsync(serial, null);
        int uid = -1;
        try { uid = await QueryCompanionUidAsync(serial); } catch { }
        if (uid != 2000 && uid != -1)
        {
            throw new AdbException("已有其他服务", "请先在头显内关闭当前 Root 服务。", "关闭后重试激活。", $"uid={uid}");
        }

        foreach (var permission in new[] { "DUMP", "WRITE_SECURE_SETTINGS" })
        {
            try { await ShellAsync(serial, $"pm grant {OmniPackageName} android.permission.{permission}"); } catch { }
        }

        if (uid != 2000)
        {
            // Stop any stale embedded Shizuku process so the fresh instance always calls sendEmbeddedBinder into the current OmniQuest process.
            await TryShellAsync(serial, "pkill -f omniquest_shizuku 2>/dev/null || true", 5);
            var cmd = $"trap '' HUP; CLASSPATH='{verified.BaseApk}' /system/bin/nohup /system/bin/app_process -Domniquest.manager.package={OmniPackageName} -Domniquest.desktop=true -Dshizuku.library.path='{verified.LibDir}' /system/bin --nice-name=omniquest_shizuku rikka.shizuku.server.ShizukuService >/dev/null 2>&1 </dev/null & sleep 0.4";
            await ShellAsync(serial, cmd);
        }

        for (int i = 0; i < 18; i++)
        {
            try
            {
                if (await QueryCompanionUidAsync(serial) == 2000)
                {
                    var launch = await RunRawAsync(["-s", serial, "shell", $"am start -n {OmniPackageName}/com.omniquest.app.MainActivity"], 10);
                    return launch.Ok && !launch.Output.Contains("Error")
                        ? "已授予权限并激活内置 Shizuku 服务，可拔线使用。"
                        : "权限与服务已激活，请在头显内打开 OmniQuest。";
                }
            }
            catch { }
            await Task.Delay(400);
        }

        var ps = await TryShellAsync(serial, "ps -A 2>/dev/null | grep omniquest_shizuku || true", 5) ?? "";
        if (ps.Contains("omniquest_shizuku", StringComparison.Ordinal))
        {
            await RunRawAsync(["-s", serial, "shell", $"am start -n {OmniPackageName}/com.omniquest.app.MainActivity"], 10);
            return "已授予权限并启动内置 Shizuku 服务，请在头显内查看。";
        }

        throw new AdbException("服务启动超时", "未能确认已获得 Shell 服务。", "保持 USB 连接，可直接点击重试激活。");
    }

    public async Task<string> InstallLocalApkAsync(string serial, string localApkPath, bool activateAfter)
    {
        var staged = $"/data/local/tmp/oq-{Guid.NewGuid()}.apk";
        try
        {
            await RunAsync(["-s", serial, "push", localApkPath, staged], 180);
            await VerifyApkAsync(serial, staged);
            var installOut = await RunAsync(["-s", serial, "shell", "pm", "install", "-r", staged], 180);
            if (!installOut.Contains("Success"))
            {
                throw AdbException.Translated(installOut);
            }

            if (activateAfter)
            {
                var actMsg = await ActivateAsync(serial);
                return $"安装成功。{actMsg}";
            }
            return "已安装 OmniQuest 正式版。";
        }
        finally
        {
            await RunRawAsync(["-s", serial, "shell", $"rm -f {staged}"], 6);
        }
    }

    public async Task<string> InstallReleaseAsync(
        string serial,
        ReleaseInfo release,
        bool activateAfter,
        Action<string, double?> onProgress)
    {
        if (!release.IsInstallable || string.IsNullOrEmpty(release.DownloadUrl))
        {
            throw new AdbException("所选版本不可用", release.BlockedReason ?? "缺少校验信息。", "请选择其他有效正式版。");
        }

        onProgress("正在连接下载服务器…", 0);
        using var response = await Http.GetAsync(release.DownloadUrl, HttpCompletionOption.ResponseHeadersRead);
        if (!response.IsSuccessStatusCode)
        {
            throw new AdbException("下载失败", $"服务器返回状态码 {(int)response.StatusCode}。", "请检查网络后重试，或使用本地 APK 安装。");
        }

        var expectedTotal = release.SizeBytes > 0 ? release.SizeBytes : (response.Content.Headers.ContentLength ?? 0);
        var localApk = Path.Combine(Path.GetTempPath(), $"OmniQuest-{Guid.NewGuid()}.apk");

        try
        {
            using (var netStream = await response.Content.ReadAsStreamAsync())
            using (var fileStream = File.Create(localApk))
            using (var sha = IncrementalHash.CreateHash(HashAlgorithmName.SHA256))
            {
                var buffer = new byte[65536];
                long downloaded = 0;
                int lastPct = -1;
                int read;
                while ((read = await netStream.ReadAsync(buffer)) > 0)
                {
                    await fileStream.WriteAsync(buffer.AsMemory(0, read));
                    sha.AppendData(buffer, 0, read);
                    downloaded += read;

                    if (expectedTotal > 0)
                    {
                        var frac = Math.Clamp((double)downloaded / expectedTotal, 0.0, 1.0);
                        var pct = (int)(frac * 100);
                        if (pct != lastPct)
                        {
                            lastPct = pct;
                            onProgress(
                                $"正在下载 {release.TagName}（{downloaded / 1_000_000.0:0.0} / {expectedTotal / 1_000_000.0:0.0} MB）",
                                frac * 100.0);
                        }
                    }
                }
                await fileStream.FlushAsync();

                onProgress("正在核对安装包完整性（SHA-256）…", 100);
                var digest = Convert.ToHexString(sha.GetHashAndReset()).ToLowerInvariant();
                if ((expectedTotal > 0 && downloaded != expectedTotal) || digest != release.Sha256.ToLowerInvariant())
                {
                    throw new AdbException(
                        "安装包校验失败",
                        "下载文件的大小或 SHA-256 与官方发布记录不一致，已中止安装。",
                        "请检查网络后重新下载。",
                        digest);
                }
            }

            onProgress($"正在安装 {release.TagName} 到头显，请保持连接…", null);
            return await InstallLocalApkAsync(serial, localApk, activateAfter);
        }
        finally
        {
            try { File.Delete(localApk); } catch { }
        }
    }

    private static (int Major, int Minor, int Patch)? ParseSemVer(string tag)
    {
        var clean = tag.Trim().TrimStart('v', 'V');
        var parts = clean.Split('.');
        if (parts.Length is not (2 or 3)) return null;
        if (!int.TryParse(parts[0], out var ma) || !int.TryParse(parts[1], out var mi)) return null;
        int pa = 0;
        if (parts.Length == 3 && !int.TryParse(parts[2], out pa)) return null;
        return (ma, mi, pa);
    }

    private static bool IsAtLeast112((int Major, int Minor, int Patch) v) =>
        v.Major != 1 ? v.Major > 1 : (v.Minor != 1 ? v.Minor > 1 : v.Patch >= 2);

    public async Task<List<ReleaseInfo>> FetchReleasesAsync()
    {
        try
        {
            var apiList = await FetchReleasesFromApiAsync();
            if (apiList.Count > 0) return apiList;
        }
        catch { }

        return await FetchReleasesFromHtmlAsync();
    }

    private async Task<List<ReleaseInfo>> FetchReleasesFromApiAsync()
    {
        using var req = new HttpRequestMessage(HttpMethod.Get, RepoReleasesApi);
        req.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/vnd.github+json"));
        using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(8));
        using var res = await Http.SendAsync(req, cts.Token);
        res.EnsureSuccessStatusCode();

        using var doc = JsonDocument.Parse(await res.Content.ReadAsStringAsync(cts.Token));
        var collected = new List<((int, int, int) Ver, ReleaseInfo Info)>();

        foreach (var el in doc.RootElement.EnumerateArray())
        {
            if (el.TryGetProperty("draft", out var d) && d.GetBoolean()) continue;
            if (el.TryGetProperty("prerelease", out var p) && p.GetBoolean()) continue;
            var tag = el.GetProperty("tag_name").GetString() ?? "";
            var ver = ParseSemVer(tag);
            if (ver is null) continue;
            var relName = el.TryGetProperty("name", out var nEl) && nEl.ValueKind == JsonValueKind.String ? nEl.GetString() ?? tag : tag;

            if (!IsAtLeast112(ver.Value))
            {
                collected.Add((ver.Value, new ReleaseInfo { TagName = tag, ReleaseName = relName, BlockedReason = "存在已知问题，禁止安装" }));
                continue;
            }

            JsonElement? matched = null;
            int matchCount = 0;
            if (el.TryGetProperty("assets", out var assets) && assets.ValueKind == JsonValueKind.Array)
            {
                foreach (var asset in assets.EnumerateArray())
                {
                    var name = asset.GetProperty("name").GetString() ?? "";
                    var url = asset.GetProperty("browser_download_url").GetString() ?? "";
                    var lower = name.ToLowerInvariant();
                    if (lower.StartsWith("omniquest") && lower.EndsWith(".apk") &&
                        !lower.Contains("debug") && !lower.Contains("omnispace") && !lower.Contains("test") &&
                        url.StartsWith(AllowedDownloadPrefix, StringComparison.Ordinal))
                    {
                        matched = asset;
                        matchCount++;
                    }
                }
            }

            if (matchCount != 1 || matched is null)
            {
                collected.Add((ver.Value, new ReleaseInfo { TagName = tag, ReleaseName = relName, BlockedReason = "安装包或校验信息不可用" }));
                continue;
            }

            var m = matched.Value;
            var rawDigest = (m.TryGetProperty("digest", out var digEl) && digEl.ValueKind == JsonValueKind.String ? digEl.GetString() ?? "" : "")
                .Replace("sha256:", "", StringComparison.OrdinalIgnoreCase).Trim().ToLowerInvariant();
            bool validHex = rawDigest.Length == 64 && rawDigest.All(Uri.IsHexDigit);

            collected.Add((ver.Value, new ReleaseInfo
            {
                TagName = tag,
                ReleaseName = relName,
                AssetName = m.GetProperty("name").GetString() ?? "",
                DownloadUrl = validHex ? m.GetProperty("browser_download_url").GetString() : null,
                Sha256 = validHex ? rawDigest : "",
                SizeBytes = m.TryGetProperty("size", out var sz) ? sz.GetInt64() : 0,
                BlockedReason = validHex ? null : "缺少校验值"
            }));
        }

        return NormalizeReleases(collected);
    }

    private async Task<List<ReleaseInfo>> FetchReleasesFromHtmlAsync()
    {
        using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(15));
        var html = await Http.GetStringAsync(ReleasePageBase, cts.Token);
        var sections = html.Split("data-release-anchor=\"release-");
        var tags = new List<string>();

        foreach (var raw in sections.Skip(1))
        {
            var section = raw.Split("</section>")[0];
            var q = section.IndexOf('"');
            if (q <= 0) continue;
            var tag = section[..q];
            if (ParseSemVer(tag) is null) continue;
            if (section.Contains(">Pre-release<") || section.Contains(">Prerelease<")) continue;
            if (!section.Contains($"src=\"{ReleasePageBase}/expanded_assets/{tag}\"")) continue;
            tags.Add(tag);
        }

        if (tags.Count == 0)
        {
            throw new AdbException("无法读取正式版列表", "GitHub 接口与发布页均未返回可识别的版本。", "请检查网络后刷新重试，或使用本地 APK 安装。");
        }

        var collected = new List<((int, int, int) Ver, ReleaseInfo Info)>();
        foreach (var tag in tags)
        {
            var ver = ParseSemVer(tag);
            if (ver is null) continue;
            if (!IsAtLeast112(ver.Value))
            {
                collected.Add((ver.Value, new ReleaseInfo { TagName = tag, ReleaseName = tag, BlockedReason = "存在已知问题，禁止安装" }));
                continue;
            }

            string assetHtml;
            try
            {
                assetHtml = await Http.GetStringAsync($"{ReleasePageBase}/expanded_assets/{tag}", cts.Token);
            }
            catch
            {
                continue;
            }

            var prefix = $"{AllowedDownloadPrefix}{tag}/";
            var matched = new List<(string Name, string Url, string Sha)>();
            foreach (var rowRaw in assetHtml.Split("<li ").Skip(1))
            {
                var row = rowRaw.Split("</li>")[0];
                var hrefIdx = row.IndexOf("href=\"", StringComparison.Ordinal);
                if (hrefIdx < 0) continue;
                var after = row[(hrefIdx + 6)..];
                var endQ = after.IndexOf('"');
                if (endQ <= 0) continue;
                var fullUrl = "https://github.com" + after[..endQ];
                if (!fullUrl.StartsWith(prefix, StringComparison.Ordinal)) continue;
                var name = fullUrl[prefix.Length..];
                var lower = name.ToLowerInvariant();
                if (name.Contains('/') || !lower.StartsWith("omniquest") || !lower.EndsWith(".apk") ||
                    lower.Contains("debug") || lower.Contains("omnispace") || lower.Contains("test"))
                    continue;
                var shaMatch = Regex.Match(row, @"value=""sha256:([a-f0-9]{64})""");
                matched.Add((name, fullUrl, shaMatch.Success ? shaMatch.Groups[1].Value : ""));
            }

            if (matched.Count == 1 && matched[0].Sha.Length == 64)
            {
                collected.Add((ver.Value, new ReleaseInfo
                {
                    TagName = tag,
                    ReleaseName = tag,
                    AssetName = matched[0].Name,
                    DownloadUrl = matched[0].Url,
                    Sha256 = matched[0].Sha
                }));
            }
            else
            {
                collected.Add((ver.Value, new ReleaseInfo { TagName = tag, ReleaseName = tag, BlockedReason = "安装包或校验信息不可用" }));
            }
        }

        return NormalizeReleases(collected);
    }

    private static List<ReleaseInfo> NormalizeReleases(List<((int Major, int Minor, int Patch) Ver, ReleaseInfo Info)> items)
    {
        var seen = new HashSet<string>();
        var result = new List<ReleaseInfo>();
        foreach (var entry in items.OrderByDescending(x => x.Ver.Major).ThenByDescending(x => x.Ver.Minor).ThenByDescending(x => x.Ver.Patch))
        {
            if (seen.Add($"{entry.Ver.Major}.{entry.Ver.Minor}.{entry.Ver.Patch}"))
            {
                result.Add(entry.Info);
            }
        }
        if (result.Count > 0) result[0].IsLatest = true;
        return result;
    }

    public async Task<string> ForceStopAsync(string serial, string packageName = OmniPackageName)
    {
        await ShellAsync(serial, $"am force-stop {EscapeShellArg(packageName)}");
        return $"已强制停止 {packageName}，应用数据已保留。";
    }

    public async Task<string> PauseKeyMappingsAsync(string serial)
    {
        var output = await ShellAsync(serial, $"content call --uri {ShizukuProvider} --method pauseKeyMappings");
        if (!output.Contains("omniquestMappingsPaused=true"))
        {
            throw new AdbException("未确认关闭按键映射", "头显未返回暂停确认。", "请确认已安装最新正式版。", output);
        }
        return "已关闭全部按键映射，规则已保留。";
    }

    public async Task<List<RemoteFileItem>> ListFilesAsync(string serial, string remotePath)
    {
        var cleanBase = remotePath.EndsWith('/') && remotePath.Length > 1 ? remotePath[..^1] : remotePath;
        // Always append trailing slash so Android symlinks like /sdcard -> /storage/self/primary list their contents.
        var listTarget = cleanBase.EndsWith('/') ? cleanBase : $"{cleanBase}/";
        var (ok, output) = await RunRawAsync(["-s", serial, "shell", $"ls -la {EscapeShellArg(listTarget)}"], 12);
        if (!ok)
        {
            if (output.Contains("No such file", StringComparison.OrdinalIgnoreCase)) return [];
            throw AdbException.Translated(output);
        }

        var items = new List<RemoteFileItem>();

        foreach (var rawLine in output.Split('\n'))
        {
            var line = rawLine.Trim();
            if (string.IsNullOrEmpty(line) || line.StartsWith("total ")) continue;
            var cols = line.Split([' ', '\t'], StringSplitOptions.RemoveEmptyEntries);
            if (cols.Length < 8) continue;
            var perms = cols[0];
            bool isDir = perms.StartsWith('d');
            long.TryParse(cols[4], out var size);
            var dateText = $"{cols[5]} {cols[6]}";

            int cursor = 0;
            for (int i = 0; i < 7; i++)
            {
                while (cursor < line.Length && !char.IsWhiteSpace(line[cursor])) cursor++;
                while (cursor < line.Length && char.IsWhiteSpace(line[cursor])) cursor++;
            }
            if (cursor >= line.Length) continue;
            var name = line[cursor..].Trim();
            if (name is "." or ".." or "") continue;

            items.Add(new RemoteFileItem
            {
                Name = name,
                Path = $"{cleanBase}/{name}",
                IsDirectory = isDir,
                SizeBytes = size,
                ModifiedText = dateText
            });
        }

        return items
            .OrderByDescending(f => f.IsDirectory)
            .ThenBy(f => f.Name, StringComparer.OrdinalIgnoreCase)
            .ToList();
    }

    public async Task<string> PushFileAsync(string serial, string localPath, string remoteDir)
    {
        var cleanBase = remoteDir.EndsWith('/') ? remoteDir[..^1] : remoteDir;
        var fileName = Path.GetFileName(localPath);
        await RunAsync(["-s", serial, "push", localPath, $"{cleanBase}/{fileName}"], 180);
        return $"已传输「{fileName}」到头显。";
    }

    public async Task<string> PullFileAsync(string serial, string remotePath, string destinationPath)
    {
        await RunAsync(["-s", serial, "pull", remotePath, destinationPath], 180);
        return $"已导出到 {Path.GetFileName(destinationPath)}。";
    }

    public Task MakeDirectoryAsync(string serial, string remotePath) =>
        ShellAsync(serial, $"mkdir -p {EscapeShellArg(remotePath)}");

    public Task DeletePathAsync(string serial, string remotePath) =>
        ShellAsync(serial, $"rm -rf {EscapeShellArg(remotePath)}");

    public async Task<string> RestartAdbAsync()
    {
        await RunRawAsync(["kill-server"], 6);
        var (ok, output) = await RunRawAsync(["start-server"], 10);
        return ok ? "已重启 ADB 服务。" : $"重启 ADB 失败：{output}";
    }

    public async Task<string> ConnectWirelessAsync(string endpoint)
    {
        var trimmed = endpoint.Trim();
        if (string.IsNullOrEmpty(trimmed))
        {
            throw new AdbException("地址为空", "请输入头显 IP:端口。", "例如 192.168.1.25:5555。");
        }
        var target = trimmed.Contains(':') ? trimmed : $"{trimmed}:5555";
        var output = await RunAsync(["connect", target], 12);
        if (output.Contains("connected to", StringComparison.OrdinalIgnoreCase) ||
            output.Contains("already connected", StringComparison.OrdinalIgnoreCase))
        {
            return $"已无线连接到 {target}。";
        }
        throw new AdbException("无线连接失败", output, "请确认头显与电脑在同一局域网且已开启无线调试。", output);
    }

    public async Task<string> PushClipboardTextAsync(string serial, string text)
    {
        await TryShellAsync(serial, $"am broadcast -a clipper.set -e text {EscapeShellArg(text)} >/dev/null 2>&1 || true", 5);
        var tmpLocal = Path.Combine(Path.GetTempPath(), $"oq-clip-{Guid.NewGuid()}.txt");
        await File.WriteAllTextAsync(tmpLocal, text, Encoding.UTF8);
        try
        {
            await RunAsync(["-s", serial, "push", tmpLocal, "/sdcard/Download/OmniQuest-Clipboard.txt"], 15);
            return "已将剪贴板内容同步到头显 Download/OmniQuest-Clipboard.txt。";
        }
        finally
        {
            try { File.Delete(tmpLocal); } catch { }
        }
    }

    public async Task<List<DiagnosticItem>> RunDiagnosticsAsync(DeviceInfo? device)
    {
        var items = new List<DiagnosticItem>();
        string? adbPath = null;
        try { adbPath = ResolveAdbPath(); } catch { }

        var adbCheck = await RunRawAsync(["version"], 5);
        var firstLine = adbCheck.Output.Split('\n', StringSplitOptions.RemoveEmptyEntries).FirstOrDefault() ?? "已就绪";
        items.Add(new DiagnosticItem
        {
            Id = "adb",
            Title = "内置 ADB 引擎",
            Status = adbCheck.Ok ? DiagnosticStatus.Ok : DiagnosticStatus.Error,
            Summary = adbCheck.Ok ? $"正常（{firstLine.Trim()}）" : "不可用",
            Detail = adbPath
        });

        var devList = await RunRawAsync(["devices", "-l"], 6);
        var deviceLines = devList.Output
            .Split('\n', StringSplitOptions.RemoveEmptyEntries)
            .Skip(1)
            .Select(l => l.Trim())
            .Where(l => !string.IsNullOrEmpty(l))
            .ToList();

        if (!devList.Ok)
        {
            items.Add(new DiagnosticItem
            {
                Id = "usb",
                Title = "设备连接识别",
                Status = DiagnosticStatus.Error,
                Summary = "ADB 服务未能列出设备",
                Detail = devList.Output
            });
        }
        else if (deviceLines.Count == 0)
        {
            items.Add(new DiagnosticItem
            {
                Id = "usb",
                Title = "设备连接识别",
                Status = DiagnosticStatus.Warn,
                Summary = "未检测到已连接的 USB 设备",
                Detail = "请检查数据线是否支持数据传输、头显开发者模式是否开启，并确认已安装 Meta Quest ADB 驱动。"
            });
        }
        else if (deviceLines.Any(l => l.Contains("unauthorized")))
        {
            items.Add(new DiagnosticItem
            {
                Id = "usb",
                Title = "设备连接识别",
                Status = DiagnosticStatus.Warn,
                Summary = "已发现头显，等待头显内允许 USB 调试",
                Detail = "请戴上头显，在弹窗中勾选「一律允许」并点击「允许」。"
            });
        }
        else if (deviceLines.Any(l => l.Contains("offline")))
        {
            items.Add(new DiagnosticItem
            {
                Id = "usb",
                Title = "设备连接识别",
                Status = DiagnosticStatus.Warn,
                Summary = "设备处于离线状态",
                Detail = "请重新插拔数据线或点击「重启 ADB 服务」。"
            });
        }
        else if (deviceLines.Count > 1)
        {
            items.Add(new DiagnosticItem
            {
                Id = "usb",
                Title = "设备连接识别",
                Status = DiagnosticStatus.Warn,
                Summary = $"检测到 {deviceLines.Count} 台设备（请仅保留一台 Quest）",
                Detail = string.Join("\n", deviceLines)
            });
        }
        else
        {
            items.Add(new DiagnosticItem
            {
                Id = "usb",
                Title = "设备连接识别",
                Status = DiagnosticStatus.Ok,
                Summary = "已识别 1 台已授权设备",
                Detail = deviceLines[0]
            });
        }

        if (device is not null)
        {
            items.Add(new DiagnosticItem
            {
                Id = "device",
                Title = "头显型号与系统",
                Status = DiagnosticStatus.Ok,
                Summary = $"{device.FriendlyModel} · Android {device.AndroidVersion}（{(device.IsWireless ? "无线 ADB" : "USB")}）",
                Detail = $"序列号：{device.Serial}"
            });
            items.Add(new DiagnosticItem
            {
                Id = "app",
                Title = "OmniQuest 正式版",
                Status = device.Installed ? DiagnosticStatus.Ok : DiagnosticStatus.Warn,
                Summary = device.Installed ? $"已安装 v{device.InstalledVersion ?? "未知"}" : "尚未安装正式版",
                Detail = OmniPackageName
            });
            items.Add(new DiagnosticItem
            {
                Id = "service",
                Title = "权限与内置服务",
                Status = device.ServiceActive == true ? DiagnosticStatus.Ok : DiagnosticStatus.Warn,
                Summary = device.ServiceActive == true ? "已激活" : (device.ServiceActive == false ? "待激活" : "未确认"),
                Detail = "DUMP + WRITE_SECURE_SETTINGS + 内置 Shizuku"
            });
            if (device.StorageFreeBytes.HasValue)
            {
                items.Add(new DiagnosticItem
                {
                    Id = "storage",
                    Title = "可用存储空间",
                    Status = device.StorageFreeBytes.Value > 2L * 1024 * 1024 * 1024 ? DiagnosticStatus.Ok : DiagnosticStatus.Warn,
                    Summary = ByteFormatter.Format(device.StorageFreeBytes.Value)
                });
            }
        }

        return items;
    }
}
