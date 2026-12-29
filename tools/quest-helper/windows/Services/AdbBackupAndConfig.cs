using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using OmniQuestCompanion.Models;

namespace OmniQuestCompanion.Services;

public sealed partial class AdbService
{
    public static string Sha256File(string path)
    {
        using var sha = SHA256.Create();
        using var stream = File.OpenRead(path);
        return Convert.ToHexString(sha.ComputeHash(stream)).ToLowerInvariant();
    }

    public async Task<BackupManifest> CreateBackupAsync(
        DeviceInfo device,
        IReadOnlyList<QuestAppItem> apps,
        string destinationDir,
        bool includeApks,
        bool includeReadableConfig,
        bool incremental,
        Action<string, double?>? onProgress = null)
    {
        await ConfirmDeviceAsync(device);
        var packagesDir = Path.Combine(destinationDir, "packages");
        var configDir = Path.Combine(destinationDir, "omniquest-config");
        Directory.CreateDirectory(packagesDir);
        Directory.CreateDirectory(configDir);

        var manifestPath = Path.Combine(destinationDir, "manifest.json");
        var previousByPkg = new Dictionary<string, BackupAppEntry>();
        if (incremental && File.Exists(manifestPath))
        {
            try
            {
                var prev = JsonSerializer.Deserialize<BackupManifest>(File.ReadAllText(manifestPath, Encoding.UTF8));
                if (prev is not null)
                    foreach (var e in prev.Apps) previousByPkg[e.PackageName] = e;
            }
            catch { }
        }

        var entries = new List<BackupAppEntry>();
        var skipped = new List<string>();
        var inaccessible = new List<string>
        {
            "Android/data 私有应用存档受系统分区存储限制无法通过非 Root ADB 完整备份；安装包备份不等同于完整游戏存档备份。"
        };

        var userApps = apps.Where(a => !a.System).ToList();
        for (int i = 0; i < userApps.Count; i++)
        {
            var app = userApps[i];
            onProgress?.Invoke($"备份 {i + 1}/{userApps.Count}：{app.DisplayName}", userApps.Count == 0 ? 100 : (double)i / userApps.Count * 100.0);

            if (!includeApks)
            {
                entries.Add(new BackupAppEntry(app.PackageName, app.DisplayName, app.Version, app.Code, null, null, Math.Max(0, app.Bytes), app.Paths.Length > 1, app.Obb.Length, app.ObbReadable, "仅清单快照"));
                continue;
            }

            var expectedPath = Path.Combine(packagesDir, app.ExportName);
            if (incremental && previousByPkg.TryGetValue(app.PackageName, out var prev) && prev.VersionCode == app.Code && File.Exists(expectedPath) && Sha256File(expectedPath) == prev.Sha256)
            {
                entries.Add(prev);
                skipped.Add($"{app.DisplayName}（版本未变且校验一致，增量跳过）");
                continue;
            }

            if (!app.ObbReadable)
                inaccessible.Add($"{app.DisplayName} ({app.PackageName})：OBB 目录不可读，仅导出安装包。");

            try
            {
                var targetDir = File.Exists(expectedPath) ? Path.Combine(packagesDir, $"v{app.Code}") : packagesDir;
                Directory.CreateDirectory(targetDir);
                await ExportPackageAsync(device, app, targetDir);
                var exported = Path.Combine(targetDir, app.ExportName);
                var rel = Path.GetRelativePath(destinationDir, exported).Replace('\\', '/');
                entries.Add(new BackupAppEntry(app.PackageName, app.DisplayName, app.Version, app.Code, rel, Sha256File(exported), new FileInfo(exported).Length, app.Paths.Length > 1, app.Obb.Length, app.ObbReadable, app.ObbReadable ? null : "OBB 不可读"));
            }
            catch (Exception ex)
            {
                skipped.Add($"{app.DisplayName} 导出失败：{ex.Message}");
            }
        }

        if (includeReadableConfig)
        {
            onProgress?.Invoke("备份头显可读的 OmniQuest 配置导出文件…", 95);
            string[] remoteConfigs = ["/sdcard/Download/OmniKey.json", "/sdcard/Download/OmniKey-profile.json", "/sdcard/Download/OmniQuest-Config"];
            foreach (var remote in remoteConfigs)
            {
                if (await RemotePathExistsAsync(device.Serial, remote))
                {
                    var dest = Path.Combine(configDir, Path.GetFileName(remote));
                    if (!File.Exists(dest) && !Directory.Exists(dest))
                        await RunRawAsync(["-s", device.Serial, "pull", remote, dest], 60);
                }
            }
        }

        var manifest = new BackupManifest(
            1, DateTimeOffset.Now.ToString("O"), device.FriendlyModel, device.AppScope.Hardware,
            device.AndroidVersion, device.AppScope.User, includeApks, includeReadableConfig,
            entries, skipped, inaccessible);
        File.WriteAllText(manifestPath, JsonSerializer.Serialize(manifest, new JsonSerializerOptions { WriteIndented = true }), Encoding.UTF8);
        onProgress?.Invoke("备份完成", 100);
        return manifest;
    }

    public async Task<(BackupManifest Manifest, List<RestoreDryRunItem> Items)> DryRunRestoreBackupAsync(DeviceInfo device, string backupDir)
    {
        await ConfirmDeviceAsync(device);
        var manifestPath = Path.Combine(backupDir, "manifest.json");
        var manifest = JsonSerializer.Deserialize<BackupManifest>(File.ReadAllText(manifestPath, Encoding.UTF8))
            ?? throw new AdbException("清单无效", "无法解析 backup manifest.json。", "请确认选择的是有效的备份目录。");

        var results = new List<RestoreDryRunItem>();
        foreach (var entry in manifest.Apps)
        {
            if (string.IsNullOrEmpty(entry.ArchiveFile))
            {
                results.Add(new RestoreDryRunItem(entry.PackageName, entry.Label, "", "仅清单记录", true, "此条目不包含安装包文件", false));
                continue;
            }
            var fullPath = Path.Combine(backupDir, entry.ArchiveFile.Replace('/', Path.DirectorySeparatorChar));
            if (!File.Exists(fullPath))
            {
                results.Add(new RestoreDryRunItem(entry.PackageName, entry.Label, entry.ArchiveFile, "文件缺失", false, $"找不到 {entry.ArchiveFile}", false));
                continue;
            }
            if (!string.IsNullOrEmpty(entry.Sha256) && Sha256File(fullPath) != entry.Sha256)
            {
                results.Add(new RestoreDryRunItem(entry.PackageName, entry.Label, entry.ArchiveFile, "校验不通过", false, "SHA-256 与清单不符", false));
                continue;
            }

            var ext = Path.GetExtension(fullPath).TrimStart('.').ToLowerInvariant();
            var remote = $"/data/local/tmp/oq-{Guid.NewGuid()}.{(ext == "apk" ? "apk" : "zip")}";
            try
            {
                await RunAsync(["-s", device.Serial, "push", fullPath, remote], 300);
                var checkJson = await PackageCommandAsync(device, "OQ_CHECK_JSON ", "check", device.AppScope.User.ToString(), remote);
                await RunRawAsync(["-s", device.Serial, "shell", $"rm -f {remote}"], 6);

                using var doc = JsonDocument.Parse(checkJson);
                var root = doc.RootElement;
                bool sigMatch = root.TryGetProperty("signatureMatch", out var sm) && sm.GetBoolean();
                long installedVer = root.TryGetProperty("installedVersionCode", out var iv) ? iv.GetInt64() : -1;
                long ver = root.TryGetProperty("versionCode", out var vc) ? vc.GetInt64() : entry.VersionCode;
                int apkCount = root.TryGetProperty("apkCount", out var ac) ? ac.GetInt32() : 1;
                int obbCount = root.TryGetProperty("obbCount", out var oc) ? oc.GetInt32() : 0;
                var status = !sigMatch ? "签名冲突" : (installedVer == ver ? "同版本已安装" : "可恢复安装");
                results.Add(new RestoreDryRunItem(entry.PackageName, entry.Label, entry.ArchiveFile, status, sigMatch, $"APK {apkCount} 个，OBB {obbCount} 个", sigMatch));
            }
            catch (Exception ex)
            {
                await RunRawAsync(["-s", device.Serial, "shell", $"rm -f {remote}"], 6);
                results.Add(new RestoreDryRunItem(entry.PackageName, entry.Label, entry.ArchiveFile, "冲突/跳过", false, ex.Message, false));
            }
        }
        return (manifest, results);
    }

    public async Task<List<PermissionStatusItem>> InspectOmniQuestPermissionsAsync(DeviceInfo device)
    {
        await ConfirmDeviceAsync(device);
        var dump = await TryShellAsync(device.Serial, $"dumpsys package {OmniPackageName} | grep -E 'granted=true|granted=false'", 8) ?? "";
        (string Id, string Name, string Desc)[] checks =
        [
            ("android.permission.DUMP", "系统诊断读取 (DUMP)", "用于性能监控、状态诊断与回读"),
            ("android.permission.WRITE_SECURE_SETTINGS", "安全设置写入", "用于快捷设置、输入法与息屏/唤醒调节"),
            ("android.permission.POST_NOTIFICATIONS", "通知权限", "用于前台服务与投屏状态提示"),
            ("android.permission.RECORD_AUDIO", "音频录制权限", "用于投屏音频采集")
        ];
        return checks.Select(c => new PermissionStatusItem(c.Id, c.Name, dump.Contains($"{c.Id}: granted=true", StringComparison.Ordinal), c.Desc)).ToList();
    }

    public async Task<string> PushConfigFileToQuestAsync(DeviceInfo device, string jsonText, string fileName)
    {
        await ConfirmDeviceAsync(device);
        var safeName = ValidateFileName(fileName);
        const string remoteDir = "/sdcard/Download/OmniQuest-Config";
        await MakeDirectoryAsync(device.Serial, remoteDir);
        var remotePath = $"{remoteDir}/{safeName}";
        var tmp = Path.Combine(Path.GetTempPath(), $"oq-cfg-{Guid.NewGuid()}.json");
        try
        {
            File.WriteAllText(tmp, jsonText, new UTF8Encoding(false));
            await RunAsync(["-s", device.Serial, "push", tmp, remotePath], 20);
            return $"已写入头显 {remotePath}，可在头显端 OmniQuest 对应模块中导入生效。";
        }
        finally
        {
            try { File.Delete(tmp); } catch { }
        }
    }

    public async Task<string> PullConfigFileFromQuestAsync(DeviceInfo device, string fileName)
    {
        await ConfirmDeviceAsync(device);
        var safeName = ValidateFileName(fileName);
        string[] candidates = [$"/sdcard/Download/OmniQuest-Config/{safeName}", $"/sdcard/Download/{safeName}"];
        foreach (var path in candidates)
        {
            if (await RemotePathExistsAsync(device.Serial, path))
                return await ShellAsync(device.Serial, $"cat {EscapeShellArg(path)}", 10);
        }
        throw new AdbException("头显尚未导出此配置", $"未在 /sdcard/Download 或 OmniQuest-Config 中找到 {safeName}。", "请先在头显端对应功能页点击导出，或直接在电脑端离线新建/打开本地 JSON。");
    }
}
