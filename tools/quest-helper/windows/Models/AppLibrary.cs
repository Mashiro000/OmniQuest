using System.ComponentModel;
using System.Security.Cryptography;
using System.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Media.Imaging;

namespace OmniQuestCompanion.Models;

public sealed record AppScope(string Hardware, int User, string Language)
{
    private static string Hash(string value) => Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(value)));
    public string Key => Hash($"{Hardware}|{User}");
    public string CacheName(QuestAppItem item) =>
        Hash($"icons-v1|{Language}|{item.PackageName}|{item.Code}|{item.Updated}|{item.Paths.FirstOrDefault()}") + ".png";
}

public sealed class QuestAppItem : INotifyPropertyChanged
{
    public string PackageName { get; init; } = "";
    public string Label { get; init; } = "";
    public string Version { get; init; } = "";
    public long Code { get; init; }
    public long Installed { get; init; }
    public long Updated { get; init; }
    public bool System { get; init; }
    public string Category { get; init; } = "";
    public string[] Paths { get; init; } = [];
    public long Bytes { get; init; } = -1;
    public string[] Obb { get; init; } = [];
    public bool ObbReadable { get; init; }

    public string DisplayName => string.IsNullOrWhiteSpace(Label) ? PackageName : Label;
    public bool IsOmniQuest => PackageName == "com.mashiro.omniquest";
    public bool IsVR => Category == "com.oculus.intent.category.VR";
    public bool HasBundle => Paths.Length > 1 || Obb.Length > 0;
    public bool CanRemove => !System && Updated > 0;
    public string ExportName => PackageName + (HasBundle ? ".apks" : ".apk");
    public string Kind => System ? "系统" : IsVR ? "VR" :
        Category == "com.omniquest.intent.category.TOOL" ? "工具" : Category.Length == 0 ? "其他" : "应用";
    public string VersionText => Version.Length > 0 ? Version : Code > 0 ? Code.ToString() : "未知";
    public string SizeText => Bytes > 0 ? ByteFormatter.Format(Bytes) : "未知";
    public string Tooltip => $"{DisplayName}\n{PackageName}\n{VersionText} · {SizeText}";
    public string IconGlyph => IsVR ? "\uECAA" : System ? "\uE713" : "\uE71D";
    public static string DateText(long value) => value is > 0 and < 253402300799999
        ? DateTimeOffset.FromUnixTimeMilliseconds(value).LocalDateTime.ToString("g") : "未知";

    public event PropertyChangedEventHandler? PropertyChanged;
    public Visibility FallbackVisibility => Picture == null ? Visibility.Visible : Visibility.Collapsed;
    public BitmapImage? Picture { get; private set; }
    public Visibility StarVisibility => IsFavorite ? Visibility.Visible : Visibility.Collapsed;
    public bool IsFavorite { get; private set; }

    public void SetFavorite(bool favorite)
    {
        IsFavorite = favorite;
        PropertyChanged?.Invoke(this, new(nameof(StarVisibility)));
    }

    public async Task SetPictureAsync(string path)
    {
        try
        {
            var image = new BitmapImage();
            using var stream = File.OpenRead(path);
            using var input = stream.AsRandomAccessStream();
            await image.SetSourceAsync(input);
            Picture = image;
            PropertyChanged?.Invoke(this, new(nameof(Picture)));
            PropertyChanged?.Invoke(this, new(nameof(FallbackVisibility)));
        }
        catch (Exception) { /* Leave the system glyph visible for a missing or damaged resource. */ }
    }
}
