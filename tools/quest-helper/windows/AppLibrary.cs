using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Input;
using OmniQuestCompanion.Models;
using OmniQuestCompanion.Services;
using Windows.ApplicationModel.DataTransfer;
using Windows.Storage.Pickers;
using WinRT.Interop;

namespace OmniQuestCompanion;

public sealed partial class MainWindow
{
    private CancellationTokenSource? _catalog;
    private bool _loadingCatalog, _bindingLibrary, _libraryReady, _stopBatch;
    private DateTime _lastLibraryUpdate;
    private bool _gridMode = true;
    private HashSet<string> _favorites = [];
    private static string LibraryFolder => Path.GetDirectoryName(SettingsFilePath)!;
    private static string ModeFile => Path.Combine(LibraryFolder, "library-mode.txt");
    private static string FavoritesFile(DeviceInfo device) =>
        Path.Combine(LibraryFolder, "favorites-" + device.AppScope.Key + ".txt");
    private ListViewBase CurrentView => _gridMode ? AppsGridView : AppsListView;
    private QuestAppItem[] SelectedApps => CurrentView.SelectedItems.OfType<QuestAppItem>().ToArray();

    private void InitializeLibrary()
    {
        try { _gridMode = !File.Exists(ModeFile) || File.ReadAllText(ModeFile) != "list"; }
        catch (IOException) { }
        _libraryReady = true;
        ApplyAppsFilter();
    }

    private void ClearLibrary()
    {
        _catalog?.Cancel();
        _catalog = null;
        _loadingCatalog = false;
        _apps = [];
        _favorites = [];
        ApplyAppsFilter();
    }

    private async Task LoadAppsAsync()
    {
        if (_device is not { } device || !_libraryReady) return;
        _catalog?.Cancel();
        using var request = new CancellationTokenSource();
        _catalog = request;
        _loadingCatalog = true;
        _lastLibraryUpdate = DateTime.UtcNow;
        bool includeSystem = ShowSystemAppsCheck.IsChecked == true;
        bool received = false;
        void Publish(List<QuestAppItem> apps)
        {
            if (request.IsCancellationRequested || _catalog != request) return;
            _apps = apps;
            received = true;
            foreach (var app in apps) app.SetFavorite(_favorites.Contains(app.PackageName));
            ApplyAppsFilter();
        }
        UpdateActions();
        RefreshAppsBtn.IsEnabled = false;
        try
        {
            var file = FavoritesFile(device);
            if (File.Exists(file)) _favorites = File.ReadAllLines(file).ToHashSet();
            await _adb.LoadCatalogAsync(device, includeSystem, Publish, request.Token);
        }
        catch (Exception error) when (!request.IsCancellationRequested)
        {
            if (!received)
            {
                try { Publish(await _adb.BasicAppsAsync(device, includeSystem)); }
                catch (Exception fallback) { Publish([]); if (_catalog == request) ShowAdbError("读取应用失败", fallback); return; }
            }
            if (_catalog == request) ShowFeedback(InfoBarSeverity.Warning, "应用信息不完整", "可刷新重试，未核对的项目无法卸载或导出。",
                detail: error is AdbException a ? a.Detail : error.Message);
        }
        catch (Exception) when (request.IsCancellationRequested) { }
        finally
        {
            if (_catalog == request)
            {
                _catalog = null;
                _loadingCatalog = false;
                UpdateAllUi();
            }
        }
    }

    private void ApplyAppsFilter(HashSet<string>? keep = null)
    {
        if (!_libraryReady) return;
        keep ??= SelectedApps.Select(a => a.PackageName).ToHashSet();
        var q = AppSearchBox.Text.Trim();
        var query = _apps.Where(a => (ShowSystemAppsCheck.IsChecked == true || !a.System) &&
            (a.DisplayName.Contains(q, StringComparison.CurrentCultureIgnoreCase)
                || a.PackageName.Contains(q, StringComparison.OrdinalIgnoreCase)));
        query = LibraryFilter.SelectedIndex switch
        {
            1 => query.Where(a => a.IsFavorite),
            2 => query.Where(a => a.IsVR),
            3 => query.Where(a => !a.System && !a.IsVR),
            4 => query.Where(a => a.System),
            5 => query.Where(a => a.HasBundle),
            _ => query
        };
        var sorted = AppSort.SelectedIndex switch
        {
            1 => query.OrderByDescending(a => a.Installed),
            2 => query.OrderByDescending(a => a.Updated),
            3 => query.OrderByDescending(a => a.Bytes),
            4 => query.OrderBy(a => a.PackageName, StringComparer.OrdinalIgnoreCase),
            _ => query.OrderBy(a => a.DisplayName, StringComparer.CurrentCultureIgnoreCase)
        };
        var items = sorted.ThenBy(a => a.PackageName).ToList();
        _bindingLibrary = true;
        AppsGridView.Visibility = _gridMode ? Visibility.Visible : Visibility.Collapsed;
        AppsListView.Visibility = _gridMode ? Visibility.Collapsed : Visibility.Visible;
        ViewModeSymbol.Symbol = _gridMode ? Symbol.List : Symbol.AllApps;
        var view = CurrentView;
        ( _gridMode ? (ListViewBase)AppsListView : AppsGridView ).ItemsSource = null;
        view.ItemsSource = items;
        foreach (var item in items.Where(a => keep.Contains(a.PackageName))) view.SelectedItems.Add(item);
        _bindingLibrary = false;
        AppsEmptyText.Visibility = items.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
        UpdateActions();
    }

    private void UpdateActions()
    {
        if (!_libraryReady || _bindingLibrary) return;
        var selected = SelectedApps;
        bool enabled = _device != null && !_busy && selected.Length > 0;
        bool single = enabled && selected.Length == 1;
        DetailsApp.IsEnabled = StartApp.IsEnabled = StopApp.IsEnabled = single;
        PauseApp.Visibility = single && selected[0].IsOmniQuest ? Visibility.Visible : Visibility.Collapsed;
        FavoriteApp.IsEnabled = CopyPackage.IsEnabled = enabled;
        FavoriteApp.Label = enabled && selected.All(a => a.IsFavorite) ? "取消收藏" : "收藏";
        ExportApp.IsEnabled = enabled && selected.All(a => a.Updated > 0);
        RemoveApp.IsEnabled = enabled && selected.All(a => a.CanRemove);
        CatalogProgress.Visibility = _loadingCatalog ? Visibility.Visible : Visibility.Collapsed;
        CatalogProgress.IsActive = _loadingCatalog;
        AppsEmptyText.Text = _device == null ? "连接 Meta Quest 后查看应用" : _loadingCatalog ? "正在读取应用…" :
            LibraryFilter.SelectedIndex == 1 ? "没有匹配的收藏，右键点按应用即可收藏。" : "没有匹配的应用";
        LibraryCount.Text = (selected.Length == 0 ? "" : $"已选 {selected.Length} 项 · ") + $"{CurrentView.Items.Count} 个项目";
    }

    private void LibraryOptions_Changed(object sender, SelectionChangedEventArgs args)
    {
        if (!_libraryReady) return;
        if (LibraryFilter.SelectedIndex == 4) ShowSystemAppsCheck.IsChecked = true;
        ApplyAppsFilter();
    }

    private void ViewMode_Click(object sender, RoutedEventArgs args)
    {
        var keep = SelectedApps.Select(a => a.PackageName).ToHashSet();
        _gridMode = !_gridMode;
        ApplyAppsFilter(keep);
        try
        {
            Directory.CreateDirectory(LibraryFolder);
            File.WriteAllText(ModeFile, _gridMode ? "grid" : "list");
        }
        catch (IOException) { }
    }

    private void AppSelection_Changed(object sender, SelectionChangedEventArgs e) => UpdateActions();

    private async void App_DoubleTapped(object sender, DoubleTappedRoutedEventArgs args)
    {
        if (args.OriginalSource is FrameworkElement { DataContext: QuestAppItem item })
            await PerformAsync("launch", [item]);
    }

    private void App_RightTapped(object sender, RightTappedRoutedEventArgs args)
    {
        if (_busy || args.OriginalSource is not FrameworkElement { DataContext: QuestAppItem item }) return;
        var view = CurrentView;
        if (!view.SelectedItems.Contains(item)) view.SelectedItem = item;
        var menu = new MenuFlyout();
        foreach (var button in new[] { DetailsApp, StartApp, FavoriteApp, ExportApp, StopApp, CopyPackage, PauseApp, RemoveApp })
        {
            if (!button.IsEnabled || button.Visibility == Visibility.Collapsed) continue;
            var choice = new MenuFlyoutItem { Text = button.Label, Tag = button.Tag };
            choice.Click += LibraryAction_Click;
            menu.Items.Add(choice);
        }
        menu.ShowAt(view, args.GetPosition(view));
        args.Handled = true;
    }

    private async void LibraryAction_Click(object sender, RoutedEventArgs args)
    {
        if (sender is FrameworkElement { Tag: string cmd }) await PerformAsync(cmd, SelectedApps);
    }

    private async Task ShowAppInfoAsync(QuestAppItem item)
    {
        var panel = new StackPanel { Spacing = 12 };
        if (item.Picture != null) panel.Children.Add(new Image { Width = 76, Height = 76, Source = item.Picture });
        string obb = item.ObbReadable ? $"{item.Obb.Length} 个" : "未知";
        panel.Children.Add(new TextBlock
        {
            Text = $"{item.PackageName}\n\n类别　{item.Kind}\n版本　{item.VersionText}\n首次安装　{QuestAppItem.DateText(item.Installed)}\n上次更新　{QuestAppItem.DateText(item.Updated)}\n安装包大小　{item.SizeText}\nAPK 文件　{item.Paths.Length} 个\nOBB 扩展文件　{obb}",
            TextWrapping = TextWrapping.Wrap, IsTextSelectionEnabled = true
        });
        await new ContentDialog { XamlRoot = Content.XamlRoot, Title = item.DisplayName, Content = panel, CloseButtonText = "完成" }.ShowAsync();
    }

    private async Task PerformAsync(string cmd, QuestAppItem[] apps)
    {
        if (_busy || _device is not { } device || apps.Length == 0 || !apps.All(_apps.Contains)) return;
        var item = apps[0];
        try
        {
            switch (cmd)
            {
                case "info": await ShowAppInfoAsync(item); break;
                case "launch": ShowFeedback(InfoBarSeverity.Success, "已启动", await _adb.LaunchAppAsync(device, item)); break;
                case "stop":
                    await _adb.ConfirmDeviceAsync(device);
                    ShowFeedback(InfoBarSeverity.Success, "已停止", await _adb.ForceStopAsync(device.Serial, item.PackageName)); break;
                case "pause": ShowFeedback(InfoBarSeverity.Success, "已暂停", await _adb.PauseKeyMappingsAsync(device.Serial)); break;
                case "copy":
                    var data = new DataPackage();
                    data.SetText(string.Join(Environment.NewLine, apps.Select(a => a.PackageName)));
                    Clipboard.SetContent(data);
                    break;
                case "favorite":
                    bool add = !apps.All(a => a.IsFavorite);
                    foreach (var app in apps)
                    {
                        if (add) _favorites.Add(app.PackageName); else _favorites.Remove(app.PackageName);
                        app.SetFavorite(add);
                    }
                    Directory.CreateDirectory(LibraryFolder);
                    File.WriteAllLines(FavoritesFile(device), _favorites);
                    ApplyAppsFilter();
                    break;
                case "export" when apps.All(a => a.Updated > 0):
                    var picker = new FolderPicker { CommitButtonText = "导出安装包和可读 OBB" };
                    InitializeWithWindow.Initialize(picker, WindowNative.GetWindowHandle(this));
                    picker.FileTypeFilter.Add("*");
                    var folder = await picker.PickSingleFolderAsync();
                    if (folder != null)
                        await BatchAsync(device, "导出", apps, a => a.DisplayName, a => _adb.ExportPackageAsync(device, a, folder.Path));
                    break;
                case "remove" when apps.All(a => a.CanRemove):
                    if (await ConfirmAsync(device, "卸载", "将从当前用户卸载以下应用并清除其本地应用数据，此操作无法撤销。",
                            apps.Select(a => $"{a.DisplayName} · {a.PackageName}")))
                        await BatchAsync(device, "卸载", apps, a => a.DisplayName, a => _adb.UninstallAppAsync(device, a));
                    break;
            }
        }
        catch (Exception error) { ShowAdbError("操作未完成", error); }
    }

    private async Task<bool> ConfirmAsync(DeviceInfo device, string action, string note, IEnumerable<string> names)
    {
        var items = names.ToArray();
        var panel = new StackPanel { Spacing = 12 };
        panel.Children.Add(new TextBlock { Text = note, TextWrapping = TextWrapping.Wrap });
        panel.Children.Add(new ScrollViewer { MaxHeight = 290, Content = new TextBlock
            { Text = string.Join("\n", items), TextWrapping = TextWrapping.Wrap, IsTextSelectionEnabled = true } });
        var dialog = new ContentDialog
        {
            XamlRoot = Content.XamlRoot, Title = $"{action} {items.Length} 项 · {device.FriendlyModel}",
            Content = panel, PrimaryButtonText = action, CloseButtonText = "取消", DefaultButton = ContentDialogButton.Close
        };
        return await dialog.ShowAsync() == ContentDialogResult.Primary;
    }

    private async void PickLocalApk_Click(object sender, RoutedEventArgs e)
    {
        if (_device is not { } device || _busy) return;
        try
        {
            var picker = new FileOpenPicker();
            InitializeWithWindow.Initialize(picker, WindowNative.GetWindowHandle(this));
            foreach (var ext in new[] { ".apk", ".apks", ".xapk", ".apkm" }) picker.FileTypeFilter.Add(ext);
            var files = await picker.PickMultipleFilesAsync();
            await ConfirmPackagesAsync(files.Select(f => f.Path).ToArray(), device);
        }
        catch (Exception error) { ShowAdbError("安装未完成", error); }
    }

    private async Task ConfirmPackagesAsync(IReadOnlyList<string> paths, DeviceInfo? device)
    {
        if (device == null || paths.Count == 0 || _busy) return;
        if (await ConfirmAsync(device, "安装", "请仅安装来自可信来源的文件。可能更新同包名应用，OmniQuest 会额外校验正式版签名。",
            paths.Select(p => Path.GetFileName(p))))
            await BatchAsync(device, "安装", paths, p => Path.GetFileName(p), p => _adb.InstallPackageAsync(device, p, _autoActivate));
    }

    private void StopBatch_Click(object sender, RoutedEventArgs args)
    {
        _stopBatch = true;
        StopBatchButton.Content = "完成当前项后停止";
        StopBatchButton.IsEnabled = false;
    }

    private async Task BatchAsync<T>(DeviceInfo device, string action, IReadOnlyList<T> jobs,
        Func<T, string> name, Func<T, Task<string>> perform)
    {
        if (_busy || device.Serial != _device?.Serial || device.AppScope != _device.AppScope) return;
        _stopBatch = false;
        StopBatchButton.Content = "取消剩余任务";
        StopBatchButton.IsEnabled = true;
        StopBatchButton.Visibility = Visibility.Visible;
        FeedbackInfoBar.IsOpen = false;
        int errors = 0, completed = 0;
        var details = new List<string>();
        try
        {
            foreach (var job in jobs)
            {
                if (_stopBatch) { details.Add($"未执行 · {name(job)}"); continue; }
                SetBusy(true, $"{action} {completed + 1}/{jobs.Count} · {name(job)}", completed * 100.0 / jobs.Count);
                try { details.Add($"完成 · {name(job)} · {await perform(job)}"); }
                catch (Exception ex)
                {
                    errors++;
                    details.Add($"失败 · {name(job)} · {ex.Message} {(ex as AdbException)?.Detail}");
                }
                completed++;
            }
            int skipped = jobs.Count - completed;
            ShowFeedback(errors > 0 ? InfoBarSeverity.Error : skipped > 0 ? InfoBarSeverity.Informational : InfoBarSeverity.Success,
                skipped > 0 ? "任务已停止" : action + "结束", $"成功 {completed - errors} 项，失败 {errors} 项，未执行 {skipped} 项。",
                detail: string.Join("\n", details));
        }
        finally
        {
            StopBatchButton.Visibility = Visibility.Collapsed;
            SetBusy(false);
            if (action != "导出")
            {
                await ScanDeviceAsync();
                if (_device != null) await LoadAppsAsync();
            }
        }
    }
}
