using System;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Net;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using System.Web.Script.Serialization;

internal class Device {
    public string Id, Model;
    public bool Installed;
}

internal class Release {
    public string tag_name { get; set; }
    public Asset[] assets { get; set; }
    public class Asset {
        public string name { get; set; }
        public string browser_download_url { get; set; }
        public string digest { get; set; }
        public long size { get; set; }
    }
    public Asset Apk() {
        var matches = assets.Where(a => {
            string name = a.name.ToLowerInvariant();
            return name.StartsWith("omniquest") && name.EndsWith(".apk") &&
                !name.Contains("debug") && !name.Contains("omnispace") && !name.Contains("test") &&
                a.browser_download_url.StartsWith("https://github.com/Mashiro000/OmniQuest/releases/download/", StringComparison.Ordinal);
        }).ToList();
        if (matches.Count != 1 || !Regex.IsMatch(matches[0].digest ?? "", "^sha256:[0-9a-f]{64}$"))
            throw new Exception("发布页没有唯一且可校验的正式版 APK。");
        return matches[0];
    }
}

internal class Bridge {
#if HELPER_TEST
    const string Package = "com.mashiro.omniquest.helpertest";
    readonly string adb = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "adb");
#else
    const string Package = "com.mashiro.omniquest";
    readonly string adb;
    public Bridge() {
        var dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                               "OmniQuestHelper", "37.0.3");
        Directory.CreateDirectory(dir);
        foreach (string file in new[] { "AdbWinApi.dll", "AdbWinUsbApi.dll", "adb.exe" }) {
            string path = Path.Combine(dir, file);
            using (var source = Assembly.GetExecutingAssembly().GetManifestResourceStream(file)) {
                if (File.Exists(path) && HashFile(path) == Hash(source)) continue;
                source.Position = 0;
                using (var dest = File.Create(path)) source.CopyTo(dest);
            }
        }
        adb = Path.Combine(dir, "adb.exe");
    }
#endif
    static string Hash(Stream data) {
        using (var sha = SHA256.Create())
            return BitConverter.ToString(sha.ComputeHash(data)).Replace("-", "").ToLowerInvariant();
    }
    static string HashFile(string path) {
        using (var file = File.OpenRead(path)) return Hash(file);
    }
    string Run(string args, int seconds = 12) {
        var start = new ProcessStartInfo(adb, args) {
            UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true,
            RedirectStandardError = true, WorkingDirectory = Path.GetDirectoryName(adb),
            StandardOutputEncoding = Encoding.UTF8, StandardErrorEncoding = Encoding.UTF8
        };
        using (var proc = Process.Start(start)) {
            var stdout = proc.StandardOutput.ReadToEndAsync();
            var stderr = proc.StandardError.ReadToEndAsync();
            if (!proc.WaitForExit(seconds * 1000)) {
                proc.Kill();
                throw new Exception("操作超时，请检查 USB 连接。");
            }
            if (proc.ExitCode == 0) return stdout.Result.Trim();
            string text = (stderr.Result + " " + stdout.Result).Trim();
            if (text.Contains("unauthorized")) throw new Exception("请戴上头显，允许这台电脑进行 USB 调试。");
            if (text.Contains("more than one")) throw new Exception("检测到多台 USB 设备，请只连接一台 Quest。");
            if (text.Contains("offline")) throw new Exception("设备离线，请解锁头显并重新插拔数据线。");
            if (text.Contains("no device") || text.Contains("not found"))
                throw new Exception("请用 USB 数据线连接 Quest，开启开发者模式并检查 ADB 驱动。");
            if (text.Contains("UPDATE_INCOMPATIBLE")) throw new Exception("安装签名不一致，已保留原应用和数据。");
            throw new Exception(text.Substring(Math.Max(0, text.Length - 220)));
        }
    }
    public Device Detect() {
        string id = Run("-d get-serialno");
        if (!Regex.IsMatch(id, "^[A-Za-z0-9._-]+$") || id == "unknown")
            throw new Exception("未检测到已授权的 Quest，请检查 USB 调试授权。");
        string prefix = "-s " + id + " shell ";
        string model = Run(prefix + "getprop ro.product.model");
        string maker = Run(prefix + "getprop ro.product.manufacturer").ToLowerInvariant();
        if ((maker != "oculus" && maker != "meta") || !model.ToLowerInvariant().Contains("quest"))
            throw new Exception("当前 USB 设备不是 Meta Quest，未执行操作。");
        var packages = Run(prefix + "pm list packages " + Package).Split('\r', '\n');
        return new Device { Id = id, Model = model, Installed = packages.Contains("package:" + Package) };
    }
    public string Latest(Device target, Action<string> status) {
        string file = Path.Combine(Path.GetTempPath(), Guid.NewGuid() + ".apk");
        try {
            ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12;
            using (var web = new WebClient()) {
                web.Headers[HttpRequestHeader.UserAgent] = "OmniQuest-Helper/1.0";
                web.Encoding = Encoding.UTF8;
                var json = web.DownloadString("https://api.github.com/repos/Mashiro000/OmniQuest/releases/latest");
                var release = new JavaScriptSerializer().Deserialize<Release>(json);
                var asset = release.Apk();
                int progress = -1;
                web.DownloadProgressChanged += (sender, e) => {
                    int percent = (int)(e.BytesReceived * 100 / Math.Max(1, asset.size));
                    if (percent != progress) status("正在下载 " + release.tag_name + "   " + percent + "%");
                    progress = percent;
                };
                web.DownloadFileTaskAsync(new Uri(asset.browser_download_url), file).GetAwaiter().GetResult();
                status("正在核对 SHA-256…");
                if (new FileInfo(file).Length != asset.size || "sha256:" + HashFile(file) != asset.digest)
                    throw new Exception("文件校验失败，已中止安装。");
                status("正在安装，请保持连接…");
                return Perform("install", target, file);
            }
        } finally { if (File.Exists(file)) File.Delete(file); }
    }
    public string Perform(string action, Device target, string file = null) {
        var current = Detect();
        if (current.Id != target.Id) throw new Exception("设备已切换，操作已取消。");
        string prefix = "-s " + target.Id + " ";
        if (action == "install" && file != null) {
            var result = Run(prefix + "install -r \"" + file + "\"", 180);
            var after = Detect();
            if (!result.Contains("Success") || after.Id != target.Id || !after.Installed)
                throw new Exception("无法确认安装结果，请检查连接。");
            return "已安装最新版 OmniQuest。";
        }
        if (!current.Installed) throw new Exception("未安装 OmniQuest 正式版。");
        Run(prefix + "shell am force-stop " + Package);
        if (action == "stop") return "已停止 OmniQuest，应用数据已保留。";
        if (action != "remove") throw new Exception("未知操作");
        string output = Run(prefix + "uninstall " + Package, 60);
        var removed = Detect();
        if (!output.Contains("Success") || removed.Id != target.Id || removed.Installed)
            throw new Exception("无法确认卸载结果，请检查连接。");
        return "已卸载 OmniQuest 正式版。";
    }
}
