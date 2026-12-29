import AppKit
import SwiftUI

struct BackupView: View {
    @ObservedObject var store: CompanionStore
    @State private var includeApks = true
    @State private var includeConfig = true
    @State private var incrementalMode = true
    @State private var lastManifest: BackupManifest?
    @State private var restoreDir: URL?
    @State private var dryRunManifest: BackupManifest?
    @State private var dryRunItems: [RestoreDryRunItem] = []
    @State private var selectedRestoreIDs = Set<UUID>()

    var body: some View {
        Form {
            backupSection
            if let manifest = lastManifest {
                lastBackupSummarySection(manifest)
            }
            restoreSection
        }
        .formStyle(.grouped)
        .navigationTitle("备份与迁移")
        .navigationSubtitle(store.device.map { store.displayName(for: $0) } ?? "未连接头显")
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                Button {
                    Task { await store.loadApps() }
                } label: {
                    Label("刷新应用列表", systemImage: "arrow.clockwise")
                }
                .disabled(store.device == nil || store.loadingApps || store.busy)
            }
        }
    }

    private var backupSection: some View {
        Section {
            Toggle("导出 APK / 分包与可读 OBB", isOn: $includeApks)
            Toggle("同步备份头显可读的 OmniQuest 配置导出文件", isOn: $includeConfig)
            Toggle("增量备份（版本与 SHA-256 未变时自动跳过）", isOn: $incrementalMode)

            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("创建备份或应用清单快照")
                    Text("当前已识别 \(store.apps.filter { !$0.system }.count) 个用户应用。不会将 APK 导出称为完整游戏存档备份。")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Button("选择目录并开始备份…") {
                    startBackup()
                }
                .buttonStyle(.borderedProminent)
                .disabled(store.device == nil || store.busy)
            }
        } header: {
            Text("备份与换机快照")
        } footer: {
            Text("系统会记录设备型号、版本、SHA-256 校验值、跳过项及受权限限制未能读取的目录（如 Android/data 私有存档）。")
        }
    }

    private func lastBackupSummarySection(_ m: BackupManifest) -> some View {
        Section("最近一次备份结果") {
            LabeledContent("来源设备", value: "\(m.sourceDeviceModel) (User \(m.sourceUser))")
            LabeledContent("包含应用条目", value: "\(m.apps.count) 项")
            if !m.skippedItems.isEmpty {
                DisclosureGroup("跳过项（\(m.skippedItems.count)）") {
                    ForEach(m.skippedItems, id: \.self) { Text($0).font(.caption).foregroundStyle(.secondary) }
                }
            }
            if !m.inaccessibleItems.isEmpty {
                DisclosureGroup("不可访问项说明（\(m.inaccessibleItems.count)）") {
                    ForEach(m.inaccessibleItems, id: \.self) { Text($0).font(.caption).foregroundStyle(.orange) }
                }
            }
        }
    }

    private var restoreSection: some View {
        Section {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("从备份目录恢复或迁移到当前头显")
                    Text("先执行预演（Dry-Run），逐项校验 SHA-256、签名、分包 ABI 兼容性与 OBB 冲突，确认后再写入。")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Button("选择备份目录并预演…") {
                    pickBackupAndDryRun()
                }
                .disabled(store.device == nil || store.busy)
            }

            if let manifest = dryRunManifest {
                LabeledContent("备份来源", value: "\(manifest.sourceDeviceModel) · \(manifest.createdAtISO)")
                ForEach(dryRunItems) { item in
                    HStack(spacing: 10) {
                        Toggle("", isOn: Binding(
                            get: { selectedRestoreIDs.contains(item.id) },
                            set: { on in
                                if on { selectedRestoreIDs.insert(item.id) }
                                else { selectedRestoreIDs.remove(item.id) }
                            }
                        ))
                        .labelsHidden()
                        .toggleStyle(.checkbox)
                        .disabled(!item.canInstall)

                        VStack(alignment: .leading, spacing: 2) {
                            Text(item.label)
                            Text("\(item.packageName) · \(item.detail)")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        Spacer()
                        Text(item.status)
                            .font(.caption)
                            .foregroundStyle(item.canInstall ? .green : .orange)
                    }
                }

                HStack {
                    Spacer()
                    Button("恢复所选 \(selectedRestoreIDs.count) 项") {
                        Task { await executeSelectedRestore() }
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(selectedRestoreIDs.isEmpty || store.device == nil || store.busy)
                }
            }
        } header: {
            Text("恢复与换机迁移（先预演再确认）")
        } footer: {
            Text("恢复不会覆盖头显上已存在的同名 OBB 文件；如存在多变体分包，会自动按当前头显 ABI 选取兼容分包。")
        }
    }

    private func startBackup() {
        guard let dev = store.device else { return }
        let panel = NSOpenPanel()
        panel.canChooseFiles = false
        panel.canChooseDirectories = true
        panel.canCreateDirectories = true
        panel.prompt = "备份到此目录"
        guard panel.runModal() == .OK, let dir = panel.url else { return }

        Task {
            if store.apps.isEmpty { await store.loadApps() }
            store.busy = true
            store.progress = ProgressState(label: "正在准备备份…", fraction: 0)
            defer { store.busy = false; store.progress = nil }
            do {
                let manifest = try await store.adb.createBackup(
                    device: dev,
                    apps: store.apps,
                    destinationDir: dir,
                    includeApks: includeApks,
                    includeReadableConfig: includeConfig,
                    incremental: incrementalMode
                ) { text, frac in
                    Task { @MainActor in
                        store.progress = ProgressState(label: text, fraction: frac)
                    }
                }
                lastManifest = manifest
                store.feedback = AppFeedback(
                    kind: .success,
                    title: "备份完成",
                    message: "已生成 manifest.json，共记录 \(manifest.apps.count) 个应用。"
                )
            } catch {
                store.feedback = AppFeedback(kind: .error, title: "备份失败", message: error.localizedDescription)
            }
        }
    }

    private func pickBackupAndDryRun() {
        guard let dev = store.device else { return }
        let panel = NSOpenPanel()
        panel.canChooseFiles = false
        panel.canChooseDirectories = true
        panel.prompt = "选择备份目录"
        guard panel.runModal() == .OK, let dir = panel.url else { return }

        Task {
            store.busy = true
            store.progress = ProgressState(label: "正在执行恢复预演（校验签名与分包兼容性）…", fraction: nil)
            defer { store.busy = false; store.progress = nil }
            do {
                let (manifest, items) = try await store.adb.dryRunRestoreBackup(device: dev, backupDir: dir)
                restoreDir = dir
                dryRunManifest = manifest
                dryRunItems = items
                selectedRestoreIDs = Set(items.filter { $0.canInstall && $0.status == "可恢复安装" }.map(\.id))
                store.feedback = AppFeedback(kind: .info, title: "恢复预演完成", message: "请核对每项兼容性与签名状态后再点击恢复。")
            } catch {
                store.feedback = AppFeedback(kind: .error, title: "预演失败", message: error.localizedDescription)
            }
        }
    }

    private func executeSelectedRestore() async {
        guard let dev = store.device, let dir = restoreDir else { return }
        let chosen = dryRunItems.filter { selectedRestoreIDs.contains($0.id) && !$0.archiveFile.isEmpty }
        let urls = chosen.map { dir.appendingPathComponent($0.archiveFile) }
        await store.runBatch(urls.map(AppJob.install), on: dev)
    }
}
