import SwiftUI

struct OmniBoostView: View {
    @ObservedObject var store: CompanionStore
    @State private var probe: BoostCapabilityProbe?
    @State private var originalProbe: BoostCapabilityProbe?
    @State private var metrics: LivePerformanceMetrics?
    @State private var loading = false

    @State private var selectedProfilePkg = "GLOBAL"
    @State private var textureWidthText = ""
    @State private var textureHeightText = ""
    @State private var refreshRateHz = 0 // 0 = 不更改
    @State private var cpuLevel = -1 // -1 = 不更改
    @State private var gpuLevel = -1
    @State private var ffrLevel = -1
    @State private var dynamicFfr = false
    @State private var stayOnWhilePlugged = false
    @State private var screenOffMinutes = 3

    @State private var savedProfiles: [BoostProfileDraft] = []
    private let profilesKey = "oq.boost.profiles.v1"

    var body: some View {
        Group {
            if store.device == nil {
                BrowserPlaceholder(icon: "gauge.with.dots.needle.67percent", title: "未连接 Meta Quest", subtitle: "连接头显后可探测 OmniBoost 能力、调节渲染分辨率、刷新率、CPU/GPU 与注视点渲染。")
            } else {
                Form {
                    capabilityAndLiveSection
                    tuningSection
                    powerSection
                    savedProfilesSection
                }
                .formStyle(.grouped)
            }
        }
        .navigationTitle("性能调节 (OmniBoost)")
        .navigationSubtitle(store.device.map { store.displayName(for: $0) } ?? "未连接头显")
        .toolbar {
            ToolbarItemGroup(placement: .primaryAction) {
                Button("恢复系统默认") {
                    Task { await restoreDefaults() }
                }
                .disabled(store.device == nil || store.busy)

                Button {
                    Task { await refreshProbeAndMetrics() }
                } label: {
                    Label("刷新回读", systemImage: "arrow.clockwise")
                }
                .disabled(store.device == nil || loading)
            }
        }
        .onAppear {
            loadSavedProfiles()
            if store.device != nil { Task { await refreshProbeAndMetrics() } }
        }
        .onChange(of: store.device?.appScope) { _ in
            probe = nil
            originalProbe = nil
            metrics = nil
            if store.device != nil { Task { await refreshProbeAndMetrics() } }
        }
    }

    private var capabilityAndLiveSection: some View {
        Section("实时状态与原始值回读（未知项保持未知，不模拟指标）") {
            if let m = metrics {
                LabeledContent("电池与温度") {
                    let batt = m.batteryLevel.map { "\($0)%" } ?? "未知"
                    let temp = m.batteryTempC.map { String(format: "%.1f °C", $0) } ?? "未知"
                    Text("\(batt) · \(temp)").foregroundStyle(.secondary)
                }
                if let avail = m.availRamBytes, let total = m.totalRamBytes {
                    LabeledContent("可用内存", value: "\(formatBytes(avail)) / \(formatBytes(total))")
                }
            }
            if let p = probe {
                LabeledContent("当前渲染分辨率", value: "\(p.currentTextureWidth) × \(p.currentTextureHeight)")
                LabeledContent("当前刷新率", value: p.currentRefreshRate)
                LabeledContent("当前 CPU / GPU 档位", value: "CPU: \(p.currentCpuLevel) · GPU: \(p.currentGpuLevel)")
                LabeledContent("注视点渲染 (FFR)", value: "等级: \(p.currentFfrLevel) · 动态: \(p.currentDynamicFfr)")
                if let orig = originalProbe {
                    Text("已记录连接初始值：分辨率 \(orig.currentTextureWidth)×\(orig.currentTextureHeight)，刷新率 \(orig.currentRefreshRate)")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                ForEach(p.notes, id: \.self) { note in
                    Text(note).font(.caption).foregroundStyle(.secondary)
                }
            } else if loading {
                ProgressView("正在探测头显参数与权限能力…")
            }
        }
    }

    private var tuningSection: some View {
        Section("渲染分辨率、刷新率与 CPU/GPU 调节") {
            Picker("目标应用配置", selection: $selectedProfilePkg) {
                Text("全局临时覆写").tag("GLOBAL")
                ForEach(store.apps.filter { !$0.system }) { app in
                    Text("\(app.displayName) (\(app.packageName))").tag(app.packageName)
                }
            }

            HStack {
                TextField("单眼宽度（如 2048，留空不变）", text: $textureWidthText)
                    .textFieldStyle(.roundedBorder)
                Text("×")
                TextField("单眼高度（如 2208，留空不变）", text: $textureHeightText)
                    .textFieldStyle(.roundedBorder)
            }

            Picker("刷新率 (Hz)", selection: $refreshRateHz) {
                Text("不更改").tag(0)
                ForEach([72, 80, 90, 120], id: \.self) { hz in
                    Text("\(hz) Hz").tag(hz)
                }
            }

            Picker("CPU 性能档位", selection: $cpuLevel) {
                Text("不更改").tag(-1)
                ForEach(0...5, id: \.self) { lvl in Text("档位 \(lvl)").tag(lvl) }
            }

            Picker("GPU 性能档位", selection: $gpuLevel) {
                Text("不更改").tag(-1)
                ForEach(0...5, id: \.self) { lvl in Text("档位 \(lvl)").tag(lvl) }
            }

            Picker("注视点渲染 (FFR)", selection: $ffrLevel) {
                Text("不更改").tag(-1)
                Text("0 - 关闭").tag(0)
                Text("1 - 低").tag(1)
                Text("2 - 中").tag(2)
                Text("3 - 高").tag(3)
                Text("4 - 极高").tag(4)
            }

            Toggle("开启动态注视点渲染 (Dynamic FFR)", isOn: $dynamicFfr)

            HStack(spacing: 10) {
                Button("应用到头显") {
                    Task { await applyCurrentDraft() }
                }
                .buttonStyle(.borderedProminent)
                .disabled(store.device == nil || store.busy)

                Button("保存为按游戏预设") {
                    saveCurrentDraft()
                }
            }
        }
    }

    private var powerSection: some View {
        Section("保持唤醒与息屏设置") {
            Toggle("充电时保持唤醒（stay_on_while_plugged_in）", isOn: $stayOnWhilePlugged)
            Stepper("自动息屏时间：\(screenOffMinutes) 分钟", value: $screenOffMinutes, in: 1...60)
            Button("应用唤醒与息屏设置") {
                Task { await applyPowerSettings() }
            }
            .disabled(store.device == nil || store.busy)
        }
    }

    private var savedProfilesSection: some View {
        Section("已保存的按游戏预设（\(savedProfiles.count)）") {
            if savedProfiles.isEmpty {
                Text("暂无保存预设。头显端 OmniBoost 仍可独立管理并自动按游戏应用配置。")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            } else {
                ForEach(savedProfiles) { prof in
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(prof.label)
                            Text(profileSummary(prof)).font(.caption).foregroundStyle(.secondary)
                        }
                        Spacer()
                        Button("应用") {
                            Task { await applyProfile(prof) }
                        }
                        .controlSize(.small)
                        .disabled(store.device == nil || store.busy)
                        Button("删除", role: .destructive) {
                            savedProfiles.removeAll { $0.id == prof.id }
                            persistProfiles()
                        }
                        .controlSize(.small)
                    }
                }
            }
        }
    }

    private func currentDraft() -> BoostProfileDraft {
        let label = selectedProfilePkg == "GLOBAL"
            ? "全局预设"
            : (store.apps.first { $0.packageName == selectedProfilePkg }?.displayName ?? selectedProfilePkg)
        return BoostProfileDraft(
            packageName: selectedProfilePkg,
            label: label,
            textureWidth: Int(textureWidthText),
            textureHeight: Int(textureHeightText),
            refreshRateHz: refreshRateHz > 0 ? refreshRateHz : nil,
            cpuLevel: cpuLevel >= 0 ? cpuLevel : nil,
            gpuLevel: gpuLevel >= 0 ? gpuLevel : nil,
            ffrLevel: ffrLevel >= 0 ? ffrLevel : nil,
            dynamicFfr: ffrLevel >= 0 ? dynamicFfr : nil
        )
    }

    private func profileSummary(_ p: BoostProfileDraft) -> String {
        var parts: [String] = []
        if let w = p.textureWidth, let h = p.textureHeight { parts.append("\(w)×\(h)") }
        if let hz = p.refreshRateHz { parts.append("\(hz)Hz") }
        if let c = p.cpuLevel { parts.append("CPU \(c)") }
        if let g = p.gpuLevel { parts.append("GPU \(g)") }
        if let f = p.ffrLevel { parts.append("FFR \(f)") }
        return parts.isEmpty ? "默认参数" : parts.joined(separator: " · ")
    }

    private func refreshProbeAndMetrics() async {
        guard let dev = store.device else { return }
        loading = true
        defer { loading = false }
        do {
            let p = try await store.adb.probeBoostCapabilities(device: dev)
            probe = p
            if originalProbe == nil { originalProbe = p }
            metrics = try await store.adb.readLiveMetrics(device: dev)
        } catch {
            store.feedback = AppFeedback(kind: .error, title: "探测失败", message: error.localizedDescription)
        }
    }

    private func applyCurrentDraft() async {
        await applyProfile(currentDraft())
    }

    private func applyProfile(_ draft: BoostProfileDraft) async {
        guard let dev = store.device else { return }
        store.busy = true
        defer { store.busy = false }
        do {
            let msg = try await store.adb.applyBoostProfile(device: dev, profile: draft)
            store.feedback = AppFeedback(kind: .success, title: "性能参数已应用", message: msg)
            await refreshProbeAndMetrics()
        } catch {
            store.feedback = AppFeedback(kind: .error, title: "应用失败", message: error.localizedDescription)
        }
    }

    private func restoreDefaults() async {
        guard let dev = store.device else { return }
        store.busy = true
        defer { store.busy = false }
        do {
            let msg = try await store.adb.restoreBoostDefaults(device: dev)
            store.feedback = AppFeedback(kind: .success, title: "已恢复默认", message: msg)
            await refreshProbeAndMetrics()
        } catch {
            store.feedback = AppFeedback(kind: .error, title: "恢复失败", message: error.localizedDescription)
        }
    }

    private func applyPowerSettings() async {
        guard let dev = store.device else { return }
        store.busy = true
        defer { store.busy = false }
        do {
            let msg = try await store.adb.setDisplayPowerSettings(
                device: dev,
                stayOnWhilePlugged: stayOnWhilePlugged,
                screenOffTimeoutMs: screenOffMinutes * 60 * 1000
            )
            store.feedback = AppFeedback(kind: .success, title: "电源设置已更新", message: msg)
            await refreshProbeAndMetrics()
        } catch {
            store.feedback = AppFeedback(kind: .error, title: "更新失败", message: error.localizedDescription)
        }
    }

    private func saveCurrentDraft() {
        let draft = currentDraft()
        savedProfiles.removeAll { $0.id == draft.id }
        savedProfiles.insert(draft, at: 0)
        persistProfiles()
        store.feedback = AppFeedback(kind: .success, title: "预设已保存", message: "已保存「\(draft.label)」的性能配置。")
    }

    private func loadSavedProfiles() {
        guard let data = UserDefaults.standard.data(forKey: profilesKey),
              let list = try? JSONDecoder().decode([BoostProfileDraft].self, from: data) else { return }
        savedProfiles = list
    }

    private func persistProfiles() {
        if let data = try? JSONEncoder().encode(savedProfiles) {
            UserDefaults.standard.set(data, forKey: profilesKey)
        }
    }
}
