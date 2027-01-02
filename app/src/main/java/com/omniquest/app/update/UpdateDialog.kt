package com.omniquest.app.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.BuildConfig
import com.omniquest.app.OmniQuestViewModel
import dev.questui.QuestPromptAction
import dev.questui.QuestTheme
import dev.questui.configureQuestGlass
import java.util.UUID

private val UpdateGlassBg = Color(0xFF959595).copy(alpha = 0.25f)
private val UpdateCardBg = Color.Black.copy(alpha = 0.22f)
private val UpdateLabelColor = Color(0xF5FFFFFF)
private val UpdateSecondaryColor = Color(0xB8FFFFFF)
private val UpdateAccentColor = Color(0xFF5AC8FA)
private val UpdateDividerColor = Color.White.copy(alpha = 0.19f)

/**
 * 监听到新版本后，以 Horizon OS 独立玻璃窗口弹出 [UpdatePromptWindow]，
 * 展示清晰版本号与完整更新日志；点击「立即下载」直接跳转浏览器前往 GitHub Release 页面。
 */
@Composable
internal fun UpdateDialog(vm: OmniQuestViewModel) {
    val result by vm.updateChecker.availableUpdate.collectAsState()
    val update = result ?: return
    val context = LocalContext.current

    LaunchedEffect(update.tag, update.releaseUrl) {
        UpdatePromptWindow.launch(context, update)
        vm.updateChecker.dismiss()
    }
}

class UpdatePromptWindow : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val tag = intent.getStringExtra(EXTRA_TAG)?.takeIf { it.isNotBlank() } ?: return finishAndRemoveTask()
        val releaseUrl = intent.getStringExtra(EXTRA_RELEASE_URL)?.takeIf { it.isNotBlank() }
            ?: "$GITHUB_REPOSITORY_URL/releases/tag/$tag"
        val releaseName = intent.getStringExtra(EXTRA_RELEASE_NAME).orEmpty()
        val changelog = intent.getStringExtra(EXTRA_CHANGELOG).orEmpty()
        val publishedAt = intent.getStringExtra(EXTRA_PUBLISHED_AT).orEmpty()

        configureQuestGlass()
        setContent {
            BackHandler { finishAndRemoveTask() }
            val lines = remember(changelog) { parseChangelogLines(changelog) }
            val currentVersion = remember { BuildConfig.VERSION_NAME.removeSuffix("-debug") }
            val targetVersion = remember(tag) { if (tag.startsWith("v", ignoreCase = true)) tag else "v$tag" }

            QuestTheme {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(UpdateGlassBg)
                        .systemBarsPadding()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        // 顶部图标与标题
                        Box(
                            Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .background(UpdateAccentColor.copy(alpha = 0.22f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.SystemUpdate,
                                contentDescription = null,
                                tint = UpdateAccentColor,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = if (releaseName.isNotBlank() && releaseName != tag) {
                                "发现新版本 · $releaseName"
                            } else {
                                "发现新版本"
                            },
                            color = UpdateLabelColor,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(8.dp))

                        // 当前版本 → 新版本清晰对比胶囊
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.White.copy(alpha = 0.12f))
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "当前 v$currentVersion",
                                color = UpdateSecondaryColor,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "→",
                                color = UpdateAccentColor,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "最新 $targetVersion",
                                color = UpdateAccentColor,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (publishedAt.isNotBlank()) {
                                Text(
                                    text = "· $publishedAt",
                                    color = UpdateSecondaryColor.copy(alpha = 0.78f),
                                    fontSize = 12.sp
                                )
                            }
                        }

                        Spacer(Modifier.height(14.dp))

                        // 可滚动的更新日志区
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .clip(RoundedCornerShape(18.dp))
                                .background(UpdateCardBg)
                                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(18.dp))
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                        ) {
                            Text(
                                text = "更新日志",
                                color = UpdateLabelColor,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(8.dp))
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (lines.isEmpty()) {
                                    Text(
                                        text = "暂无更新日志说明，点击下方「立即下载」可前往 GitHub Release 页面查看详情并下载安装包。",
                                        color = UpdateSecondaryColor,
                                        fontSize = 13.sp,
                                        lineHeight = 20.sp
                                    )
                                } else {
                                    lines.forEach { entry ->
                                        when (entry) {
                                            is ChangelogLine.Heading -> {
                                                Spacer(Modifier.height(4.dp))
                                                Text(
                                                    text = entry.text,
                                                    color = UpdateLabelColor,
                                                    fontSize = 14.sp,
                                                    lineHeight = 20.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                            is ChangelogLine.Bullet -> {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Text(
                                                        text = "•",
                                                        color = UpdateAccentColor,
                                                        fontSize = 13.sp,
                                                        lineHeight = 20.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                    Text(
                                                        text = entry.text,
                                                        color = UpdateSecondaryColor,
                                                        fontSize = 13.sp,
                                                        lineHeight = 20.sp,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                }
                                            }
                                            is ChangelogLine.Paragraph -> {
                                                Text(
                                                    text = entry.text,
                                                    color = UpdateSecondaryColor,
                                                    fontSize = 13.sp,
                                                    lineHeight = 20.sp
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(14.dp))
                        HorizontalDivider(thickness = 1.dp, color = UpdateDividerColor)
                        Spacer(Modifier.height(12.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            QuestPromptAction(
                                label = "稍后再说",
                                color = UpdateSecondaryColor,
                                emphasized = false,
                                defaultAction = false,
                                modifier = Modifier.weight(1f),
                                onClick = { finishAndRemoveTask() }
                            )
                            QuestPromptAction(
                                label = "立即下载",
                                color = UpdateLabelColor,
                                emphasized = true,
                                defaultAction = true,
                                modifier = Modifier.weight(1.35f),
                                onClick = {
                                    openReleaseInBrowser(this@UpdatePromptWindow, releaseUrl)
                                    finishAndRemoveTask()
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    companion object {
        private const val EXTRA_TAG = "tag"
        private const val EXTRA_RELEASE_URL = "release_url"
        private const val EXTRA_RELEASE_NAME = "release_name"
        private const val EXTRA_CHANGELOG = "changelog"
        private const val EXTRA_PUBLISHED_AT = "published_at"

        internal fun launch(context: Context, update: UpdateResult.Available) {
            val intent = Intent(context, UpdatePromptWindow::class.java).apply {
                data = Uri.parse("omniquest://update-prompt/${update.tag}/${UUID.randomUUID()}")
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
                        Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                        Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT
                )
                putExtra(EXTRA_TAG, update.tag)
                putExtra(EXTRA_RELEASE_URL, update.releaseUrl)
                putExtra(EXTRA_RELEASE_NAME, update.releaseName)
                putExtra(EXTRA_CHANGELOG, update.changelog)
                putExtra(EXTRA_PUBLISHED_AT, update.publishedAt)
            }
            context.startActivity(intent)
        }
    }
}

private sealed interface ChangelogLine {
    data class Heading(val text: String) : ChangelogLine
    data class Bullet(val text: String) : ChangelogLine
    data class Paragraph(val text: String) : ChangelogLine
}

private fun parseChangelogLines(raw: String): List<ChangelogLine> {
    if (raw.isBlank()) return emptyList()
    val result = mutableListOf<ChangelogLine>()
    for (line in raw.lineSequence()) {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed == "---" || trimmed == "***") continue
        val cleaned = trimmed
            .replace(Regex("""\*\*(.+?)\*\*"""), "$1")
            .replace(Regex("""`([^`]+)`"""), "$1")
            .replace(Regex("""\[([^]]+)]\([^)]+\)"""), "$1")
        when {
            cleaned.startsWith("#") -> {
                val heading = cleaned.trimStart('#').trim()
                if (heading.isNotEmpty()) result += ChangelogLine.Heading(heading)
            }
            cleaned.startsWith("- ") || cleaned.startsWith("* ") || cleaned.startsWith("• ") -> {
                val bullet = cleaned.drop(2).trim()
                if (bullet.isNotEmpty()) result += ChangelogLine.Bullet(bullet)
            }
            cleaned.startsWith(">") -> {
                val quote = cleaned.trimStart('>').trim()
                if (quote.isNotEmpty()) result += ChangelogLine.Paragraph(quote)
            }
            else -> result += ChangelogLine.Paragraph(cleaned)
        }
    }
    return result
}

private fun openReleaseInBrowser(context: Context, url: String) {
    try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "无法打开浏览器", Toast.LENGTH_SHORT).show()
    }
}

internal fun openGitHubPage(context: Context, url: String, vm: OmniQuestViewModel) {
    try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: ActivityNotFoundException) {
        vm.showNotice("无法打开浏览器")
    }
}
