import AppKit
import SwiftUI
import UniformTypeIdentifiers

private enum LibraryFilter: String, CaseIterable {
    case all = "全部", favorites = "收藏", vr = "VR", ordinary = "普通应用", system = "系统", bundles = "分包与 OBB"
}

private struct Confirmation: Identifiable {
    let id = UUID()
    let target: DeviceInfo
    let jobs: [AppJob]
    var removing: Bool { if case .remove = jobs.first { return true }; return false }
}

struct AppsView: View {
    @ObservedObject var store: CompanionStore
    @AppStorage("oq.library.grid") private var grid = true
    @State private var query = ""
    @State private var selection = Set<String>()
    @State private var order = [KeyPathComparator(\QuestAppItem.displayName, comparator: .localizedStandard)]
    @State private var filter = LibraryFilter.all
    @State private var showInstaller = false
    @State private var detail: QuestAppItem?
    @State private var pending: Confirmation?

    private var visible: [QuestAppItem] {
        let text = query.trimmingCharacters(in: .whitespacesAndNewlines)
        return store.apps.filter { item in
            guard text.isEmpty || item.displayName.localizedStandardContains(text)
                    || item.id.localizedStandardContains(text) else { return false }
            switch filter {
            case .all: return !item.system || store.showSystemApps
            case .favorites: return store.favorites.contains(item.id)
            case .vr: return item.isVR
            case .ordinary: return !item.system && !item.isVR
            case .system: return item.system
            case .bundles: return item.bundle
            }
        }.sorted(using: order)
    }

    var body: some View {
        let rows = visible
        let chosen = rows.filter { selection.contains($0.id) }
        Group {
            if store.device == nil {
                BrowserPlaceholder(icon: "cable.connector", title: "未连接 Meta Quest", subtitle: "连接头显后可管理应用和游戏。")
            } else if store.loadingApps && store.apps.isEmpty {
                ProgressView("正在读取应用与游戏…")
            } else if rows.isEmpty {
                BrowserPlaceholder(icon: filter == .favorites ? "star" : "magnifyingglass",
                    title: filter == .favorites && query.isEmpty ? "还没有收藏" : "没有匹配的应用",
                    subtitle: filter == .favorites ? "右键点按应用，选择「收藏」。" : "试试其他关键词或更改筛选条件。")
            } else if grid {
                AppGrid(items: rows, favorites: store.favorites, selected: $selection,
                        commands: commands, perform: perform)
            } else {
                browserTable(rows)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .onDrop(of: [.fileURL], isTargeted: nil, perform: handleDrop)
        .navigationTitle("应用与游戏")
        .navigationSubtitle(subtitle(count: rows.count, selected: chosen.count))
        .searchable(text: $query, placement: .toolbar, prompt: "搜索名称或包名")
        .toolbar {
            ToolbarItem(placement: .automatic) {
                Picker("显示方式", selection: $grid) {
                    Image(systemName: "square.grid.2x2").tag(true).accessibilityLabel("网格")
                    Image(systemName: "list.bullet").tag(false).accessibilityLabel("列表")
                }
                .pickerStyle(.segmented)
                .help("网格或列表")
            }
            ToolbarItem(placement: .automatic) {
                Menu {
                    Picker("筛选", selection: $filter) {
                        ForEach(LibraryFilter.allCases, id: \.self) { item in
                            Text(item.rawValue).tag(item)
                        }
                    }.pickerStyle(.inline)
                    Divider()
                    Toggle("包含系统应用", isOn: $store.showSystemApps)
                    sortMenu
                } label: {
                    Label("筛选与排序", systemImage: filter == .all ? "line.3.horizontal.decrease.circle" : "line.3.horizontal.decrease.circle.fill")
                }
                .help("筛选与排序")
            }
            ToolbarItemGroup(placement: .primaryAction) {
                Menu {
                    Button("选择安装包…") { pickPackages() }
                        .disabled(store.device == nil || store.busy)
                    Button("安装 OmniQuest 正式版…") { showInstaller = true }
                } label: { Label("安装应用", systemImage: "plus") }
                .help("安装本地应用或 OmniQuest 正式版")
                Button { perform(.details, chosen) } label: {
                    Label("显示简介", systemImage: "info.circle")
                }
                .help("显示简介")
                .keyboardShortcut("i", modifiers: .command)
                .disabled(chosen.count != 1 || store.busy)
                Menu {
                    actions(chosen)
                    if !chosen.isEmpty { Divider() }
                    Button("刷新应用列表") { Task { await store.loadApps() } }
                        .disabled(store.device == nil || store.busy || store.loadingApps)
                } label: { Label("操作", systemImage: "ellipsis.circle") }
                .help("对所选项目执行操作或刷新列表")
            }
        }
        .sheet(isPresented: $showInstaller) {
            VStack(alignment: .trailing, spacing: 0) {
                installer
                Button("完成") { showInstaller = false }
                    .keyboardShortcut(.cancelAction).padding()
            }
        }
        .onChange(of: filter) { value in
            if value == .system { store.showSystemApps = true }
        }
        .onChange(of: store.showSystemApps) { value in
            if !value && filter == .system { filter = .all }
            Task { await store.loadApps() }
        }
        .onAppear { if !store.loadingApps { Task { await store.loadApps() } } }
        .onChange(of: rows.map(\.id)) { ids in selection.formIntersection(ids) }
        .onChange(of: store.device?.appScope) { _ in selection = []; detail = nil; pending = nil }
        .sheet(item: $detail) { app in
            AppInfoView(app: store.apps.first { $0.id == app.id } ?? app,
                        favorite: store.favorites.contains(app.id)) { store.toggleFavorite([app]) }
        }
        .sheet(item: $pending) { request in
            confirmSheet(request)
        }
    }

    private func subtitle(count: Int, selected: Int) -> String {
        guard store.device != nil else { return "未连接头显" }
        if selected > 0 { return "已选 \(selected) 项，共 \(count) 项" }
        let status = store.loadingApps ? " · 正在更新" : ""
        return (filter == .all ? "" : "\(filter.rawValue) · ") + "\(count) 个项目" + status
    }

    private var sortMenu: some View {
        Menu {
            Button("名称") { order = [KeyPathComparator(\.displayName, comparator: .localizedStandard)] }
            Button("安装时间") { order = [KeyPathComparator(\.installed, order: .reverse)] }
            Button("更新时间") { order = [KeyPathComparator(\.updated, order: .reverse)] }
            Button("安装包大小") { order = [KeyPathComparator(\.bytes, order: .reverse)] }
            Button("包名") { order = [KeyPathComparator(\.packageName)] }
            Divider()
            Button("反向排序") {
                if !order.isEmpty { order[0].order = order[0].order == .forward ? .reverse : .forward }
            }
        } label: { Label("排序", systemImage: "arrow.up.arrow.down") }
    }

    private func browserTable(_ rows: [QuestAppItem]) -> some View {
        Table(rows, selection: $selection, sortOrder: $order) {
            TableColumn("名称", value: \.displayName) { app in
                HStack {
                    AppPicture(app: app, size: 24)
                    Text(app.displayName)
                    if store.favorites.contains(app.id) { Image(systemName: "star.fill").foregroundStyle(.yellow) }
                }
            }.width(min: 135, ideal: 215)
            TableColumn("包名", value: \.packageName).width(min: 100, ideal: 220)
            TableColumn("版本", value: \.versionText).width(min: 55, ideal: 85)
            TableColumn("大小", value: \.bytes) { Text($0.sizeText) }.width(min: 60, ideal: 85)
            TableColumn("类型", value: \.kind).width(60)
        }
        .contextMenu(forSelectionType: String.self) { ids in
            actions(rows.filter { ids.contains($0.id) })
        } primaryAction: { ids in
            if let app = rows.first(where: { ids.contains($0.id) }), ids.count == 1 { perform(.launch, [app]) }
        }
    }

    private func commands(_ items: [QuestAppItem]) -> [LibraryCommand] {
        guard !items.isEmpty, !store.busy else { return [] }
        var options: [LibraryCommand] = items.count == 1 ? [.details, .launch, .stop] : []
        if items.count == 1 && items[0].isOmniQuest { options.append(.mappings) }
        options += [items.allSatisfy { store.favorites.contains($0.id) } ? .unfavorite : .favorite, .copy]
        if items.allSatisfy({ $0.updated > 0 }) { options.append(.export) }
        if items.allSatisfy(\.canUninstall) { options.append(.uninstall) }
        return options
    }

    @ViewBuilder private func actions(_ items: [QuestAppItem]) -> some View {
        ForEach(commands(items), id: \.self) { command in
            Button(command.rawValue, role: command == .uninstall ? .destructive : nil) { perform(command, items) }
        }
    }

    private func perform(_ command: LibraryCommand, _ items: [QuestAppItem]) {
        guard let first = items.first, let device = store.device, commands(items).contains(command) else { return }
        switch command {
        case .details: detail = first
        case .launch: Task { await store.launchApp(first) }
        case .stop: Task { await store.forceStop(first.id) }
        case .mappings: Task { await store.pauseKeyMappings() }
        case .favorite, .unfavorite: store.toggleFavorite(items)
        case .copy:
            NSPasteboard.general.clearContents()
            NSPasteboard.general.setString(items.map(\.id).joined(separator: "\n"), forType: .string)
        case .uninstall:
            pending = Confirmation(target: device, jobs: items.map(AppJob.remove))
        case .export:
            let panel = NSOpenPanel()
            panel.canChooseDirectories = true
            panel.canChooseFiles = false
            panel.canCreateDirectories = true
            panel.prompt = "导出"
            panel.message = "将导出安装包和可读的 OBB，不含存档。分包会合并归档为 APKS，不覆盖同名文件。"
            if panel.runModal() == .OK, let folder = panel.url {
                Task { await store.runBatch(items.map { .export($0, folder) }, on: device) }
            }
        }
    }

    private func confirmSheet(_ request: Confirmation) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("\(request.jobs[0].verb) \(request.jobs.count) 项 · \(request.target.friendlyModel)").font(.title2)
            Text(request.removing ? "将卸载以下应用并清除当前用户的本地应用数据。此操作无法撤销。"
                 : "请仅安装来自可信来源的文件。安装同包名应用可能更新现有版本。OmniQuest 将单独校验正式版签名。")
            List(request.jobs.indices, id: \.self) { index in
                let job = request.jobs[index]
                if case .remove(let item) = job {
                    HStack {
                        AppPicture(app: item, size: 28)
                        VStack(alignment: .leading) {
                            Text(item.displayName)
                            Text(item.id).foregroundStyle(.secondary).font(.caption)
                        }
                    }
                } else { Label(job.name, systemImage: "shippingbox") }
            }.frame(height: min(300, CGFloat(request.jobs.count * 46 + 16)))
            HStack {
                Spacer()
                Button("取消") { pending = nil }.keyboardShortcut(.cancelAction)
                Button(request.jobs[0].verb, role: request.removing ? .destructive : nil) {
                    pending = nil
                    Task { await store.runBatch(request.jobs, on: request.target) }
                }.disabled(store.busy)
            }
        }.padding(22).frame(width: 480)
    }

    private func pickPackages() {
        guard let dev = store.device else { return }
        let panel = NSOpenPanel()
        panel.allowedContentTypes = ["apk","apks","xapk","apkm"].compactMap { UTType(filenameExtension: $0) }
        panel.allowsMultipleSelection = true
        if panel.runModal() == .OK { pending = Confirmation(target: dev, jobs: panel.urls.map(AppJob.install)) }
    }

    private func handleDrop(_ providers: [NSItemProvider]) -> Bool {
        guard let dev = store.device, !store.busy, !providers.isEmpty else { return false }
        Task { @MainActor in
            var urls: [URL] = []
            for provider in providers {
                if let data = try? await provider.loadItem(forTypeIdentifier: UTType.fileURL.identifier) as? Data,
                   let url = URL(dataRepresentation: data, relativeTo: nil) { urls.append(url) }
            }
            if !urls.isEmpty && dev.appScope == store.device?.appScope {
                pending = Confirmation(target: dev, jobs: urls.map(AppJob.install))
            }
        }
        return true
    }
    private var installer: some View {
        Form {
            Section("OmniQuest 正式版安装") {
                HStack {
                    Picker("正式版版本", selection: $store.selectedTag) {
                        if store.releases.isEmpty {
                            Text(store.loadingVersions ? "正在读取版本…" : "暂无可用版本").tag("")
                        }
                        ForEach(Array(store.releases.enumerated()), id: \.element.id) { index, rel in
                            Text("\(rel.tagName)\(index == 0 ? "（最新）" : "")\(rel.blockedReason.map { " · \($0)" } ?? "")")
                                .tag(rel.tagName)
                        }
                    }
                    .disabled(store.busy || store.loadingVersions || store.releases.isEmpty)
                    Button {
                        Task { await store.loadReleases() }
                    } label: {
                        Image(systemName: "arrow.clockwise")
                    }
                    .help("刷新 GitHub 正式版列表")
                    .disabled(store.loadingVersions || store.busy)
                    Button("复制网盘链接") {
                        store.copyPanMirrorLink()
                    }
                    .help("GitHub 下载较慢时，复制小飞机网盘链接到剪贴板并粘贴至浏览器下载")
                    Button("安装正式版") {
                        showInstaller = false
                        Task { await store.installSelectedRelease() }
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(store.device == nil || store.selectedRelease?.isInstallable != true || store.busy)
                }
                if let verErr = store.versionError {
                    LabeledContent("版本读取提示") {
                        Text(verErr)
                            .foregroundStyle(.orange)
                    }
                }
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("安装本地 APK")
                        Text("从电脑选择已下载的正式版安装包，或直接将 .apk 文件拖入此窗口")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    Button("选择 APK…") {
                        showInstaller = false
                        pickPackages()
                    }
                    .disabled(store.device == nil || store.busy)
                }
            }
        }
        .formStyle(.grouped)
        .frame(width: 540, height: 235)
    }

}

private struct AppPicture: View {
    let app: QuestAppItem
    let size: CGFloat
    var body: some View {
        Group {
            if let url = app.iconURL, let image = NSImage(contentsOf: url) {
                Image(nsImage: image).resizable().scaledToFit()
            } else {
                Image(systemName: app.fallbackIcon).resizable().scaledToFit().foregroundStyle(.secondary)
            }
        }.frame(width: size, height: size).accessibilityHidden(true)
    }
}

private struct AppInfoView: View {
    let app: QuestAppItem
    let favorite: Bool
    let toggle: () -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(spacing: 14) {
            AppPicture(app: app, size: 78)
            Text(app.displayName).font(.title2).textSelection(.enabled)
            Form {
                LabeledContent("包名") { Text(app.id).textSelection(.enabled) }
                LabeledContent("类别", value: app.kind)
                LabeledContent("版本", value: app.versionText)
                LabeledContent("首次安装", value: app.dateText(app.installed))
                LabeledContent("上次更新", value: app.dateText(app.updated))
                LabeledContent("安装包大小", value: app.sizeText)
                LabeledContent("APK 文件", value: "\(app.paths.count) 个")
                LabeledContent("OBB 扩展文件", value: app.obbReadable ? "\(app.obb.count) 个" : "未知")
            }
            Divider()
            HStack {
                Button(favorite ? "取消收藏" : "收藏", action: toggle)
                Spacer()
                Button("完成") { dismiss() }.keyboardShortcut(.defaultAction)
            }
        }.padding(24).frame(width: 455)
    }
}
