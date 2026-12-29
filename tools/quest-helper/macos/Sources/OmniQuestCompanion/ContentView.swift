import SwiftUI

struct ContentView: View {
    @ObservedObject var store: CompanionStore
    @State private var showErrorDetail = false

    private func wipBannerText(for tab: CompanionTab) -> String? {
        switch tab {
        case .files:
            return "提示：「文件与媒体」尚未完成，部分功能仍在开发完善中。"
        case .remote:
            return "提示：「投屏与互联」尚未完成，部分功能仍在开发与联调中。"
        case .storage:
            return "提示：「存储分析」尚未完成，清理前请务必人工逐项核对。"
        case .backup:
            return "提示：「备份与迁移」尚未完成，且不含系统受限的私有应用存档。"
        case .boost:
            return "提示：「性能调节」仍在验证中，如遇异常请点击「恢复系统默认」。"
        default:
            return nil
        }
    }

    var body: some View {
        NavigationSplitView {
            SidebarView(store: store, host: store.remoteHost)
                .navigationSplitViewColumnWidth(min: 205, ideal: 220, max: 250)
        } detail: {
            VStack(spacing: 0) {
                if let banner = wipBannerText(for: store.selectedTab) {
                    HStack(spacing: 8) {
                        Image(systemName: "info.circle")
                            .foregroundStyle(.orange)
                        Text(banner)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        Spacer()
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 6)
                    .background(Color.orange.opacity(0.08))
                    Divider()
                }
                detailContent
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                statusInset
            }
        }
        .navigationSplitViewStyle(.balanced)
        .sheet(isPresented: $store.noticeSheetOpen) {
            noticeSheet
        }
    }

    @ViewBuilder
    private var detailContent: some View {
        switch store.selectedTab {
        case .overview:
            OverviewView(store: store)
        case .apps:
            AppsView(store: store)
        case .files:
            FilesView(store: store, queue: store.transferQueue)
        case .storage:
            StorageAnalyzerView(store: store)
        case .remote:
            RemoteConnectView(store: store, host: store.remoteHost)
        case .backup:
            BackupView(store: store)
        case .boost:
            OmniBoostView(store: store)
        case .diagnostics:
            DiagnosticsView(store: store)
        }
    }

    @ViewBuilder
    private var statusInset: some View {
        if store.busy, let prog = store.progress {
            VStack(spacing: 0) {
                Divider()
                HStack(spacing: 12) {
                    if let frac = prog.fraction {
                        ProgressView(value: frac)
                            .progressViewStyle(.linear)
                            .frame(width: 140)
                    } else {
                        ProgressView()
                            .controlSize(.small)
                    }
                    Text(prog.label)
                        .font(.callout)
                        .lineLimit(1)
                    Spacer()
                    if store.batchRunning {
                        Button(store.cancelRequested ? "完成当前项后停止" : "取消剩余任务") { store.cancelRequested = true }
                            .disabled(store.cancelRequested)
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
                .background(.bar)
            }
        } else if let fb = store.feedback {
            VStack(spacing: 0) {
                Divider()
                HStack(alignment: .center, spacing: 10) {
                    Image(systemName: feedbackIcon(fb.kind))
                        .foregroundStyle(feedbackColor(fb.kind))
                        .font(.system(size: 14, weight: .semibold))

                    VStack(alignment: .leading, spacing: 1) {
                        Text("\(fb.title)：\(fb.message)")
                            .font(.callout)
                            .lineLimit(2)
                        if let suggestion = fb.suggestion, !suggestion.isEmpty {
                            Text(suggestion)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                    }

                    Spacer()

                    if let detail = fb.detail, !detail.isEmpty {
                        Button("技术详情") {
                            showErrorDetail.toggle()
                        }
                        .controlSize(.small)
                        .popover(isPresented: $showErrorDetail) {
                            ScrollView {
                                Text(detail)
                                    .font(.system(.caption, design: .monospaced))
                                    .textSelection(.enabled)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .padding(12)
                            }
                            .frame(width: 420, height: 180)
                        }
                    }

                    Button {
                        store.feedback = nil
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                    .help("关闭提示")
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 9)
                .background(.bar)
            }
        }
    }

    private func feedbackIcon(_ kind: AppFeedback.Kind) -> String {
        switch kind {
        case .success: return "checkmark.circle.fill"
        case .error: return "exclamationmark.triangle.fill"
        case .info: return "info.circle.fill"
        }
    }

    private func feedbackColor(_ kind: AppFeedback.Kind) -> Color {
        switch kind {
        case .success: return .green
        case .error: return .red
        case .info: return .blue
        }
    }

    private var noticeSheet: some View {
        VStack(spacing: 0) {
            HStack {
                Text("第三方开源组件许可声明 (NOTICE)")
                    .font(.headline)
                Spacer()
                Button("完成") {
                    store.noticeSheetOpen = false
                }
                .keyboardShortcut(.defaultAction)
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 14)

            Divider()

            ScrollView {
                Text(store.noticeText)
                    .font(.system(.caption, design: .monospaced))
                    .foregroundStyle(.secondary)
                    .textSelection(.enabled)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(16)
            }
        }
        .frame(width: 600, height: 440)
    }
}

struct BrowserPlaceholder: View {
    let icon: String
    let title: String
    let subtitle: String

    var body: some View {
        if #available(macOS 14, *) {
            ContentUnavailableView(title, systemImage: icon, description: Text(subtitle))
        } else {
            VStack {
                Label(title, systemImage: icon).font(.headline)
                Text(subtitle).foregroundStyle(.secondary)
            }
        }
    }
}
