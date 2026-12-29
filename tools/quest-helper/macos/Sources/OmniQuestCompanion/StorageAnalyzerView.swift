import SwiftUI

struct StorageAnalyzerView: View {
    @ObservedObject var store: CompanionStore
    @State private var report: StorageAnalysisReport?
    @State private var scanning = false
    @State private var selectedPaths = Set<String>()
    @State private var confirmDeleteItems: [StorageCandidateItem] = []

    var body: some View {
        Group {
            if store.device == nil {
                BrowserPlaceholder(icon: "internaldrive", title: "未连接 Meta Quest", subtitle: "连接头显后可分析存储分类占用、大文件、重复内容与疑似残留资源。")
            } else if scanning && report == nil {
                ProgressView("正在分析头显存储空间与重复文件（仅只读扫描）…")
            } else if let rep = report {
                Form {
                    overviewSection(rep)
                    categoriesSection(rep)
                    largeFilesSection(rep)
                    duplicatesSection(rep)
                    leftoversSection(rep)
                    orphanedObbSection(rep)
                    if !rep.unreadableNotes.isEmpty {
                        Section("扫描说明与安全边界") {
                            ForEach(rep.unreadableNotes, id: \.self) { note in
                                Label(note, systemImage: "info.circle")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }
                .formStyle(.grouped)
            } else {
                VStack(spacing: 14) {
                    BrowserPlaceholder(
                        icon: "internaldrive.fill",
                        title: "存储空间分析",
                        subtitle: "区分 APK、OBB、可见媒体、下载目录与未知空间；不会自动删除任何文件，也不会将存档或不可读路径判定为垃圾。"
                    )
                    Button("开始只读扫描") { Task { await runScan() } }
                        .buttonStyle(.borderedProminent)
                        .disabled(store.device == nil || scanning)
                }
            }
        }
        .navigationTitle("存储分析")
        .navigationSubtitle(store.device.map { store.displayName(for: $0) } ?? "未连接头显")
        .toolbar {
            ToolbarItemGroup(placement: .primaryAction) {
                if !selectedPaths.isEmpty, let rep = report {
                    Button(role: .destructive) {
                        confirmDeleteItems = allCandidates(in: rep).filter { selectedPaths.contains($0.path) }
                    } label: {
                        Label("预览并清理所选 (\(selectedPaths.count))", systemImage: "trash")
                    }
                    .disabled(store.busy)
                }

                Button {
                    Task { await runScan() }
                } label: {
                    Label("重新扫描", systemImage: "arrow.clockwise")
                }
                .disabled(store.device == nil || scanning || store.busy)
            }
        }
        .sheet(isPresented: Binding(get: { !confirmDeleteItems.isEmpty }, set: { if !$0 { confirmDeleteItems = [] } })) {
            confirmCleanupSheet
        }
        .onChange(of: store.device?.appScope) { _ in
            report = nil
            selectedPaths = []
            confirmDeleteItems = []
        }
    }

    private func overviewSection(_ rep: StorageAnalysisReport) -> some View {
        Section("存储总览") {
            if let total = rep.totalBytes, let used = rep.usedBytes, let free = rep.freeBytes {
                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        Text("已用 \(formatBytes(used)) / 共 \(formatBytes(total))")
                            .fontWeight(.medium)
                        Spacer()
                        Text("可用 \(formatBytes(free))")
                            .foregroundStyle(.secondary)
                    }
                    ProgressView(value: total > 0 ? min(1.0, Double(used) / Double(total)) : 0)
                        .progressViewStyle(.linear)
                    Text("扫描时间：\(rep.scannedAt.formatted(date: .omitted, time: .standard))")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                .padding(.vertical, 4)
            } else {
                Text("无法读取总容量（设备未返回 /data 统计）。").foregroundStyle(.secondary)
            }
        }
    }

    private func categoriesSection(_ rep: StorageAnalysisReport) -> some View {
        Section("分类占用") {
            ForEach(rep.categories) { cat in
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        HStack(spacing: 6) {
                            Text(cat.title)
                            if cat.isEstimated {
                                Text("估算/受限")
                                    .font(.caption2)
                                    .foregroundStyle(.orange)
                            }
                        }
                        Text(cat.note).font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer()
                    Text(cat.bytes > 0 ? formatBytes(cat.bytes) : (cat.isEstimated ? "未知" : "0 B"))
                        .font(.system(.body, design: .monospaced))
                        .foregroundStyle(.secondary)
                }
            }
        }
    }

    private func largeFilesSection(_ rep: StorageAnalysisReport) -> some View {
        Section("大文件排行（≥ 20 MB，共 \(rep.largeFiles.count) 项）") {
            if rep.largeFiles.isEmpty {
                Text("未发现大于 20 MB 的可见文件。").foregroundStyle(.secondary)
            } else {
                ForEach(rep.largeFiles) { item in
                    candidateRow(item)
                }
            }
        }
    }

    private func duplicatesSection(_ rep: StorageAnalysisReport) -> some View {
        Section("重复内容（先比大小再校验 SHA-256，共 \(rep.duplicateGroups.count) 组）") {
            if rep.duplicateGroups.isEmpty {
                Text("未发现大于 1 MB 的内容完全相同的重复文件。").foregroundStyle(.secondary)
            } else {
                ForEach(Array(rep.duplicateGroups.enumerated()), id: \.offset) { idx, group in
                    VStack(alignment: .leading, spacing: 6) {
                        Text("重复组 #\(idx + 1) · 单文件 \(formatBytes(group.first?.sizeBytes ?? 0)) · 共 \(group.count) 份")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        ForEach(group) { item in
                            candidateRow(item)
                        }
                    }
                    .padding(.vertical, 2)
                }
            }
        }
    }

    private func leftoversSection(_ rep: StorageAnalysisReport) -> some View {
        Section("下载残留（/sdcard/Download 中的安装包与压缩包）") {
            if rep.downloadLeftovers.isEmpty {
                Text("Download 目录未发现安装包或压缩包残留。").foregroundStyle(.secondary)
            } else {
                ForEach(rep.downloadLeftovers) { item in
                    candidateRow(item)
                }
            }
        }
    }

    private func orphanedObbSection(_ rep: StorageAnalysisReport) -> some View {
        Section("疑似卸载后残留 OBB（仅提示，清理前请逐项核对）") {
            if rep.orphanedObbs.isEmpty {
                Text("未发现与当前已安装应用不匹配的 OBB 目录。").foregroundStyle(.secondary)
            } else {
                ForEach(rep.orphanedObbs) { item in
                    candidateRow(item)
                }
            }
        }
    }

    private func candidateRow(_ item: StorageCandidateItem) -> some View {
        let checked = selectedPaths.contains(item.path)
        return HStack(spacing: 10) {
            Toggle("", isOn: Binding(
                get: { checked },
                set: { on in
                    if on { selectedPaths.insert(item.path) }
                    else { selectedPaths.remove(item.path) }
                }
            ))
            .labelsHidden()
            .toggleStyle(.checkbox)

            VStack(alignment: .leading, spacing: 2) {
                Text(item.name).lineLimit(1)
                Text(item.path)
                    .font(.system(.caption2, design: .monospaced))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                if !item.detail.isEmpty {
                    Text(item.detail).font(.caption2).foregroundStyle(.tertiary)
                }
            }
            Spacer()
            Text(formatBytes(item.sizeBytes))
                .font(.system(.callout, design: .monospaced))
                .foregroundStyle(.secondary)
        }
    }

    private var confirmCleanupSheet: some View {
        let totalRelease = confirmDeleteItems.reduce(Int64(0)) { $0 + $1.sizeBytes }
        return VStack(alignment: .leading, spacing: 14) {
            Text("确认清理 \(confirmDeleteItems.count) 项（预计释放 \(formatBytes(totalRelease))）")
                .font(.title3.weight(.semibold))
            Text("以下文件或目录将从「\(store.device.map { store.displayName(for: $0) } ?? "")」永久删除，操作不可撤销。此操作仅清理您主动勾选的可见路径，不会触碰应用存档。")
                .font(.callout)
                .foregroundStyle(.secondary)

            List(confirmDeleteItems) { item in
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(item.name)
                        Text(item.path).font(.caption2).foregroundStyle(.secondary)
                    }
                    Spacer()
                    Text(formatBytes(item.sizeBytes)).font(.caption)
                }
            }
            .frame(height: min(260, CGFloat(confirmDeleteItems.count * 44 + 24)))

            HStack {
                Spacer()
                Button("取消") { confirmDeleteItems = [] }.keyboardShortcut(.cancelAction)
                Button("确认永久删除", role: .destructive) {
                    let targets = confirmDeleteItems
                    confirmDeleteItems = []
                    Task { await executeCleanup(targets) }
                }
                .disabled(store.busy)
            }
        }
        .padding(22)
        .frame(width: 520)
    }

    private func allCandidates(in rep: StorageAnalysisReport) -> [StorageCandidateItem] {
        var seen = Set<String>()
        var list: [StorageCandidateItem] = []
        let combined = rep.largeFiles + rep.duplicateGroups.flatMap { $0 } + rep.downloadLeftovers + rep.orphanedObbs
        for item in combined where seen.insert(item.path).inserted {
            list.append(item)
        }
        return list
    }

    private func runScan() async {
        guard let dev = store.device else { return }
        scanning = true
        defer { scanning = false }
        let installed = Set(store.apps.map(\.packageName))
        do {
            report = try await store.adb.analyzeStorage(device: dev, installedPackages: installed)
            selectedPaths = []
        } catch {
            store.feedback = AppFeedback(kind: .error, title: "存储扫描失败", message: error.localizedDescription)
        }
    }

    private func executeCleanup(_ items: [StorageCandidateItem]) async {
        guard let dev = store.device else { return }
        store.busy = true
        defer { store.busy = false }
        var okCount = 0
        var errs: [String] = []
        do {
            try await store.adb.confirmDevice(dev)
            for item in items {
                do {
                    let safe = try AdbService.validateManagedPath(item.path)
                    try await store.adb.deletePath(serial: dev.serial, remotePath: safe)
                    okCount += 1
                    selectedPaths.remove(item.path)
                } catch {
                    errs.append("\(item.name)：\(error.localizedDescription)")
                }
            }
            store.feedback = AppFeedback(
                kind: errs.isEmpty ? .success : .error,
                title: "清理完成",
                message: "已删除 \(okCount) 项\(errs.isEmpty ? "" : "，失败 \(errs.count) 项")。",
                detail: errs.isEmpty ? nil : errs.joined(separator: "\n")
            )
            await runScan()
            await store.scanDevice()
        } catch {
            store.feedback = AppFeedback(kind: .error, title: "清理已中止", message: error.localizedDescription)
        }
    }
}
