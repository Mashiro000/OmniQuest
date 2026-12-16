using System;
using System.IO;
using System.Web.Script.Serialization;
class Smoke {
    static void Main(string[] args) {
        var release = new JavaScriptSerializer().Deserialize<Release>(File.ReadAllText(args[0]));
        Console.WriteLine(release.Apk().name);
        var bridge = new Bridge();
        var device = bridge.Detect();
        if (device.Installed) throw new Exception("Test fixture already installed");
        Console.WriteLine(device.Model);
        Console.WriteLine(bridge.Perform("install", device, Path.GetFullPath(args[1])));
        Console.WriteLine(bridge.Perform("stop", device));
        Console.WriteLine(bridge.Perform("remove", device));
    }
}
