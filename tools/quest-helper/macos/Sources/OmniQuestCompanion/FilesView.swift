import AppKit
import SwiftUI
import UniformTypeIdentifiers

struct FilesView: View {
    @ObservedObject var store: CompanionStore
    @ObservedObject var queue: TransferQueueManager
    var isStandaloneWindow: Bool = false

    @Environment(\.openWindow) private var openWindow

    enum SubSection: String, CaseIterable {
        case browser = "文件"
        case media = "媒体库"
    }

    @State private var subSection: SubSection = .browser
    @State private var searchText = ""
    @State private var selection = Set<String>()
    @State private var sortOrder = [KeyPathComparator(\RemoteFileItem.name, comparator: .localizedStandard)]
    @State private var gridMode = false
    @State private var showHidden = false
    @State private var showQueueSheet = false

    @State private var history: [String] = ["/sdcard/Download"]
    @State private var historyIndex: Int = 0

    @State private var newFolderOpen = false
    @State private var newFolderName = ""
    @State private var renameTarget: RemoteFileItem?
    @State private var renameText = ""
    @State private var copyMoveTargets: [RemoteFileItem] = []
    @State private var copyMoveIsMove = false
    @State private var copyMoveDest = "/sdcard/Download"
    @State private var copyMoveSheetOpen = false
    @State private var deleteTargets: [RemoteFileItem] = []

    private let shortcuts: [(title: String, path: String, icon: String)] = [
        ("Download", "/sdcard/Download", "arrow.down.circle"),
        ("截图", "/sdcard/Oculus/Screenshots", "photo"),
        ("录屏", "/sdcard/Oculus/VideoShots", "video"),
        ("DCIM", "/sdcard/DCIM", "camera"),
        ("Pictures", "/sdcard/Pictures", "photo.stack"),
        ("Movies", "/sdcard/Movies", "film"),
        ("OBB 目录", "/sdcard/Android/obb", "shippingbox"),
        ("内部存储", "/sdcard", "internaldrive")
    ]

    private var filteredFiles: [RemoteFileItem] {
        let q = searchText.trimmingCharacters(in: .whitespaces).lowercased()
        return store.files.filter { item in
            if !showHidden && item.isHidden { return false }
            if !q.isEmpty && !item.name.lowercased().contains(q) { return false }
            return true
        }.sorted(using: sortOrder)
    }

    private var selectedItems: [RemoteFileItem] {
        filteredFiles.filter { selection.contains($0.id) }
    }

    private var breadcrumbs: [(label: String, path: String)] {
        let norm = AdbService.normalizeRemotePath(store.currentPath)
        let comps = norm.split(separator: "/").map(String.init)
        var acc = ""
        return comps.map { comp in
            acc += "/" + comp
            return (comp, acc)
        }
    }

    var body: some View {
        VStack(spacing: 0) {
            if subSection == .browser {
                browserBody
            } else {
                MediaLibraryView(store: store)
            }
        }
        .navigationTitle("文件与媒体")
        .navigationSubtitle(subSection == .browser ? "\(store.currentPath) · \(filteredFiles.count) 项" : "自动发现截图、录屏与相册")
        .searchable(text: $searchText, placement: .toolbar, prompt: "搜索当前目录")
        .toolbar {
            ToolbarItem(placement: .navigation) {
                if subSection == .browser {
                    HStack(spacing: 2) {
                        Button { navigateBack() } label: { Label("后退", systemImage: "chevron.left") }
                            .disabled(historyIndex <= 0 || store.device == nil)
                            .help("后退到上一个目录")
                        Button { navigateForward() } label: { Label("前进", systemImage: "chevron.right") }
                            .disabled(historyIndex >= history.count - 1 || store.device == nil)
                            .help("前进到下一个目录")
                        Button { navigateUp() } label: { Label("上级", systemImage: "chevron.up") }
                            .disabled(store.device == nil || store.currentPath == "/sdcard")
                            .help("前往上级目录")
                    }
                }
            }

            ToolbarItem(placement: .principal) {
                Picker("视图", selection: $subSection) {
                    ForEach(SubSection.allCases, id: \.self) { Text($0.rawValue).tag($0) }
                }
                .pickerStyle(.segmented)
                .labelsHidden()
                .frame(width: 150)
            }

            ToolbarItemGroup(placement: .primaryAction) {
                if subSection == .browser {
                    Button {
                        newFolderName = ""
                        newFolderOpen = true
                    } label: { Label("新建文件夹", systemImage: "folder.badge.plus") }
                        .disabled(store.device == nil || store.busy)
                        .help("在当前目录新建文件夹")

                    Button { pickUploadFiles(allowFolders: true) } label: { Label("上传", systemImage: "square.and.arrow.up") }
                        .disabled(store.device == nil || store.busy)
                        .help("选择文件或文件夹上传到当前目录")
                }

                Button { showQueueSheet = true } label: {
                    Label("传输队列", systemImage: queue.isProcessing ? "arrow.up.arrow.down.circle.fill" : "arrow.up.arrow.down.circle")
                }
                .help("查看传输队列与进度")

                if !isStandaloneWindow {
                    Button {
                        openWindow(id: "files-window")
                    } label: {
                        Label("独立窗口", systemImage: "macwindow.badge.plus")
                    }
                    .help("在独立窗口中打开文件与媒体管理器")
                }

                Button {
                    Task { await store.loadFiles(path: store.currentPath) }
                } label: { Label("刷新", systemImage: "arrow.clockwise") }
                    .disabled(store.device == nil || store.loadingFiles)
                    .help("刷新当前目录")
            }
        }
        .sheet(isPresented: $showQueueSheet) { transferQueueSheet }
        .sheet(isPresented: $copyMoveSheetOpen) { copyMoveSheet }
        .alert("新建文件夹", isPresented: $newFolderOpen) {
            TextField("文件夹名称", text: $newFolderName)
            Button("新建") {
                let name = newFolderName
                Task { await store.createFolder(name: name) }
            }
            Button("取消", role: .cancel) {}
        }
        .alert("重命名", isPresented: Binding(get: { renameTarget != nil }, set: { if !$0 { renameTarget = nil } })) {
            TextField("新名称", text: $renameText)
            Button("确定") {
                if let target = renameTarget {
                    let name = renameText
                    Task { await renameItem(target, to: name) }
                }
                renameTarget = nil
            }
            Button("取消", role: .cancel) { renameTarget = nil }
        }
        .alert(
            "删除所选的 \(deleteTargets.count) 个项目？",
            isPresented: Binding(get: { !deleteTargets.isEmpty }, set: { if !$0 { deleteTargets = [] } })
        ) {
            Button("删除", role: .destructive) {
                let items = deleteTargets
                deleteTargets = []
                Task { await deleteItems(items) }
            }
            Button("取消", role: .cancel) { deleteTargets = [] }
        } message: {
            Text("将从头显存储中永久移除所选文件或文件夹，此操作无法撤销。")
        }
    }

    private var browserBody: some View {
        VStack(spacing: 0) {
            // Single clean Finder-style path & location bar (no nested sidebar -> zero overlap)
            HStack(spacing: 10) {
                Menu {
                    ForEach(shortcuts, id: \.path) { sc in
                        Button {
                            navigate(to: sc.path)
                        } label: {
                            Label(sc.title, systemImage: sc.icon)
                        }
                    }
                } label: {
                    Label("常用位置", systemImage: "folder")
                        .font(.callout)
                }
                .fixedSize()
                .disabled(store.device == nil)

                Divider().frame(height: 16)

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 4) {
                        ForEach(Array(breadcrumbs.enumerated()), id: \.element.path) { idx, crumb in
                            if idx > 0 {
                                Image(systemName: "chevron.right")
                                    .font(.caption2)
                                    .foregroundStyle(.tertiary)
                            }
                            Button(crumb.label) {
                                navigate(to: crumb.path)
                            }
                            .buttonStyle(.plain)
                            .font(.callout)
                            .foregroundStyle(idx == breadcrumbs.count - 1 ? .primary : .secondary)
                        }
                    }
                }

                Spacer()

                Toggle("隐藏项", isOn: $showHidden)
                    .toggleStyle(.checkbox)
                    .controlSize(.small)

                Picker("显示方式", selection: $gridMode) {
                    Image(systemName: "list.bullet").tag(false)
                    Image(systemName: "square.grid.2x2").tag(true)
                }
                .labelsHidden()
                .pickerStyle(.segmented)
                .frame(width: 68)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 8)
            .background(.bar)

            Divider()

            Group {
                if store.device == nil {
                    BrowserPlaceholder(icon: "cable.connector", title: "未连接 Meta Quest", subtitle: "连接头显后可浏览文件、拖入文件或文件夹上传、递归导出。")
                } else if store.loadingFiles && store.files.isEmpty {
                    ProgressView("正在读取目录…")
                } else if filteredFiles.isEmpty {
                    BrowserPlaceholder(
                        icon: "folder",
                        title: searchText.isEmpty ? "此文件夹为空" : "没有匹配的文件",
                        subtitle: searchText.isEmpty ? "可将电脑上的文件或文件夹直接拖入此处上传" : "尝试其他搜索关键词"
                    )
                } else if gridMode {
                    iconGridView
                } else {
                    browserTable
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .onDrop(of: [.fileURL], isTargeted: nil) { providers in
                handleDrop(providers)
            }

            if store.device != nil {
                Divider()
                HStack(spacing: 10) {
                    Text(selectedItems.isEmpty ? "\(filteredFiles.count) 项" : "已选 \(selectedItems.count) 项")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    Spacer()
                    if !selectedItems.isEmpty {
                        Button("导出到电脑…") { exportSelected(selectedItems) }
                        Button("复制/移动到…") { openCopyMove(selectedItems, move: false) }
                        if selectedItems.count == 1 {
                            Button("重命名…") {
                                renameTarget = selectedItems[0]
                                renameText = selectedItems[0].name
                            }
                        }
                        Button("删除…", role: .destructive) { deleteTargets = selectedItems }
                    }
                }
                .controlSize(.small)
                .padding(.horizontal, 14)
                .padding(.vertical, 7)
            }
        }
        .onAppear {
            if store.device != nil && store.files.isEmpty {
                Task { await store.loadFiles(path: store.currentPath) }
            }
        }
    }

    private var browserTable: some View {
        Table(filteredFiles, selection: $selection, sortOrder: $sortOrder) {
            TableColumn("名称", value: \.name) { item in
                Label(item.name, systemImage: fileIcon(for: item))
                    .foregroundStyle(item.isHidden ? .secondary : .primary)
            }
            TableColumn("修改时间", value: \.modifiedText).width(min: 120, ideal: 155)
            TableColumn("大小", value: \.sizeBytes) { item in
                Text(item.isDirectory ? "—" : formatBytes(item.sizeBytes))
            }.width(90)
        }
        .contextMenu(forSelectionType: String.self) { ids in
            let items = filteredFiles.filter { ids.contains($0.id) }
            if !items.isEmpty { itemMenu(items) }
        } primaryAction: { ids in
            if ids.count == 1, let item = filteredFiles.first(where: { $0.id == ids.first }) {
                if item.isDirectory { navigate(to: item.path) }
                else { exportSelected([item]) }
            }
        }
    }

    private var iconGridView: some View {
        ScrollView {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 112, maximum: 136), spacing: 12)], spacing: 12) {
                ForEach(filteredFiles) { item in
                    let isSelected = selection.contains(item.id)
                    VStack(spacing: 6) {
                        Image(systemName: fileIcon(for: item))
                            .font(.system(size: 32))
                            .foregroundStyle(item.isDirectory ? Color.accentColor : Color.secondary)
                            .frame(height: 44)
                        Text(item.name)
                            .font(.caption)
                            .lineLimit(2)
                            .multilineTextAlignment(.center)
                    }
                    .padding(8)
                    .frame(maxWidth: .infinity)
                    .background(
                        RoundedRectangle(cornerRadius: 8)
                            .fill(isSelected ? Color.accentColor.opacity(0.18) : Color.clear)
                    )
                    .onTapGesture {
                        if selection.contains(item.id) { selection.remove(item.id) }
                        else { selection.insert(item.id) }
                    }
                    .onTapGesture(count: 2) {
                        if item.isDirectory { navigate(to: item.path) }
                        else { exportSelected([item]) }
                    }
                    .contextMenu { itemMenu([item]) }
                }
            }
            .padding(14)
        }
    }

    @ViewBuilder
    private func itemMenu(_ items: [RemoteFileItem]) -> some View {
        if items.count == 1 && items[0].isDirectory {
            Button("打开文件夹") { navigate(to: items[0].path) }
        }
        Button("导出到电脑（加入队列）…") { exportSelected(items) }
        if items.count == 1 {
            Button("重命名…") {
                renameTarget = items[0]
                renameText = items[0].name
            }
            Button("复制路径") {
                NSPasteboard.general.clearContents()
                NSPasteboard.general.setString(items[0].path, forType: .string)
            }
        }
        Button("复制到…") { openCopyMove(items, move: false) }
        Button("移动到…") { openCopyMove(items, move: true) }
        Divider()
        Button("删除…", role: .destructive) { deleteTargets = items }
    }

    private var transferQueueSheet: some View {
        VStack(spacing: 0) {
            HStack {
                Text("传输队列（持久化）").font(.headline)
                Spacer()
                if queue.pausedForDeviceSwitch {
                    Text("设备切换已暂停，请确认后继续").font(.caption).foregroundStyle(.orange)
                }
                Button("全部继续") { queue.resumeAll(device: store.device) }
                    .disabled(store.device == nil)
                Button("清理已完成") { queue.clearFinished() }
                Button("完成") { showQueueSheet = false }
                    .keyboardShortcut(.defaultAction)
            }
            .padding(14)
            Divider()
            if queue.tasks.isEmpty {
                BrowserPlaceholder(icon: "tray", title: "传输队列为空", subtitle: "上传或导出文件与文件夹时将显示实时进度、速度、校验状态和重试选项。")
            } else {
                List(queue.tasks) { task in
                    HStack(spacing: 12) {
                        Image(systemName: task.direction == .upload ? "arrow.up.circle" : "arrow.down.circle")
                            .foregroundStyle(task.status == .failed ? .red : (task.status == .completed ? .green : .accentColor))
                        VStack(alignment: .leading, spacing: 3) {
                            HStack {
                                Text(task.displayName).fontWeight(.medium)
                                Text("· \(task.direction.rawValue) · \(task.status.rawValue)")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                if task.verified {
                                    Label("已校验", systemImage: "checkmark.seal.fill")
                                        .font(.caption2)
                                        .foregroundStyle(.green)
                                }
                            }
                            Text(task.direction == .upload ? "→ \(task.remotePath)" : "→ \(task.localPath)")
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                            if task.status == .running {
                                ProgressView(value: task.progressFraction)
                                    .progressViewStyle(.linear)
                                Text("剩余时间：\(task.etaText)")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            } else if task.status == .completed && task.speedBytesPerSec > 0 {
                                Text("\(formatBytes(task.totalBytes)) · 均速 \(formatBytes(Int64(task.speedBytesPerSec)))/s")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            } else if let err = task.errorMessage {
                                Text(err).font(.caption2).foregroundStyle(.red)
                            }
                        }
                        Spacer()
                        if task.status == .running || task.status == .queued {
                            Button("取消") { queue.cancel(id: task.id) }.controlSize(.small)
                        } else if task.status == .failed || task.status == .paused || task.status == .cancelled {
                            Button("重试") { queue.retry(id: task.id, device: store.device) }
                                .controlSize(.small)
                                .disabled(store.device == nil)
                        }
                    }
                    .padding(.vertical, 4)
                }
            }
        }
        .frame(width: 640, height: 420)
    }

    private var copyMoveSheet: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("\(copyMoveIsMove ? "移动" : "复制") \(copyMoveTargets.count) 个项目").font(.headline)
            Picker("操作", selection: $copyMoveIsMove) {
                Text("复制").tag(false)
                Text("移动").tag(true)
            }
            .pickerStyle(.segmented)
            TextField("目标目录（例如 /sdcard/Download）", text: $copyMoveDest)
                .textFieldStyle(.roundedBorder)
                .font(.system(.body, design: .monospaced))
            Text("系统会检查目标重名、路径越界与目录循环，绝不静默覆盖。")
                .font(.caption)
                .foregroundStyle(.secondary)
            HStack {
                Spacer()
                Button("取消") { copyMoveSheetOpen = false }.keyboardShortcut(.cancelAction)
                Button(copyMoveIsMove ? "开始移动" : "开始复制") {
                    let targets = copyMoveTargets
                    let dest = copyMoveDest
                    let isMove = copyMoveIsMove
                    copyMoveSheetOpen = false
                    Task { await performCopyMove(targets, destDir: dest, move: isMove) }
                }
                .buttonStyle(.borderedProminent)
            }
        }
        .padding(20)
        .frame(width: 440)
    }

    private func navigate(to rawPath: String) {
        let path = AdbService.normalizeRemotePath(rawPath)
        if history.indices.contains(historyIndex), history[historyIndex] != path {
            history = Array(history.prefix(historyIndex + 1))
            history.append(path)
            historyIndex = history.count - 1
        }
        selection = []
        Task { await store.loadFiles(path: path) }
    }

    private func navigateBack() {
        guard historyIndex > 0 else { return }
        historyIndex -= 1
        selection = []
        Task { await store.loadFiles(path: history[historyIndex]) }
    }

    private func navigateForward() {
        guard historyIndex < history.count - 1 else { return }
        historyIndex += 1
        selection = []
        Task { await store.loadFiles(path: history[historyIndex]) }
    }

    private func navigateUp() {
        let parent = (store.currentPath as NSString).deletingLastPathComponent
        navigate(to: parent.isEmpty || parent == "/" ? "/sdcard" : parent)
    }

    private func renameItem(_ item: RemoteFileItem, to newName: String) async {
        guard let dev = store.device else { return }
        do {
            try await store.adb.renamePath(device: dev, from: item.path, newName: newName)
            store.feedback = AppFeedback(kind: .success, title: "重命名成功", message: "已将「\(item.name)」重命名为「\(newName)」。")
            await store.loadFiles(path: store.currentPath)
        } catch {
            store.feedback = AppFeedback(kind: .error, title: "重命名失败", message: error.localizedDescription)
        }
    }

    private func openCopyMove(_ items: [RemoteFileItem], move: Bool) {
        copyMoveTargets = items
        copyMoveIsMove = move
        copyMoveDest = store.currentPath
        copyMoveSheetOpen = true
    }

    private func performCopyMove(_ items: [RemoteFileItem], destDir: String, move: Bool) async {
        guard let dev = store.device else { return }
        var okCount = 0
        var errs: [String] = []
        for item in items {
            do {
                try await store.adb.copyOrMovePath(device: dev, source: item.path, destDir: destDir, move: move)
                okCount += 1
            } catch {
                errs.append("\(item.name)：\(error.localizedDescription)")
            }
        }
        store.feedback = AppFeedback(
            kind: errs.isEmpty ? .success : .error,
            title: move ? "移动完成" : "复制完成",
            message: "成功 \(okCount) 项\(errs.isEmpty ? "" : "，失败 \(errs.count) 项")。",
            detail: errs.isEmpty ? nil : errs.joined(separator: "\n")
        )
        await store.loadFiles(path: store.currentPath)
    }

    private func deleteItems(_ items: [RemoteFileItem]) async {
        guard let dev = store.device else { return }
        var okCount = 0
        var errs: [String] = []
        for item in items {
            do {
                let safe = try AdbService.validateManagedPath(item.path)
                try await store.adb.deletePath(serial: dev.serial, remotePath: safe)
                okCount += 1
            } catch {
                errs.append("\(item.name)：\(error.localizedDescription)")
            }
        }
        selection = []
        store.feedback = AppFeedback(
            kind: errs.isEmpty ? .success : .error,
            title: "删除完成",
            message: "已移除 \(okCount) 项\(errs.isEmpty ? "" : "，失败 \(errs.count) 项")。",
            detail: errs.isEmpty ? nil : errs.joined(separator: "\n")
        )
        await store.loadFiles(path: store.currentPath)
    }

    private func exportSelected(_ items: [RemoteFileItem]) {
        guard let dev = store.device, !items.isEmpty else { return }
        let panel = NSOpenPanel()
        panel.canChooseFiles = false
        panel.canChooseDirectories = true
        panel.canCreateDirectories = true
        panel.prompt = "导出到此处"
        if panel.runModal() == .OK, let dir = panel.url {
            queue.enqueueDownload(items: items, destinationDir: dir, device: dev)
            showQueueSheet = true
        }
    }

    private func fileIcon(for item: RemoteFileItem) -> String {
        if item.isDirectory { return "folder.fill" }
        if item.isAPK { return "shippingbox.fill" }
        if item.isVideo { return "film" }
        if item.isImage { return "photo" }
        return "doc"
    }

    private func pickUploadFiles(allowFolders: Bool) {
        guard let dev = store.device else { return }
        let panel = NSOpenPanel()
        panel.allowsMultipleSelection = true
        panel.canChooseDirectories = allowFolders
        panel.canChooseFiles = true
        if panel.runModal() == .OK {
            let urls = panel.urls
            if urls.count == 1, urls[0].pathExtension.lowercased() == "apk" {
                store.pendingInstallApk = urls[0]
            } else {
                queue.enqueueUpload(localURLs: urls, remoteDir: store.currentPath, device: dev)
                showQueueSheet = true
            }
        }
    }

    private func handleDrop(_ providers: [NSItemProvider]) -> Bool {
        guard let dev = store.device else { return false }
        var collected: [URL] = []
        let group = DispatchGroup()
        for p in providers {
            group.enter()
            p.loadItem(forTypeIdentifier: UTType.fileURL.identifier, options: nil) { item, _ in
                defer { group.leave() }
                if let data = item as? Data, let url = URL(dataRepresentation: data, relativeTo: nil) {
                    collected.append(url)
                }
            }
        }
        group.notify(queue: .main) {
            guard !collected.isEmpty else { return }
            if collected.count == 1, collected[0].pathExtension.lowercased() == "apk" {
                store.pendingInstallApk = collected[0]
            } else {
                queue.enqueueUpload(localURLs: collected, remoteDir: store.currentPath, device: dev)
                showQueueSheet = true
            }
        }
        return true
    }
}
