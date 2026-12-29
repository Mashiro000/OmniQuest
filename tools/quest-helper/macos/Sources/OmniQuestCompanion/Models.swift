import SwiftUI

enum CompanionTab: String, CaseIterable, Identifiable, Hashable {
    case overview
    case apps
    case files
    case storage
    case remote
    case backup
    case boost
    case diagnostics

    var id: String { rawValue }

    var title: String {
        switch self {
        case .overview: return "设备概览"
        case .apps: return "应用与游戏"
        case .files: return "文件与媒体"
        case .storage: return "存储分析"
        case .remote: return "投屏与互联"
        case .backup: return "备份与迁移"
        case .boost: return "性能调节"
        case .diagnostics: return "工具与诊断"
        }
    }

    var systemImage: String {
        switch self {
        case .overview: return "visionpro"
        case .apps: return "square.stack.3d.up.fill"
        case .files: return "folder.fill"
        case .storage: return "internaldrive.fill"
        case .remote: return "display.and.arrow.down"
        case .backup: return "archivebox.fill"
        case .boost: return "gauge.with.dots.needle.67percent"
        case .diagnostics: return "wrench.and.screwdriver.fill"
        }
    }
}

struct AppFeedback: Identifiable, Equatable {
    enum Kind: Equatable {
        case info
        case success
        case error
    }

    let id = UUID()
    let kind: Kind
    let title: String
    let message: String
    var suggestion: String? = nil
    var detail: String? = nil
}

struct DeviceTransport: Identifiable, Equatable, Hashable {
    let serial: String
    let isWireless: Bool
    var id: String { serial }
    var label: String { isWireless ? "无线 ADB (\(serial))" : "USB (\(serial))" }
}

struct DeviceInfo: Identifiable, Equatable {
    let serial: String
    let appScope: AppScope
    let model: String
    let friendlyModel: String
    let manufacturer: String
    let androidVersion: String
    let sdkInt: Int?
    let batteryLevel: Int?
    let batteryCharging: Bool
    let batteryTempC: Double?
    let uptimeText: String?
    let cpuAbi: String?
    let totalRamBytes: Int64?
    let availRamBytes: Int64?
    let refreshRateHz: Double?
    let storageTotalBytes: Int64?
    let storageUsedBytes: Int64?
    let wifiIp: String?
    let wifiSsid: String?
    let isWireless: Bool
    let installed: Bool
    let installedVersion: String?
    let installedVersionCode: Int?
    let serviceActive: Bool?
    let installedAppCount: Int?
    var transports: [DeviceTransport] = []

    var id: String { appScope.hardware }

    var storageFreeBytes: Int64? {
        guard let total = storageTotalBytes, let used = storageUsedBytes else { return nil }
        return max(0, total - used)
    }

    var storageFraction: Double {
        guard let total = storageTotalBytes, total > 0, let used = storageUsedBytes else { return 0 }
        return min(1.0, max(0.0, Double(used) / Double(total)))
    }
}

struct ReleaseInfo: Identifiable, Equatable {
    let tagName: String
    let releaseName: String
    let assetName: String
    let downloadURL: URL?
    let sha256: String
    let sizeBytes: Int64
    let blockedReason: String?

    var id: String { tagName }
    var isInstallable: Bool { blockedReason == nil && downloadURL != nil && sha256.count == 64 }
}

struct RemoteFileItem: Identifiable, Equatable, Hashable {
    let name: String
    let path: String
    let isDirectory: Bool
    let sizeBytes: Int64
    let modifiedText: String
    let isHidden: Bool

    init(name: String, path: String, isDirectory: Bool, sizeBytes: Int64, modifiedText: String) {
        self.name = name
        self.path = path
        self.isDirectory = isDirectory
        self.sizeBytes = sizeBytes
        self.modifiedText = modifiedText
        self.isHidden = name.hasPrefix(".")
    }

    var id: String { path }

    var isAPK: Bool {
        let lower = name.lowercased()
        return !isDirectory && (lower.hasSuffix(".apk") || lower.hasSuffix(".apks") || lower.hasSuffix(".xapk") || lower.hasSuffix(".apkm"))
    }

    var isImage: Bool {
        let lower = name.lowercased()
        return !isDirectory && (lower.hasSuffix(".png") || lower.hasSuffix(".jpg") || lower.hasSuffix(".jpeg") || lower.hasSuffix(".webp") || lower.hasSuffix(".heic"))
    }

    var isVideo: Bool {
        let lower = name.lowercased()
        return !isDirectory && (lower.hasSuffix(".mp4") || lower.hasSuffix(".mkv") || lower.hasSuffix(".mov") || lower.hasSuffix(".webm"))
    }

    var isMedia: Bool { isImage || isVideo }
}

struct MediaLibraryItem: Identifiable, Equatable, Hashable {
    let id: String
    let name: String
    let remotePath: String
    let folderName: String
    let sizeBytes: Int64
    let modifiedEpoch: TimeInterval
    let modifiedText: String
    let isVideo: Bool
    let is360Likely: Bool
    let isStereoLikely: Bool
    var localPreviewURL: URL?

    var dateGroupTitle: String {
        guard modifiedEpoch > 0 else { return "未知日期" }
        let date = Date(timeIntervalSince1970: modifiedEpoch)
        let cal = Calendar.current
        if cal.isDateInToday(date) { return "今天" }
        if cal.isDateInYesterday(date) { return "昨天" }
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "zh_CN")
        formatter.dateFormat = "yyyy 年 M 月"
        return formatter.string(from: date)
    }
}

enum TransferDirection: String, Codable, Equatable {
    case upload = "上传"
    case download = "导出"
}

enum TransferTaskStatus: String, Codable, Equatable {
    case queued = "排队中"
    case running = "传输中"
    case paused = "已暂停"
    case completed = "已完成"
    case failed = "失败"
    case cancelled = "已取消"
}

struct TransferTaskItem: Identifiable, Codable, Equatable {
    let id: UUID
    let direction: TransferDirection
    let localPath: String
    let remotePath: String
    let isDirectory: Bool
    let deviceHardware: String
    let deviceUser: Int
    var totalBytes: Int64
    var transferredBytes: Int64
    var speedBytesPerSec: Double
    var status: TransferTaskStatus
    var errorMessage: String?
    var verified: Bool
    var createdAt: Date

    var displayName: String {
        direction == .upload
            ? URL(fileURLWithPath: localPath).lastPathComponent
            : (remotePath as NSString).lastPathComponent
    }

    var progressFraction: Double {
        if status == .completed { return 1.0 }
        guard totalBytes > 0 else { return 0 }
        return min(1.0, max(0.0, Double(transferredBytes) / Double(totalBytes)))
    }

    var etaText: String {
        guard status == .running, speedBytesPerSec > 1, totalBytes > transferredBytes else { return "—" }
        let remaining = Double(totalBytes - transferredBytes) / speedBytesPerSec
        if remaining < 60 { return "\(Int(remaining)) 秒" }
        return "\(Int(remaining / 60)) 分 \(Int(remaining) % 60) 秒"
    }
}

struct StorageCategoryStat: Identifiable, Equatable {
    let id: String
    let title: String
    let bytes: Int64
    let isEstimated: Bool
    let note: String
}

struct StorageCandidateItem: Identifiable, Equatable, Hashable {
    let id: String
    let name: String
    let path: String
    let sizeBytes: Int64
    let category: String
    let detail: String
    let sha256: String?
}

struct StorageAnalysisReport: Equatable {
    let scannedAt: Date
    let totalBytes: Int64?
    let usedBytes: Int64?
    let freeBytes: Int64?
    let categories: [StorageCategoryStat]
    let largeFiles: [StorageCandidateItem]
    let duplicateGroups: [[StorageCandidateItem]]
    let downloadLeftovers: [StorageCandidateItem]
    let orphanedObbs: [StorageCandidateItem]
    let unreadableNotes: [String]
}

struct DiagnosticItem: Identifiable, Equatable {
    enum Status: String, Equatable {
        case ok = "正常"
        case warn = "提示"
        case error = "异常"
    }

    let id: String
    let title: String
    let status: Status
    let summary: String
    var detail: String? = nil
}

struct ProgressState: Equatable {
    let label: String
    let fraction: Double?
}

func formatBytes(_ bytes: Int64) -> String {
    let formatter = ByteCountFormatter()
    formatter.allowedUnits = [.useGB, .useMB, .useKB, .useBytes]
    formatter.countStyle = .file
    return formatter.string(fromByteCount: bytes)
}
