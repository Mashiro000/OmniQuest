using System.Runtime.InteropServices;
using System.Text;

namespace OmniQuestCompanion.Services;

/// <summary>
/// Full Win32 input & clipboard injector for OmniLink Desktop Casting.
/// Supports absolute & relative pointer events (mapped to target monitor/window bounds),
/// scroll wheels, full Windows 104-key VK codes with modifiers, and Unicode text injection.
/// </summary>
public static class WindowsInputInjector
{
    private const uint INPUT_MOUSE = 0;
    private const uint INPUT_KEYBOARD = 1;

    private const uint MOUSEEVENTF_MOVE = 0x0001;
    private const uint MOUSEEVENTF_LEFTDOWN = 0x0002;
    private const uint MOUSEEVENTF_LEFTUP = 0x0004;
    private const uint MOUSEEVENTF_RIGHTDOWN = 0x0008;
    private const uint MOUSEEVENTF_RIGHTUP = 0x0010;
    private const uint MOUSEEVENTF_MIDDLEDOWN = 0x0020;
    private const uint MOUSEEVENTF_MIDDLEUP = 0x0040;
    private const uint MOUSEEVENTF_WHEEL = 0x0800;
    private const uint MOUSEEVENTF_HWHEEL = 0x1000;
    private const uint MOUSEEVENTF_VIRTUALDESK = 0x4000;
    private const uint MOUSEEVENTF_ABSOLUTE = 0x8000;

    private const uint KEYEVENTF_EXTENDEDKEY = 0x0001;
    private const uint KEYEVENTF_KEYUP = 0x0002;
    private const uint KEYEVENTF_UNICODE = 0x0004;

    private const int SM_XVIRTUALSCREEN = 76;
    private const int SM_YVIRTUALSCREEN = 77;
    private const int SM_CXVIRTUALSCREEN = 78;
    private const int SM_CYVIRTUALSCREEN = 79;

    private const uint CF_UNICODETEXT = 13;
    private const uint GMEM_MOVEABLE = 0x0002;

    [StructLayout(LayoutKind.Sequential)]
    private struct INPUT
    {
        public uint type;
        public InputUnion u;
    }

    [StructLayout(LayoutKind.Explicit)]
    private struct InputUnion
    {
        [FieldOffset(0)] public MOUSEINPUT mi;
        [FieldOffset(0)] public KEYBDINPUT ki;
        [FieldOffset(0)] public HARDWAREINPUT hi;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct MOUSEINPUT
    {
        public int dx;
        public int dy;
        public uint mouseData;
        public uint dwFlags;
        public uint time;
        public IntPtr dwExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct KEYBDINPUT
    {
        public ushort wVk;
        public ushort wScan;
        public uint dwFlags;
        public uint time;
        public IntPtr dwExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct HARDWAREINPUT
    {
        public uint uMsg;
        public ushort wParamL;
        public ushort wParamH;
    }

    [DllImport("user32.dll", SetLastError = true)]
    private static extern uint SendInput(uint nInputs, INPUT[] pInputs, int cbSize);

    [DllImport("user32.dll")]
    private static extern int GetSystemMetrics(int nIndex);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool OpenClipboard(IntPtr hWndNewOwner);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool CloseClipboard();

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool EmptyClipboard();

    [DllImport("user32.dll", SetLastError = true)]
    private static extern IntPtr GetClipboardData(uint uFormat);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern IntPtr SetClipboardData(uint uFormat, IntPtr hMem);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern IntPtr GlobalAlloc(uint uFlags, UIntPtr dwBytes);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern IntPtr GlobalLock(IntPtr hMem);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool GlobalUnlock(IntPtr hMem);

    private static readonly int InputSize = Marshal.SizeOf<INPUT>();

    public static void InjectPointer(
        string action,
        double normX,
        double normY,
        int button,
        double dx,
        double dy,
        bool relative,
        int targetLeft,
        int targetTop,
        int targetWidth,
        int targetHeight)
    {
        var inputs = new List<INPUT>(2);

        if (action == "scroll")
        {
            if (Math.Abs(dy) > 0.01)
            {
                inputs.Add(new INPUT
                {
                    type = INPUT_MOUSE,
                    u = new InputUnion
                    {
                        mi = new MOUSEINPUT
                        {
                            dwFlags = MOUSEEVENTF_WHEEL,
                            mouseData = unchecked((uint)(int)Math.Round(dy * 2.5))
                        }
                    }
                });
            }
            if (Math.Abs(dx) > 0.01)
            {
                inputs.Add(new INPUT
                {
                    type = INPUT_MOUSE,
                    u = new InputUnion
                    {
                        mi = new MOUSEINPUT
                        {
                            dwFlags = MOUSEEVENTF_HWHEEL,
                            mouseData = unchecked((uint)(int)Math.Round(-dx * 2.5))
                        }
                    }
                });
            }
            if (inputs.Count > 0) SendInput((uint)inputs.Count, inputs.ToArray(), InputSize);
            return;
        }

        if (relative)
        {
            if (action == "move")
            {
                var rdx = (int)Math.Round(dx);
                var rdy = (int)Math.Round(dy);
                if (rdx != 0 || rdy != 0)
                {
                    inputs.Add(new INPUT
                    {
                        type = INPUT_MOUSE,
                        u = new InputUnion
                        {
                            mi = new MOUSEINPUT { dx = rdx, dy = rdy, dwFlags = MOUSEEVENTF_MOVE }
                        }
                    });
                }
            }
            else if (action == "down" || action == "up")
            {
                inputs.Add(new INPUT
                {
                    type = INPUT_MOUSE,
                    u = new InputUnion
                    {
                        mi = new MOUSEINPUT { dwFlags = ButtonFlag(button, action == "down") }
                    }
                });
            }
            if (inputs.Count > 0) SendInput((uint)inputs.Count, inputs.ToArray(), InputSize);
            return;
        }

        // Absolute coordinate mapped to virtual desktop (0..65535)
        var vx = GetSystemMetrics(SM_XVIRTUALSCREEN);
        var vy = GetSystemMetrics(SM_YVIRTUALSCREEN);
        var vw = Math.Max(1, GetSystemMetrics(SM_CXVIRTUALSCREEN));
        var vh = Math.Max(1, GetSystemMetrics(SM_CYVIRTUALSCREEN));

        var px = targetLeft + Math.Clamp(normX, 0.0, 1.0) * Math.Max(1, targetWidth);
        var py = targetTop + Math.Clamp(normY, 0.0, 1.0) * Math.Max(1, targetHeight);
        var absX = (int)Math.Clamp(Math.Round((px - vx) * 65535.0 / vw), 0, 65535);
        var absY = (int)Math.Clamp(Math.Round((py - vy) * 65535.0 / vh), 0, 65535);

        uint flags = MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE | MOUSEEVENTF_VIRTUALDESK;
        if (action == "down") flags |= ButtonFlag(button, down: true);
        else if (action == "up") flags |= ButtonFlag(button, down: false);

        inputs.Add(new INPUT
        {
            type = INPUT_MOUSE,
            u = new InputUnion
            {
                mi = new MOUSEINPUT { dx = absX, dy = absY, dwFlags = flags }
            }
        });
        SendInput(1, inputs.ToArray(), InputSize);
    }

    private static uint ButtonFlag(int button, bool down) => button switch
    {
        1 => down ? MOUSEEVENTF_RIGHTDOWN : MOUSEEVENTF_RIGHTUP,
        2 => down ? MOUSEEVENTF_MIDDLEDOWN : MOUSEEVENTF_MIDDLEUP,
        _ => down ? MOUSEEVENTF_LEFTDOWN : MOUSEEVENTF_LEFTUP
    };

    public static void InjectText(string text)
    {
        if (string.IsNullOrEmpty(text)) return;
        var inputs = new List<INPUT>(text.Length * 2);
        foreach (var ch in text)
        {
            inputs.Add(new INPUT
            {
                type = INPUT_KEYBOARD,
                u = new InputUnion
                {
                    ki = new KEYBDINPUT { wVk = 0, wScan = ch, dwFlags = KEYEVENTF_UNICODE }
                }
            });
            inputs.Add(new INPUT
            {
                type = INPUT_KEYBOARD,
                u = new InputUnion
                {
                    ki = new KEYBDINPUT { wVk = 0, wScan = ch, dwFlags = KEYEVENTF_UNICODE | KEYEVENTF_KEYUP }
                }
            });
        }
        SendInput((uint)inputs.Count, inputs.ToArray(), InputSize);
    }

    public static void InjectKeyEvent(string code, bool down, IReadOnlyList<string>? modifiers = null)
    {
        if (!TryMapKeyCode(code, out var vk, out var extended)) return;
        var inputs = new List<INPUT>();

        if (down && modifiers is { Count: > 0 })
        {
            foreach (var mod in modifiers)
            {
                if (TryMapModifier(mod, out var mvk))
                {
                    inputs.Add(MakeKeyInput(mvk, down: true, extended: false));
                }
            }
        }

        inputs.Add(MakeKeyInput(vk, down, extended));

        if (!down && modifiers is { Count: > 0 })
        {
            for (int i = modifiers.Count - 1; i >= 0; i--)
            {
                if (TryMapModifier(modifiers[i], out var mvk))
                {
                    inputs.Add(MakeKeyInput(mvk, down: false, extended: false));
                }
            }
        }

        if (inputs.Count > 0) SendInput((uint)inputs.Count, inputs.ToArray(), InputSize);
    }

    public static void InjectSpecialKey(string key)
    {
        var mapped = key.ToLowerInvariant() switch
        {
            "enter" or "return" => "Enter",
            "backspace" => "Backspace",
            "tab" => "Tab",
            "escape" or "esc" => "Escape",
            "space" => "Space",
            "delete" => "Delete",
            "up" => "ArrowUp",
            "down" => "ArrowDown",
            "left" => "ArrowLeft",
            "right" => "ArrowRight",
            "home" => "Home",
            "end" => "End",
            "pageup" => "PageUp",
            "pagedown" => "PageDown",
            _ => key
        };
        InjectKeyEvent(mapped, true);
        InjectKeyEvent(mapped, false);
    }

    private static INPUT MakeKeyInput(ushort vk, bool down, bool extended)
    {
        uint flags = 0;
        if (extended) flags |= KEYEVENTF_EXTENDEDKEY;
        if (!down) flags |= KEYEVENTF_KEYUP;
        return new INPUT
        {
            type = INPUT_KEYBOARD,
            u = new InputUnion { ki = new KEYBDINPUT { wVk = vk, dwFlags = flags } }
        };
    }

    private static bool TryMapModifier(string mod, out ushort vk)
    {
        vk = mod.ToLowerInvariant() switch
        {
            "shift" => 0x10,
            "ctrl" or "control" => 0x11,
            "alt" or "option" => 0x12,
            "win" or "meta" or "cmd" or "command" or "super" => 0x5B,
            _ => 0
        };
        return vk != 0;
    }

    private static bool TryMapKeyCode(string code, out ushort vk, out bool extended)
    {
        extended = false;
        if (string.IsNullOrWhiteSpace(code)) { vk = 0; return false; }

        if (code.Length == 1)
        {
            var c = char.ToUpperInvariant(code[0]);
            if (c is >= 'A' and <= 'Z') { vk = c; return true; }
            if (c is >= '0' and <= '9') { vk = c; return true; }
        }

        var normalized = code.Trim();
        if (normalized.StartsWith("Key", StringComparison.OrdinalIgnoreCase) && normalized.Length == 4)
        {
            var c = char.ToUpperInvariant(normalized[3]);
            if (c is >= 'A' and <= 'Z') { vk = c; return true; }
        }
        if (normalized.StartsWith("Digit", StringComparison.OrdinalIgnoreCase) && normalized.Length == 6)
        {
            var c = normalized[5];
            if (c is >= '0' and <= '9') { vk = c; return true; }
        }

        switch (normalized.ToLowerInvariant())
        {
            case "backspace": vk = 0x08; return true;
            case "tab": vk = 0x09; return true;
            case "enter": case "return": vk = 0x0D; return true;
            case "shift": case "shiftleft": vk = 0xA0; return true;
            case "shiftright": vk = 0xA1; return true;
            case "control": case "ctrl": case "controlleft": vk = 0xA2; return true;
            case "controlright": vk = 0xA3; extended = true; return true;
            case "alt": case "altleft": case "option": vk = 0xA4; return true;
            case "altright": vk = 0xA5; extended = true; return true;
            case "pause": vk = 0x13; return true;
            case "capslock": vk = 0x14; return true;
            case "escape": case "esc": vk = 0x1B; return true;
            case "space": vk = 0x20; return true;
            case "pageup": vk = 0x21; extended = true; return true;
            case "pagedown": vk = 0x22; extended = true; return true;
            case "end": vk = 0x23; extended = true; return true;
            case "home": vk = 0x24; extended = true; return true;
            case "arrowleft": case "left": vk = 0x25; extended = true; return true;
            case "arrowup": case "up": vk = 0x26; extended = true; return true;
            case "arrowright": case "right": vk = 0x27; extended = true; return true;
            case "arrowdown": case "down": vk = 0x28; extended = true; return true;
            case "printscreen": vk = 0x2C; extended = true; return true;
            case "insert": vk = 0x2D; extended = true; return true;
            case "delete": vk = 0x2E; extended = true; return true;
            case "metaleft": case "meta": case "win": case "winleft": case "cmd": case "command":
                vk = 0x5B; extended = true; return true;
            case "metaright": case "winright": vk = 0x5C; extended = true; return true;
            case "contextmenu": case "menu": vk = 0x5D; extended = true; return true;
            case "numlock": vk = 0x90; extended = true; return true;
            case "scrolllock": vk = 0x91; return true;
            case "semicolon": case ";": vk = 0xBA; return true;
            case "equal": case "=": vk = 0xBB; return true;
            case "comma": case ",": vk = 0xBC; return true;
            case "minus": case "-": vk = 0xBD; return true;
            case "period": case ".": vk = 0xBE; return true;
            case "slash": case "/": vk = 0xBF; return true;
            case "backquote": case "`": vk = 0xC0; return true;
            case "bracketleft": case "[": vk = 0xDB; return true;
            case "backslash": case "\\": vk = 0xDC; return true;
            case "bracketright": case "]": vk = 0xDD; return true;
            case "quote": case "'": vk = 0xDE; return true;
            case "numpad0": vk = 0x60; return true;
            case "numpad1": vk = 0x61; return true;
            case "numpad2": vk = 0x62; return true;
            case "numpad3": vk = 0x63; return true;
            case "numpad4": vk = 0x64; return true;
            case "numpad5": vk = 0x65; return true;
            case "numpad6": vk = 0x66; return true;
            case "numpad7": vk = 0x67; return true;
            case "numpad8": vk = 0x68; return true;
            case "numpad9": vk = 0x69; return true;
            case "numpadmultiply": vk = 0x6A; return true;
            case "numpadadd": vk = 0x6B; return true;
            case "numpadsubtract": vk = 0x6D; return true;
            case "numpaddecimal": vk = 0x6E; return true;
            case "numpaddivide": vk = 0x6F; extended = true; return true;
            case "numpadenter": vk = 0x0D; extended = true; return true;
            case "f1": vk = 0x70; return true;
            case "f2": vk = 0x71; return true;
            case "f3": vk = 0x72; return true;
            case "f4": vk = 0x73; return true;
            case "f5": vk = 0x74; return true;
            case "f6": vk = 0x75; return true;
            case "f7": vk = 0x76; return true;
            case "f8": vk = 0x77; return true;
            case "f9": vk = 0x78; return true;
            case "f10": vk = 0x79; return true;
            case "f11": vk = 0x7A; return true;
            case "f12": vk = 0x7B; return true;
            case "audiovolumemute": vk = 0xAD; return true;
            case "audiovolumedown": vk = 0xAE; return true;
            case "audiovolumeup": vk = 0xAF; return true;
            case "mediatracknext": vk = 0xB0; return true;
            case "mediatrackprevious": vk = 0xB1; return true;
            case "mediaplaypause": vk = 0xB3; return true;
            default: vk = 0; return false;
        }
    }

    public static string GetClipboardText()
    {
        if (!OpenClipboard(IntPtr.Zero)) return "";
        try
        {
            var handle = GetClipboardData(CF_UNICODETEXT);
            if (handle == IntPtr.Zero) return "";
            var ptr = GlobalLock(handle);
            if (ptr == IntPtr.Zero) return "";
            try
            {
                return Marshal.PtrToStringUni(ptr) ?? "";
            }
            finally
            {
                GlobalUnlock(handle);
            }
        }
        finally
        {
            CloseClipboard();
        }
    }

    public static bool SetClipboardText(string text)
    {
        if (!OpenClipboard(IntPtr.Zero)) return false;
        try
        {
            EmptyClipboard();
            var bytes = Encoding.Unicode.GetBytes(text + "\0");
            var hGlobal = GlobalAlloc(GMEM_MOVEABLE, (UIntPtr)bytes.Length);
            if (hGlobal == IntPtr.Zero) return false;
            var ptr = GlobalLock(hGlobal);
            if (ptr == IntPtr.Zero) return false;
            try
            {
                Marshal.Copy(bytes, 0, ptr, bytes.Length);
            }
            finally
            {
                GlobalUnlock(hGlobal);
            }
            return SetClipboardData(CF_UNICODETEXT, hGlobal) != IntPtr.Zero;
        }
        finally
        {
            CloseClipboard();
        }
    }
}
