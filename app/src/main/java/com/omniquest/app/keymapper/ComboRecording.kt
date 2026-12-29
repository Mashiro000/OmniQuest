package com.omniquest.app.keymapper

internal fun List<Int>.recordComboKey(code: Int): List<Int> =
    if (code in this || size >= 2) this else this + code

internal fun List<Int>.hasCompleteCombo() = distinct().size >= 2

internal fun comboRecordingLabel(keys: List<Int>): String =
    if (keys.isEmpty()) "请按下第一个键"
    else "已录到 ${KeyCodeCatalog.formatTriggerKeys(keys)}，请按另一个键"
