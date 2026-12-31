using System.Text;
using System.Text.Json;
using OmniQuestCompanion.Models;

namespace OmniQuestCompanion.Services;

public sealed class TransferQueueManager
{
    private readonly AdbService _adb;
    private readonly string _storePath;
    private readonly List<TransferTaskItem> _tasks = [];
    private CancellationTokenSource? _cts;
    private Guid? _activeId;

    public IReadOnlyList<TransferTaskItem> Tasks => _tasks;
    public bool IsProcessing { get; private set; }
    public bool PausedForDeviceSwitch { get; private set; }
    public event Action? QueueChanged;

    public TransferQueueManager(AdbService adb)
    {
        _adb = adb;
        var dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "OmniQuestCompanion");
        Directory.CreateDirectory(dir);
        _storePath = Path.Combine(dir, "transfer-queue.json");
        Load();
    }

    private void Load()
    {
        try
        {
            if (!File.Exists(_storePath)) return;
            var loaded = JsonSerializer.Deserialize<List<TransferTaskItem>>(File.ReadAllText(_storePath, Encoding.UTF8));
            if (loaded is null) return;
            foreach (var t in loaded)
            {
                if (t.Status == "running") { t.Status = "paused"; t.SpeedBytesPerSec = 0; }
                _tasks.Add(t);
            }
        }
        catch { }
    }

    private void Persist()
    {
        try
        {
            File.WriteAllText(_storePath, JsonSerializer.Serialize(_tasks, new JsonSerializerOptions { WriteIndented = true }), Encoding.UTF8);
        }
        catch { }
        QueueChanged?.Invoke();
    }

    public void OnDeviceSwitched(AppScope? scope)
    {
        bool changed = false;
        foreach (var t in _tasks)
        {
            if (t.Status is "running" or "queued")
            {
                if (scope is not null && t.DeviceHardware == scope.Hardware && t.DeviceUser == scope.User) continue;
                t.Status = "paused";
                t.SpeedBytesPerSec = 0;
                changed = true;
            }
        }
        if (changed)
        {
            PausedForDeviceSwitch = true;
            _cts?.Cancel();
            IsProcessing = false;
            Persist();
        }
    }

    public void EnqueueUploads(IEnumerable<string> localPaths, string remoteDir, DeviceInfo device)
    {
        var cleanDir = AdbService.NormalizeRemotePath(remoteDir);
        foreach (var local in localPaths)
        {
            bool isDir = Directory.Exists(local);
            if (!isDir && !File.Exists(local)) continue;
            long size = isDir ? DirectorySize(local) : new FileInfo(local).Length;
            _tasks.Insert(0, new TransferTaskItem
            {
                Direction = "upload",
                LocalPath = local,
                RemotePath = $"{cleanDir}/{Path.GetFileName(local)}",
                IsDirectory = isDir,
                DeviceHardware = device.AppScope.Hardware,
                DeviceUser = device.AppScope.User,
                TotalBytes = size,
                Status = "queued"
            });
        }
        Persist();
        _ = StartProcessingAsync(device);
    }

    public void EnqueueDownloads(IEnumerable<RemoteFileItem> items, string destDir, DeviceInfo device)
    {
        foreach (var item in items)
        {
            _tasks.Insert(0, new TransferTaskItem
            {
                Direction = "download",
                LocalPath = Path.Combine(destDir, item.Name),
                RemotePath = item.Path,
                IsDirectory = item.IsDirectory,
                DeviceHardware = device.AppScope.Hardware,
                DeviceUser = device.AppScope.User,
                TotalBytes = Math.Max(0, item.SizeBytes),
                Status = "queued"
            });
        }
        Persist();
        _ = StartProcessingAsync(device);
    }

    public void Retry(Guid id, DeviceInfo? device)
    {
        var t = _tasks.FirstOrDefault(x => x.Id == id);
        if (t is null) return;
        t.Status = "queued";
        t.ErrorMessage = null;
        t.TransferredBytes = 0;
        t.SpeedBytesPerSec = 0;
        t.Verified = false;
        Persist();
        if (device is not null) _ = StartProcessingAsync(device);
    }

    public void Cancel(Guid id)
    {
        var t = _tasks.FirstOrDefault(x => x.Id == id);
        if (t is null) return;
        if (_activeId == id) _cts?.Cancel();
        t.Status = "cancelled";
        t.SpeedBytesPerSec = 0;
        Persist();
    }

    public void ClearFinished()
    {
        _tasks.RemoveAll(t => t.Status is "completed" or "cancelled");
        Persist();
    }

    public void ResumeAll(DeviceInfo? device)
    {
        if (device is null) return;
        foreach (var t in _tasks)
        {
            if (t.Status == "paused" && t.DeviceHardware == device.AppScope.Hardware && t.DeviceUser == device.AppScope.User)
            {
                t.Status = "queued";
                t.ErrorMessage = null;
            }
        }
        PausedForDeviceSwitch = false;
        Persist();
        _ = StartProcessingAsync(device);
    }

    public async Task StartProcessingAsync(DeviceInfo device)
    {
        if (IsProcessing) return;
        PausedForDeviceSwitch = false;
        IsProcessing = true;
        _cts = new CancellationTokenSource();
        var token = _cts.Token;
        try
        {
            while (!token.IsCancellationRequested)
            {
                var next = _tasks.LastOrDefault(t => t.Status == "queued" && t.DeviceHardware == device.AppScope.Hardware && t.DeviceUser == device.AppScope.User);
                if (next is null) break;
                await ExecuteAsync(next, device, token);
            }
        }
        finally
        {
            IsProcessing = false;
            _activeId = null;
            Persist();
        }
    }

    private async Task ExecuteAsync(TransferTaskItem task, DeviceInfo device, CancellationToken token)
    {
        _activeId = task.Id;
        task.Status = "running";
        task.ErrorMessage = null;
        Persist();
        var start = DateTimeOffset.UtcNow;

        try
        {
            await _adb.ConfirmDeviceAsync(device);
            if (task.Direction == "upload")
            {
                if (await _adb.RemotePathExistsAsync(device.Serial, task.RemotePath))
                    throw new AdbException("目标已存在", $"头显已存在「{task.DisplayName}」，为避免覆盖已中止。", "请先重命名或移走原文件。");
                var parent = task.RemotePath[..task.RemotePath.LastIndexOf('/')];
                var staging = $"{parent}/.oq-stage-{task.Id.ToString("N")[..8]}-{task.DisplayName}";
                try
                {
                    await _adb.RunAsync(["-s", device.Serial, "push", task.LocalPath, staging], 1800);
                    token.ThrowIfCancellationRequested();
                    await _adb.RunAsync(["-s", device.Serial, "shell", $"mv -n '{staging.Replace("'", "'\"'\"'")}' '{task.RemotePath.Replace("'", "'\"'\"'")}'"], 20);
                }
                catch
                {
                    await _adb.RunRawAsync(["-s", device.Serial, "shell", $"rm -rf '{staging.Replace("'", "'\"'\"'")}'"], 10);
                    throw;
                }
                task.Verified = task.IsDirectory
                    ? await _adb.RemotePathExistsAsync(device.Serial, task.RemotePath)
                    : await _adb.RemoteFileSizeAsync(device.Serial, task.RemotePath) == task.TotalBytes;
                task.TransferredBytes = task.TotalBytes;
            }
            else
            {
                if (File.Exists(task.LocalPath) || Directory.Exists(task.LocalPath))
                    throw new AdbException("本地已存在", $"目标路径已存在「{task.DisplayName}」，未覆盖。", "请先移走本地同名文件。");
                var dir = Path.GetDirectoryName(task.LocalPath)!;
                var staging = Path.Combine(dir, $".oq-part-{task.Id.ToString("N")[..8]}-{Path.GetFileName(task.LocalPath)}");
                try
                {
                    await _adb.RunAsync(["-s", device.Serial, "pull", task.RemotePath, staging], 1800);
                    token.ThrowIfCancellationRequested();
                    if (Directory.Exists(staging)) Directory.Move(staging, task.LocalPath);
                    else File.Move(staging, task.LocalPath);
                }
                catch
                {
                    try { if (Directory.Exists(staging)) Directory.Delete(staging, true); else if (File.Exists(staging)) File.Delete(staging); } catch { }
                    throw;
                }
                long actual = task.IsDirectory ? DirectorySize(task.LocalPath) : new FileInfo(task.LocalPath).Length;
                task.TotalBytes = Math.Max(task.TotalBytes, actual);
                task.TransferredBytes = actual;
                task.Verified = task.IsDirectory ? Directory.Exists(task.LocalPath) : (task.TotalBytes <= 0 || actual == task.TotalBytes);
            }
            var elapsed = Math.Max(0.05, (DateTimeOffset.UtcNow - start).TotalSeconds);
            task.SpeedBytesPerSec = task.TransferredBytes / elapsed;
            task.Status = "completed";
        }
        catch (OperationCanceledException)
        {
            task.Status = "cancelled";
        }
        catch (Exception ex)
        {
            task.Status = "failed";
            task.ErrorMessage = ex.Message;
        }
        Persist();
    }

    private static long DirectorySize(string path)
    {
        try { return Directory.EnumerateFiles(path, "*", SearchOption.AllDirectories).Sum(f => new FileInfo(f).Length); }
        catch { return 0; }
    }
}
