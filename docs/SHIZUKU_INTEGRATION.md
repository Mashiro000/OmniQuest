# OmniQuest 内置 Shizuku

左侧 Shizuku 专区管理内置 Shell 服务、无线调试、应用授权、重启恢复和 Rish。服务由已授权 ADB 启动，使用 OmniQuest APK 中的移植代码运行，无需安装官方管理器。官方管理器可以保留安装，使用第三方客户端时应只运行一个 Shizuku 服务，以免两个服务向同一客户端分发不同的 Binder。

## 服务与授权

- 服务支持 ADB Shell UID 2000，也支持通过设备已经安装的 su 启动 Root 模式。Root 和 Shell 的授权记录分开。支持授权的本机 TCP ADB，以及 Android 11 以上的本机无线配对和 TLS 启动。
- 尝试发现头显自身的无线调试端口，也可手动输入系统显示的配对端口与连接端口。配对码可以从专区输入，也可从有时限的系统通知直接回复；配对码只在提交时使用。配对密钥加密保存，排除 Android 备份和设备迁移。
- 独立的应用授权界面支持始终允许、仅此一次、拒绝及清除决定，支持客户端请求和在列表中主动更改。授权归属绑定 UID、包名和签名，存储与官方管理器隔离。撤销后会断开受影响客户端并移除其 UserService。
- Rish 脚本引用已安装的 OmniQuest APK 和 arm64 原生库。升级 OmniQuest 后须重新导出。Rish 客户端仍由服务根据实际 Android UID 授权。
- 开机恢复是可选尝试，依赖系统保留或重新启用无线调试，以及已经完成本机配对。无 Root 的 Quest 无法保证开机后自动恢复无线调试。
- 旧版客户端、同时运行两个服务、工作资料、Root 模式的真机兼容性以及其他 Quest 型号没有兼容性承诺。

## 来源

- Shizuku 服务端、启动器、无线 ADB 和 Rish 改自 RikkaApps/Shizuku `b844bc491f1790c72328e1a8e5b2349f8978f0ea` 及其 Shizuku-API 子模块。API 与 Provider 13.1.5 由 Maven Central 提供。
- `libadb.so` 与 `librish.so` 取自官方 v13.6.0 APK 的 arm64-v8a 目录。Apache-2.0 与 MIT 授权文本位于 APK `assets/licenses/`。
- 保留 OmniQuest 的应用 ID 和独立的授权存储，不声明上游保留的权限名。客户端发现与第三方 Binder 协议基于上游 API。

[Shizuku 源码](https://github.com/RikkaApps/Shizuku) · [官方原生组件来源](https://github.com/RikkaApps/Shizuku/releases/tag/v13.6.0)

## 验收

Quest 3 上关闭先前由测试启动的官方服务，通过已有 USB ADB 启动 OmniQuest APK 自带的服务。已验证 Binder API 13 / UID 2000、第三方测试 APK 权限从未授权到授权、服务重启后仍授权、清除决定后变回未授权、UI 停止服务、Rish 运行返回 UID 2000。Debug、Release、现有单测和 lint 通过。

未验证头显首次无线配对和 TLS 无线启动，也未在 Root 设备上验证 Root 启停和恢复。验收时系统无线调试处于关闭状态，Horizon OS 把开发者设置入口转到了常规面板。开机恢复、其他第三方应用和不同设备的兼容性也尚未完整测试。

新版在 Quest 3 通过授权列表主动为专用测试 APK 授权，重启其进程后确认 permission=0、uid=2000。设备通知权限与无线调试均处于关闭状态，未验证从头显通知输入配对码的完整流程。
