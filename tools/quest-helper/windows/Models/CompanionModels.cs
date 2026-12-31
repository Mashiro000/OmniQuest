using Microsoft.UI.Xaml;

namespace OmniQuestCompanion.Models;

public sealed class AdbException : Exception
{
    public string Title { get; }
    public string Suggestion { get; }
    public string? Detail { get; }

    public AdbException(string title, string message, string suggestion, string? detail = null)
        : base(message)
    {
        Title = title;
        Suggestion = suggestion;
        Detail = detail;
    }

    public static AdbException Translated(string raw)
    {
        var lower = (raw ?? string.Empty).ToLowerInvariant();
        if (lower.Contains("unauthorized"))
            return new AdbException("电脑尚未授权", "请在头显内点击「允许 USB 调试」。", "戴上头显，勾选「一律允许」并确认。", raw);
        if (lower.Contains("no devices") || lower.Contains("device not found"))
            return new AdbException("未检测到 Quest", "请检查 USB 数据线或无线 ADB 连接。", "确认已开启开发者模式并使用支持数据传输的线材。", raw);
        if (lower.Contains("install_failed_update_incompatible") || lower.Contains("signatures do not match"))
            return new AdbException("签名不一致", "已保留头显原有应用及其数据，请使用相同签名的正式版。", "不要混装调试版与正式版安装包。", raw);
        if (lower.Contains("install_failed_insufficient_storage"))
            return new AdbException("存储空间不足", "头显剩余空间不足以安装此 APK。", "请先在「文件与媒体」或头显中清理部分文件后重试。", raw);
        if (lower.Contains("install_failed_version_downgrade"))
            return new AdbException("版本低于已安装版本", "为保护应用数据，已中止降级安装。", "请选择更新的正式版或先手动卸载旧版。", raw);
        if (lower.Contains("install_failed_older_sdk"))
            return new AdbException("系统版本过低", "当前头显 Horizon OS 版本低于安装包要求。", "请先在头显设置中更新系统。", raw);
        return new AdbException("操作未能完成", "执行 ADB 命令时出现异常。", "请保持头显连接稳固，或在「工具与诊断」中重启 ADB 后重试。", string.IsNullOrWhiteSpace(raw) ? null : raw);
    }
}

public sealed record DeviceTransport(string Serial, bool IsWireless)
{
    public string Label => IsWireless ? $"无线 ADB ({Serial})" : $"USB ({Serial})";
}

public sealed record DeviceInfo(
    string Serial,
    AppScope AppScope,
    string Model,
    string FriendlyModel,
    string Manufacturer,
    string AndroidVersion,
    int? SdkInt,
    int? BatteryLevel,
    bool BatteryCharging,
    long? StorageTotalBytes,
    long? StorageUsedBytes,
    string? WifiIp,
    bool IsWireless,
    bool Installed,
    string? InstalledVersion,
    int? InstalledVersionCode,
    bool? ServiceActive,
    double? BatteryTempC = null,
    string? UptimeText = null,
    string? CpuAbi = null,
    long? TotalRamBytes = null,
    long? AvailRamBytes = null,
    double? RefreshRateHz = null,
    string? WifiSsid = null,
    int? InstalledAppCount = null,
    IReadOnlyList<DeviceTransport>? Transports = null)
{
    public string HardwareId => AppScope.Hardware;
    public long? StorageFreeBytes =>
        StorageTotalBytes.HasValue && StorageUsedBytes.HasValue
            ? Math.Max(0, StorageTotalBytes.Value - StorageUsedBytes.Value)
            : null;
    public double StoragePercent =>
        StorageTotalBytes.HasValue && StorageTotalBytes.Value > 0 && StorageUsedBytes.HasValue
            ? Math.Clamp((double)StorageUsedBytes.Value / StorageTotalBytes.Value * 100.0, 0.0, 100.0)
            : 0.0;
}

public sealed class ReleaseInfo
{
    public string TagName { get; init; } = "";
    public string ReleaseName { get; init; } = "";
    public string AssetName { get; init; } = "";
    public string? DownloadUrl { get; init; }
    public string Sha256 { get; init; } = "";
    public long SizeBytes { get; init; }
    public string? BlockedReason { get; init; }
    public bool IsLatest { get; set; }

    public bool IsInstallable =>
        string.IsNullOrEmpty(BlockedReason) &&
        !string.IsNullOrEmpty(DownloadUrl) &&
        Sha256.Length == 64;

    public string DisplayLabel =>
        $"{TagName}{(IsLatest ? "（最新）" : "")}{(string.IsNullOrEmpty(BlockedReason) ? "" : $" · {BlockedReason}")}";

    public override string ToString() => DisplayLabel;
}

public sealed class RemoteFileItem
{
    public string Name { get; init; } = "";
    public string Path { get; init; } = "";
    public bool IsDirectory { get; init; }
    public long SizeBytes { get; init; }
    public string ModifiedText { get; init; } = "";
    public bool IsHidden => Name.StartsWith('.');

    public bool IsApk
    {
        get
        {
            var lower = Name.ToLowerInvariant();
            return !IsDirectory && (lower.EndsWith(".apk") || lower.EndsWith(".apks") || lower.EndsWith(".xapk") || lower.EndsWith(".apkm"));
        }
    }

    public bool IsMedia
    {
        get
        {
            var lower = Name.ToLowerInvariant();
            return !IsDirectory && (lower.EndsWith(".png") || lower.EndsWith(".jpg") || lower.EndsWith(".jpeg")
                || lower.EndsWith(".mp4") || lower.EndsWith(".mkv") || lower.EndsWith(".webp") || lower.EndsWith(".mov"));
        }
    }

    public string IconGlyph => IsDirectory ? "\uE8B7" : (IsApk ? "\uE7B8" : (IsMedia ? "\uEB9F" : "\uE8A5"));
    public string Subtitle => IsDirectory ? $"文件夹 · {ModifiedText}" : $"{ByteFormatter.Format(SizeBytes)} · {ModifiedText}";
    public string PrimaryButtonText => IsDirectory ? "打开" : "导出…";
}

public sealed class MediaLibraryItem
{
    public string RemotePath { get; init; } = "";
    public string Name { get; init; } = "";
    public string FolderName { get; init; } = "";
    public long SizeBytes { get; init; }
    public long ModifiedEpoch { get; init; }
    public string ModifiedText { get; init; } = "";
    public bool IsVideo { get; init; }
    public bool Is360Likely { get; init; }
    public bool IsStereoLikely { get; init; }
    public string Subtitle => $"{ByteFormatter.Format(SizeBytes)} · {FolderName} · {ModifiedText}{(Is360Likely ? " · 360°" : "")}{(IsStereoLikely ? " · 双目" : "")}";
    public string IconGlyph => IsVideo ? "\uE714" : "\uEB9F";
}

public sealed class TransferTaskItem
{
    public Guid Id { get; init; } = Guid.NewGuid();
    public string Direction { get; init; } = "upload"; // upload / download
    public string LocalPath { get; init; } = "";
    public string RemotePath { get; init; } = "";
    public bool IsDirectory { get; init; }
    public string DeviceHardware { get; init; } = "";
    public int DeviceUser { get; init; }
    public long TotalBytes { get; set; }
    public long TransferredBytes { get; set; }
    public double SpeedBytesPerSec { get; set; }
    public string Status { get; set; } = "queued"; // queued, running, paused, completed, failed, cancelled
    public string? ErrorMessage { get; set; }
    public bool Verified { get; set; }
    public DateTimeOffset CreatedAt { get; init; } = DateTimeOffset.UtcNow;

    public string DisplayName => Direction == "upload"
        ? System.IO.Path.GetFileName(LocalPath)
        : System.IO.Path.GetFileName(RemotePath);
    public string DirectionLabel => Direction == "upload" ? "上传" : "导出";
    public string StatusLabel => Status switch
    {
        "queued" => "排队中",
        "running" => "传输中",
        "paused" => "已暂停",
        "completed" => "已完成",
        "failed" => "失败",
        "cancelled" => "已取消",
        _ => Status
    };
    public string Subtitle => $"{DirectionLabel} · {StatusLabel}{(Verified ? " · 已校验" : "")}{(SpeedBytesPerSec > 0 && Status == "completed" ? $" · {ByteFormatter.Format(TotalBytes)} · 均速 {ByteFormatter.Format((long)SpeedBytesPerSec)}/s" : (TotalBytes > 0 ? $" · {ByteFormatter.Format(TotalBytes)}" : ""))}";
    public string TargetLine => Direction == "upload" ? $"→ {RemotePath}" : $"→ {LocalPath}";
    public string ErrorText => ErrorMessage ?? "";
    public Visibility ErrorVisibility => string.IsNullOrWhiteSpace(ErrorMessage) ? Visibility.Collapsed : Visibility.Visible;
}

public sealed record StorageCategoryStat(string Id, string Title, long Bytes, bool IsEstimated, string Note)
{
    public string SizeText => Bytes > 0 ? ByteFormatter.Format(Bytes) : (IsEstimated ? "未知" : "0 B");
}

public sealed record StorageCandidateItem(string Name, string Path, long SizeBytes, string Category, string Detail, string? Sha256 = null)
{
    public string SizeText => ByteFormatter.Format(SizeBytes);
}

public sealed record StorageAnalysisReport(
    DateTimeOffset ScannedAt,
    long? TotalBytes,
    long? UsedBytes,
    long? FreeBytes,
    IReadOnlyList<StorageCategoryStat> Categories,
    IReadOnlyList<StorageCandidateItem> LargeFiles,
    IReadOnlyList<IReadOnlyList<StorageCandidateItem>> DuplicateGroups,
    IReadOnlyList<StorageCandidateItem> DownloadLeftovers,
    IReadOnlyList<StorageCandidateItem> OrphanedObbs,
    IReadOnlyList<string> UnreadableNotes);

public sealed record UsbWebCastTunnel(string Serial, int LocalPort, int RemotePort)
{
    public string LocalUrl => $"http://127.0.0.1:{LocalPort}/";
}

public sealed record WebCastLiveStatus(bool Running, int? Port, string? AccessCode, string? BaseUrl);

public sealed record BoostCapabilityProbe(
    string TextureWidth,
    string TextureHeight,
    string RefreshRate,
    string CpuLevel,
    string GpuLevel,
    string FfrLevel,
    string DynamicFfr,
    string ScreenOffTimeoutMs,
    string StayOnWhilePlugged);

public sealed record BoostProfileDraft(
    string PackageName,
    string Label,
    int? TextureWidth,
    int? TextureHeight,
    int? RefreshRateHz,
    int? CpuLevel,
    int? GpuLevel,
    int? FfrLevel,
    bool? DynamicFfr)
{
    public string Summary
    {
        get
        {
            var parts = new List<string>();
            if (TextureWidth.HasValue && TextureHeight.HasValue) parts.Add($"{TextureWidth}×{TextureHeight}");
            if (RefreshRateHz.HasValue) parts.Add($"{RefreshRateHz}Hz");
            if (CpuLevel.HasValue) parts.Add($"CPU {CpuLevel}");
            if (GpuLevel.HasValue) parts.Add($"GPU {GpuLevel}");
            if (FfrLevel.HasValue) parts.Add($"FFR {FfrLevel}{(DynamicFfr == true ? " (动态)" : "")}");
            return parts.Count == 0 ? "默认参数" : string.Join(" · ", parts);
        }
    }
}

public sealed record BackupAppEntry(
    string PackageName,
    string Label,
    string VersionName,
    long VersionCode,
    string? ArchiveFile,
    string? Sha256,
    long SizeBytes,
    bool HasSplits,
    int ObbCount,
    bool ObbReadable,
    string? Note);

public sealed record BackupManifest(
    int FormatVersion,
    string CreatedAtIso,
    string SourceDeviceModel,
    string SourceHardwareSerial,
    string SourceAndroidVersion,
    int SourceUser,
    bool IncludesApks,
    bool IncludesOmniQuestConfig,
    IReadOnlyList<BackupAppEntry> Apps,
    IReadOnlyList<string> SkippedItems,
    IReadOnlyList<string> InaccessibleItems);

public sealed record RestoreDryRunItem(
    string PackageName,
    string Label,
    string ArchiveFile,
    string Status,
    bool SignatureMatch,
    string Detail,
    bool CanInstall);

public sealed record PermissionStatusItem(string Id, string Name, bool Granted, string Description)
{
    public string StatusText => Granted ? "已授予" : "未授予";
}

public enum DiagnosticStatus { Ok, Warn, Error }

public sealed class DiagnosticItem
{
    public string Id { get; init; } = "";
    public string Title { get; init; } = "";
    public DiagnosticStatus Status { get; init; }
    public string Summary { get; init; } = "";
    public string? Detail { get; init; }

    public string StatusGlyph => Status switch
    {
        DiagnosticStatus.Ok => "\uE73E",
        DiagnosticStatus.Warn => "\uE7BA",
        _ => "\uEA39"
    };
    public string StatusLabel => Status switch
    {
        DiagnosticStatus.Ok => "正常",
        DiagnosticStatus.Warn => "提示",
        _ => "异常"
    };
    public Visibility DetailVisibility =>
        string.IsNullOrWhiteSpace(Detail) ? Visibility.Collapsed : Visibility.Visible;
}

public static class ByteFormatter
{
    public static string Format(long bytes)
    {
        string[] units = ["B", "KB", "MB", "GB", "TB"];
        double value = Math.Max(0, bytes);
        int idx = 0;
        while (value >= 1024 && idx < units.Length - 1)
        {
            value /= 1024;
            idx++;
        }
        return idx == 0 ? $"{value:0} {units[idx]}" : $"{value:0.0} {units[idx]}";
    }
}
