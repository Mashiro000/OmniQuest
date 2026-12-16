import Foundation
@main struct Smoke {
    static func main() throws {
        let bridge = try Bridge()
        try bridge.prepare()
        let device = try bridge.detect()
        print(device.model, "installed:", device.installed)
        #if HELPER_TEST
        precondition(!device.installed)
        let file = URL(fileURLWithPath: CommandLine.arguments[1])
        print(try bridge.perform("install",device: device,apk: file))
        print(try bridge.perform("stop",device: device))
        print(try bridge.perform("remove",device: device))
        #else
        if CommandLine.arguments.contains("--update") {
            let file = try bridge.latest { print($0) }
            print(try bridge.perform("install",device: device,apk: file))
        }
        #endif
    }
}
