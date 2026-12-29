#!/usr/bin/env python3
"""校验 cleaner-rules 下的所有声明式规则包，并生成带 SHA-256 的 manifest.json。"""
import hashlib
import json
import pathlib
import sys
from datetime import date

ROOT = pathlib.Path(__file__).resolve().parent.parent
RULES_DIR = ROOT / "rules"
MANIFEST_PATH = ROOT / "manifest.json"

FORBIDDEN_TOKENS = ("rm ", "sh ", "adb ", "su ", ";", "&&", "||", "`", "$(", "..")
ALLOWED_ROOTS = {
    "APP_DATA_CACHE", "APP_DATA", "SHARED_STORAGE", "SHARED",
    "SHARED_DOWNLOAD", "OMNILINK_IMPORTED_APPS", "ANDROID_DATA_OBB"
}
ALLOWED_CATEGORIES = {
    "APP_CACHE", "SYSTEM_JUNK", "TEMP_FILES", "LOG_JUNK", "TRANSFER_RESIDUE",
    "QUEST_JUNK", "EMPTY_ITEMS", "UNINSTALL_RESIDUE", "INSTALLER_JUNK",
    "UNKNOWN_FILES", "THUMBNAIL_CACHE"
}
ALLOWED_RISKS = {"SAFE", "REVIEW", "ANALYZE"}


def _check_tokens(label: str, value) -> None:
    text = str(value)
    if any(tok in text for tok in FORBIDDEN_TOKENS):
        raise ValueError(f"{label}: 包含禁止的非声明式字符: {text!r}")
    if isinstance(value, str) and value.startswith("/"):
        raise ValueError(f"{label}: 不允许绝对路径")


def validate_pack(path: pathlib.Path) -> dict:
    raw = path.read_bytes()
    data = json.loads(raw.decode("utf-8"))
    for key in ("id", "name", "version", "updatedAt", "rules"):
        if key not in data:
            raise ValueError(f"{path.name}: 缺少必填字段 {key}")
    seen_ids = set()
    for rule in data["rules"]:
        rid = rule.get("id", "")
        if rid in seen_ids:
            raise ValueError(f"{path.name}: 规则 id 重复: {rid}")
        seen_ids.add(rid)
        if rule.get("root") not in ALLOWED_ROOTS:
            raise ValueError(f"{path.name}/{rid}: 非法逻辑根目录 {rule.get('root')}")
        if rule.get("category") not in ALLOWED_CATEGORIES:
            raise ValueError(f"{path.name}/{rid}: 非法分类 {rule.get('category')}")
        if rule.get("risk") not in ALLOWED_RISKS:
            raise ValueError(f"{path.name}/{rid}: 非法风险等级 {rule.get('risk')}")
        m = rule.get("match", {}) or {}
        if m.get("ownership", "ANY") not in ("INSTALLED", "UNINSTALLED", "ANY"):
            raise ValueError(f"{path.name}/{rid}: 非法 ownership {m.get('ownership')}")
        if int(m.get("minAgeHours", 0)) < 0 or int(m.get("maxSizeBytes", 0)) < 0 or int(m.get("minSizeBytes", 0)) < 0:
            raise ValueError(f"{path.name}/{rid}: 时间/大小阈值不能为负数")
        for key in ("minSizeBytes", "minAgeHours", "maxSizeBytes"):
            if key in m and not isinstance(m[key], int):
                raise ValueError(f"{path.name}/{rid}: {key} 必须为整数")
        fields = [rid, rule.get("root", ""), m.get("pathGlob", "")]
        fields += m.get("pathContains", []) or []
        fields += m.get("excludeGlobs", []) or []
        fields += m.get("underDirNames", []) or []
        fields += m.get("namePatterns", []) or []
        fields += m.get("packageNames", []) or []
        fields += m.get("extensions", []) or []
        for field in fields:
            _check_tokens(f"{path.name}/{rid}", field)
    sha = hashlib.sha256(raw).hexdigest()
    return {
        "id": data["id"],
        "fileName": f"rules/{path.name}",
        "name": data["name"],
        "version": data["version"],
        "sha256": sha,
        "updatedAt": data["updatedAt"],
        "changelog": data.get("changelog", "")
    }


def main() -> int:
    packs = []
    for p in sorted(RULES_DIR.glob("*.json")):
        packs.append(validate_pack(p))
        print(f"[OK] {p.name}")
    manifest = {
        "version": f"v{date.today().strftime('%Y.%m.%d')}",
        "updatedAt": date.today().isoformat(),
        "schemaVersion": 2,
        "revokedRuleIds": [],
        "packs": packs
    }
    MANIFEST_PATH.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"[DONE] 已生成 {MANIFEST_PATH}（共 {len(packs)} 个规则包）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
