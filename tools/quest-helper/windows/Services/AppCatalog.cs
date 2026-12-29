using System.Text.Json;
using System.Text.RegularExpressions;
using OmniQuestCompanion.Models;

namespace OmniQuestCompanion.Services;

public sealed partial class AdbService
{
    private sealed record CatalogPage<T>(int User, string Language, List<T> Items);
    private sealed record IconRecord(string PackageName, long Updated, string Png);
    private static readonly JsonSerializerOptions CatalogJson = new(JsonSerializerDefaults.Web);
    private static bool ValidPackage(string name) => Regex.IsMatch(name, @"^[a-zA-Z0-9_]+(\.[a-zA-Z0-9_]+)*$");

    private async Task<AppScope> ScopeAsync(string serial)
    {
        string raw = await ShellAsync(serial, "getprop ro.serialno; am get-current-user; settings get system system_locales");
        var lines = raw.Replace("\r", "").Split('\n');
        if (lines.Length < 2 || !int.TryParse(lines[1], out var user) || user < 0)
            throw new InvalidOperationException("无法确认当前头显用户。");
        return new(lines[0].Length > 0 ? lines[0] : serial, user, lines[^1]);
    }

    public async Task ConfirmDeviceAsync(DeviceInfo device)
    {
        if (device.AppScope != await ScopeAsync(device.Serial))
            throw new InvalidOperationException("头显或用户已更改，已停止操作。");
    }

    private async Task<T> WithHelperAsync<T>(string serial, Func<string, Task<T>> block)
    {
        string name = $"oq-{Guid.NewGuid():N}.dex";
        string local = Path.Combine(Path.GetTempPath(), name);
        string remote = "/data/local/tmp/" + name;
        try
        {
            await File.WriteAllBytesAsync(local, ResolveVerifierBytes());
            await RunAsync(["-s", serial, "push", local, remote], 20);
            return await block($"chmod 444 {remote} && CLASSPATH={remote} app_process /system/bin");
        }
        finally
        {
            await RunRawAsync(["-s", serial, "shell", $"rm -f {remote}"], 6);
            File.Delete(local);
        }
    }

    private async Task<CatalogPage<T>> CatalogAsync<T>(DeviceInfo device, string helper, params string[] args)
    {
        var command = $"{helper} QuestCatalog " + string.Join(" ", args.Select(EscapeShellArg));
        string output = await ShellAsync(device.Serial, command, 45);
        var line = output.Split('\n').LastOrDefault(l => l.StartsWith("OQ_JSON ", StringComparison.Ordinal));
        var page = line == null ? null : JsonSerializer.Deserialize<CatalogPage<T>>(line[8..], CatalogJson);
        if (page == null || page.User != device.AppScope.User)
            throw new InvalidOperationException("应用信息不可用或头显用户已切换。");
        return page;
    }

    public async Task<List<QuestAppItem>> BasicAppsAsync(DeviceInfo device, bool system)
    {
        await ConfirmDeviceAsync(device);
        var items = new List<QuestAppItem>();
        foreach (bool isSystem in system ? new[] { false, true } : new[] { false })
        {
            var flag = isSystem ? "-s" : "-3";
            var raw = await ShellAsync(device.Serial, $"pm list packages {flag} -f --user {device.AppScope.User}");
            foreach (var line in raw.Split('\n', StringSplitOptions.TrimEntries))
            {
                int eq = line.LastIndexOf('=');
                if (eq < 9 || !line.StartsWith("package:") || !ValidPackage(line[(eq + 1)..])) continue;
                items.Add(new() { PackageName = line[(eq + 1)..], Paths = [line[8..eq]], System = isSystem });
            }
        }
        return items;
    }

    public Task LoadCatalogAsync(DeviceInfo device, bool includeSystem,
        Action<List<QuestAppItem>> publish, CancellationToken token) =>
        WithHelperAsync(device.Serial, async helper =>
        {
            var page = await CatalogAsync<QuestAppItem>(device, helper, "list", includeSystem ? "all" : "user");
            token.ThrowIfCancellationRequested();
            var items = page.Items.Where(i => ValidPackage(i.PackageName)).ToList();
            publish(items);

            var scope = device.AppScope with { Language = page.Language };
            string cache = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "OmniQuestCompanion", "icons", scope.Key);
            Directory.CreateDirectory(cache);
            if (includeSystem)
            {
                var keep = items.Select(scope.CacheName).ToHashSet();
                foreach (string path in Directory.EnumerateFiles(cache, "*.png"))
                    if (!keep.Contains(Path.GetFileName(path))) try { File.Delete(path); } catch (IOException) {}
            }
            var missing = new List<QuestAppItem>();
            foreach (var app in items)
            {
                token.ThrowIfCancellationRequested();
                string image = Path.Combine(cache, scope.CacheName(app));
                string cover = Path.Combine(AppContext.BaseDirectory, "resources", "artwork", app.PackageName + ".png");
                if (app.IsVR && File.Exists(cover))
                    await app.SetPictureAsync(cover);
                if (app.Picture == null && File.Exists(image))
                    await app.SetPictureAsync(image);
                if (app.Picture == null)
                {
                    if (File.Exists(cover)) await app.SetPictureAsync(cover);
                    missing.Add(app);
                }
            }
            foreach (var group in missing.Chunk(24))
            {
                token.ThrowIfCancellationRequested();
                var response = await CatalogAsync<IconRecord>(device, helper, ["icons", .. group.Select(i => i.PackageName)]);
                token.ThrowIfCancellationRequested();
                if (response.Language != page.Language) throw new InvalidOperationException("头显语言已变更，请刷新。");
                foreach (var item in group)
                {
                    var result = response.Items.FirstOrDefault(i => i.PackageName == item.PackageName && i.Updated == item.Updated);
                    if (string.IsNullOrEmpty(result?.Png)) continue;
                    string path = Path.Combine(cache, scope.CacheName(item));
                    try
                    {
                        byte[] bytes = Convert.FromBase64String(result.Png);
                        if (!bytes.AsSpan().StartsWith(new byte[]{137,80,78,71,13,10,26,10})) continue;
                        await File.WriteAllBytesAsync(path, bytes, token);
                        await item.SetPictureAsync(path);
                    }
                    catch (FormatException) { }
                    catch (IOException) { }
                }
            }
            return true;
        });
}
