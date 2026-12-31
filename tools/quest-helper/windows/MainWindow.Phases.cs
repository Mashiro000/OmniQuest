using System.Diagnostics;
using System.Text;
using System.Text.Json;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using OmniQuestCompanion.Models;
using OmniQuestCompanion.Services;
using Windows.ApplicationModel.DataTransfer;
using Windows.Storage.Pickers;
using WinRT.Interop;

namespace OmniQuestCompanion;

public sealed partial class MainWindow
{
    private readonly TransferQueueManager _transferQueue;
    private readonly List<string> _fileHistory = ["/sdcard"];
    private int _fileHistoryIndex;
    private string _filesSubSection = "files";
    private List<MediaLibraryItem> _mediaItems = [];
    private string _remoteMode = "watch";
    private WebCastLiveStatus _castStatus = new(false, null, null, null);
    private UsbWebCastTunnel? _usbTunnel;
    private StorageAnalysisReport? _storageReport;
    private string? _restoreDir;
    private List<RestoreDryRunItem> _dryRunItems = [];
    private List<BoostProfileDraft> _savedBoostPresets = [];
    private string _rawLogcatText = "";

    private static string BoostPresetsFilePath =>
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "OmniQuestCompanion", "boost-presets.json");

    // ==================== MULTI-DEVICE & ALIAS ====================

    private async void DevicePicker_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_suppressToggleEvents || sender is not ComboBox cb) return;
        int idx = cb.SelectedIndex;
        if (idx < 0 || idx >= _devices.Count) return;
        var target = _devices[idx];
        if (target.HardwareId == _device?.HardwareId) return;
        _selectedHardwareId = target.HardwareId;
        _device = target;
        ClearLibrary();
        _mediaItems = [];
        _storageReport = null;
        _transferQueue.OnDeviceSwitched(target.AppScope);
        UpdateAllUi();
        if (_selectedTab == "apps") _ = LoadAppsAsync();
        else if (_selectedTab == "files")
        {
            if (_filesSubSection == "media") await LoadMediaAsync();
            else await LoadFilesAsync(_currentPath, recordHistory: false);
        }
        else if (_selectedTab == "remote") await RefreshCastStatusAsync();
        else if (_selectedTab == "diagnostics") await RefreshDiagnosticsAsync();
    }

    private async void SwitchTransport_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy || (sender as FrameworkElement)?.Tag is not string serial) return;
        if (serial == _device.Serial) return;
        SetBusy(true, "正在切换连接通道…");
        try
        {
            var inspected = await _adb.InspectDeviceAsync(serial, _device.Transports);
            _device = inspected;
            int idx = _devices.FindIndex(d => d.HardwareId == inspected.HardwareId);
            if (idx >= 0) _devices[idx] = inspected;
            ShowFeedback(InfoBarSeverity.Success, "已切换通道", $"当前使用 {(inspected.IsWireless ? "无线 ADB" : "USB")}（{inspected.Serial}）。");
        }
        catch (Exception ex) { ShowAdbError("切换通道失败", ex); }
        finally { SetBusy(false); }
    }

    private async void SetAlias_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null) return;
        var current = _deviceAliases.TryGetValue(_device.HardwareId, out var a) ? a : "";
        var input = new TextBox { PlaceholderText = "例如：客厅 Quest 3", Text = current };
        var dialog = new ContentDialog
        {
            XamlRoot = Content.XamlRoot,
            Title = "设置设备别名",
            Content = new StackPanel
            {
                Spacing = 8,
                Children =
                {
                    new TextBlock { Text = "别名仅保存在本机，用于多台头显切换时快速区分。", TextWrapping = TextWrapping.Wrap },
                    input
                }
            },
            PrimaryButtonText = "保存",
            SecondaryButtonText = "清除别名",
            CloseButtonText = "取消",
            DefaultButton = ContentDialogButton.Primary
        };
        var res = await dialog.ShowAsync();
        if (res == ContentDialogResult.Primary)
        {
            var val = (input.Text ?? "").Trim();
            if (string.IsNullOrEmpty(val)) _deviceAliases.Remove(_device.HardwareId);
            else _deviceAliases[_device.HardwareId] = val;
            SaveSettings();
            UpdateAllUi();
        }
        else if (res == ContentDialogResult.Secondary)
        {
            _deviceAliases.Remove(_device.HardwareId);
            SaveSettings();
            UpdateAllUi();
        }
    }

    // ==================== FILES, MEDIA & TRANSFER QUEUE ====================

    private async void FilesSubSection_Click(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is not string sub) return;
        _filesSubSection = sub;
        bool isFiles = sub == "files";
        FilesBrowserPanel.Visibility = isFiles ? Visibility.Visible : Visibility.Collapsed;
        MediaLibraryPanel.Visibility = isFiles ? Visibility.Collapsed : Visibility.Visible;
        FilesModeTabBtn.Style = isFiles ? (Style)Application.Current.Resources["AccentButtonStyle"] : (Style)Application.Current.Resources["DefaultButtonStyle"];
        MediaModeTabBtn.Style = !isFiles ? (Style)Application.Current.Resources["AccentButtonStyle"] : (Style)Application.Current.Resources["DefaultButtonStyle"];
        UpdateAllUi();
        if (!isFiles && _device is not null && _mediaItems.Count == 0)
            await LoadMediaAsync();
    }

    private async void FileBack_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _fileHistoryIndex <= 0) return;
        _fileHistoryIndex--;
        await LoadFilesAsync(_fileHistory[_fileHistoryIndex], recordHistory: false);
    }

    private async void FileForward_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _fileHistoryIndex >= _fileHistory.Count - 1) return;
        _fileHistoryIndex++;
        await LoadFilesAsync(_fileHistory[_fileHistoryIndex], recordHistory: false);
    }

    private void UpdateFileBreadcrumbs()
    {
        FileBreadcrumbPanel.Children.Clear();
        var norm = AdbService.NormalizeRemotePath(_currentPath);
        var parts = norm.Split('/', StringSplitOptions.RemoveEmptyEntries);
        var acc = "";
        for (int i = 0; i < parts.Length; i++)
        {
            acc += "/" + parts[i];
            if (i > 0)
            {
                FileBreadcrumbPanel.Children.Add(new TextBlock
                {
                    Text = "/",
                    VerticalAlignment = VerticalAlignment.Center,
                    Opacity = 0.5,
                    Margin = new Thickness(2, 0, 2, 0)
                });
            }
            var targetPath = acc;
            var btn = new Button
            {
                Content = i == 0 && parts[i] == "sdcard" ? "内部存储" : parts[i],
                Padding = new Thickness(6, 3, 6, 3),
                Tag = targetPath
            };
            btn.Click += FileShortcut_Click;
            FileBreadcrumbPanel.Children.Add(btn);
        }
    }

    private void FilesListView_SelectionChanged(object sender, SelectionChangedEventArgs e) => UpdateFileSelectionBar();

    private void UpdateFileSelectionBar()
    {
        var sel = FilesListView.SelectedItems.OfType<RemoteFileItem>().ToList();
        FileSelectionBar.Visibility = sel.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
        FileSelectionCountText.Text = $"已选 {sel.Count} 项";
        RenameFileBtn.IsEnabled = sel.Count == 1;
        CopyFilePathBtn.IsEnabled = sel.Count == 1;
    }

    private async void UploadFolder_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        var picker = new FolderPicker();
        InitializeWithWindow.Initialize(picker, WindowNative.GetWindowHandle(this));
        picker.FileTypeFilter.Add("*");
        var folder = await picker.PickSingleFolderAsync();
        if (folder is null) return;
        _transferQueue.EnqueueUploads([folder.Path], _currentPath, _device);
        ShowFeedback(InfoBarSeverity.Informational, "已加入传输队列", $"正在上传文件夹「{folder.Name}」到 {_currentPath}。");
    }

    private async void ExportSelectedFiles_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null) return;
        var sel = FilesListView.SelectedItems.OfType<RemoteFileItem>().ToList();
        if (sel.Count == 0) return;
        var picker = new FolderPicker();
        InitializeWithWindow.Initialize(picker, WindowNative.GetWindowHandle(this));
        picker.FileTypeFilter.Add("*");
        var folder = await picker.PickSingleFolderAsync();
        if (folder is null) return;
        _transferQueue.EnqueueDownloads(sel, folder.Path, _device);
        ShowFeedback(InfoBarSeverity.Informational, "已加入传输队列", $"正在导出 {sel.Count} 项到 {folder.Name}。");
    }

    private async void RenameFile_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        var item = FilesListView.SelectedItems.OfType<RemoteFileItem>().FirstOrDefault();
        if (item is null) return;
        var input = new TextBox { Text = item.Name, PlaceholderText = "新名称" };
        var dialog = new ContentDialog
        {
            XamlRoot = Content.XamlRoot,
            Title = "重命名",
            Content = input,
            PrimaryButtonText = "确定",
            CloseButtonText = "取消",
            DefaultButton = ContentDialogButton.Primary
        };
        if (await dialog.ShowAsync() != ContentDialogResult.Primary) return;
        try
        {
            await _adb.RenamePathAsync(_device, item.Path, input.Text ?? "");
            ShowFeedback(InfoBarSeverity.Success, "重命名成功", $"已重命名为「{input.Text?.Trim()}」。");
            await LoadFilesAsync(_currentPath, recordHistory: false);
        }
        catch (Exception ex) { ShowAdbError("重命名失败", ex); }
    }

    private async void CopyMoveFile_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        var sel = FilesListView.SelectedItems.OfType<RemoteFileItem>().ToList();
        if (sel.Count == 0) return;
        var modeBox = new ComboBox { SelectedIndex = 0, HorizontalAlignment = HorizontalAlignment.Stretch };
        modeBox.Items.Add(new ComboBoxItem { Content = "复制", Tag = "copy" });
        modeBox.Items.Add(new ComboBoxItem { Content = "移动", Tag = "move" });
        var destBox = new TextBox { Text = _currentPath, PlaceholderText = "目标目录（例如 /sdcard/Download）" };
        var dialog = new ContentDialog
        {
            XamlRoot = Content.XamlRoot,
            Title = $"复制 / 移动 {sel.Count} 个项目",
            Content = new StackPanel
            {
                Spacing = 10,
                Children =
                {
                    modeBox,
                    destBox,
                    new TextBlock { Text = "系统会检查目标重名、路径越界与目录循环，绝不静默覆盖。", TextWrapping = TextWrapping.Wrap }
                }
            },
            PrimaryButtonText = "执行",
            CloseButtonText = "取消",
            DefaultButton = ContentDialogButton.Primary
        };
        if (await dialog.ShowAsync() != ContentDialogResult.Primary) return;
        bool isMove = (modeBox.SelectedItem as ComboBoxItem)?.Tag as string == "move";
        var destDir = (destBox.Text ?? "").Trim();
        SetBusy(true, isMove ? "正在移动…" : "正在复制…");
        int ok = 0;
        var errs = new List<string>();
        try
        {
            foreach (var item in sel)
            {
                try { await _adb.CopyOrMovePathAsync(_device, item.Path, destDir, isMove); ok++; }
                catch (Exception ex) { errs.Add($"{item.Name}：{ex.Message}"); }
            }
            ShowFeedback(errs.Count == 0 ? InfoBarSeverity.Success : InfoBarSeverity.Warning,
                isMove ? "移动完成" : "复制完成",
                $"成功 {ok} 项{(errs.Count > 0 ? $"，失败 {errs.Count} 项" : "")}。",
                detail: errs.Count > 0 ? string.Join("\n", errs) : null);
            await LoadFilesAsync(_currentPath, recordHistory: false);
        }
        finally { SetBusy(false); }
    }

    private void CopyFilePath_Click(object sender, RoutedEventArgs e)
    {
        var item = FilesListView.SelectedItems.OfType<RemoteFileItem>().FirstOrDefault();
        if (item is null) return;
        var pkg = new DataPackage();
        pkg.SetText(item.Path);
        Clipboard.SetContent(pkg);
        ShowFeedback(InfoBarSeverity.Success, "已复制路径", item.Path);
    }

    private async void DeleteSelectedFiles_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        var sel = FilesListView.SelectedItems.OfType<RemoteFileItem>().ToList();
        if (sel.Count == 0) return;
        var dialog = new ContentDialog
        {
            XamlRoot = Content.XamlRoot,
            Title = $"删除所选的 {sel.Count} 个项目？",
            Content = "将从头显存储中永久移除所选文件或文件夹，此操作无法撤销。",
            PrimaryButtonText = "删除",
            CloseButtonText = "取消",
            DefaultButton = ContentDialogButton.Close
        };
        if (await dialog.ShowAsync() != ContentDialogResult.Primary) return;
        SetBusy(true, "正在删除所选项目…");
        int ok = 0;
        var errs = new List<string>();
        try
        {
            foreach (var item in sel)
            {
                try
                {
                    var safe = AdbService.ValidateManagedPath(item.Path);
                    await _adb.DeletePathAsync(_device.Serial, safe);
                    ok++;
                }
                catch (Exception ex) { errs.Add($"{item.Name}：{ex.Message}"); }
            }
            ShowFeedback(errs.Count == 0 ? InfoBarSeverity.Success : InfoBarSeverity.Warning,
                "删除完成", $"已移除 {ok} 项{(errs.Count > 0 ? $"，失败 {errs.Count} 项" : "")}。",
                detail: errs.Count > 0 ? string.Join("\n", errs) : null);
            await LoadFilesAsync(_currentPath, recordHistory: false);
        }
        finally { SetBusy(false); }
    }

    private void UpdateTransferQueueBadge()
    {
        int active = _transferQueue.Tasks.Count(t => t.Status is "running" or "queued");
        TransferQueueBtnText.Text = active > 0 ? $"传输队列 ({active})" : "传输队列";
    }

    private async void OpenTransferQueue_Click(object sender, RoutedEventArgs e)
    {
        var listView = new ListView { MaxHeight = 340, SelectionMode = ListViewSelectionMode.None };
        void BindQueue()
        {
            listView.Items.Clear();
            if (_transferQueue.Tasks.Count == 0)
            {
                listView.Items.Add(new TextBlock { Text = "传输队列为空。上传文件夹或批量导出时将在此显示任务状态与校验结果。", TextWrapping = TextWrapping.Wrap });
                return;
            }
            foreach (var t in _transferQueue.Tasks)
            {
                var row = new Grid { ColumnSpacing = 10, Padding = new Thickness(0, 6, 0, 6) };
                row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                var info = new StackPanel { Spacing = 2 };
                info.Children.Add(new TextBlock { Text = t.DisplayName, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold });
                info.Children.Add(new TextBlock { Text = t.Subtitle, FontSize = 12 });
                info.Children.Add(new TextBlock { Text = t.TargetLine, FontSize = 11, Opacity = 0.7, TextTrimming = TextTrimming.CharacterEllipsis });
                if (!string.IsNullOrWhiteSpace(t.ErrorMessage))
                    info.Children.Add(new TextBlock { Text = t.ErrorMessage, FontSize = 11, TextWrapping = TextWrapping.Wrap });
                Grid.SetColumn(info, 0);
                row.Children.Add(info);

                var actionPanel = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6, VerticalAlignment = VerticalAlignment.Center };
                if (t.Status is "running" or "queued")
                {
                    var cancelBtn = new Button { Content = "取消" };
                    cancelBtn.Click += (_, _) => { _transferQueue.Cancel(t.Id); BindQueue(); };
                    actionPanel.Children.Add(cancelBtn);
                }
                else if (t.Status is "failed" or "paused" or "cancelled")
                {
                    var retryBtn = new Button { Content = "重试", IsEnabled = _device is not null };
                    retryBtn.Click += (_, _) => { _transferQueue.Retry(t.Id, _device); BindQueue(); };
                    actionPanel.Children.Add(retryBtn);
                }
                Grid.SetColumn(actionPanel, 1);
                row.Children.Add(actionPanel);
                listView.Items.Add(row);
            }
        }
        BindQueue();
        Action onChanged = () => DispatcherQueue.TryEnqueue(BindQueue);
        _transferQueue.QueueChanged += onChanged;

        var dialog = new ContentDialog
        {
            XamlRoot = Content.XamlRoot,
            Title = "传输队列（持久化）",
            Content = new ScrollViewer { Width = 540, MaxHeight = 380, Content = listView },
            PrimaryButtonText = "全部继续",
            SecondaryButtonText = "清理已完成",
            CloseButtonText = "关闭",
            DefaultButton = ContentDialogButton.Close
        };
        try
        {
            var res = await dialog.ShowAsync();
            if (res == ContentDialogResult.Primary) _transferQueue.ResumeAll(_device);
            else if (res == ContentDialogResult.Secondary) _transferQueue.ClearFinished();
        }
        finally
        {
            _transferQueue.QueueChanged -= onChanged;
        }
    }

    // ==================== MEDIA LIBRARY ====================

    private async Task LoadMediaAsync()
    {
        if (_device is null) return;
        MediaEmptyText.Text = "正在扫描头显媒体库…";
        MediaEmptyText.Visibility = Visibility.Visible;
        try
        {
            _mediaItems = await _adb.DiscoverMediaAsync(_device);
            ApplyMediaFilter();
            UpdateAllUi();
        }
        catch (Exception ex) { ShowAdbError("媒体扫描失败", ex); }
    }

    private void ApplyMediaFilter()
    {
        var filterTag = (MediaFilterCombo.SelectedItem as ComboBoxItem)?.Tag as string ?? "all";
        var list = _mediaItems.Where(item => filterTag switch
        {
            "screenshots" => !item.IsVideo,
            "videos" => item.IsVideo,
            "immersive" => item.Is360Likely || item.IsStereoLikely,
            _ => true
        }).ToList();
        MediaListView.ItemsSource = list;
        MediaEmptyText.Visibility = list.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
        MediaEmptyText.Text = _device is null
            ? "连接 Meta Quest 后自动发现截图、录屏、DCIM、Pictures 与 Movies"
            : "未发现匹配的媒体文件（头显截图与录屏位于 /sdcard/Oculus/Screenshots 和 VideoShots）";
        MediaSyncFooterText.Text = string.IsNullOrEmpty(_mediaSyncFolder)
            ? $"共 {list.Count} 项媒体。双击可用系统默认应用预览，或设置同步目录按大小自动去重。"
            : $"同步目录：{_mediaSyncFolder} · 共 {list.Count} 项媒体";
    }

    private void MediaFilter_Changed(object sender, SelectionChangedEventArgs e)
    {
        if (MediaListView is not null) ApplyMediaFilter();
    }

    private async void MediaPreview_Click(object sender, RoutedEventArgs e)
    {
        var item = MediaListView.SelectedItems.OfType<MediaLibraryItem>().FirstOrDefault();
        if (item is not null) await PreviewMediaItemAsync(item);
    }

    private async void MediaListView_DoubleTapped(object sender, DoubleTappedRoutedEventArgs e)
    {
        if ((e.OriginalSource as FrameworkElement)?.DataContext is MediaLibraryItem item)
            await PreviewMediaItemAsync(item);
    }

    private async Task PreviewMediaItemAsync(MediaLibraryItem item)
    {
        if (_device is null || _busy) return;
        SetBusy(true, $"正在拉取预览 {item.Name}…");
        try
        {
            var local = await _adb.FetchMediaPreviewAsync(_device, item);
            Process.Start(new ProcessStartInfo(local) { UseShellExecute = true });
        }
        catch (Exception ex) { ShowAdbError("预览失败", ex); }
        finally { SetBusy(false); }
    }

    private async void MediaExport_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null) return;
        var targets = MediaListView.SelectedItems.OfType<MediaLibraryItem>().ToList();
        if (targets.Count == 0)
        {
            ShowFeedback(InfoBarSeverity.Informational, "未选择媒体", "请先选择要导出的截图或录屏。");
            return;
        }
        var picker = new FolderPicker();
        InitializeWithWindow.Initialize(picker, WindowNative.GetWindowHandle(this));
        picker.FileTypeFilter.Add("*");
        var folder = await picker.PickSingleFolderAsync();
        if (folder is null) return;
        var remoteItems = targets.Select(m => new RemoteFileItem
        {
            Name = m.Name,
            Path = m.RemotePath,
            IsDirectory = false,
            SizeBytes = m.SizeBytes,
            ModifiedText = m.ModifiedText
        }).ToList();
        _transferQueue.EnqueueDownloads(remoteItems, folder.Path, _device);
        ShowFeedback(InfoBarSeverity.Informational, "已加入传输队列", $"正在导出 {targets.Count} 个媒体文件到 {folder.Name}。");
    }

    private async void MediaPickSyncFolder_Click(object sender, RoutedEventArgs e)
    {
        var picker = new FolderPicker();
        InitializeWithWindow.Initialize(picker, WindowNative.GetWindowHandle(this));
        picker.FileTypeFilter.Add("*");
        var folder = await picker.PickSingleFolderAsync();
        if (folder is null) return;
        _mediaSyncFolder = folder.Path;
        SaveSettings();
        ApplyMediaFilter();
        ShowFeedback(InfoBarSeverity.Success, "已设置同步目录", folder.Path);
    }

    private async void MediaSyncNow_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _mediaItems.Count == 0) return;
        if (string.IsNullOrEmpty(_mediaSyncFolder) || !Directory.Exists(_mediaSyncFolder))
        {
            MediaPickSyncFolder_Click(sender, e);
            return;
        }
        var existing = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        try
        {
            foreach (var f in Directory.EnumerateFiles(_mediaSyncFolder))
            {
                var fi = new FileInfo(f);
                existing.Add($"{fi.Name}|{fi.Length}");
            }
        }
        catch { }
        var pending = _mediaItems.Where(m => !existing.Contains($"{m.Name}|{m.SizeBytes}")).ToList();
        if (pending.Count == 0)
        {
            ShowFeedback(InfoBarSeverity.Success, "媒体已是最新", $"同步目录中已包含全部 {_mediaItems.Count} 个媒体文件（已自动去重）。");
            return;
        }
        var remoteItems = pending.Select(m => new RemoteFileItem
        {
            Name = m.Name,
            Path = m.RemotePath,
            IsDirectory = false,
            SizeBytes = m.SizeBytes,
            ModifiedText = m.ModifiedText
        }).ToList();
        _transferQueue.EnqueueDownloads(remoteItems, _mediaSyncFolder, _device);
        ShowFeedback(InfoBarSeverity.Informational, "已开始媒体同步", $"已跳过 {_mediaItems.Count - pending.Count} 个已存在文件，正在同步 {pending.Count} 个新媒体。");
    }

    // ==================== PHASE 4: REMOTE CAST & INTERCONNECT ====================

    private void RemoteMode_Click(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is not string mode) return;
        _remoteMode = mode;
        bool watch = mode == "watch";
        WatchQuestPanel.Visibility = watch ? Visibility.Visible : Visibility.Collapsed;
        ConnectPcPanel.Visibility = watch ? Visibility.Collapsed : Visibility.Visible;
        WatchQuestModeBtn.Style = watch ? (Style)Application.Current.Resources["AccentButtonStyle"] : (Style)Application.Current.Resources["DefaultButtonStyle"];
        ConnectPcModeBtn.Style = !watch ? (Style)Application.Current.Resources["AccentButtonStyle"] : (Style)Application.Current.Resources["DefaultButtonStyle"];
    }

    private string? ActiveWirelessCastUrl
    {
        get
        {
            if (!_castStatus.Running || !_castStatus.Port.HasValue) return null;
            if (!string.IsNullOrEmpty(_castStatus.BaseUrl)) return _castStatus.BaseUrl;
            if (string.IsNullOrEmpty(_device?.WifiIp)) return null;
            return $"http://{_device.WifiIp}:{_castStatus.Port.Value}/";
        }
    }

    private async Task RefreshCastStatusAsync()
    {
        if (_device is null)
        {
            _castStatus = new(false, null, null, null);
        }
        else
        {
            _castStatus = await _adb.QueryWebCastStatusAsync(_device.Serial);
        }
        UpdateCastUi();
    }

    private void UpdateCastUi()
    {
        bool running = _castStatus.Running && _castStatus.Port.HasValue;
        CastStatusTitleText.Text = running ? "头显投屏运行中" : "头显投屏未开启";
        CastStatusDescText.Text = running
            ? $"端口 {_castStatus.Port}{(!string.IsNullOrEmpty(_castStatus.AccessCode) ? $" · 邀请码 {_castStatus.AccessCode}" : "")}"
            : (_device is null ? "请先连接 Meta Quest 头显" : "先开启头显投屏，再点观看；未开启时直接打开页面将看不到画面。");

        StartCastBtn.Visibility = running ? Visibility.Collapsed : Visibility.Visible;
        StartCastBtn.IsEnabled = _device is not null && !_busy;
        StopCastBtn.Visibility = running ? Visibility.Visible : Visibility.Collapsed;
        StopCastBtn.IsEnabled = _device is not null && !_busy;

        var url = ActiveWirelessCastUrl;
        OpenWirelessCastBtn.IsEnabled = url is not null;
        CopyCastUrlBtn.IsEnabled = url is not null;
        WatchUsbCastBtn.IsEnabled = running && _device is not null && !_device.IsWireless;
        CastWirelessUrlRow.Visibility = url is not null ? Visibility.Visible : Visibility.Collapsed;
        CastWirelessUrlText.Text = url ?? "";

        UsbTunnelRow.Visibility = _usbTunnel is not null ? Visibility.Visible : Visibility.Collapsed;
        UsbTunnelUrlText.Text = _usbTunnel?.LocalUrl ?? "";
    }

    private async void StartCast_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        SetBusy(true, "正在开启头显投屏…");
        try
        {
            var (started, status, message) = await _adb.StartQuestWebCastAsync(_device);
            _castStatus = status;
            UpdateCastUi();
            ShowFeedback(started ? InfoBarSeverity.Success : InfoBarSeverity.Informational,
                started ? "投屏已开启" : "请在头显确认", message);
        }
        catch (Exception ex) { ShowAdbError("无法开启投屏", ex); }
        finally { SetBusy(false); }
    }

    private async void StopCast_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        SetBusy(true, "正在停止头显投屏…");
        try
        {
            var msg = await _adb.StopQuestWebCastAsync(_device);
            if (_usbTunnel is not null)
            {
                await _adb.StopUsbWebCastTunnelAsync(_usbTunnel);
                _usbTunnel = null;
            }
            await RefreshCastStatusAsync();
            ShowFeedback(InfoBarSeverity.Informational, "已停止投屏", msg);
        }
        catch (Exception ex) { ShowAdbError("停止失败", ex); }
        finally { SetBusy(false); }
    }

    private void OpenWirelessCast_Click(object sender, RoutedEventArgs e)
    {
        if (ActiveWirelessCastUrl is { } url)
            Process.Start(new ProcessStartInfo(url) { UseShellExecute = true });
    }

    private void CopyCastUrl_Click(object sender, RoutedEventArgs e)
    {
        if (ActiveWirelessCastUrl is not { } url) return;
        var pkg = new DataPackage();
        pkg.SetText(url);
        Clipboard.SetContent(pkg);
        ShowFeedback(InfoBarSeverity.Success, "已复制地址", url);
    }

    private async void WatchUsbCast_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || !_castStatus.Port.HasValue) return;
        try
        {
            if (_usbTunnel is null || _usbTunnel.Serial != _device.Serial || _usbTunnel.RemotePort != _castStatus.Port.Value)
                _usbTunnel = await _adb.StartUsbWebCastTunnelAsync(_device, _castStatus.Port.Value);
            UpdateCastUi();
            Process.Start(new ProcessStartInfo(_usbTunnel.LocalUrl) { UseShellExecute = true });
        }
        catch (Exception ex) { ShowAdbError("USB 有线观看失败", ex); }
    }

    private void OpenUsbTunnel_Click(object sender, RoutedEventArgs e)
    {
        if (_usbTunnel is not null)
            Process.Start(new ProcessStartInfo(_usbTunnel.LocalUrl) { UseShellExecute = true });
    }

    private async void StopUsbTunnel_Click(object sender, RoutedEventArgs e)
    {
        if (_usbTunnel is null) return;
        await _adb.StopUsbWebCastTunnelAsync(_usbTunnel);
        _usbTunnel = null;
        UpdateCastUi();
    }

    private void RevokeTrusted_Click(object sender, RoutedEventArgs e)
    {
        _remoteHost.RevokeAllTrustedDevices();
        ShowFeedback(InfoBarSeverity.Informational, "已撤销信任", "已断开全部远控连接并清除已保存的信任令牌。");
    }

    private void ClipboardAuthCheck_Changed(object sender, RoutedEventArgs e)
    {
        if (_suppressToggleEvents) return;
        _clipboardAuthorized = ClipboardAuthCheck.IsChecked == true;
        SaveSettings();
        UpdateAllUi();
    }

    private async void PullClipboard_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        try
        {
            var text = await _adb.PullClipboardFromQuestAsync(_device);
            var pkg = new DataPackage();
            pkg.SetText(text);
            Clipboard.SetContent(pkg);
            ShowFeedback(InfoBarSeverity.Success, "已读取头显剪贴板", "已复制到本机剪贴板。");
        }
        catch (Exception ex) { ShowAdbError("读取失败", ex); }
    }

    private async void QuickSendText_Click(object sender, RoutedEventArgs e)
    {
        var text = (QuickSendTextBox.Text ?? "").Trim();
        if (_device is null || _busy || string.IsNullOrEmpty(text)) return;
        try
        {
            var msg = await _adb.PushClipboardTextAsync(_device.Serial, text);
            QuickSendTextBox.Text = "";
            ShowFeedback(InfoBarSeverity.Success, "已发送文字", msg);
        }
        catch (Exception ex) { ShowAdbError("发送失败", ex); }
    }

    private async void OpenUrlOnQuest_Click(object sender, RoutedEventArgs e)
    {
        var url = (OpenUrlBox.Text ?? "").Trim();
        if (_device is null || _busy || string.IsNullOrEmpty(url)) return;
        try
        {
            var msg = await _adb.OpenUrlOnQuestAsync(_device, url);
            ShowFeedback(InfoBarSeverity.Success, "已打开网址", msg);
        }
        catch (Exception ex) { ShowAdbError("打开失败", ex); }
    }

    private async void QuickSendFiles_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        var picker = new FileOpenPicker();
        InitializeWithWindow.Initialize(picker, WindowNative.GetWindowHandle(this));
        picker.FileTypeFilter.Add("*");
        var picked = await picker.PickMultipleFilesAsync();
        if (picked is null || picked.Count == 0) return;
        var paths = picked.Select(f => f.Path).Where(p => !string.IsNullOrEmpty(p)).ToList();
        _transferQueue.EnqueueUploads(paths, "/sdcard/Download", _device);
        ShowFeedback(InfoBarSeverity.Informational, "已加入传输队列", $"正在发送 {paths.Count} 个文件到 /sdcard/Download。");
    }

    // ==================== PHASE 3: STORAGE ANALYZER ====================

    private async void ScanStorage_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        SetBusy(true, "正在只读分析头显存储空间与重复内容…");
        try
        {
            var installed = _apps.Select(a => a.PackageName).ToHashSet(StringComparer.Ordinal);
            _storageReport = await _adb.AnalyzeStorageAsync(_device, installed);
            if (_storageReport.TotalBytes is > 0 && _storageReport.UsedBytes.HasValue && _storageReport.FreeBytes.HasValue)
            {
                StorageSummaryText.Text = $"已用 {ByteFormatter.Format(_storageReport.UsedBytes.Value)} / 共 {ByteFormatter.Format(_storageReport.TotalBytes.Value)}（可用 {ByteFormatter.Format(_storageReport.FreeBytes.Value)}）";
                StorageOverviewBar.Value = Math.Clamp((double)_storageReport.UsedBytes.Value / _storageReport.TotalBytes.Value * 100.0, 0, 100);
                StorageOverviewBar.Visibility = Visibility.Visible;
            }
            else
            {
                StorageSummaryText.Text = "存储分类扫描完成。";
                StorageOverviewBar.Visibility = Visibility.Collapsed;
            }
            StorageCategoriesList.ItemsSource = _storageReport.Categories
                .Select(c => $"{c.Title}：{c.SizeText}（{c.Note}）").ToList();
            var candidates = _storageReport.LargeFiles
                .Concat(_storageReport.DuplicateGroups.SelectMany(g => g))
                .Concat(_storageReport.DownloadLeftovers)
                .Concat(_storageReport.OrphanedObbs)
                .DistinctBy(c => c.Path)
                .ToList();
            StorageCandidatesList.ItemsSource = candidates;
            if (_storageReport.UnreadableNotes.Count > 0)
            {
                StorageNotesText.Text = string.Join("\n", _storageReport.UnreadableNotes.Select(n => $"• {n}"));
                StorageNotesText.Visibility = Visibility.Visible;
            }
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
            var notes = new List<string>();
            if (manifest.SkippedItems.Count > 0)
                notes.Add($"跳过项：{string.Join("；", manifest.SkippedItems.Take(5))}");
            if (manifest.InaccessibleItems.Count > 0)
                notes.Add($"受限说明：{string.Join("；", manifest.InaccessibleItems)}");
            BackupDetailsText.Text = string.Join("\n", notes);
            BackupDetailsText.Visibility = notes.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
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
            RestoreSummaryText.Text = $"来源：{manifest.SourceDeviceModel} · 共 {items.Count} 项，其中 {installable} 项通过签名与兼容性校验。请勾选需要恢复的项目：";
            DryRunItemsList.ItemsSource = items;
            DryRunItemsList.Visibility = items.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
            DryRunItemsList.SelectedItems.Clear();
            foreach (var it in items.Where(i => i.CanInstall && i.Status == "可恢复安装"))
                DryRunItemsList.SelectedItems.Add(it);
            ExecuteRestoreBtn.IsEnabled = installable > 0;
            ShowFeedback(InfoBarSeverity.Informational, "恢复预演完成", RestoreSummaryText.Text);
        }
        catch (Exception ex) { ShowAdbError("预演失败", ex); }
        finally { SetBusy(false); }
    }

    private async void ExecuteRestore_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy || string.IsNullOrEmpty(_restoreDir)) return;
        var selected = DryRunItemsList.SelectedItems.OfType<RestoreDryRunItem>().ToList();
        var source = selected.Count > 0 ? selected : _dryRunItems;
        var paths = source
            .Where(i => i.CanInstall && !string.IsNullOrEmpty(i.ArchiveFile))
            .Select(i => Path.Combine(_restoreDir, i.ArchiveFile.Replace('/', Path.DirectorySeparatorChar)))
            .ToList();
        if (paths.Count == 0)
        {
            ShowFeedback(InfoBarSeverity.Informational, "没有可恢复项目", "请勾选至少一个可安装的备份项目。");
            return;
        }
        await ConfirmPackagesAsync(paths, _device);
    }

    // ==================== PHASE 5: OMNIBOOST ====================

    private void RefreshBoostAppChoices()
    {
        var items = new List<ComboBoxItem> { new() { Content = "全局临时覆写", Tag = "GLOBAL" } };
        foreach (var app in _apps.Where(a => !a.System))
            items.Add(new ComboBoxItem { Content = $"{app.DisplayName} ({app.PackageName})", Tag = app.PackageName });
        BoostTargetAppCombo.ItemsSource = items;
        if (BoostTargetAppCombo.SelectedIndex < 0) BoostTargetAppCombo.SelectedIndex = 0;
    }

    private async void RefreshBoost_Click(object sender, RoutedEventArgs e) => await RefreshBoostCoreAsync();

    private async Task RefreshBoostCoreAsync()
    {
        if (_device is null || _busy) return;
        try
        {
            var p = await _adb.ProbeBoostCapabilitiesAsync(_device);
            BoostProbeText.Text = $"当前回读：分辨率 {p.TextureWidth}×{p.TextureHeight} · 刷新率 {p.RefreshRate} · CPU {p.CpuLevel} · GPU {p.GpuLevel} · FFR {p.FfrLevel}（动态 {p.DynamicFfr}）· 息屏 {p.ScreenOffTimeoutMs} ms";
            var batt = _device.BatteryLevel.HasValue ? $"{_device.BatteryLevel.Value}%" : "未知";
            var temp = _device.BatteryTempC.HasValue ? $"{_device.BatteryTempC.Value:0.0} °C" : "未知";
            var ram = _device.AvailRamBytes.HasValue && _device.TotalRamBytes.HasValue
                ? $"可用 {ByteFormatter.Format(_device.AvailRamBytes.Value)} / 共 {ByteFormatter.Format(_device.TotalRamBytes.Value)}"
                : "未知";
            BoostLiveMetricsText.Text = $"实时状态：电量 {batt} · 温度 {temp} · 内存 {ram}";
            BoostLiveMetricsText.Visibility = Visibility.Visible;
        }
        catch (Exception ex) { ShowAdbError("探测失败", ex); }
    }

    private BoostProfileDraft BuildCurrentBoostDraft()
    {
        int? ParseOpt(string s) => int.TryParse((s ?? "").Trim(), out var v) ? v : null;
        int? hz = int.TryParse((BoostHzBox.SelectedItem as ComboBoxItem)?.Tag as string, out var h) && h > 0 ? h : null;
        var pkg = (BoostTargetAppCombo.SelectedItem as ComboBoxItem)?.Tag as string ?? "GLOBAL";
        var label = pkg == "GLOBAL" ? "全局预设" : (_apps.FirstOrDefault(a => a.PackageName == pkg)?.DisplayName ?? pkg);
        var ffr = ParseOpt(BoostFfrBox.Text);
        return new BoostProfileDraft(
            pkg, label,
            ParseOpt(BoostWidthBox.Text), ParseOpt(BoostHeightBox.Text),
            hz, ParseOpt(BoostCpuBox.Text), ParseOpt(BoostGpuBox.Text),
            ffr, ffr.HasValue ? BoostDynamicFfrCheck.IsChecked == true : null);
    }

    private async void ApplyBoost_Click(object sender, RoutedEventArgs e) =>
        await ApplyBoostDraftCoreAsync(BuildCurrentBoostDraft());

    private async Task ApplyBoostDraftCoreAsync(BoostProfileDraft draft)
    {
        if (_device is null || _busy) return;
        SetBusy(true, "正在应用性能参数…");
        try
        {
            var msg = await _adb.ApplyBoostProfileAsync(_device, draft);
            ShowFeedback(InfoBarSeverity.Success, "已应用", msg);
            await RefreshBoostCoreAsync();
        }
        catch (Exception ex) { ShowAdbError("应用失败", ex); }
        finally { SetBusy(false); }
    }

    private void SaveBoostPreset_Click(object sender, RoutedEventArgs e)
    {
        var draft = BuildCurrentBoostDraft();
        _savedBoostPresets.RemoveAll(p => p.PackageName == draft.PackageName);
        _savedBoostPresets.Insert(0, draft);
        SaveBoostPresets();
        RefreshSavedBoostPresetsUi();
        ShowFeedback(InfoBarSeverity.Success, "预设已保存", $"已保存「{draft.Label}」的性能配置。");
    }

    private async void ApplySavedPreset_Click(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is BoostProfileDraft draft)
            await ApplyBoostDraftCoreAsync(draft);
    }

    private void DeleteSavedPreset_Click(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.Tag is not BoostProfileDraft draft) return;
        _savedBoostPresets.RemoveAll(p => p.PackageName == draft.PackageName);
        SaveBoostPresets();
        RefreshSavedBoostPresetsUi();
    }

    private void LoadSavedBoostPresets()
    {
        try
        {
            if (File.Exists(BoostPresetsFilePath))
                _savedBoostPresets = JsonSerializer.Deserialize<List<BoostProfileDraft>>(File.ReadAllText(BoostPresetsFilePath, Encoding.UTF8)) ?? [];
        }
        catch { _savedBoostPresets = []; }
        RefreshSavedBoostPresetsUi();
    }

    private void SaveBoostPresets()
    {
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(BoostPresetsFilePath)!);
            File.WriteAllText(BoostPresetsFilePath, JsonSerializer.Serialize(_savedBoostPresets, new JsonSerializerOptions { WriteIndented = true }), Encoding.UTF8);
        }
        catch { }
    }

    private void RefreshSavedBoostPresetsUi()
    {
        SavedBoostPresetsList.ItemsSource = null;
        SavedBoostPresetsList.ItemsSource = _savedBoostPresets;
        BoostPresetsEmptyText.Visibility = _savedBoostPresets.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
    }

    private async void ApplyPowerSettings_Click(object sender, RoutedEventArgs e)
    {
        if (_device is null || _busy) return;
        int mins = int.TryParse((BoostScreenOffMinBox.Text ?? "").Trim(), out var m) ? Math.Clamp(m, 1, 60) : 3;
        SetBusy(true, "正在更新电源设置…");
        try
        {
            var msg = await _adb.SetDisplayPowerSettingsAsync(_device, BoostStayOnCheck.IsChecked == true, mins * 60 * 1000);
            ShowFeedback(InfoBarSeverity.Success, "电源设置已更新", msg);
            await RefreshBoostCoreAsync();
        }
        catch (Exception ex) { ShowAdbError("更新失败", ex); }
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
            await RefreshBoostCoreAsync();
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
        var level = (LogcatLevelCombo.SelectedItem as ComboBoxItem)?.Tag as string ?? "I";
        var tag = (LogcatTagBox.Text ?? "").Trim();
        try
        {
            _rawLogcatText = await _adb.FetchLogcatSnapshotAsync(_device.Serial, tag, level);
            ApplyLogcatKeywordFilter();
        }
        catch (Exception ex) { ShowAdbError("读取日志失败", ex); }
    }

    private void LogcatKeywordBox_TextChanged(object sender, TextChangedEventArgs e) => ApplyLogcatKeywordFilter();

    private void ApplyLogcatKeywordFilter()
    {
        var kw = (LogcatKeywordBox.Text ?? "").Trim();
        if (string.IsNullOrEmpty(kw))
        {
            LogcatOutputBox.Text = _rawLogcatText;
            return;
        }
        LogcatOutputBox.Text = string.Join("\n",
            _rawLogcatText.Split('\n').Where(line => line.Contains(kw, StringComparison.OrdinalIgnoreCase)));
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

    private async void RecoverService_Click(object sender, RoutedEventArgs e) => await ActivateAppAsync();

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
