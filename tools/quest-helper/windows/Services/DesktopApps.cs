using Microsoft.Win32;
using System.Diagnostics;
using System.Runtime.InteropServices;

namespace OmniQuestCompanion.Services;

internal static class DesktopApps
{
    // Only launch machine-registered applications. Never execute a path supplied by a peer.
    internal static Dictionary<string, string> Catalog()
    {
        var apps = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        using var root = Registry.LocalMachine.OpenSubKey(@"SOFTWARE\Microsoft\Windows\CurrentVersion\App Paths");
        if (root == null) return apps;
        foreach (var key in root.GetSubKeyNames())
        {
            try
            {
                using var entry = root.OpenSubKey(key);
                var path = (entry?.GetValue(null) as string)?.Trim('"');
                if (path == null || !Path.IsPathFullyQualified(path) || path.StartsWith(@"\\") ||
                    !key.EndsWith(".exe", StringComparison.OrdinalIgnoreCase) ||
                    !key.Equals(Path.GetFileName(path), StringComparison.OrdinalIgnoreCase) ||
                    !File.Exists(path)) continue;
                apps[Path.GetFileNameWithoutExtension(key).ToLowerInvariant()] = path;
            }
            catch (Exception ex) when (ex is IOException or UnauthorizedAccessException or ArgumentException) { }
        }
        return apps;
    }

    internal static async Task<int> LaunchAsync(string id, WindowsVirtualDisplayManager manager)
    {
        if (!Catalog().TryGetValue(id, out var path)) return 0;
        using var launched = Process.Start(new ProcessStartInfo(path) { UseShellExecute = false });
        for (int i = 0; i < 40; i++)
        {
            await Task.Delay(250);
            foreach (var window in manager.EnumerateWindows().Where(w => w.BundleId == id))
            {
                try
                {
                    using var proc = Process.GetProcessById(window.Pid);
                    if (path.Equals(proc.MainModule?.FileName, StringComparison.OrdinalIgnoreCase))
                        return window.WindowId;
                }
                catch (Exception ex) when (ex is ArgumentException or InvalidOperationException or System.ComponentModel.Win32Exception) { }
            }
        }
        return 0;
    }

    [DllImport("user32.dll")]
    private static extern bool SetWindowPos(IntPtr hwnd, IntPtr after, int x, int y, int width, int height, uint flags);

    internal static bool Resize(int id, int width, int height) =>
        id > 0 && width is >= 360 and <= 8192 && height is >= 260 and <= 8192 &&
        SetWindowPos(new IntPtr(id), IntPtr.Zero, 0, 0, width, height, 0x0002 | 0x0004 | 0x0010);
}
