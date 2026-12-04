package com.omniquest.app.ui.category

import androidx.compose.runtime.Composable
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.ui.AppManagerContent

/**
 * 应用管理整屏（复用既有 `AppManagerContent`，一级分类「应用 → 全部应用」）。
 */
@Composable
fun AppManagerSection(vm: OmniQuestViewModel) {
    AppManagerContent(vm)
}
