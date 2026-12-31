using System.Globalization;
using System.Security.Cryptography;
using OmniQuestCompanion.Models;

namespace OmniQuestCompanion.Services;

public sealed partial class AdbService
{
    private static readonly string[] AllowedRoots = ["/sdcard", "/storage/emulated"];

    public static string NormalizeRemotePath(string raw)
    {
        var trimmed = (raw ?? "").Trim();
        if (string.IsNullOrEmpty(trimmed)) return "/sdcard";
        var stack = new List<string>();
        foreach (var comp in trimmed.Split('/', StringSplitOptions.RemoveEmptyEntries))
        {
            if (comp == ".") continue;
            if (comp == "..")
            {
                if (stack.Count > 0) stack.RemoveAt(stack.Count - 1);
            }
            else
            {
                stack.Add(comp);
            }
        }
        return stack.Count == 0 ? "/sdcard" : "/" + string.Join("/", stack);
    }

    public static string ValidateManagedPath(string raw)
    {
        var path = NormalizeRemotePath(raw);
        if (path.Contains('\0') || path.Contains('\n') || path.Contains('\r'))
            throw new AdbException("路径无效", "路径包含非法控制字符。", "请检查文件名或目标目录。", raw);
        if (!AllowedRoots.Any(r => path == r || path.StartsWith(r + "/", StringComparison.Ordinal)))
            throw new AdbException("路径越界", "仅允许在头显用户存储目录（/sdcard）内执行文件操作。", "请选择 /sdcard 下的目录。", path);
        return path;
    }

    public static string ValidateFileName(string name)
    {
        var trimmed = (name ?? "").Trim();
        if (string.IsNullOrEmpty(trimmed) || trimmed is "." or ".." || trimmed.Contains('/') || trimmed.Contains('\\') || trimmed.Contains('\0'))
            throw new AdbException("名称无效", "文件名不能为空或包含路径分隔符（/ 或 \\）。", "请使用常规字符命名。", name);
        return trimmed;
    }

    public async Task<bool> RemotePathExistsAsync(string serial, string remotePath)
    {
        var safe = ValidateManagedPath(remotePath);
        var outText = await ShellAsync(serial, $"[ -e {EscapeShellArg(safe)} ] && echo EXISTS || echo MISSING", 6);
        return outText.Contains("EXISTS", StringComparison.Ordinal);
    }

    public async Task<long?> RemoteFileSizeAsync(string serial, string remotePath)
    {
        try
        {
            var safe = ValidateManagedPath(remotePath);
            var outText = await TryShellAsync(serial, $"stat -c %s {EscapeShellArg(safe)} 2>/dev/null || wc -c < {EscapeShellArg(safe)}", 8);
            return long.TryParse((outText ?? "").Trim(), out var sz) ? sz : null;
        }
        catch { return null; }
    }

    public async Task<string?> RemoteSha256Async(string serial, string remotePath)
    {
        try
        {
            var safe = ValidateManagedPath(remotePath);
            var outText = await TryShellAsync(serial, $"sha256sum {EscapeShellArg(safe)} 2>/dev/null", 30);
            var token = (outText ?? "").Split([' ', '\t'], StringSplitOptions.RemoveEmptyEntries).FirstOrDefault() ?? "";
            return token.Length == 64 ? token.ToLowerInvariant() : null;
        }
        catch { return null; }
    }

    public async Task RenamePathAsync(DeviceInfo device, string from, string newName)
    {
        await ConfirmDeviceAsync(device);
        var src = ValidateManagedPath(from);
        var cleanName = ValidateFileName(newName);
        var idx = src.LastIndexOf('/');
        var parent = idx <= 0 ? "/sdcard" : src[..idx];
        var dst = ValidateManagedPath($"{parent}/{cleanName}");
        if (src == dst) return;
        if (await RemotePathExistsAsync(device.Serial, dst))
            throw new AdbException("目标已存在", $"同目录下已存在「{cleanName}」，未覆盖。", "请更换名称后再重命名。", dst);
        await ShellAsync(device.Serial, $"mv -n {EscapeShellArg(src)} {EscapeShellArg(dst)}", 20);
    }

    public async Task CopyOrMovePathAsync(DeviceInfo device, string source, string destDir, bool move)
    {
        await ConfirmDeviceAsync(device);
        var src = ValidateManagedPath(source);
        var dir = ValidateManagedPath(destDir);
        var leaf = src[(src.LastIndexOf('/') + 1)..];
        var dst = ValidateManagedPath($"{dir}/{leaf}");
        if (src == dst)
            throw new AdbException("无需操作", "源路径与目标路径相同。", "请选择其他目标目录。", dst);
        if (dst == src || dst.StartsWith(src + "/", StringComparison.Ordinal))
            throw new AdbException("检测到循环路径", $"不能将文件夹{(move ? "移动" : "复制")}到其自身或子目录中。", "请选择其他目标目录。", $"{src} -> {dst}");
        if (await RemotePathExistsAsync(device.Serial, dst))
            throw new AdbException("目标已存在", $"目标目录已存在「{leaf}」，已中止以防覆盖。", "请先重命名或选择空目录。", dst);
        var cmd = move
            ? $"mv -n {EscapeShellArg(src)} {EscapeShellArg(dst)}"
            : $"cp -r {EscapeShellArg(src)} {EscapeShellArg(dst)}";
        await ShellAsync(device.Serial, cmd, 120);
    }

    public async Task<List<MediaLibraryItem>> DiscoverMediaAsync(DeviceInfo device)
    {
        await ConfirmDeviceAsync(device);
        string[] roots = ["/sdcard/Oculus/Screenshots", "/sdcard/Oculus/VideoShots", "/sdcard/DCIM", "/sdcard/Pictures", "/sdcard/Movies"];
        var script = string.Join("; ", roots.Select(r =>
            $"if [ -d {EscapeShellArg(r)} ]; then find {EscapeShellArg(r)} -maxdepth 3 -type f \\( -iname '*.png' -o -iname '*.jpg' -o -iname '*.jpeg' -o -iname '*.webp' -o -iname '*.mp4' -o -iname '*.mkv' -o -iname '*.mov' \\) -exec stat -c '%Y|%s|%n' {{}} + 2>/dev/null; fi"));
        var (_, output) = await RunRawAsync(["-s", device.Serial, "shell", script], 25);
        var list = new List<MediaLibraryItem>();
        foreach (var raw in output.Split('\n', StringSplitOptions.RemoveEmptyEntries))
        {
            var parts = raw.Split('|', 3);
            if (parts.Length != 3 || !long.TryParse(parts[0], out var epoch) || !long.TryParse(parts[1], out var size)) continue;
            var path = parts[2].Trim();
            var name = System.IO.Path.GetFileName(path);
            var folder = System.IO.Path.GetFileName(System.IO.Path.GetDirectoryName(path) ?? "");
            var lower = name.ToLowerInvariant();
            bool isVideo = lower.EndsWith(".mp4") || lower.EndsWith(".mkv") || lower.EndsWith(".mov");
            bool is360 = lower.Contains("360") || lower.Contains("vr180") || lower.Contains("equirect");
            bool isStereo = lower.Contains("sbs") || lower.Contains("3d") || lower.Contains("stereo");
            var dt = epoch > 0 ? DateTimeOffset.FromUnixTimeSeconds(epoch).ToLocalTime().ToString("yyyy-MM-dd HH:mm", CultureInfo.InvariantCulture) : "未知";
            list.Add(new MediaLibraryItem
            {
                RemotePath = path,
                Name = name,
                FolderName = folder,
                SizeBytes = size,
                ModifiedEpoch = epoch,
                ModifiedText = dt,
                IsVideo = isVideo,
                Is360Likely = is360,
                IsStereoLikely = isStereo
            });
        }
        return list.OrderByDescending(i => i.ModifiedEpoch).ToList();
    }

    public async Task<string> FetchMediaPreviewAsync(DeviceInfo device, MediaLibraryItem item)
    {
        await ConfirmDeviceAsync(device);
        var cacheDir = System.IO.Path.Combine(System.IO.Path.GetTempPath(), "OmniQuestCompanionMedia", device.AppScope.Key);
        Directory.CreateDirectory(cacheDir);
        var safeName = $"{item.ModifiedEpoch}-{item.SizeBytes}-{item.Name}";
        foreach (var ch in System.IO.Path.GetInvalidFileNameChars()) safeName = safeName.Replace(ch, '_');
        var localPath = System.IO.Path.Combine(cacheDir, safeName);
        if (File.Exists(localPath) && new FileInfo(localPath).Length == item.SizeBytes)
            return localPath;
        await PullFileAsync(device.Serial, item.RemotePath, localPath);
        return localPath;
    }

    public async Task<StorageAnalysisReport> AnalyzeStorageAsync(DeviceInfo device, IReadOnlySet<string> installedPackages)
    {
        await ConfirmDeviceAsync(device);
        var notes = new List<string>();

        async Task<long> DuBytesAsync(string p)
        {
            var outText = await TryShellAsync(device.Serial, $"du -sk {EscapeShellArg(p)} 2>/dev/null | awk '{{print $1}}'", 25);
            return long.TryParse((outText ?? "").Trim(), out var kb) ? kb * 1024L : 0L;
        }

        long obbBytes = await DuBytesAsync("/sdcard/Android/obb");
        long mediaBytes = await DuBytesAsync("/sdcard/Oculus/Screenshots")
            + await DuBytesAsync("/sdcard/Oculus/VideoShots")
            + await DuBytesAsync("/sdcard/DCIM")
            + await DuBytesAsync("/sdcard/Pictures")
            + await DuBytesAsync("/sdcard/Movies");
        long downloadBytes = await DuBytesAsync("/sdcard/Download");
        long apkBytes = await DuBytesAsync("/data/app");
        bool apkEst = apkBytes <= 0;
        if (apkEst) notes.Add("受 Android 权限限制，/data/app 总体大小不可直接读取，APK 分类显示为估算或未知。");
        notes.Add("受 Android 11+ 分区存储限制，/sdcard/Android/data（应用存档）不会判定为垃圾，也不会纳入自动清理。");

        long known = apkBytes + obbBytes + mediaBytes + downloadBytes;
        long unknown = Math.Max(0, (device.StorageUsedBytes ?? 0) - known);
        var categories = new List<StorageCategoryStat>
        {
            new("apk", "应用安装包 (APK)", apkBytes, apkEst, apkEst ? "权限受限，请在「应用与游戏」查看单个应用大小" : "来自 /data/app"),
            new("obb", "游戏数据包 (OBB)", obbBytes, false, "/sdcard/Android/obb"),
            new("media", "可见媒体（截图/录屏/相册）", mediaBytes, false, "Screenshots / VideoShots / DCIM / Pictures / Movies"),
            new("download", "下载目录 (Download)", downloadBytes, false, "/sdcard/Download"),
            new("other", "系统、应用数据与未知空间", unknown, true, "含系统分区、应用存档与不可读目录，不可直接清理")
        };

        var scanOut = await TryShellAsync(device.Serial,
            "find /sdcard -maxdepth 5 -type f ! -path '/sdcard/Android/data/*' ! -path '/sdcard/Android/obb/*' -exec stat -c '%s|%n' {} + 2>/dev/null", 35) ?? "";
        var allFiles = new List<(long Size, string Path)>();
        foreach (var line in scanOut.Split('\n', StringSplitOptions.RemoveEmptyEntries))
        {
            var parts = line.Split('|', 2);
            if (parts.Length == 2 && long.TryParse(parts[0], out var sz) && sz > 0)
                allFiles.Add((sz, parts[1].Trim()));
        }

        var largeFiles = allFiles.Where(f => f.Size >= 20L * 1024 * 1024)
            .OrderByDescending(f => f.Size).Take(30)
            .Select(f => new StorageCandidateItem(System.IO.Path.GetFileName(f.Path), f.Path, f.Size, "大文件", System.IO.Path.GetDirectoryName(f.Path) ?? ""))
            .ToList();

        var dupGroups = new List<IReadOnlyList<StorageCandidateItem>>();
        int checkedCount = 0;
        foreach (var grp in allFiles.Where(f => f.Size >= 1024 * 1024).GroupBy(f => f.Size).Where(g => g.Count() >= 2).OrderByDescending(g => g.Key))
        {
            if (checkedCount >= 60) break;
            var byHash = new Dictionary<string, List<StorageCandidateItem>>();
            foreach (var f in grp)
            {
                checkedCount++;
                var hash = await RemoteSha256Async(device.Serial, f.Path);
                if (hash is null) continue;
                if (!byHash.TryGetValue(hash, out var list)) byHash[hash] = list = [];
                list.Add(new StorageCandidateItem(System.IO.Path.GetFileName(f.Path), f.Path, f.Size, "重复文件", $"SHA-256: {hash[..12]}…", hash));
            }
            foreach (var list in byHash.Values.Where(l => l.Count >= 2))
                dupGroups.Add(list.OrderBy(i => i.Path, StringComparer.Ordinal).ToList());
        }

        var leftovers = allFiles.Where(f => f.Path.StartsWith("/sdcard/Download/", StringComparison.Ordinal))
            .Where(f =>
            {
                var l = f.Path.ToLowerInvariant();
                return l.EndsWith(".apk") || l.EndsWith(".apks") || l.EndsWith(".xapk") || l.EndsWith(".apkm") || l.EndsWith(".zip") || l.EndsWith(".tmp");
            })
            .OrderByDescending(f => f.Size)
            .Select(f => new StorageCandidateItem(System.IO.Path.GetFileName(f.Path), f.Path, f.Size, "下载残留", "位于 Download，安装后通常可确认清理"))
            .ToList();

        var orphaned = new List<StorageCandidateItem>();
        if (installedPackages.Count > 0)
        {
            var obbOut = await TryShellAsync(device.Serial, "find /sdcard/Android/obb -maxdepth 1 -mindepth 1 -type d 2>/dev/null | sort", 10) ?? "";
            foreach (var dir in obbOut.Split('\n', StringSplitOptions.RemoveEmptyEntries).Select(d => d.Trim()))
            {
                var pkg = System.IO.Path.GetFileName(dir);
                if (!installedPackages.Contains(pkg))
                {
                    var sz = await DuBytesAsync(dir);
                    if (sz > 0)
                        orphaned.Add(new StorageCandidateItem(pkg, dir, sz, "疑似卸载残留 OBB", $"当前用户未检测到已安装的 {pkg}，清理前请核对"));
                }
            }
        }

        return new StorageAnalysisReport(DateTimeOffset.Now, device.StorageTotalBytes, device.StorageUsedBytes, device.StorageFreeBytes,
            categories, largeFiles, dupGroups, leftovers, orphaned.OrderByDescending(o => o.SizeBytes).ToList(), notes);
    }
}
