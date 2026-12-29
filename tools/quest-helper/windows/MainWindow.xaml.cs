using System.Text.Json;
using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using OmniQuestCompanion.Models;
using OmniQuestCompanion.Services;
using Windows.ApplicationModel.DataTransfer;
using Windows.Graphics;
using Windows.Storage;
using Windows.Storage.Pickers;
using WinRT.Interop;

namespace OmniQuestCompanion;

public sealed partial class MainWindow : Window
{
    private readonly AdbService _adb = new();
    private readonly RemoteHostService _remoteHost = new();
    private readonly DispatcherTimer _pollTimer = new();

    private DeviceInfo? _device;
    private AdbException? _detectError;
    private List<ReleaseInfo> _releases = [];
    private List<QuestAppItem> _apps = [];
    private List<RemoteFileItem> _files = [];
    private List<DiagnosticItem> _diagnostics = [];

    private string _currentPath = "/sdcard/Download";
    private string _selectedTab = "overview";
    private bool _autoActivate = true;
    private string? _autoAttemptedSerial;
    private string? _lastFeedbackDetail;

    private bool _scanning;
    private bool _busy;
    private bool _suppressToggleEvents;

    public MainWindow()
    {
        _transferQueue = new TransferQueueManager(_adb);
        InitializeComponent();
        InitializeLibrary();

        ExtendsContentIntoTitleBar = true;
        SetTitleBar(AppTitleBar);
        TryConfigureWindowSize(1020, 680);

        _autoActivate = LoadAutoActivateSetting();
        _suppressToggleEvents = true;
        AutoActivateToggle.IsOn = _autoActivate;
        _suppressToggleEvents = false;

        _remoteHost.StateChanged += () => DispatcherQueue.TryEnqueue(UpdateRemoteUi);
        UpdateRemoteUi();
        UpdateAllUi();

        _pollTimer.Interval = TimeSpan.FromMilliseconds(2500);
        _pollTimer.Tick += async (_, _) => await ScanDeviceAsync();
        _pollTimer.Start();

        Closed += (_, _) =>
        {
            _pollTimer.Stop();
            _catalog?.Cancel();
            _remoteHost.Stop();
        };

        _ = ScanDeviceAsync();
        _ = LoadReleasesAsync();
    }

    private void TryConfigureWindowSize(int width, int height)
    {
        try
        {
            var hWnd = WindowNative.GetWindowHandle(this);
            var winId = Microsoft.UI.Win32Interop.GetWindowIdFromWindow(hWnd);
            var appWindow = AppWindow.GetFromWindowId(winId);
            appWindow.Resize(new SizeInt32(width, height));
        }
        catch { }
    }

    private static string SettingsFilePath =>
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "OmniQuestCompanion", "settings.json");

    private static bool LoadAutoActivateSetting()
    {
        try
        {
            if (File.Exists(SettingsFilePath))
            {
                using var doc = JsonDocument.Parse(File.ReadAllText(SettingsFilePath));
                if (doc.RootElement.TryGetProperty("autoActivate", out var prop))
                    return prop.GetBoolean();
            }
        }
        catch { }
        return true;
    }

    private static void SaveAutoActivateSetting(bool value)
    {
        try
        {
            var dir = Path.GetDirectoryName(SettingsFilePath)!;
            Directory.CreateDirectory(dir);
            File.WriteAllText(SettingsFilePath, JsonSerializer.Serialize(new { autoActivate = value }));
        }
        catch { }
    }

    private ReleaseInfo? LatestInstallableRelease =>
        _releases.FirstOrDefault(r => r.IsInstallable);

    private ReleaseInfo? SelectedRelease =>
        ReleaseComboBox.SelectedItem as ReleaseInfo ?? LatestInstallableRelease;

    private bool HasUpdate
    {
        get
        {
            if (_device is null || !_device.Installed || string.IsNullOrEmpty(_device.InstalledVersion))
                return false;
            var latest = LatestInstallableRelease;
            if (latest is null) return false;
            return CompareVersions(latest.TagName, _device.InstalledVersion) > 0;
        }
    }

    private static int CompareVersions(string a, string b)
    {
        int[] Parse(string s) =>
            s.Trim().TrimStart('v', 'V').Split('.').Select(p => int.TryParse(p, out var n) ? n : 0).ToArray();
        var pa = Parse(a);
        var pb = Parse(b);
        var len = Math.Max(pa.Length, pb.Length);
        for (int i = 0; i < len; i++)
        {
            int diff = (i < pa.Length ? pa[i] : 0) - (i < pb.Length ? pb[i] : 0);
            if (diff != 0) return diff;
        }
        return 0;
    }

    // ==================== NAVIGATION ====================

    private async void RootNav_SelectionChanged(NavigationView sender, NavigationViewSelectionChangedEventArgs args)
    {
        if (args.SelectedItem is not NavigationViewItem item || item.Tag is not string tag) return;
        _selectedTab = tag;

        OverviewPage.Visibility = tag == "overview" ? Visibility.Visible : Visibility.Collapsed;
        AppsPage.Visibility = tag == "apps" ? Visibility.Visible : Visibility.Collapsed;
        FilesPage.Visibility = tag == "files" ? Visibility.Visible : Visibility.Collapsed;
        StoragePage.Visibility = tag == "storage" ? Visibility.Visible : Visibility.Collapsed;
        RemotePage.Visibility = tag == "remote" ? Visibility.Visible : Visibility.Collapsed;
        BackupPage.Visibility = tag == "backup" ? Visibility.Visible : Visibility.Collapsed;
        BoostPage.Visibility = tag == "boost" ? Visibility.Visible : Visibility.Collapsed;
        DiagnosticsPage.Visibility = tag == "diagnostics" ? Visibility.Visible : Visibility.Collapsed;

        if (tag == "apps" && _device is not null && !_loadingCatalog)
            await LoadAppsAsync();
        else if (tag == "files" && _device is not null && _files.Count == 0)
            await LoadFilesAsync(_currentPath);
        else if (tag == "diagnostics")
            await RefreshDiagnosticsAsync();

        var wipMsg = tag switch
        {
            "files" => "「文件与媒体」尚未完成，部分功能仍在开发完善中。",
            "remote" => "「投屏与互联」尚未完成，部分功能仍在开发与联调中。",
            "storage" => "「存储分析」尚未完成，清理前请务必人工逐项核对。",
            "backup" => "「备份与迁移」尚未完成，且不含系统受限的私有应用存档。",
            "boost" => "「性能调节」仍在验证中，如遇异常请点击「恢复系统默认」。",
            _ => null
        };
        if (wipMsg is not null)
            ShowFeedback(InfoBarSeverity.Informational, "功能尚未完成", wipMsg);
    }

    // ==================== UI STATE SYNC ====================

    private void SetBusy(bool busy, string label = "", double? percent = null)
    {
        _busy = busy;
        BusyStatusPanel.Visibility = busy ? Visibility.Visible : Visibility.Collapsed;
        BusyStatusText.Text = label;
        BusyProgressBar.IsIndeterminate = !percent.HasValue;
        if (percent.HasValue) BusyProgressBar.Value = percent.Value;
        UpdateAllUi();
    }

    private void ShowFeedback(InfoBarSeverity severity, string title, string message, string? suggestion = null, string? detail = null)
    {
        _lastFeedbackDetail = detail;
        FeedbackInfoBar.Severity = severity;
        FeedbackInfoBar.Title = title;
        FeedbackInfoBar.Message = string.IsNullOrWhiteSpace(suggestion) ? message : $"{message}（{suggestion}）";

        if (!string.IsNullOrWhiteSpace(detail))
        {
            var btn = new Button { Content = "技术详情" };
            btn.Click += async (_, _) => await ShowTextDialogAsync("ADB 技术详情", _lastFeedbackDetail ?? "");
            FeedbackInfoBar.ActionButton = btn;
        }
        else
        {
            FeedbackInfoBar.ActionButton = null;
        }
        FeedbackInfoBar.IsOpen = true;
    }

    private void ShowAdbError(string fallbackTitle, Exception ex)
    {
        if (ex is AdbException adbEx)
            ShowFeedback(InfoBarSeverity.Error, adbEx.Title, adbEx.Message, adbEx.Suggestion, adbEx.Detail);
        else
            ShowFeedback(InfoBarSeverity.Error, fallbackTitle, ex.Message);
    }

    private void UpdateAllUi()
    {
        // Sidebar device header
        if (_device is not null)
        {
            SidebarDeviceIcon.Glyph = "\uECAA";
            SidebarDeviceTitle.Text = _device.FriendlyModel;
            SidebarDeviceSubtitle.Text = $"{(_device.IsWireless ? "无线 ADB" : "USB 已连接")}{(_device.BatteryLevel.HasValue ? $" · {_device.BatteryLevel.Value}%" : "")}";
        }
        else
        {
            SidebarDeviceIcon.Glyph = "\uE95E";
            SidebarDeviceTitle.Text = "未连接 Quest";
            SidebarDeviceSubtitle.Text = _detectError?.Title == "电脑尚未授权"
                ? "请在头显内允许调试"
                : (_scanning ? "正在检测…" : "连接数据线以开始");
        }

        // Overview connected vs disconnected
        if (_device is not null)
        {
            ConnectedDeviceGroup.Visibility = Visibility.Visible;
            DisconnectedDeviceGroup.Visibility = Visibility.Collapsed;
            QuickRecoveryGroup.Visibility = _device.Installed ? Visibility.Visible : Visibility.Collapsed;

            OverviewModelText.Text = _device.FriendlyModel;
            OverviewSystemText.Text = $"Android {_device.AndroidVersion}{(_device.SdkInt.HasValue ? $" (API {_device.SdkInt.Value})" : "")} · {(_device.IsWireless ? "无线 ADB" : "USB 数据线")}";
            OverviewServiceStatusText.Text = !_device.Installed
                ? "未安装 OmniQuest"
                : (_device.ServiceActive == true ? "ADB 服务已激活" : "待激活");

            OverviewSerialText.Text = _device.Serial;
            OverviewBatteryText.Text = _device.BatteryLevel.HasValue
                ? $"{_device.BatteryLevel.Value}%{(_device.BatteryCharging ? "（充电中）" : "")}"
                : "—";
            OverviewVersionText.Text = _device.Installed
                ? $"v{_device.InstalledVersion ?? "未知"}{(HasUpdate && LatestInstallableRelease is not null ? $"（可更新至 {LatestInstallableRelease.TagName}）" : "")}"
                : "未安装";
            OverviewWifiIpText.Text = string.IsNullOrEmpty(_device.WifiIp) ? "—" : _device.WifiIp;

            if (_device.StorageTotalBytes.HasValue && _device.StorageUsedBytes.HasValue && _device.StorageFreeBytes.HasValue)
            {
                OverviewStoragePanel.Visibility = Visibility.Visible;
                OverviewStorageText.Text = $"已用 {ByteFormatter.Format(_device.StorageUsedBytes.Value)} / 共 {ByteFormatter.Format(_device.StorageTotalBytes.Value)}（可用 {ByteFormatter.Format(_device.StorageFreeBytes.Value)}）";
                OverviewStorageBar.Value = _device.StoragePercent;
            }
            else
            {
                OverviewStoragePanel.Visibility = Visibility.Collapsed;
            }
        }
        else
        {
            ConnectedDeviceGroup.Visibility = Visibility.Collapsed;
            DisconnectedDeviceGroup.Visibility = Visibility.Visible;
            QuickRecoveryGroup.Visibility = Visibility.Collapsed;

            DisconnectedTitleText.Text = _detectError?.Title ?? "未连接 Meta Quest";
            DisconnectedDescText.Text = _detectError?.Message ?? "使用支持数据传输的 USB 数据线连接头显后即可自动识别。";
        }

        // Primary action copy
        var (pTitle, pDesc, pBtn, pEnabled) = ComputePrimaryActionState();
        PrimaryActionTitleText.Text = pTitle;
        PrimaryActionDescText.Text = pDesc;
        PrimaryActionBtn.Content = pBtn;
        PrimaryActionBtn.IsEnabled = pEnabled && !_busy;

        OverviewRefreshBtn.IsEnabled = !_scanning && !_busy;
        AutoActivateToggle.IsEnabled = !_busy;
        OverviewForceStopBtn.IsEnabled = !_busy && _device?.Installed == true;
        OverviewPauseMapBtn.IsEnabled = !_busy && _device?.Installed == true;

        UpdateActions();
        // Apps controls
        PickLocalApkBtn.IsEnabled = _device is not null && !_busy;
        RefreshAppsBtn.IsEnabled = _device is not null && !_busy && !_loadingCatalog;
        InstallReleaseBtn.IsEnabled = _device is not null && !_busy && (SelectedRelease?.IsInstallable == true);
        RefreshReleasesBtn.IsEnabled = !_busy;

        // Files controls
        NewFolderBtn.IsEnabled = _device is not null && !_busy;
        UploadFilesBtn.IsEnabled = _device is not null && !_busy;
        RefreshFilesBtn.IsEnabled = _device is not null && !_busy;
        ParentDirBtn.IsEnabled = _device is not null && !_busy && _currentPath != "/sdcard";
        CurrentPathText.Text = _currentPath;

        // Remote & Diagnostics controls
        PushClipboardBtn.IsEnabled = _device is not null && !_busy;
        ConnectWirelessBtn.IsEnabled = !_busy;
        RestartAdbBtn.IsEnabled = !_busy;
    }

    private (string Title, string Desc, string Button, bool Enabled) ComputePrimaryActionState()
    {
        if (_device is null)
            return ("等待连接头显", "连接后自动识别是否需要激活 ADB 服务或安装更新。", "等待连接", false);

        if (!_device.Installed)
        {
            var rel = SelectedRelease;
            return (
                "安装 OmniQuest 正式版",
                _autoActivate ? "安装完成后自动授予权限并激活内置 Shizuku 服务。" : "将下载并校验官方正式版后安装到头显。",
                rel is not null ? $"{(_autoActivate ? "安装并激活" : "安装")} {rel.TagName}" : "暂无可用版本",
                rel?.IsInstallable == true);
        }

        if (_device.ServiceActive != true)
        {
            return (
                "激活 ADB 权限与内置服务",
                "一键授予 DUMP / WRITE_SECURE_SETTINGS 权限并启动内置 Shizuku，无需在头显内手输配对码。",
                "立即激活",
                true);
        }

        if (HasUpdate && LatestInstallableRelease is not null)
        {
            var latest = LatestInstallableRelease;
            return (
                $"发现新版本 {latest.TagName}",
                $"当前已安装 v{_device.InstalledVersion ?? ""}，覆盖更新会保留全部配置与数据。",
                $"{(_autoActivate ? "更新并激活" : "更新至")} {latest.TagName}",
                true);
        }

        return (
            "权限与服务已就绪",
            "当前可拔掉数据线直接使用；头显重启后重新连接即可再次激活。",
            "重新激活",
            true);
    }

    private void UpdateRemoteUi()
    {
        RemoteHostNameText.Text = _remoteHost.HostName;
        RemoteStatusText.Text = _remoteHost.StatusText;
        RemoteEndpointText.Text = $"{_remoteHost.LocalIp}:{_remoteHost.Port}";
        RemotePairingCodeText.Text = _remoteHost.PairingCode;

        _suppressToggleEvents = true;
        RemoteBroadcastToggle.IsOn = _remoteHost.IsBroadcasting;
        _suppressToggleEvents = false;
    }

    // ==================== DEVICE SCAN & RELEASES ====================

    private async Task ScanDeviceAsync()
    {
        if (_busy || _scanning) return;
        _scanning = true;
        try
        {
            var found = await _adb.DetectDeviceAsync();
            bool changed = _device?.Serial != found.Serial || _device?.AppScope != found.AppScope;
            if (changed) ClearLibrary();
            _device = found;
            _detectError = null;
            UpdateAllUi();

            if (!changed && _selectedTab == "apps" && !_loadingCatalog && DateTime.UtcNow - _lastLibraryUpdate > TimeSpan.FromSeconds(45))
                _ = LoadAppsAsync();
            if (changed)
            {
                if (_selectedTab == "apps") _ = LoadAppsAsync();
                else if (_selectedTab == "files") await LoadFilesAsync(_currentPath);
                else if (_selectedTab == "diagnostics") await RefreshDiagnosticsAsync();
            }

            if (_autoActivate && found.Installed && found.ServiceActive == false && _autoAttemptedSerial != found.Serial)
            {
                _autoAttemptedSerial = found.Serial;
                await ActivateAppAsync();
            }
        }
        catch (AdbException ex)
        {
            if (_device != null) ClearLibrary();
            _device = null;
            _detectError = ex;
            _autoAttemptedSerial = null;
            UpdateAllUi();
        }
        catch (Exception ex)
        {
            if (_device != null) ClearLibrary();
            _device = null;
            _detectError = AdbException.Translated(ex.Message);
            _autoAttemptedSerial = null;
            UpdateAllUi();
        }
        finally
        {
            _scanning = false;
            UpdateAllUi();
        }
    }

    private async Task LoadReleasesAsync()
    {
        try
        {
            _releases = await _adb.FetchReleasesAsync();
            ReleaseComboBox.ItemsSource = _releases;
            ReleaseComboBox.SelectedItem = _releases.FirstOrDefault(r => r.IsInstallable) ?? _releases.FirstOrDefault();
            ReleaseHintText.Text = "自动校验 SHA-256 与正式版签名";
        }
        catch (Exception ex)
        {
            ReleaseHintText.Text = $"读取版本列表提示：{ex.Message}";
        }
        UpdateAllUi();
    }

    // ==================== CORE ACTIONS ====================

    private async Task ActivateAppAsync()
    {
        if (_device is null || !_device.Installed || _busy) return;
        var serial = _device.Serial;
        _autoAttemptedSerial = serial;
        FeedbackInfoBar.IsOpen = false;
        SetBusy(true, "正在授予权限并激活内置 Shizuku 服务…");
        try
        {
            var msg = await _adb.ActivateAsync(serial);
            ShowFeedback(InfoBarSeverity.Success, "激活成功", msg);
        }
        catch (Exception ex)
        {
            ShowAdbError("激活失败", ex);
        }
        finally
        {
            SetBusy(false);
            await ScanDeviceAsync();
        }
    }

    private async Task InstallReleaseCoreAsync(ReleaseInfo release)
    {
        if (_device is null || _busy) return;
        var serial = _device.Serial;
        _autoAttemptedSerial = serial;
        FeedbackInfoBar.IsOpen = false;
        SetBusy(true, $"正在准备 {release.TagName}…");
        try
        {
            var msg = await _adb.InstallReleaseAsync(serial, release, _autoActivate, (text, pct) =>
            {
                DispatcherQueue.TryEnqueue(() => SetBusy(true, text, pct));
            });
            ShowFeedback(InfoBarSeverity.Success, "安装完成", msg);
        }
        catch (Exception ex)
        {
            ShowAdbError("安装失败", ex);
        }
        finally
        {
            SetBusy(false);
            await ScanDeviceAsync();
            if (_selectedTab == "apps" && _device is not null) await LoadAppsAsync();
        }
    }

    private async void RefreshDevice_Click(object sender, RoutedEventArgs e) => await ScanDeviceAsync();

    private async void PrimaryAction_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        if (!_device.Installed)
        {
            if (SelectedRelease is { IsInstallable: true } rel)
                await InstallReleaseCoreAsync(rel);
        }
        else if (_device.ServiceActive != true)
        {
            await ActivateAppAsync();
        }
        else if (HasUpdate && LatestInstallableRelease is not null)
        {
            await InstallReleaseCoreAsync(LatestInstallableRelease);
        }
        else
        {
            await ActivateAppAsync();
        }
    }

    private void AutoActivateToggle_Toggled(object sender, RoutedEventArgs e)
    {
        if (_suppressToggleEvents) return;
        _autoActivate = AutoActivateToggle.IsOn;
        SaveAutoActivateSetting(_autoActivate);
        UpdateAllUi();
    }

    private async void OverviewForceStop_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        try
        {
            var msg = await _adb.ForceStopAsync(_device.Serial);
            ShowFeedback(InfoBarSeverity.Success, "已强制停止", msg);
            await ScanDeviceAsync();
        }
        catch (Exception ex)
        {
            ShowAdbError("强制停止失败", ex);
        }
    }

    private async void OverviewPauseMap_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        try
        {
            var msg = await _adb.PauseKeyMappingsAsync(_device.Serial);
            ShowFeedback(InfoBarSeverity.Success, "已关闭按键映射", msg);
        }
        catch (Exception ex)
        {
            ShowAdbError("操作失败", ex);
        }
    }

    // ==================== APPS PAGE HANDLERS ====================

    private void ReleaseComboBox_SelectionChanged(object sender, SelectionChangedEventArgs e) => UpdateAllUi();

    private async void RefreshReleases_Click(object sender, RoutedEventArgs e) => await LoadReleasesAsync();

    private async void InstallRelease_Click(object sender, RoutedEventArgs e)
    {
        if (SelectedRelease is { IsInstallable: true } rel)
            await InstallReleaseCoreAsync(rel);
    }

    private async void RefreshApps_Click(object sender, RoutedEventArgs e) => await LoadAppsAsync();

    private void AppSearchBox_TextChanged(object sender, TextChangedEventArgs e) => ApplyAppsFilter();

    private async void ShowSystemAppsCheck_Changed(object sender, RoutedEventArgs e)
    {
        if (ShowSystemAppsCheck.IsChecked != true && LibraryFilter.SelectedIndex == 4) LibraryFilter.SelectedIndex = 0;
        if (_device is not null) await LoadAppsAsync();
    }

    // ==================== FILES PAGE HANDLERS ====================

    private async Task LoadFilesAsync(string path)
    {
        if (_device is null) return;
        _currentPath = path;
        UpdateAllUi();
        try
        {
            _files = await _adb.ListFilesAsync(_device.Serial, path);
            ApplyFilesFilter();
        }
        catch (Exception ex)
        {
            ShowAdbError("读取目录失败", ex);
        }
    }

    private void ApplyFilesFilter()
    {
        var q = (FileSearchBox.Text ?? "").Trim();
        var filtered = string.IsNullOrEmpty(q)
            ? _files
            : _files.Where(f => f.Name.Contains(q, StringComparison.OrdinalIgnoreCase)).ToList();

        FilesListView.ItemsSource = filtered;
        FileCountText.Text = _device is not null ? $"{filtered.Count} 项" : "";
        FilesEmptyText.Visibility = filtered.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
        FilesEmptyText.Text = _device is null
            ? "连接 Meta Quest 后可浏览文件，或将文件拖入窗口上传"
            : (string.IsNullOrEmpty(q) ? "此文件夹为空，可直接将电脑文件拖入窗口上传" : "没有匹配的文件");
    }

    private async void FileShortcut_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || (sender as FrameworkElement)?.Tag is not string path) return;
        await LoadFilesAsync(path);
    }

    private async void ParentDir_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _currentPath == "/sdcard") return;
        var idx = _currentPath.LastIndexOf('/');
        var parent = idx <= 0 ? "/sdcard" : _currentPath[..idx];
        await LoadFilesAsync(string.IsNullOrEmpty(parent) ? "/sdcard" : parent);
    }

    private async void RefreshFiles_Click(object sender, RoutedEventArgs e) => await LoadFilesAsync(_currentPath);

    private void FileSearchBox_TextChanged(object sender, TextChangedEventArgs e) => ApplyFilesFilter();

    private async void FilesListView_DoubleTapped(object sender, DoubleTappedRoutedEventArgs e)
    {
        if ((e.OriginalSource as FrameworkElement)?.DataContext is RemoteFileItem { IsDirectory: true } dir)
            await LoadFilesAsync(dir.Path);
    }

    private async void FilePrimary_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy || (sender as FrameworkElement)?.Tag is not RemoteFileItem item) return;
        if (item.IsDirectory)
        {
            await LoadFilesAsync(item.Path);
            return;
        }

        var picker = new FileSavePicker { SuggestedFileName = item.Name };
        InitializeWithWindow.Initialize(picker, WindowNative.GetWindowHandle(this));
        var ext = Path.GetExtension(item.Name);
        picker.FileTypeChoices.Add("文件", [string.IsNullOrEmpty(ext) ? "." : ext]);
        var dest = await picker.PickSaveFileAsync();
        if (dest is null) return;

        SetBusy(true, $"正在导出 {item.Name}…");
        try
        {
            var msg = await _adb.PullFileAsync(_device.Serial, item.Path, dest.Path);
            ShowFeedback(InfoBarSeverity.Success, "导出成功", msg);
        }
        catch (Exception ex) { ShowAdbError("导出失败", ex); }
        finally { SetBusy(false); }
    }

    private async void FileDelete_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy || (sender as FrameworkElement)?.Tag is not RemoteFileItem item) return;
        var dialog = new ContentDialog
        {
            XamlRoot = Content.XamlRoot,
            Title = $"删除「{item.Name}」？",
            Content = "将从头显存储中永久移除该项目，此操作无法撤销。",
            PrimaryButtonText = "删除",
            CloseButtonText = "取消",
            DefaultButton = ContentDialogButton.Close
        };
        if (await dialog.ShowAsync() != ContentDialogResult.Primary) return;

        try
        {
            await _adb.DeletePathAsync(_device.Serial, item.Path);
            ShowFeedback(InfoBarSeverity.Success, "已删除", $"已移除 {item.Name}。");
            await LoadFilesAsync(_currentPath);
        }
        catch (Exception ex) { ShowAdbError("删除失败", ex); }
    }

    private async void NewFolder_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        var input = new TextBox { PlaceholderText = "文件夹名称" };
        var dialog = new ContentDialog
        {
            XamlRoot = Content.XamlRoot,
            Title = "新建文件夹",
            Content = input,
            PrimaryButtonText = "新建",
            CloseButtonText = "取消",
            DefaultButton = ContentDialogButton.Primary
        };
        if (await dialog.ShowAsync() != ContentDialogResult.Primary) return;
        var name = (input.Text ?? "").Trim();
        if (string.IsNullOrEmpty(name)) return;

        try
        {
            var cleanBase = _currentPath.EndsWith('/') ? _currentPath[..^1] : _currentPath;
            await _adb.MakeDirectoryAsync(_device.Serial, $"{cleanBase}/{name}");
            await LoadFilesAsync(_currentPath);
        }
        catch (Exception ex) { ShowAdbError("新建失败", ex); }
    }

    private async void UploadFiles_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        var picker = new FileOpenPicker();
        InitializeWithWindow.Initialize(picker, WindowNative.GetWindowHandle(this));
        picker.FileTypeFilter.Add("*");
        var picked = await picker.PickMultipleFilesAsync();
        if (picked is null || picked.Count == 0) return;

        var paths = picked.Select(f => f.Path).Where(p => !string.IsNullOrEmpty(p)).ToList();
        await HandleIncomingLocalFilesAsync(paths);
    }

    private async Task UploadFilesCoreAsync(IReadOnlyList<string> localPaths)
    {
        if (_device is null || localPaths.Count == 0 || _busy) return;
        var serial = _device.Serial;
        SetBusy(true, "正在上传文件…");
        try
        {
            int count = 0;
            for (int i = 0; i < localPaths.Count; i++)
            {
                var p = localPaths[i];
                double? pct = localPaths.Count > 1 ? (double)i / localPaths.Count * 100.0 : null;
                SetBusy(true, $"正在上传 {Path.GetFileName(p)}…", pct);
                await _adb.PushFileAsync(serial, p, _currentPath);
                count++;
            }
            ShowFeedback(InfoBarSeverity.Success, "上传完成", $"已传输 {count} 个文件到 {_currentPath}。");
            if (_selectedTab == "files") await LoadFilesAsync(_currentPath);
        }
        catch (Exception ex)
        {
            ShowAdbError("上传失败", ex);
        }
        finally
        {
            SetBusy(false);
        }
    }

    private async Task HandleIncomingLocalFilesAsync(IReadOnlyList<string> paths)
    {
        if (_device is null || _busy || paths.Count == 0) return;
        if (_selectedTab == "apps" || (_selectedTab != "files" && paths.All(AdbService.IsPackage)))
        {
            await ConfirmPackagesAsync(paths, _device);
            return;
        }
        if (paths.Count == 1 && AdbService.IsPackage(paths[0]))
        {

            var dialog = new ContentDialog
            {
                XamlRoot = Content.XamlRoot,
                Title = "检测到 APK 安装包",
                Content = $"「{Path.GetFileName(paths[0])}」是 Android 安装包，要直接安装到头显还是仅上传到当前目录？",
                PrimaryButtonText = "安装到头显",
                SecondaryButtonText = "仅上传文件",
                CloseButtonText = "取消",
                DefaultButton = ContentDialogButton.Primary
            };
            var res = await dialog.ShowAsync();
            if (res == ContentDialogResult.Primary)
                await ConfirmPackagesAsync(paths, _device);
            else if (res == ContentDialogResult.Secondary)
                await UploadFilesCoreAsync(paths);
            return;
        }

        await UploadFilesCoreAsync(paths);
    }

    // ==================== DRAG & DROP ====================

    private void RootGrid_DragOver(object sender, DragEventArgs e)
    {
        if (_device is not null && !_busy && e.DataView.Contains(StandardDataFormats.StorageItems))
        {
            e.AcceptedOperation = DataPackageOperation.Copy;
        }
    }

    private async void RootGrid_Drop(object sender, DragEventArgs e)
    {
        if (_device is null || _busy || !e.DataView.Contains(StandardDataFormats.StorageItems)) return;
        var items = await e.DataView.GetStorageItemsAsync();
        var paths = items.OfType<StorageFile>().Select(f => f.Path).Where(p => !string.IsNullOrEmpty(p)).ToList();
        await HandleIncomingLocalFilesAsync(paths);
    }

    // ==================== REMOTE CONNECT HANDLERS ====================

    private void RefreshRemote_Click(object sender, RoutedEventArgs e) => _remoteHost.RefreshNetwork();

    private void RegeneratePairingCode_Click(object sender, RoutedEventArgs e) => _remoteHost.RegenerateCode();

    private void RemoteBroadcastToggle_Toggled(object sender, RoutedEventArgs e)
    {
        if (_suppressToggleEvents) return;
        if (RemoteBroadcastToggle.IsOn) _remoteHost.Start();
        else _remoteHost.Stop();
    }

    private async void PushClipboard_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        try
        {
            var view = Clipboard.GetContent();
            if (!view.Contains(StandardDataFormats.Text))
            {
                ShowFeedback(InfoBarSeverity.Informational, "剪贴板为空", "请先在电脑复制一段文字再发送。");
                return;
            }
            var text = await view.GetTextAsync();
            if (string.IsNullOrEmpty(text))
            {
                ShowFeedback(InfoBarSeverity.Informational, "剪贴板为空", "请先在电脑复制一段文字再发送。");
                return;
            }
            var msg = await _adb.PushClipboardTextAsync(_device.Serial, text);
            ShowFeedback(InfoBarSeverity.Success, "已发送到头显", msg);
        }
        catch (Exception ex)
        {
            ShowAdbError("发送失败", ex);
        }
    }

    // ==================== DIAGNOSTICS HANDLERS ====================

    private async Task RefreshDiagnosticsAsync()
    {
        _diagnostics = await _adb.RunDiagnosticsAsync(_device);
        DiagnosticsItemsControl.ItemsSource = _diagnostics;
    }

    private async void RefreshDiag_Click(object sender, RoutedEventArgs e) => await RefreshDiagnosticsAsync();

    private void CopyDiag_Click(object sender, RoutedEventArgs e)
    {
        if (_diagnostics.Count == 0) return;
        var lines = new List<string>
        {
            "OmniQuest 小帮手 诊断报告 (Windows WinUI 3)",
            "----------------------------------------"
        };
        foreach (var item in _diagnostics)
        {
            lines.Add($"[{item.StatusLabel}] {item.Title}：{item.Summary}");
            if (!string.IsNullOrWhiteSpace(item.Detail))
                lines.Add($"       {item.Detail}");
        }
        var pkg = new DataPackage();
        pkg.SetText(string.Join(Environment.NewLine, lines));
        Clipboard.SetContent(pkg);
        ShowFeedback(InfoBarSeverity.Success, "已复制", "诊断报告已复制到剪贴板。");
    }

    private async void ConnectWireless_Click(object sender, RoutedEventArgs e)
    {
        var ep = (WirelessEndpointBox.Text ?? "").Trim();
        if (string.IsNullOrEmpty(ep) || _busy) return;
        SetBusy(true, $"正在连接 {ep}…");
        try
        {
            var msg = await _adb.ConnectWirelessAsync(ep);
            ShowFeedback(InfoBarSeverity.Success, "无线连接成功", msg);
            await ScanDeviceAsync();
        }
        catch (Exception ex)
        {
            ShowAdbError("无线连接失败", ex);
        }
        finally
        {
            SetBusy(false);
        }
    }

    private async void RestartAdb_Click(object sender, RoutedEventArgs e)
    {
        if (_busy) return;
        SetBusy(true, "正在重启 ADB 服务…");
        try
        {
            var msg = await _adb.RestartAdbAsync();
            ShowFeedback(InfoBarSeverity.Informational, "ADB 服务", msg);
            await ScanDeviceAsync();
            await RefreshDiagnosticsAsync();
        }
        finally
        {
            SetBusy(false);
        }
    }

    private async void OpenNotice_Click(object sender, RoutedEventArgs e)
    {
        await ShowTextDialogAsync("第三方开源组件许可声明 (NOTICE)", _adb.ReadNoticeText());
    }

    private async Task ShowTextDialogAsync(string title, string content)
    {
        var dialog = new ContentDialog
        {
            XamlRoot = Content.XamlRoot,
            Title = title,
            CloseButtonText = "关闭",
            DefaultButton = ContentDialogButton.Close,
            Content = new ScrollViewer
            {
                MaxHeight = 360,
                Width = 520,
                Content = new TextBlock
                {
                    Text = content,
                    FontFamily = new Microsoft.UI.Xaml.Media.FontFamily("Consolas"),
                    FontSize = 12,
                    IsTextSelectionEnabled = true,
                    TextWrapping = TextWrapping.Wrap
                }
            }
        };
        await dialog.ShowAsync();
    }
}
