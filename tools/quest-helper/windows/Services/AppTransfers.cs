using System.IO.Compression;
using System.Text.RegularExpressions;
using OmniQuestCompanion.Models;

namespace OmniQuestCompanion.Services;

public sealed partial class AdbService
{
    private async Task<string> PackageCommandAsync(DeviceInfo device, string marker, params string[] args)
    {
        await ConfirmDeviceAsync(device);
        return await WithHelperAsync(device.Serial, async helper =>
        {
            string command = $"{helper} QuestPackages " + string.Join(" ", args.Select(EscapeShellArg));
            var (ok, output) = await RunRawAsync(["-s", device.Serial, "shell", command], 1800);
            var error = output.Split('\n').FirstOrDefault(l => l.StartsWith("OQ_ERROR ", StringComparison.Ordinal));
            if (error != null) throw new InvalidOperationException(error[9..]);
            var result = output.Split('\n').FirstOrDefault(l => l.StartsWith(marker, StringComparison.Ordinal));
            if (!ok || result == null) throw AdbException.Translated(output);
            return result[marker.Length..].Trim();
        });
    }

    public static bool IsPackage(string path) =>
        Path.GetExtension(path).ToLowerInvariant() is ".apk" or ".apks" or ".xapk" or ".apkm";

    public async Task<string> InstallPackageAsync(DeviceInfo device, string path, bool activate)
    {
        if (!IsPackage(path) || !File.Exists(path))
            throw new InvalidOperationException("请选择 APK、APKS、XAPK 或 APKM 安装包。");
        await ConfirmDeviceAsync(device);
        string ext = Path.GetExtension(path).Equals(".apk", StringComparison.OrdinalIgnoreCase) ? ".apk" : ".zip";
        string remote = $"/data/local/tmp/oq-{Guid.NewGuid():N}{ext}";
        string result;
        try
        {
            await RunAsync(["-s", device.Serial, "push", path, remote], 1800);
            result = await PackageCommandAsync(device, "OQ_INSTALLED ", "install", device.AppScope.User.ToString(), remote);
        }
        finally
        {
            await RunRawAsync(["-s", device.Serial, "shell", $"rm -f {remote}"], 6);
        }
        string package = result.Split(' ')[0];
        if (package == OmniPackageName && activate)
        {
            try { return await ActivateAsync(device.Serial); }
            catch (Exception ex) { throw new InvalidOperationException("正式版已安装，自动激活未完成。" + ex.Message); }
        }
        return $"已安装 {package}";
    }

    public async Task<string> UninstallAppAsync(DeviceInfo device, QuestAppItem app)
    {
        if (!app.CanRemove) throw new InvalidOperationException("无法卸载系统应用或未经核对的应用。");
        var name = await PackageCommandAsync(device, "OQ_UNINSTALLED ", "uninstall",
            device.AppScope.User.ToString(), app.PackageName, app.Updated.ToString());
        if (name != app.PackageName) throw new InvalidOperationException("未收到卸载确认。");
        return "已卸载 " + name;
    }

    public async Task<string> LaunchAppAsync(DeviceInfo device, QuestAppItem app)
    {
        await ConfirmDeviceAsync(device);
        var category = string.IsNullOrEmpty(app.Category) ? "android.intent.category.LAUNCHER" : app.Category;
        string result = await ShellAsync(device.Serial, $"am start --user {device.AppScope.User} -a android.intent.action.MAIN -c {EscapeShellArg(category)} -p {EscapeShellArg(app.PackageName)}");
        if (result.Contains("Error:") || result.Contains("Exception"))
            throw new InvalidOperationException("该应用无法从启动器打开。");
        return $"已在头显中启动 {app.DisplayName}。";
    }

    public async Task<string> ExportPackageAsync(DeviceInfo device, QuestAppItem item, string directory)
    {
        await ConfirmDeviceAsync(device);
        var page = await WithHelperAsync(device.Serial, helper =>
            CatalogAsync<QuestAppItem>(device, helper, "one", item.PackageName));
        var app = page.Items.Single();
        if (app.PackageName != item.PackageName || !ValidPackage(app.PackageName) ||
            app.Updated != item.Updated || app.Paths.Length == 0)
            throw new InvalidOperationException("安装信息已变化，请重新选择。");
        string destination = Path.Combine(directory, app.ExportName);
        if (File.Exists(destination)) throw new IOException("目标已存在，未覆盖 " + app.ExportName);
        string work = Path.Combine(directory, ".oq-" + Guid.NewGuid().ToString("N"));
        string files = Path.Combine(work, "files");
        Directory.CreateDirectory(files);
        try
        {
            long received = 0;
            for (int i = 0; i < app.Paths.Length; i++)
            {
                string path = app.Paths[i];
                if (!path.StartsWith('/') || !path.EndsWith(".apk", StringComparison.OrdinalIgnoreCase) || path.Contains(".."))
                    throw new IOException("安装包路径无效。");
                string local = Path.Combine(files, i == 0 ? "base.apk" : $"split{i}.apk");
                await RunAsync(["-s", device.Serial, "pull", path, local], 1800);
                received += new FileInfo(local).Length;
            }
            if (app.Bytes >= 0 && received != app.Bytes) throw new IOException("分包字节数不符，已中止导出。");
            string relative = "Android/obb/" + app.PackageName;
            foreach (string name in app.Obb)
            {
                if (!Regex.IsMatch(name, @"^[A-Za-z0-9_.-]+\.[oO][bB][bB]$"))
                    throw new IOException("OBB 文件名不受支持。");
                string folder = Path.Combine(files, relative);
                Directory.CreateDirectory(folder);
                await RunAsync(["-s", device.Serial, "pull", $"/storage/emulated/{device.AppScope.User}/{relative}/{name}",
                    Path.Combine(folder, name)], 3600);
            }
            string payload = Path.Combine(files, "base.apk");
            if (app.HasBundle)
            {
                string archive = Path.Combine(work, "archive.zip");
                await Task.Run(() => ZipFile.CreateFromDirectory(files, archive, CompressionLevel.NoCompression, false));
                payload = archive;
            }
            File.Move(payload, destination, false);
            return app.ExportName + (app.ObbReadable ? "" : "（仅安装包，OBB 目录不可读）");
        }
        finally
        {
            Directory.Delete(work, true);
        }
    }
}
