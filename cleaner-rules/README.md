# OmniQuest 在线清理规则库维护说明

本目录用于独立维护与发布 OmniQuest 的声明式清理规则。应用发布后，只需更新本目录中的 JSON 规则文件并推送到静态仓库（如 GitHub / 自建 HTTPS 服务器），用户在「清理工具 → 高级设置 → 在线规则库」检查并安装更新后重新扫描即可生效，无需重新打包 APK。

## 目录结构

- `schema/rule.schema.json`：声明式规则协议校验规范
- `rules/*.json`：按领域拆分的规则包（如 `quest_common.json`、`android_common.json`、`omnilink.json` 等）
- `manifest.json`：自动生成的规则清单与各包 SHA-256 校验值
- `tools/validate_and_package.py`：规则安全校验与打包生成 `manifest.json` 脚本

## 安全约束

1. 规则仅允许使用声明式逻辑根目录（`APP_DATA_CACHE`、`SHARED_STORAGE`、`SHARED_DOWNLOAD`、`OMNILINK_IMPORTED_APPS`、`ANDROID_DATA_OBB`），严禁包含任意绝对路径、Shell 命令、ADB 命令或可执行脚本。
2. 客户端内置四级强制保护优先级高于一切在线规则，任何在线规则都无法删除个人媒体、游戏存档或用户忽略名单中的文件。
3. **生产签名私钥严禁提交到公开仓库或客户端代码中**。正式上线签名流程：
   在仓库根目录使用 JDK 21。首次运行前创建仓库外的私有目录，妥善备份密钥。仅把 init 输出的公钥配置行加入 ~/.gradle/gradle.properties 并重新构建应用。未配置公钥的构建只使用内置规则。后续发布沿用同一私钥。
   
```bash
mkdir -p "$HOME/.omniquest-keys"
java cleaner-rules/tools/SignManifest.java init "$HOME/.omniquest-keys/rules.der"
```

## 发布步骤

提高改动的规则包版本号，包文件名应为包 ID 加 .json。客户端仅安装更高版本。

```bash
python3 cleaner-rules/tools/validate_and_package.py
java cleaner-rules/tools/SignManifest.java sign "$HOME/.omniquest-keys/rules.der"
```

将 manifest.json、manifest.sig 与 rules/*.json 一起发布到 HTTPS 服务器。在规则中心填写清单地址。签名覆盖清单原始字节，发布平台不得转换换行符。不要上传私钥。
