using System.Text;
using System.Text.Json;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using OmniQuestCompanion.Models;
using OmniQuestCompanion.Services;
using Windows.Storage.Pickers;
using WinRT.Interop;

namespace OmniQuestCompanion;

public sealed partial class MainWindow
{
    private readonly TransferQueueManager _transferQueue;
    private readonly List<string> _fileHistory = ["/sdcard/Download"];
    private int _fileHistoryIndex;
    private StorageAnalysisReport? _storageReport;
    private string? _restoreDir;
    private List<RestoreDryRunItem> _dryRunItems = [];
    private UsbWebCastTunnel? _usbTunnel;

    // ==================== PHASE 3: STORAGE ANALYZER ====================

    private async void ScanStorage_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        SetBusy(true, "正在只读分析头显存储空间与重复内容…");
        try
        {
            var installed = _apps.Select(a => a.PackageName).ToHashSet(StringComparer.Ordinal);
            _storageReport = await _adb.AnalyzeStorageAsync(_device, installed);
            StorageSummaryText.Text = _storageReport.TotalBytes.HasValue && _storageReport.UsedBytes.HasValue && _storageReport.FreeBytes.HasValue
                ? $"已用 {ByteFormatter.Format(_storageReport.UsedBytes.Value)} / 共 {ByteFormatter.Format(_storageReport.TotalBytes.Value)}（可用 {ByteFormatter.Format(_storageReport.FreeBytes.Value)}）"
                : "存储分类扫描完成。";
            StorageCategoriesList.ItemsSource = _storageReport.Categories
                .Select(c => $"{c.Title}：{c.SizeText}（{c.Note}）").ToList();
            var candidates = _storageReport.LargeFiles
                .Concat(_storageReport.DuplicateGroups.SelectMany(g => g))
                .Concat(_storageReport.DownloadLeftovers)
                .Concat(_storageReport.OrphanedObbs)
                .DistinctBy(c => c.Path)
                .ToList();
            StorageCandidatesList.ItemsSource = candidates;
            ShowFeedback(InfoBarSeverity.Success, "存储扫描完成", $"发现 {candidates.Count} 个可预览条目，不会自动删除任何文件。");
        }
        catch (Exception ex) { ShowAdbError("存储扫描失败", ex); }
        finally { SetBusy(false); }
    }

    private async void CleanSelectedStorage_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        var chosen = StorageCandidatesList.SelectedItems.OfType<StorageCandidateItem>().ToList();
        if (chosen.Count == 0)
        {
            ShowFeedback(InfoBarSeverity.Informational, "未选择项目", "请先勾选要清理的条目。");
            return;
        }
        var total = chosen.Sum(c => c.SizeBytes);
        var dialog = new ContentDialog
        {
            XamlRoot = Content.XamlRoot,
            Title = $"确认清理 {chosen.Count} 项（预计释放 {ByteFormatter.Format(total)}）？",
            Content = string.Join("\n", chosen.Take(12).Select(c => $"• {c.Name} ({c.SizeText}) — {c.Path}")),
            PrimaryButtonText = "确认永久删除",
            CloseButtonText = "取消",
            DefaultButton = ContentDialogButton.Close
        };
        if (await dialog.ShowAsync() != ContentDialogResult.Primary) return;

        SetBusy(true, "正在清理所选项目…");
        try
        {
            await _adb.ConfirmDeviceAsync(_device);
            int ok = 0;
            foreach (var item in chosen)
            {
                var safe = AdbService.ValidateManagedPath(item.Path);
                await _adb.DeletePathAsync(_device.Serial, safe);
                ok++;
            }
            ShowFeedback(InfoBarSeverity.Success, "清理完成", $"已删除 {ok} 项。");
        }
        catch (Exception ex) { ShowAdbError("清理失败", ex); }
        finally { SetBusy(false); }
    }

    // ==================== PHASE 5: BACKUP & MIGRATION ====================

    private async void StartBackup_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        var picker = new FolderPicker();
        InitializeWithWindow.Initialize(picker, WindowNative.GetWindowHandle(this));
        picker.FileTypeFilter.Add("*");
        var folder = await picker.PickSingleFolderAsync();
        if (folder is null) return;

        if (_apps.Count == 0) await LoadAppsAsync();
        SetBusy(true, "正在创建备份…");
        try
        {
            var manifest = await _adb.CreateBackupAsync(
                _device, _apps, folder.Path,
                BackupIncludeApksCheck.IsChecked == true,
                BackupIncludeConfigCheck.IsChecked == true,
                BackupIncrementalCheck.IsChecked == true,
                (text, pct) => DispatcherQueue.TryEnqueue(() => SetBusy(true, text, pct)));
            BackupStatusText.Text = $"备份完成：共记录 {manifest.Apps.Count} 个应用，跳过 {manifest.SkippedItems.Count} 项。清单已保存至 manifest.json。";
            ShowFeedback(InfoBarSeverity.Success, "备份完成", BackupStatusText.Text);
        }
        catch (Exception ex) { ShowAdbError("备份失败", ex); }
        finally { SetBusy(false); }
    }

    private async void DryRunRestore_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        var picker = new FolderPicker();
        InitializeWithWindow.Initialize(picker, WindowNative.GetWindowHandle(this));
        picker.FileTypeFilter.Add("*");
        var folder = await picker.PickSingleFolderAsync();
        if (folder is null) return;

        SetBusy(true, "正在执行恢复预演（校验 SHA-256、签名与分包兼容性）…");
        try
        {
            var (manifest, items) = await _adb.DryRunRestoreBackupAsync(_device, folder.Path);
            _restoreDir = folder.Path;
            _dryRunItems = items;
            int installable = items.Count(i => i.CanInstall);
            RestoreSummaryText.Text = $"来源：{manifest.SourceDeviceModel} · 共 {items.Count} 项，其中 {installable} 项通过签名与兼容性校验。";
            ExecuteRestoreBtn.IsEnabled = installable > 0;
            ShowFeedback(InfoBarSeverity.Informational, "恢复预演完成", RestoreSummaryText.Text);
        }
        catch (Exception ex) { ShowAdbError("预演失败", ex); }
        finally { SetBusy(false); }
    }

    private async void ExecuteRestore_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy || string.IsNullOrEmpty(_restoreDir)) return;
        var paths = _dryRunItems
            .Where(i => i.CanInstall && !string.IsNullOrEmpty(i.ArchiveFile))
            .Select(i => Path.Combine(_restoreDir, i.ArchiveFile.Replace('/', Path.DirectorySeparatorChar)))
            .ToList();
        if (paths.Count > 0)
            await ConfirmPackagesAsync(paths, _device);
    }

    // ==================== PHASE 5: OMNIBOOST ====================

    private async void RefreshBoost_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        try
        {
            var p = await _adb.ProbeBoostCapabilitiesAsync(_device);
            BoostProbeText.Text = $"当前回读：分辨率 {p.TextureWidth}×{p.TextureHeight} · 刷新率 {p.RefreshRate} · CPU {p.CpuLevel} · GPU {p.GpuLevel} · FFR {p.FfrLevel}（动态 {p.DynamicFfr}）· 息屏 {p.ScreenOffTimeoutMs} ms";
        }
        catch (Exception ex) { ShowAdbError("探测失败", ex); }
    }

    private async void ApplyBoost_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        int? ParseOpt(string s) => int.TryParse((s ?? "").Trim(), out var v) ? v : null;
        int? hz = int.TryParse((BoostHzBox.SelectedItem as ComboBoxItem)?.Tag as string, out var h) && h > 0 ? h : null;
        var draft = new BoostProfileDraft("GLOBAL", "全局覆写", ParseOpt(BoostWidthBox.Text), ParseOpt(BoostHeightBox.Text), hz, ParseOpt(BoostCpuBox.Text), ParseOpt(BoostGpuBox.Text), ParseOpt(BoostFfrBox.Text), null);
        SetBusy(true, "正在应用性能参数…");
        try
        {
            var msg = await _adb.ApplyBoostProfileAsync(_device, draft);
            ShowFeedback(InfoBarSeverity.Success, "已应用", msg);
            RefreshBoost_Click(sender, e);
        }
        catch (Exception ex) { ShowAdbError("应用失败", ex); }
        finally { SetBusy(false); }
    }

    private async void RestoreBoostDefaults_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        SetBusy(true, "正在恢复系统默认参数…");
        try
        {
            var msg = await _adb.RestoreBoostDefaultsAsync(_device);
            ShowFeedback(InfoBarSeverity.Success, "已恢复默认", msg);
            RefreshBoost_Click(sender, e);
        }
        catch (Exception ex) { ShowAdbError("恢复失败", ex); }
        finally { SetBusy(false); }
    }

    // ==================== PHASE 5: TOOLBOX ====================

    private async void PairWireless_Click(object sender, RoutedEventArgs e)
    {
        if (_busy) return;
        SetBusy(true, "正在无线配对…");
        try
        {
            var msg = await _adb.PairWirelessAsync(PairEndpointBox.Text, PairCodeBox.Text);
            PairCodeBox.Text = "";
            ShowFeedback(InfoBarSeverity.Success, "无线配对成功", msg);
        }
        catch (Exception ex) { ShowAdbError("无线配对失败", ex); }
        finally { SetBusy(false); }
    }

    private async void FetchLogcat_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null) return;
        try { LogcatOutputBox.Text = await _adb.FetchLogcatSnapshotAsync(_device.Serial, "", "I"); }
        catch (Exception ex) { ShowAdbError("读取日志失败", ex); }
    }

    private async void ExportSanitizedLog_Click(object sender, RoutedEventArgs e)
    {
        if (string.IsNullOrEmpty(LogcatOutputBox.Text)) return;
        var picker = new FileSavePicker { SuggestedFileName = "omniquest-logcat-sanitized.txt" };
        InitializeWithWindow.Initialize(picker, WindowNative.GetWindowHandle(this));
        picker.FileTypeChoices.Add("文本文件", [".txt"]);
        var file = await picker.PickSaveFileAsync();
        if (file is null) return;
        var sanitized = AdbService.SanitizeLogText(LogcatOutputBox.Text, _device?.Serial);
        await File.WriteAllTextAsync(file.Path, sanitized, Encoding.UTF8);
        ShowFeedback(InfoBarSeverity.Success, "已脱敏导出日志", "已自动隐藏设备序列号、局域网 IP 与令牌字段。");
    }

    private async void RunScopedTerminal_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || string.IsNullOrWhiteSpace(TerminalCmdBox.Text)) return;
        try
        {
            var outText = await _adb.RunScopedAdbCommandAsync(_device, TerminalCmdBox.Text);
            TerminalOutputBox.Text = $"$ adb -s {_device.Serial} shell {TerminalCmdBox.Text}\n{outText}";
        }
        catch (Exception ex) { TerminalOutputBox.Text = $"错误：{ex.Message}"; }
    }

    private async void RebootSystem_Click(object sender, RoutedEventArgs e) => await ConfirmRebootAsync(null);
    private async void RebootRecovery_Click(object sender, RoutedEventArgs e) => await ConfirmRebootAsync("recovery");

    private async Task ConfirmRebootAsync(string? mode)
    {
        if (_device is null || _busy) return;
        var dialog = new ContentDialog
        {
            XamlRoot = Content.XamlRoot,
            Title = mode is null ? "确认重启头显？" : $"确认重启头显至 {mode}？",
            Content = "请先保存头显中未保存的内容，此操作不会清除用户数据。",
            PrimaryButtonText = "确认重启",
            CloseButtonText = "取消",
            DefaultButton = ContentDialogButton.Close
        };
        if (await dialog.ShowAsync() != ContentDialogResult.Primary) return;
        try
        {
            var msg = await _adb.RebootDeviceAsync(_device, mode);
            ShowFeedback(InfoBarSeverity.Success, "已发送重启指令", msg);
        }
        catch (Exception ex) { ShowAdbError("重启失败", ex); }
    }
}
