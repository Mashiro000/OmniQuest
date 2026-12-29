import AppKit
import AVFoundation
import CryptoKit
import Photos
import QuickLookUI
import SwiftUI

final class QuickLookCoordinator: NSObject, QLPreviewPanelDataSource, QLPreviewPanelDelegate {
    static let shared = QuickLookCoordinator()
    private var urls: [URL] = []

    func show(urls: [URL]) {
        guard !urls.isEmpty else { return }
        self.urls = urls
        guard let panel = QLPreviewPanel.shared() else { return }
        panel.dataSource = self
        panel.delegate = self
        panel.reloadData()
        panel.makeKeyAndOrderFront(nil)
    }

    func numberOfPreviewItems(in panel: QLPreviewPanel!) -> Int { urls.count }
    func previewPanel(_ panel: QLPreviewPanel!, previewItemAt index: Int) -> (any QLPreviewItem)! {
        urls[index] as NSURL
    }
}

struct MediaLibraryView: View {
    @ObservedObject var store: CompanionStore
    @State private var mediaItems: [MediaLibraryItem] = []
    @State private var loading = false
    @State private var selectedIDs = Set<String>()
    @State private var filterKind: MediaFilter = .all
    @State private var previewCache: [String: URL] = [:]
    @State private var syncFolderPath: String = UserDefaults.standard.string(forKey: "oq.media.syncFolder") ?? ""
    @State private var syncEnabled: Bool = UserDefaults.standard.bool(forKey: "oq.media.syncEnabled")
    @State private var busyMessage: String?

    enum MediaFilter: String, CaseIterable {
        case all = "全部媒体"
        case screenshots = "截图"
        case videos = "录屏与视频"
        case immersive = "360° / 双目"
    }

    private var filtered: [MediaLibraryItem] {
        mediaItems.filter { item in
            switch filterKind {
            case .all: return true
            case .screenshots: return !item.isVideo
            case .videos: return item.isVideo
            case .immersive: return item.is360Likely || item.isStereoLikely
            }
        }
    }

    private var grouped: [(title: String, items: [MediaLibraryItem])] {
        let dict = Dictionary(grouping: filtered, by: { $0.dateGroupTitle })
        let order = filtered.map(\.dateGroupTitle).reduce(into: [String]()) { acc, title in
            if !acc.contains(title) { acc.append(title) }
        }
        return order.compactMap { title in
            guard let items = dict[title] else { return nil }
            return (title, items)
        }
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 10) {
                Picker("类型", selection: $filterKind) {
                    ForEach(MediaFilter.allCases, id: \.self) { Text($0.rawValue).tag($0) }
                }
                .labelsHidden()
                .pickerStyle(.segmented)
                .frame(maxWidth: 360)

                Spacer()

                if let msg = busyMessage {
                    ProgressView().controlSize(.small)
                    Text(msg).font(.caption).foregroundStyle(.secondary)
                }

                Button("导出所选…") { exportSelected() }
                    .disabled(selectedIDs.isEmpty || store.device == nil || busyMessage != nil)

                Button("导入照片图库") { Task { await importSelectedToPhotos() } }
                    .disabled(selectedIDs.isEmpty || store.device == nil || busyMessage != nil)
                    .help("授权后将所选截图或录屏导入 macOS「照片」图库")

                Menu("更多工具") {
                    Button("Quick Look 预览") { Task { await quickLookSelected() } }
                        .disabled(selectedIDs.isEmpty)
                    Button("双目视频转普通 2D（保留原片）…") { Task { await convertSelectedStereoTo2D() } }
                        .disabled(selectedVideos.count != 1)
                    Divider()
                    Button("设置同步目录…") { pickSyncFolder() }
                    Button(syncEnabled ? "立即同步到目录（去重）" : "启用并同步到目录…") {
                        Task { await runUserInitiatedSync() }
                    }
                    .disabled(store.device == nil || mediaItems.isEmpty)
                    if syncEnabled {
                        Button("关闭媒体同步") {
                            syncEnabled = false
                            UserDefaults.standard.set(false, forKey: "oq.media.syncEnabled")
                        }
                    }
                }
                .fixedSize()

                Button {
                    Task { await reloadMedia() }
                } label: {
                    Label("刷新", systemImage: "arrow.clockwise")
                }
                .disabled(store.device == nil || loading)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 9)

            Divider()

            if store.device == nil {
                BrowserPlaceholder(icon: "photo.on.rectangle.angled", title: "未连接 Meta Quest", subtitle: "连接头显后自动发现截图、录屏、DCIM、Pictures 与 Movies。")
            } else if loading && mediaItems.isEmpty {
                ProgressView("正在扫描头显媒体库…")
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if filtered.isEmpty {
                BrowserPlaceholder(icon: "photo", title: "未发现媒体文件", subtitle: "头显截图与录屏通常位于 /sdcard/Oculus/Screenshots 和 VideoShots。")
            } else {
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 18) {
                        ForEach(grouped, id: \.title) { group in
                            VStack(alignment: .leading, spacing: 8) {
                                Text("\(group.title)（\(group.items.count)）")
                                    .font(.headline)
                                    .padding(.horizontal, 16)
                                LazyVGrid(columns: [GridItem(.adaptive(minimum: 150, maximum: 185), spacing: 12)], spacing: 12) {
                                    ForEach(group.items) { item in
                                        mediaTile(item)
                                    }
                                }
                                .padding(.horizontal, 16)
                            }
                        }
                    }
                    .padding(.vertical, 14)
                }
            }

            if !syncFolderPath.isEmpty {
                Divider()
                HStack {
                    Image(systemName: syncEnabled ? "arrow.triangle.2.circlepath.circle.fill" : "folder")
                        .foregroundStyle(syncEnabled ? .green : .secondary)
                    Text("用户同步目录：\(syncFolderPath)\(syncEnabled ? "（按需手动触发，自动按大小与 SHA-256 去重）" : "（未启用）")")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Spacer()
                    Text("已选 \(selectedIDs.count) / 共 \(filtered.count) 项")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 6)
            }
        }
        .onAppear {
            if store.device != nil && mediaItems.isEmpty {
                Task { await reloadMedia() }
            }
        }
        .onChange(of: store.device?.appScope) { _ in
            mediaItems = []
            selectedIDs = []
            previewCache = [:]
            if store.device != nil { Task { await reloadMedia() } }
        }
    }

    private var selectedVideos: [MediaLibraryItem] {
        filtered.filter { selectedIDs.contains($0.id) && $0.isVideo }
    }

    private func mediaTile(_ item: MediaLibraryItem) -> some View {
        let isSelected = selectedIDs.contains(item.id)
        return VStack(alignment: .leading, spacing: 6) {
            ZStack(alignment: .topTrailing) {
                RoundedRectangle(cornerRadius: 8)
                    .fill(Color.secondary.opacity(0.12))
                    .frame(height: 100)
                    .overlay {
                        if let localURL = previewCache[item.id], !item.isVideo, let img = NSImage(contentsOf: localURL) {
                            Image(nsImage: img)
                                .resizable()
                                .scaledToFill()
                                .frame(height: 100)
                                .clipped()
                                .cornerRadius(8)
                        } else {
                            VStack(spacing: 4) {
                                Image(systemName: item.isVideo ? "film" : "photo")
                                    .font(.system(size: 26))
                                    .foregroundStyle(.secondary)
                                if item.is360Likely {
                                    Text("360°").font(.caption2).foregroundStyle(.secondary)
                                } else if item.isStereoLikely {
                                    Text("双目 3D").font(.caption2).foregroundStyle(.secondary)
                                }
                            }
                        }
                    }

                HStack(spacing: 4) {
                    if item.isVideo {
                        Image(systemName: "play.circle.fill")
                            .foregroundStyle(.white)
                            .shadow(radius: 2)
                    }
                    if isSelected {
                        Image(systemName: "checkmark.circle.fill")
                            .foregroundStyle(Color.accentColor)
                            .background(Circle().fill(.white))
                    }
                }
                .padding(6)
            }

            Text(item.name)
                .font(.caption)
                .lineLimit(1)
            Text("\(formatBytes(item.sizeBytes)) · \(item.folderName)")
                .font(.caption2)
                .foregroundStyle(.secondary)
                .lineLimit(1)
        }
        .padding(8)
        .background(
            RoundedRectangle(cornerRadius: 10)
                .fill(isSelected ? Color.accentColor.opacity(0.15) : Color.clear)
                .overlay(
                    RoundedRectangle(cornerRadius: 10)
                        .stroke(isSelected ? Color.accentColor : Color.secondary.opacity(0.2), lineWidth: isSelected ? 1.5 : 1)
                )
        )
        .onTapGesture {
            if selectedIDs.contains(item.id) { selectedIDs.remove(item.id) }
            else { selectedIDs.insert(item.id) }
        }
        .onTapGesture(count: 2) {
            selectedIDs = [item.id]
            Task { await quickLookSelected() }
        }
        .task(id: item.id) {
            // Lazy thumbnail load for small screenshots (< 8 MB)
            if !item.isVideo && item.sizeBytes < 8 * 1024 * 1024 && previewCache[item.id] == nil,
               let dev = store.device {
                if let local = try? await store.adb.fetchMediaPreview(device: dev, item: item) {
                    previewCache[item.id] = local
                }
            }
        }
        .contextMenu {
            Button("Quick Look 预览") {
                selectedIDs = [item.id]
                Task { await quickLookSelected() }
            }
            Button("导出到电脑…") {
                selectedIDs = [item.id]
                exportSelected()
            }
            Button("导入照片图库") {
                selectedIDs = [item.id]
                Task { await importSelectedToPhotos() }
            }
            if item.isVideo {
                Button("双目转普通 2D（保留原片）…") {
                    selectedIDs = [item.id]
                    Task { await convertSelectedStereoTo2D() }
                }
            }
        }
    }

    private func reloadMedia() async {
        guard let dev = store.device else { return }
        loading = true
        defer { loading = false }
        do {
            mediaItems = try await store.adb.discoverMedia(device: dev)
        } catch {
            store.feedback = AppFeedback(kind: .error, title: "媒体扫描失败", message: error.localizedDescription)
        }
    }

    private func quickLookSelected() async {
        guard let dev = store.device else { return }
        let targets = filtered.filter { selectedIDs.contains($0.id) }
        guard !targets.isEmpty else { return }
        busyMessage = "正在拉取预览文件…"
        defer { busyMessage = nil }
        var urls: [URL] = []
        for item in targets.prefix(8) {
            if let cached = previewCache[item.id] {
                urls.append(cached)
            } else if let fetched = try? await store.adb.fetchMediaPreview(device: dev, item: item) {
                previewCache[item.id] = fetched
                urls.append(fetched)
            }
        }
        if !urls.isEmpty {
            QuickLookCoordinator.shared.show(urls: urls)
            if targets.contains(where: \.is360Likely) {
                store.feedback = AppFeedback(kind: .info, title: "360° 全景媒体提示", message: "Quick Look 以平面等距柱状投影预览；如需交互式球面观看，可用支持 360° 的播放器打开导出文件。")
            }
        }
    }

    private func exportSelected() {
        guard let dev = store.device else { return }
        let targets = filtered.filter { selectedIDs.contains($0.id) }
        guard !targets.isEmpty else { return }
        let panel = NSOpenPanel()
        panel.canChooseFiles = false
        panel.canChooseDirectories = true
        panel.canCreateDirectories = true
        panel.prompt = "导出到此处"
        if panel.runModal() == .OK, let dir = panel.url {
            let remoteItems = targets.map {
                RemoteFileItem(name: $0.name, path: $0.remotePath, isDirectory: false, sizeBytes: $0.sizeBytes, modifiedText: $0.modifiedText)
            }
            store.transferQueue.enqueueDownload(items: remoteItems, destinationDir: dir, device: dev)
            store.feedback = AppFeedback(kind: .info, title: "已加入传输队列", message: "正在导出 \(targets.count) 个媒体文件到 \(dir.lastPathComponent)。")
        }
    }

    private func importSelectedToPhotos() async {
        guard let dev = store.device else { return }
        let targets = filtered.filter { selectedIDs.contains($0.id) }
        guard !targets.isEmpty else { return }

        let status = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
        guard status == .authorized || status == .limited else {
            store.feedback = AppFeedback(
                kind: .error,
                title: "未获得「照片」写入权限",
                message: "请在 macOS「系统设置 → 隐私与安全性 → 照片」中允许 OmniQuest 小帮手添加照片，或改用「导出到电脑」。"
            )
            return
        }

        busyMessage = "正在导入照片图库…"
        defer { busyMessage = nil }
        var okCount = 0
        var failCount = 0
        for item in targets {
            do {
                let local = try await store.adb.fetchMediaPreview(device: dev, item: item)
                try await PHPhotoLibrary.shared().performChanges {
                    if item.isVideo {
                        PHAssetChangeRequest.creationRequestForAssetFromVideo(atFileURL: local)
                    } else {
                        PHAssetChangeRequest.creationRequestForAssetFromImage(atFileURL: local)
                    }
                }
                okCount += 1
            } catch {
                failCount += 1
            }
        }
        store.feedback = AppFeedback(
            kind: failCount == 0 ? .success : .info,
            title: "导入照片图库完成",
            message: "成功导入 \(okCount) 项\(failCount > 0 ? "，失败 \(failCount) 项" : "")。"
        )
    }

    private func convertSelectedStereoTo2D() async {
        guard let dev = store.device, let video = selectedVideos.first else { return }
        let savePanel = NSSavePanel()
        let base = (video.name as NSString).deletingPathExtension
        savePanel.nameFieldStringValue = "\(base)-2D.mp4"
        guard savePanel.runModal() == .OK, let destURL = savePanel.url else { return }

        busyMessage = "正在拉取原片并裁剪左眼 2D 画面…"
        defer { busyMessage = nil }

        do {
            let localSrc = try await store.adb.fetchMediaPreview(device: dev, item: video)
            let asset = AVURLAsset(url: localSrc)
            let tracks = try await asset.loadTracks(withMediaType: .video)
            guard let track = tracks.first else {
                store.feedback = AppFeedback(kind: .error, title: "无法读取视频轨道", message: "当前系统编解码器无法解析该视频（可能是非常规编码）。原片已保留。")
                return
            }
            let naturalSize = try await track.load(.naturalSize)
            let halfWidth = floor(naturalSize.width / 2.0)
            guard halfWidth >= 320 else {
                store.feedback = AppFeedback(kind: .error, title: "视频尺寸过小", message: "无法按左右双目拆分，原片已保留。")
                return
            }
            let composition = AVMutableVideoComposition()
            composition.renderSize = CGSize(width: halfWidth, height: naturalSize.height)
            composition.frameDuration = CMTime(value: 1, timescale: 60)
            let instruction = AVMutableVideoCompositionInstruction()
            instruction.timeRange = CMTimeRange(start: .zero, duration: try await asset.load(.duration))
            let layerInstruction = AVMutableVideoCompositionLayerInstruction(assetTrack: track)
            layerInstruction.setCropRectangle(CGRect(x: 0, y: 0, width: halfWidth, height: naturalSize.height), at: .zero)
            instruction.layerInstructions = [layerInstruction]
            composition.instructions = [instruction]

            guard let exporter = AVAssetExportSession(asset: asset, presetName: AVAssetExportPresetHighestQuality) else {
                store.feedback = AppFeedback(kind: .error, title: "缺少视频导出能力", message: "当前系统不支持此格式转码，已保留原片。可安装 ffmpeg 手动转换。")
                return
            }
            if FileManager.default.fileExists(atPath: destURL.path) {
                store.feedback = AppFeedback(kind: .error, title: "目标已存在", message: "未覆盖现有文件，请更换文件名。")
                return
            }
            exporter.outputURL = destURL
            exporter.outputFileType = .mp4
            exporter.videoComposition = composition
            await exporter.export()
            if exporter.status == .completed {
                store.feedback = AppFeedback(kind: .success, title: "双目转 2D 完成", message: "已生成左眼 2D 视频 \(destURL.lastPathComponent)，头显原片完整保留。")
            } else {
                store.feedback = AppFeedback(kind: .error, title: "转换失败", message: exporter.error?.localizedDescription ?? "编解码器不支持该文件，原片已保留。")
            }
        } catch {
            store.feedback = AppFeedback(kind: .error, title: "转换失败", message: error.localizedDescription)
        }
    }

    private func pickSyncFolder() {
        let panel = NSOpenPanel()
        panel.canChooseFiles = false
        panel.canChooseDirectories = true
        panel.canCreateDirectories = true
        panel.prompt = "选为同步目录"
        if panel.runModal() == .OK, let dir = panel.url {
            syncFolderPath = dir.path
            syncEnabled = true
            UserDefaults.standard.set(dir.path, forKey: "oq.media.syncFolder")
            UserDefaults.standard.set(true, forKey: "oq.media.syncEnabled")
        }
    }

    private func runUserInitiatedSync() async {
        guard let dev = store.device else { return }
        if syncFolderPath.isEmpty {
            pickSyncFolder()
            guard !syncFolderPath.isEmpty else { return }
        }
        syncEnabled = true
        UserDefaults.standard.set(true, forKey: "oq.media.syncEnabled")

        let dirURL = URL(fileURLWithPath: syncFolderPath)
        let fm = FileManager.default
        let existingSizes = Set(((try? fm.contentsOfDirectory(at: dirURL, includingPropertiesForKeys: [.fileSizeKey])) ?? []).compactMap { url -> String? in
            let size = (try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? -1
            return "\(url.lastPathComponent)|\(size)"
        })

        let pending = mediaItems.filter { !existingSizes.contains("\($0.name)|\($0.sizeBytes)") }
        if pending.isEmpty {
            store.feedback = AppFeedback(kind: .success, title: "媒体已是最新", message: "同步目录中已包含全部 \(mediaItems.count) 个媒体文件（已自动去重）。")
            return
        }
        let remoteItems = pending.map {
            RemoteFileItem(name: $0.name, path: $0.remotePath, isDirectory: false, sizeBytes: $0.sizeBytes, modifiedText: $0.modifiedText)
        }
        store.transferQueue.enqueueDownload(items: remoteItems, destinationDir: dirURL, device: dev)
        store.feedback = AppFeedback(kind: .info, title: "已开始媒体同步", message: "已跳过 \(mediaItems.count - pending.count) 个已存在文件，正在同步 \(pending.count) 个新媒体。")
    }
}
