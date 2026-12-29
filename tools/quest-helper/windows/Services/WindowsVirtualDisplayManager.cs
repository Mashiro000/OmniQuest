using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text;

namespace OmniQuestCompanion.Services;

public sealed record WindowsDisplayInfo(
    int Id,
    int Index,
    string DeviceName,
    string Name,
    int Left,
    int Top,
    int Width,
    int Height,
    int RefreshRate,
    bool IsMain,
    bool IsVirtual);

public sealed record WindowsWindowInfo(
    int WindowId,
    int Pid,
    string BundleId,
    string AppName,
    string Title,
    int Left,
    int Top,
    int Width,
    int Height);

/// <summary>
/// Enumerates Windows monitors & capturable windows via Win32, and manages up to 2 virtual
/// extended display slots (integrating with Virtual Display Driver / IddSampleDriver when installed).
/// </summary>
public sealed class WindowsVirtualDisplayManager
{
    private const int MONITORINFOF_PRIMARY = 0x00000001;
    private const int ENUM_CURRENT_SETTINGS = -1;
    private const int DWMWA_CLOAKED = 14;

    [StructLayout(LayoutKind.Sequential)]
    private struct RECT
    {
        public int Left, Top, Right, Bottom;
    }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct MONITORINFOEX
    {
        public int cbSize;
        public RECT rcMonitor;
        public RECT rcWork;
        public int dwFlags;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 32)]
        public string szDevice;
    }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct DEVMODE
    {
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 32)]
        public string dmDeviceName;
        public short dmSpecVersion;
        public short dmDriverVersion;
        public short dmSize;
        public short dmDriverExtra;
        public int dmFields;
        public int dmPositionX;
        public int dmPositionY;
        public int dmDisplayOrientation;
        public int dmDisplayFixedOutput;
        public short dmColor;
        public short dmDuplex;
        public short dmYResolution;
        public short dmTTOption;
        public short dmCollate;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 32)]
        public string dmFormName;
        public short dmLogPixels;
        public int dmBitsPerPel;
        public int dmPelsWidth;
        public int dmPelsHeight;
        public int dmDisplayFlags;
        public int dmDisplayFrequency;
    }

    private delegate bool MonitorEnumProc(IntPtr hMonitor, IntPtr hdcMonitor, ref RECT lprcMonitor, IntPtr dwData);
    private delegate bool EnumWindowsProc(IntPtr hWnd, IntPtr lParam);

    [DllImport("user32.dll")]
    private static extern bool EnumDisplayMonitors(IntPtr hdc, IntPtr lprcClip, MonitorEnumProc lpfnEnum, IntPtr dwData);

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    private static extern bool GetMonitorInfoW(IntPtr hMonitor, ref MONITORINFOEX lpmi);

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    private static extern bool EnumDisplaySettingsExW(string lpszDeviceName, int iModeNum, ref DEVMODE lpDevMode, int dwFlags);

    [DllImport("user32.dll")]
    private static extern bool EnumWindows(EnumWindowsProc lpEnumFunc, IntPtr lParam);

    [DllImport("user32.dll")]
    private static extern bool IsWindowVisible(IntPtr hWnd);

    [DllImport("user32.dll")]
    private static extern bool IsIconic(IntPtr hWnd);

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    private static extern int GetWindowTextW(IntPtr hWnd, StringBuilder lpString, int nMaxCount);

    [DllImport("user32.dll")]
    private static extern int GetWindowTextLengthW(IntPtr hWnd);

    [DllImport("user32.dll")]
    private static extern bool GetWindowRect(IntPtr hWnd, out RECT lpRect);

    [DllImport("user32.dll")]
    private static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint lpdwProcessId);

    [DllImport("dwmapi.dll")]
    private static extern int DwmGetWindowAttribute(IntPtr hwnd, int dwAttribute, out int pvAttribute, int cbAttribute);

    private readonly object _lock = new();
    private readonly Dictionary<int, int> _virtualSlots = new(); // slot (1|2) -> displayId

    public bool IsActive
    {
        get { lock (_lock) return _virtualSlots.Count > 0; }
    }

    public Dictionary<int, int> SlotDisplayMap()
    {
        lock (_lock) return new Dictionary<int, int>(_virtualSlots);
    }

    public List<WindowsDisplayInfo> EnumerateDisplays()
    {
        var list = new List<WindowsDisplayInfo>();
        var slotMap = SlotDisplayMap();
        var virtualIds = slotMap.Values.ToHashSet();
        int idx = 0;

        EnumDisplayMonitors(IntPtr.Zero, IntPtr.Zero, (IntPtr hMon, IntPtr _, ref RECT _, IntPtr _) =>
        {
            var mi = new MONITORINFOEX { cbSize = Marshal.SizeOf<MONITORINFOEX>() };
            if (!GetMonitorInfoW(hMon, ref mi)) return true;

            var dm = new DEVMODE { dmSize = (short)Marshal.SizeOf<DEVMODE>() };
            int w = mi.rcMonitor.Right - mi.rcMonitor.Left;
            int h = mi.rcMonitor.Bottom - mi.rcMonitor.Top;
            int hz = 60;
            if (EnumDisplaySettingsExW(mi.szDevice, ENUM_CURRENT_SETTINGS, ref dm, 0))
            {
                if (dm.dmPelsWidth > 0) w = dm.dmPelsWidth;
                if (dm.dmPelsHeight > 0) h = dm.dmPelsHeight;
                if (dm.dmDisplayFrequency > 0) hz = dm.dmDisplayFrequency;
            }

            int id = unchecked((int)(hMon.ToInt64() & 0x7FFFFFFF));
            if (id <= 0) id = idx + 1;
            bool isMain = (mi.dwFlags & MONITORINFOF_PRIMARY) != 0;
            bool isVirt = virtualIds.Contains(id);
            string label = isVirt
                ? $"OmniQuest 虚拟屏 {slotMap.FirstOrDefault(kv => kv.Value == id).Key}"
                : isMain ? $"主显示器 {idx + 1}" : $"扩展显示器 {idx + 1}";

            list.Add(new WindowsDisplayInfo(
                Id: id,
                Index: idx,
                DeviceName: mi.szDevice,
                Name: label,
                Left: mi.rcMonitor.Left,
                Top: mi.rcMonitor.Top,
                Width: Math.Max(320, w),
                Height: Math.Max(240, h),
                RefreshRate: Math.Clamp(hz, 30, 240),
                IsMain: isMain,
                IsVirtual: isVirt));
            idx++;
            return true;
        }, IntPtr.Zero);

        return list;
    }

    public List<WindowsWindowInfo> EnumerateWindows()
    {
        var results = new List<WindowsWindowInfo>();
        int myPid = Environment.ProcessId;

        EnumWindows((hWnd, _) =>
        {
            if (!IsWindowVisible(hWnd) || IsIconic(hWnd)) return true;
            if (DwmGetWindowAttribute(hWnd, DWMWA_CLOAKED, out int cloaked, sizeof(int)) == 0 && cloaked != 0)
                return true;

            int len = GetWindowTextLengthW(hWnd);
            if (len <= 0) return true;
            var sb = new StringBuilder(len + 1);
            GetWindowTextW(hWnd, sb, sb.Capacity);
            var title = sb.ToString().Trim();
            if (string.IsNullOrEmpty(title)) return true;

            if (!GetWindowRect(hWnd, out var rect)) return true;
            int w = rect.Right - rect.Left;
            int h = rect.Bottom - rect.Top;
            if (w < 160 || h < 120) return true;

            GetWindowThreadProcessId(hWnd, out uint pid);
            if ((int)pid == myPid || pid == 0) return true;

            string appName = "Windows 应用";
            string bundleId = $"pid:{pid}";
            try
            {
                using var proc = Process.GetProcessById((int)pid);
                if (!string.IsNullOrWhiteSpace(proc.ProcessName))
                {
                    appName = proc.ProcessName;
                    bundleId = proc.ProcessName.ToLowerInvariant();
                }
            }
            catch { }

            int wid = unchecked((int)(hWnd.ToInt64() & 0x7FFFFFFF));
            if (wid <= 0) return true;

            results.Add(new WindowsWindowInfo(
                WindowId: wid,
                Pid: (int)pid,
                BundleId: bundleId,
                AppName: appName,
                Title: title,
                Left: rect.Left,
                Top: rect.Top,
                Width: w,
                Height: h));
            return true;
        }, IntPtr.Zero);

        return results.Take(40).ToList();
    }

    /// <summary>
    /// Creates or binds a virtual extended display for slot 1 or 2.
    /// Supports Virtual Display Driver (IddSampleDriver) if installed, or binds an unassigned secondary display.
    /// </summary>
    public (bool ok, int displayId, string message) CreateVirtualSlot(int slot, int width, int height, int fps)
    {
        if (slot != 1 && slot != 2)
            return (false, 0, "最多只能添加 2 个虚拟扩展屏");

        var displays = EnumerateDisplays();
        var usedIds = SlotDisplayMap().Values.ToHashSet();

        // 1. If a non-primary display is already available and unassigned, bind it immediately
        var candidate = displays.FirstOrDefault(d => !d.IsMain && !usedIds.Contains(d.Id));
        if (candidate is not null)
        {
            lock (_lock) _virtualSlots[slot] = candidate.Id;
            return (true, candidate.Id, $"扩展屏 {slot} 已就绪（{candidate.Width}×{candidate.Height}）");
        }

        // 2. Check if IddSampleDriver / Virtual Display Driver is installed and try activating a virtual monitor
        var iddOptionPath = Path.Combine(
            Path.GetPathRoot(Environment.SystemDirectory) ?? "C:\\",
            "IddSampleDriver",
            "option.txt");
        if (File.Exists(iddOptionPath))
        {
            try
            {
                int desiredCount = Math.Max(slot, SlotDisplayMap().Count + 1);
                var lines = new List<string>
                {
                    desiredCount.ToString(),
                    $"{width}, {height}, {Math.Clamp(fps, 30, 120)}"
                };
                File.WriteAllLines(iddOptionPath, lines);
                RestartVirtualDisplayDriver();
                Thread.Sleep(700);
                var updated = EnumerateDisplays();
                var fresh = updated.FirstOrDefault(d => !d.IsMain && !usedIds.Contains(d.Id));
                if (fresh is not null)
                {
                    lock (_lock) _virtualSlots[slot] = fresh.Id;
                    return (true, fresh.Id, $"虚拟扩展屏 {slot} 已创建（{width}×{height}）");
                }
            }
            catch { }
        }

        return (false, 0, "Windows 新建纯软件虚拟屏需安装开源 Virtual Display Driver（IddSampleDriver）并连接副屏或以管理员运行小帮手");
    }

    public void DestroySlot(int slot)
    {
        lock (_lock) _virtualSlots.Remove(slot);
    }

    public void DestroyAll()
    {
        lock (_lock) _virtualSlots.Clear();
    }

    private static void RestartVirtualDisplayDriver()
    {
        try
        {
            using var p = Process.Start(new ProcessStartInfo
            {
                FileName = "pnputil",
                Arguments = "/restart-device /class Display",
                CreateNoWindow = true,
                UseShellExecute = false
            });
            p?.WaitForExit(3000);
        }
        catch { }
    }
}
