package com.omniquest.app.phonecast

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.ui.VisionButtonStyle
import com.omniquest.app.ui.VisionGlassActionButton
import com.omniquest.app.ui.VisionGroup
import com.omniquest.app.ui.VisionRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

enum class KeyboardKeyShape {
    ROUND,
    RECT
}

enum class KeyboardKeyStyle {
    CANDY,
    TYPEWRITER,
    MECHANICAL,
    MODERN
}

enum class TrackpadPosition(val id: String, val label: String) {
    RIGHT("right", "右侧"),
    LEFT("left", "左侧"),
    OFF("off", "隐藏");

    companion object {
        fun fromId(id: String?): TrackpadPosition = entries.firstOrNull { it.id == id } ?: RIGHT
    }
}

enum class DesktopKeyboardSoundProfile(
    val id: String,
    val title: String,
    val desc: String
) {
    BUBBLE("bubble", "果冻气泡音", "圆润清脆的糖果气泡弹跳感，适配正圆彩键"),
    MAHJONG("mahjong", "麻将闷响轴", "客制化热门 Hi-Fi 麻将音，温润集中久打不累"),
    THOCK("thock", "客制化深沉轴", "厚重 PBT 键帽配合金属底座的低频闷响"),
    CLICKY("clicky", "清脆青轴段落", "干脆利落的双段咔哒声，暗夜霓虹专属手感"),
    TYPEWRITER("typewriter", "复古打字机", "金属连杆敲击色带的清亮机械咔哒声"),
    SPRING("spring", "IBM 屈蹲弹簧", "致敬 Model M 的经典复古弹簧回弹声"),
    MUTE("mute", "静音模式", "关闭所有虚拟按键音效反馈");

    companion object {
        fun fromId(id: String?): DesktopKeyboardSoundProfile? = entries.firstOrNull { it.id == id }
    }
}

enum class DesktopKeyboardTheme(
    val id: String,
    val title: String,
    val group: String,
    val desc: String,
    val shape: KeyboardKeyShape,
    val style: KeyboardKeyStyle,
    val defaultSound: DesktopKeyboardSoundProfile,
    val dockBgTop: Color,
    val dockBgBottom: Color,
    val dockBorder: Color,
    val keyBg: Color,
    val keyFg: Color,
    val keyBorder: Color,
    val keyShadow: Color,
    val modBg: Color,
    val modFg: Color,
    val accentBg: Color,
    val accentFg: Color,
    val accent2Bg: Color,
    val accent2Fg: Color,
    val spaceBg: Color,
    val spaceFg: Color,
    val tpBg: Color,
    val tpBorder: Color,
    val tpLabel: Color,
    val swatches: List<Color>
) {
    CLASSIC_GLASS(
        id = "classic-glass",
        title = "经典暗夜磨砂",
        group = "默认 · 半透玻璃",
        desc = "原始经典深空半透底板搭配轻盈磨砂键帽与天蓝高亮，清爽百搭",
        shape = KeyboardKeyShape.RECT,
        style = KeyboardKeyStyle.MODERN,
        defaultSound = DesktopKeyboardSoundProfile.MAHJONG,
        dockBgTop = Color(0xE8131722),
        dockBgBottom = Color(0xE8131722),
        dockBorder = Color(0x26FFFFFF),
        keyBg = Color(0x18FFFFFF),
        keyFg = Color(0xF0FFFFFF),
        keyBorder = Color(0x1FFFFFFF),
        keyShadow = Color(0x40000000),
        modBg = Color(0x24FFFFFF),
        modFg = Color(0xF0FFFFFF),
        accentBg = Color(0xFF38BDF8),
        accentFg = Color(0xFF0A1424),
        accent2Bg = Color(0x28FFFFFF),
        accent2Fg = Color(0xF0FFFFFF),
        spaceBg = Color(0x1AFFFFFF),
        spaceFg = Color(0xF0FFFFFF),
        tpBg = Color(0x14FFFFFF),
        tpBorder = Color(0x28FFFFFF),
        tpLabel = Color(0xCCFFFFFF),
        swatches = listOf(Color(0xFF131722), Color(0xFF2D3548), Color(0xFF38BDF8), Color(0xFFE2E8F0))
    ),
    PEACH_SODA(
        id = "peach-soda",
        title = "蜜桃苏打",
        group = "正圆彩键",
        desc = "1:1 正圆糖果键帽 + 奶白机身，珊瑚蜜桃回车与柠檬黄功能键",
        shape = KeyboardKeyShape.ROUND,
        style = KeyboardKeyStyle.CANDY,
        defaultSound = DesktopKeyboardSoundProfile.BUBBLE,
        dockBgTop = Color(0xFFFFF9F2),
        dockBgBottom = Color(0xFFFDEEE0),
        dockBorder = Color(0xFFF7D5B8),
        keyBg = Color(0xFFFFFFFF),
        keyFg = Color(0xFF4B2C20),
        keyBorder = Color(0xFFF5D8C0),
        keyShadow = Color(0xFFECC3A3),
        modBg = Color(0xFFFDE047),
        modFg = Color(0xFF6B4C06),
        accentBg = Color(0xFFFF6B57),
        accentFg = Color(0xFFFFFFFF),
        accent2Bg = Color(0xFF22D3EE),
        accent2Fg = Color(0xFF0E4A58),
        spaceBg = Color(0xFFFFEBD9),
        spaceFg = Color(0xFF4B2C20),
        tpBg = Color(0xFFFBE7D5),
        tpBorder = Color(0xFFF3CBA8),
        tpLabel = Color(0xFF7C442A),
        swatches = listOf(Color(0xFFFFF4EA), Color(0xFFFF6B57), Color(0xFFFDE047), Color(0xFF22D3EE))
    ),
    MINT_MACARON(
        id = "mint-macaron",
        title = "薄荷马卡龙",
        group = "正圆彩键",
        desc = "海盐薄荷底座配奶油白正圆键帽，点缀香芋紫、草莓粉与晴空蓝",
        shape = KeyboardKeyShape.ROUND,
        style = KeyboardKeyStyle.CANDY,
        defaultSound = DesktopKeyboardSoundProfile.BUBBLE,
        dockBgTop = Color(0xFFD6F7EC),
        dockBgBottom = Color(0xFFBFEEDE),
        dockBorder = Color(0xFF96E0C7),
        keyBg = Color(0xFFFFFDF7),
        keyFg = Color(0xFF264A40),
        keyBorder = Color(0xFFD4E8DF),
        keyShadow = Color(0xFF9FD3C2),
        modBg = Color(0xFFD8B4FE),
        modFg = Color(0xFF4C1D95),
        accentBg = Color(0xFFFB7185),
        accentFg = Color(0xFFFFFFFF),
        accent2Bg = Color(0xFF7DD3FC),
        accent2Fg = Color(0xFF0C4A6E),
        spaceBg = Color(0xFFFEF08A),
        spaceFg = Color(0xFF6B5308),
        tpBg = Color(0xFFD4F5E9),
        tpBorder = Color(0xFF8FDAC1),
        tpLabel = Color(0xFF1F5C4B),
        swatches = listOf(Color(0xFFBFEEDE), Color(0xFFFFFDF7), Color(0xFFD8B4FE), Color(0xFFFB7185))
    ),
    DOPAMINE_POP(
        id = "dopamine-pop",
        title = "多巴胺撞色",
        group = "正圆彩键",
        desc = "高饱和钴蓝、活力橙、青柠绿与芭比粉空格键，潮流桌搭正圆撞色",
        shape = KeyboardKeyShape.ROUND,
        style = KeyboardKeyStyle.CANDY,
        defaultSound = DesktopKeyboardSoundProfile.MAHJONG,
        dockBgTop = Color(0xFFF8FAFC),
        dockBgBottom = Color(0xFFE9EEF6),
        dockBorder = Color(0xFFCBD5E1),
        keyBg = Color(0xFFFFFFFF),
        keyFg = Color(0xFF0F172A),
        keyBorder = Color(0xFFCBD5E1),
        keyShadow = Color(0xFF94A3B8),
        modBg = Color(0xFF2563EB),
        modFg = Color(0xFFFFFFFF),
        accentBg = Color(0xFFFF5A1F),
        accentFg = Color(0xFFFFFFFF),
        accent2Bg = Color(0xFF84CC16),
        accent2Fg = Color(0xFF1A2E05),
        spaceBg = Color(0xFFEC4899),
        spaceFg = Color(0xFFFFFFFF),
        tpBg = Color(0xFFEEF2FF),
        tpBorder = Color(0xFFBFDBFE),
        tpLabel = Color(0xFF1E3A8A),
        swatches = listOf(Color(0xFFFFFFFF), Color(0xFF2563EB), Color(0xFFFF6B2B), Color(0xFFA3E635))
    ),
    BERRY_SUNSET(
        id = "berry-sunset",
        title = "日落莓果",
        group = "正圆彩键 · 暗色",
        desc = "深梅子紫底座配莓红、紫罗兰与落日金正圆键帽，暗光透视清晰护眼",
        shape = KeyboardKeyShape.ROUND,
        style = KeyboardKeyStyle.CANDY,
        defaultSound = DesktopKeyboardSoundProfile.MAHJONG,
        dockBgTop = Color(0xFF241738),
        dockBgBottom = Color(0xFF19112B),
        dockBorder = Color(0x66F472B6),
        keyBg = Color(0xFF3B2659),
        keyFg = Color(0xFFFDE7F3),
        keyBorder = Color(0x4DF472B6),
        keyShadow = Color(0xFF170D29),
        modBg = Color(0xFF9333EA),
        modFg = Color(0xFFFFFFFF),
        accentBg = Color(0xFFF43F5E),
        accentFg = Color(0xFFFFFFFF),
        accent2Bg = Color(0xFFF59E0B),
        accent2Fg = Color(0xFF3B1D04),
        spaceBg = Color(0xFF4C2D6E),
        spaceFg = Color(0xFFFBCFE8),
        tpBg = Color(0xFF211235),
        tpBorder = Color(0x55F472B6),
        tpLabel = Color(0xFFF9A8D4),
        swatches = listOf(Color(0xFF241738), Color(0xFFFB7185), Color(0xFFA855F7), Color(0xFFFBBF24))
    ),
    TYPEWRITER(
        id = "typewriter",
        title = "复古打字机",
        group = "复古 · 镀铬正圆",
        desc = "英伦墨绿机身与黄铜包边，正圆键帽自带银色镀铬金属环与复古红回车",
        shape = KeyboardKeyShape.ROUND,
        style = KeyboardKeyStyle.TYPEWRITER,
        defaultSound = DesktopKeyboardSoundProfile.TYPEWRITER,
        dockBgTop = Color(0xFF1F3A2E),
        dockBgBottom = Color(0xFF14271F),
        dockBorder = Color(0xFFC9A66B),
        keyBg = Color(0xFFF6EFE0),
        keyFg = Color(0xFF1D2B24),
        keyBorder = Color(0xFFE3E8EE),
        keyShadow = Color(0xFF111E18),
        modBg = Color(0xFF274537),
        modFg = Color(0xFFF3E6C8),
        accentBg = Color(0xFFB83E26),
        accentFg = Color(0xFFFFF7ED),
        accent2Bg = Color(0xFFC8A052),
        accent2Fg = Color(0xFF1C1507),
        spaceBg = Color(0xFF2E231C),
        spaceFg = Color(0xFFE8D7B7),
        tpBg = Color(0xFF12211A),
        tpBorder = Color(0x88C9A66B),
        tpLabel = Color(0xFFE2C792),
        swatches = listOf(Color(0xFF1F3A2E), Color(0xFFF5EEDC), Color(0xFFC84B31), Color(0xFFD4AF63))
    ),
    IBM_1984(
        id = "ibm-1984",
        title = "IBM 1984 经典",
        group = "复古 · 机械键帽",
        desc = "致敬 Model M 与 9009 经典灰白复古造型，凹面 PBT 键帽配薄荷/珊瑚点缀",
        shape = KeyboardKeyShape.RECT,
        style = KeyboardKeyStyle.MECHANICAL,
        defaultSound = DesktopKeyboardSoundProfile.SPRING,
        dockBgTop = Color(0xFFDFD9CB),
        dockBgBottom = Color(0xFFCDC6B6),
        dockBorder = Color(0xFFB5AD9C),
        keyBg = Color(0xFFECE8DC),
        keyFg = Color(0xFF2C2A26),
        keyBorder = Color(0xFFBFB8A6),
        keyShadow = Color(0xFF9F9888),
        modBg = Color(0xFFB0ABA0),
        modFg = Color(0xFF262420),
        accentBg = Color(0xFFCC6C5D),
        accentFg = Color(0xFFFFFAF5),
        accent2Bg = Color(0xFF669B85),
        accent2Fg = Color(0xFFFFFFFF),
        spaceBg = Color(0xFFE6E1D3),
        spaceFg = Color(0xFF2C2A26),
        tpBg = Color(0xFFC4BCAE),
        tpBorder = Color(0xFFABA393),
        tpLabel = Color(0xFF4A4438),
        swatches = listOf(Color(0xFFDFD9CB), Color(0xFFB8B3A8), Color(0xFFD87A6B), Color(0xFF74A892))
    ),
    FC_RETRO(
        id = "fc-retro",
        title = "FC 红白机 1983",
        group = "复古 · 游戏机风",
        desc = "经典奶白 + 酒红边框 + 拉丝金色回车键，复刻红白机手柄配色",
        shape = KeyboardKeyShape.RECT,
        style = KeyboardKeyStyle.MECHANICAL,
        defaultSound = DesktopKeyboardSoundProfile.SPRING,
        dockBgTop = Color(0xFFF3ECDC),
        dockBgBottom = Color(0xFFE4DAC4),
        dockBorder = Color(0xFF962230),
        keyBg = Color(0xFFFAF6EC),
        keyFg = Color(0xFF3A1A1F),
        keyBorder = Color(0xFFCFC3AA),
        keyShadow = Color(0xFFB3A488),
        modBg = Color(0xFF962230),
        modFg = Color(0xFFFDF2E9),
        accentBg = Color(0xFFD6A445),
        accentFg = Color(0xFF2B1804),
        accent2Bg = Color(0xFF2E292B),
        accent2Fg = Color(0xFFF3D078),
        spaceBg = Color(0xFF962230),
        spaceFg = Color(0xFFF5D88A),
        tpBg = Color(0xFF231E20),
        tpBorder = Color(0xFFC49335),
        tpLabel = Color(0xFF7A1C28),
        swatches = listOf(Color(0xFFF3ECDC), Color(0xFF962230), Color(0xFFE0B458), Color(0xFF2B2527))
    ),
    MECH_CARBON(
        id = "mech-carbon",
        title = "黑橙碳素 CNC",
        group = "机械 · 客制化",
        desc = "阳极氧化深灰金属框 + GMK Carbon 暖灰/焦炭/活力橙凹面键帽",
        shape = KeyboardKeyShape.RECT,
        style = KeyboardKeyStyle.MECHANICAL,
        defaultSound = DesktopKeyboardSoundProfile.THOCK,
        dockBgTop = Color(0xFF272B33),
        dockBgBottom = Color(0xFF1A1D24),
        dockBorder = Color(0xFF424957),
        keyBg = Color(0xFFE4E0D4),
        keyFg = Color(0xFF25282E),
        keyBorder = Color(0xFFB5AFA0),
        keyShadow = Color(0xFF8D877A),
        modBg = Color(0xFF363C47),
        modFg = Color(0xFFFF9F43),
        accentBg = Color(0xFFFF6E1A),
        accentFg = Color(0xFFFFFFFF),
        accent2Bg = Color(0xFF454C5C),
        accent2Fg = Color(0xFFF8FAFC),
        spaceBg = Color(0xFFFF6E1A),
        spaceFg = Color(0xFFFFFFFF),
        tpBg = Color(0xFF181B21),
        tpBorder = Color(0xFF3C4250),
        tpLabel = Color(0xFFFF9F43),
        swatches = listOf(Color(0xFF272B33), Color(0xFFE7E3D8), Color(0xFFFF7B29), Color(0xFF3F4552))
    ),
    CYBER_AURORA(
        id = "cyber-aurora",
        title = "赛博极光 RGB",
        group = "机械 · 暗夜霓虹",
        desc = "曜石黑机械底座 + 青紫霓虹微光 + 双色透光字符，悬浮科幻感拉满",
        shape = KeyboardKeyShape.RECT,
        style = KeyboardKeyStyle.MECHANICAL,
        defaultSound = DesktopKeyboardSoundProfile.CLICKY,
        dockBgTop = Color(0xFF0D1322),
        dockBgBottom = Color(0xFF090C15),
        dockBorder = Color(0x8822D3EE),
        keyBg = Color(0xFF162033),
        keyFg = Color(0xFFE2F8FF),
        keyBorder = Color(0x5538BDF8),
        keyShadow = Color(0xFF060A12),
        modBg = Color(0xFF1E1938),
        modFg = Color(0xFFC084FC),
        accentBg = Color(0xFF06B6D4),
        accentFg = Color(0xFF04131C),
        accent2Bg = Color(0xFFEC4899),
        accent2Fg = Color(0xFFFFFFFF),
        spaceBg = Color(0xFF1D3554),
        spaceFg = Color(0xFF67E8F9),
        tpBg = Color(0xFF0A0F1C),
        tpBorder = Color(0x6622D3EE),
        tpLabel = Color(0xFF67E8F9),
        swatches = listOf(Color(0xFF0D1322), Color(0xFF06B6D4), Color(0xFFEC4899), Color(0xFFC084FC))
    ),
    BLOCK_STUDIO(
        id = "block-studio",
        title = "工业积木 OP",
        group = "原创 · 工业极简",
        desc = "致敬 Teenage Engineering 的灰白积木键帽，橙蓝黄高辨识度色块",
        shape = KeyboardKeyShape.RECT,
        style = KeyboardKeyStyle.MODERN,
        defaultSound = DesktopKeyboardSoundProfile.MAHJONG,
        dockBgTop = Color(0xFFE5E7EB),
        dockBgBottom = Color(0xFFD6DAE1),
        dockBorder = Color(0xFFC2C8D1),
        keyBg = Color(0xFFFFFFFF),
        keyFg = Color(0xFF18181B),
        keyBorder = Color(0xFFCFD4DC),
        keyShadow = Color(0xFFADB5BD),
        modBg = Color(0xFF424B57),
        modFg = Color(0xFFF9FAFB),
        accentBg = Color(0xFFFF5722),
        accentFg = Color(0xFFFFFFFF),
        accent2Bg = Color(0xFF0284C7),
        accent2Fg = Color(0xFFFFFFFF),
        spaceBg = Color(0xFFFACC15),
        spaceFg = Color(0xFF422006),
        tpBg = Color(0xFFE5E7EB),
        tpBorder = Color(0xFFBCC3CE),
        tpLabel = Color(0xFF374151),
        swatches = listOf(Color(0xFFE5E7EB), Color(0xFFFFFFFF), Color(0xFFFF5722), Color(0xFFFACC15))
    ),
    FROSTED_JELLY(
        id = "frosted-jelly",
        title = "果冻布丁",
        group = "原创 · 冰透磨砂",
        desc = "半透冰蓝紫果冻外壳搭配奶白大圆角键帽，比传统磨砂更通透柔和",
        shape = KeyboardKeyShape.RECT,
        style = KeyboardKeyStyle.MODERN,
        defaultSound = DesktopKeyboardSoundProfile.BUBBLE,
        dockBgTop = Color(0xDCECF5FF),
        dockBgBottom = Color(0xCCE2E8FF),
        dockBorder = Color(0xCCFFFFFF),
        keyBg = Color(0xEBFFFFFF),
        keyFg = Color(0xFF1E293B),
        keyBorder = Color(0xE6FFFFFF),
        keyShadow = Color(0xAAA5B4D4),
        modBg = Color(0xE0C7D2FE),
        modFg = Color(0xFF312E81),
        accentBg = Color(0xFF3B82F6),
        accentFg = Color(0xFFFFFFFF),
        accent2Bg = Color(0xFF8B5CF6),
        accent2Fg = Color(0xFFFFFFFF),
        spaceBg = Color(0xF2FFFFFF),
        spaceFg = Color(0xFF334155),
        tpBg = Color(0xB8E0E7FF),
        tpBorder = Color(0xD9FFFFFF),
        tpLabel = Color(0xFF3730A3),
        swatches = listOf(Color(0xFFE8F0FF), Color(0xFFFFFFFF), Color(0xFF60A5FA), Color(0xFFA78BFA))
    ),
    MATCHA_STUDIO(
        id = "matcha-studio",
        title = "抹茶拿铁 PBT",
        group = "机械 · 温润质感",
        desc = "燕麦米白凹面键帽配鼠尾草抹茶与焦糖棕点缀，低疲劳耐看",
        shape = KeyboardKeyShape.RECT,
        style = KeyboardKeyStyle.MECHANICAL,
        defaultSound = DesktopKeyboardSoundProfile.THOCK,
        dockBgTop = Color(0xFFE7E2D5),
        dockBgBottom = Color(0xFFD8D1C0),
        dockBorder = Color(0xFFC3BA9F),
        keyBg = Color(0xFFFBF9F2),
        keyFg = Color(0xFF2F3B2C),
        keyBorder = Color(0xFFD6CEBA),
        keyShadow = Color(0xFFB8AE97),
        modBg = Color(0xFF83A27B),
        modFg = Color(0xFFFFFFFF),
        accentBg = Color(0xFF4F7049),
        accentFg = Color(0xFFF7FAF5),
        accent2Bg = Color(0xFFCC9157),
        accent2Fg = Color(0xFFFFFFFF),
        spaceBg = Color(0xFFF3EEE0),
        spaceFg = Color(0xFF2F3B2C),
        tpBg = Color(0xFFE5DECB),
        tpBorder = Color(0xFFC6BCA3),
        tpLabel = Color(0xFF3F523B),
        swatches = listOf(Color(0xFFE7E2D5), Color(0xFFFBF9F2), Color(0xFF7D9C75), Color(0xFFD69F68))
    );

    val isDark: Boolean
        get() = this == CLASSIC_GLASS || this == BERRY_SUNSET || this == TYPEWRITER || this == MECH_CARBON || this == CYBER_AURORA

    companion object {
        fun fromId(id: String?): DesktopKeyboardTheme = entries.firstOrNull { it.id == id } ?: CLASSIC_GLASS
    }
}

data class DesktopKeyboardSettings(
    val theme: DesktopKeyboardTheme = DesktopKeyboardTheme.CLASSIC_GLASS,
    val trackpadPosition: TrackpadPosition = TrackpadPosition.RIGHT,
    /** null = follow active theme's defaultSound; non-null = user custom lock (persists across theme changes). */
    val userSoundOverride: DesktopKeyboardSoundProfile? = null
) {
    val effectiveSound: DesktopKeyboardSoundProfile
        get() = userSoundOverride ?: theme.defaultSound
}

object DesktopKeyboardPrefs {
    private const val PREFS_NAME = "omniquest_desktop_keyboard_prefs"
    private const val KEY_THEME = "theme_id"
    private const val KEY_TP_POS = "trackpad_pos"
    private const val KEY_SOUND_OVERRIDE = "sound_override"

    private val _settings = MutableStateFlow(DesktopKeyboardSettings())
    val settings: StateFlow<DesktopKeyboardSettings> = _settings.asStateFlow()

    @Volatile private var initialized = false

    fun ensureInit(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            _settings.value = DesktopKeyboardSettings(
                theme = DesktopKeyboardTheme.fromId(prefs.getString(KEY_THEME, null)),
                trackpadPosition = TrackpadPosition.fromId(prefs.getString(KEY_TP_POS, null)),
                userSoundOverride = DesktopKeyboardSoundProfile.fromId(prefs.getString(KEY_SOUND_OVERRIDE, null))
            )
            initialized = true
        }
    }

    fun setTheme(context: Context, theme: DesktopKeyboardTheme) {
        ensureInit(context)
        val next = _settings.value.copy(theme = theme)
        _settings.value = next
        save(context, next)
    }

    fun setTrackpadPosition(context: Context, pos: TrackpadPosition) {
        ensureInit(context)
        val next = _settings.value.copy(trackpadPosition = pos)
        _settings.value = next
        save(context, next)
    }

    fun setSoundOverride(context: Context, profile: DesktopKeyboardSoundProfile?) {
        ensureInit(context)
        val next = _settings.value.copy(userSoundOverride = profile)
        _settings.value = next
        save(context, next)
    }

    private fun save(context: Context, s: DesktopKeyboardSettings) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().apply {
            putString(KEY_THEME, s.theme.id)
            putString(KEY_TP_POS, s.trackpadPosition.id)
            if (s.userSoundOverride == null) remove(KEY_SOUND_OVERRIDE)
            else putString(KEY_SOUND_OVERRIDE, s.userSoundOverride.id)
            apply()
        }
    }
}

/**
 * Low-latency procedural PCM keyboard sound synthesizer for all 6 distinct mechanical & tactile profiles.
 */
object DesktopKeyboardSoundEngine {
    private const val SAMPLE_RATE = 44100
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cache = mutableMapOf<Pair<DesktopKeyboardSoundProfile, Boolean>, ShortArray>()

    fun play(profile: DesktopKeyboardSoundProfile, isLargeKey: Boolean = false) {
        if (profile == DesktopKeyboardSoundProfile.MUTE) return
        scope.launch {
            runCatching {
                val pcm = synchronized(cache) {
                    cache.getOrPut(profile to isLargeKey) { synthesize(profile, isLargeKey) }
                }
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes((pcm.size * 2).coerceAtLeast(2048))
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.play()
                val durationMs = (pcm.size * 1000L / SAMPLE_RATE) + 40L
                kotlinx.coroutines.delay(durationMs)
                track.stop()
                track.release()
            }
        }
    }

    private fun synthesize(profile: DesktopKeyboardSoundProfile, isLarge: Boolean): ShortArray {
        val durationSec = 0.068
        val count = (SAMPLE_RATE * durationSec).toInt()
        val out = ShortArray(count)
        val pitchScale = if (isLarge) 0.82 else 1.0
        val rng = Random(profile.ordinal * 31 + if (isLarge) 7 else 3)

        var phase = 0.0
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE
            val noise = rng.nextDouble(-1.0, 1.0)
            val sample: Double = when (profile) {
                DesktopKeyboardSoundProfile.BUBBLE -> {
                    val freq = (if (t < 0.022) 520.0 + (340.0 * t / 0.022) else 860.0 * exp(-(t - 0.022) * 28.0)) * pitchScale
                    phase += 2.0 * PI * freq / SAMPLE_RATE
                    sin(phase) * exp(-t * 42.0) * 0.42
                }
                DesktopKeyboardSoundProfile.MAHJONG -> {
                    val freq = (120.0 + 220.0 * exp(-t * 55.0)) * pitchScale
                    phase += 2.0 * PI * freq / SAMPLE_RATE
                    val body = sin(phase) * exp(-t * 48.0) * 0.55
                    val click = noise * exp(-t * 140.0) * 0.28
                    body + click
                }
                DesktopKeyboardSoundProfile.THOCK -> {
                    val freq = (75.0 + 135.0 * exp(-t * 45.0)) * pitchScale
                    phase += 2.0 * PI * freq / SAMPLE_RATE
                    val body = sin(phase) * exp(-t * 36.0) * 0.68
                    val tap = noise * exp(-t * 110.0) * 0.22
                    body + tap
                }
                DesktopKeyboardSoundProfile.CLICKY -> {
                    val c1 = if (t < 0.015) noise * exp(-t * 190.0) * 0.55 else 0.0
                    val c2 = if (t >= 0.016) noise * exp(-(t - 0.016) * 140.0) * 0.32 else 0.0
                    val freq = 1850.0 * pitchScale * exp(-t * 70.0)
                    phase += 2.0 * PI * freq / SAMPLE_RATE
                    c1 + c2 + sin(phase) * exp(-t * 130.0) * 0.24
                }
                DesktopKeyboardSoundProfile.TYPEWRITER -> {
                    val strike = noise * exp(-t * 120.0) * 0.58
                    val second = if (t > 0.020) noise * exp(-(t - 0.020) * 90.0) * 0.34 else 0.0
                    val ringFreq = (if (isLarge) 1600.0 else 2600.0) * pitchScale
                    phase += 2.0 * PI * ringFreq / SAMPLE_RATE
                    strike + second + sin(phase) * exp(-t * 85.0) * 0.22
                }
                DesktopKeyboardSoundProfile.SPRING -> {
                    val snap = noise * exp(-t * 150.0) * 0.48
                    val springFreq = (280.0 + 860.0 * exp(-t * 50.0)) * pitchScale
                    phase += 2.0 * PI * springFreq / SAMPLE_RATE
                    val twang = sin(phase) * exp(-t * 42.0) * 0.34
                    snap + twang
                }
                DesktopKeyboardSoundProfile.MUTE -> 0.0
            }
            out[i] = (sample.coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }
}

/**
 * VisionOS-styled Keyboard Appearance & Sound Studio embedded inside OmniLink.
 */
fun LazyListScope.desktopKeyboardStudioTabContent(
    context: Context,
    settings: DesktopKeyboardSettings,
    onOpenVirtualKeyboard: () -> Unit
) {
    val activeTheme = settings.theme
    val effSound = settings.effectiveSound
    val isCustomSound = settings.userSoundOverride != null

    // 1. Live Mini Preview Card
    item {
        VisionGroup(title = "实时预览 · ${activeTheme.title}（${activeTheme.group}）") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                MiniKeyboardThemePreview(
                    theme = activeTheme,
                    trackpadPosition = settings.trackpadPosition,
                    interactiveSound = effSound,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "当前音效：${effSound.title}${if (isCustomSound) "（自定义锁定）" else "（跟随主题默认）"}",
                        color = Color(0xFF7DD3FC),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                    VisionGlassActionButton("打开悬浮键盘试打", style = VisionButtonStyle.Primary) {
                        onOpenVirtualKeyboard()
                    }
                }
            }
        }
    }

    // 2. Side Touchpad Position
    item {
        VisionGroup(title = "侧边触摸板布局") {
            VisionRow(
                title = "触摸板与键盘并排位置",
                subtitle = "置于键盘左侧或右侧，不占用底部空间，头显中单手即可流畅操作",
                icon = Icons.Rounded.TouchApp,
                iconTint = Color(0xFF38BDF8),
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TrackpadPosition.entries.forEach { pos ->
                            val selected = settings.trackpadPosition == pos
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (selected) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.10f))
                                    .border(1.dp, Color.White.copy(alpha = if (selected) 0.5f else 0.14f), CircleShape)
                                    .clickable {
                                        DesktopKeyboardPrefs.setTrackpadPosition(context, pos)
                                        DesktopKeyboardSoundEngine.play(effSound)
                                    }
                                    .padding(horizontal = 13.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = pos.label,
                                    color = if (selected) Color(0xFF06131F) else Color.White.copy(alpha = 0.88f),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            )
        }
    }

    // 3. 13-Theme Visual Picker (3 columns)
    item {
        VisionGroup(title = "选择键盘外观（13 套主题 · 经典默认 / 正圆彩键 / 复古 / 客制机械）") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DesktopKeyboardTheme.entries.chunked(3).forEach { rowThemes ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowThemes.forEach { t ->
                            val selected = t == activeTheme
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(
                                        if (selected) Color(0x2838BDF8) else Color.White.copy(alpha = 0.055f)
                                    )
                                    .border(
                                        width = if (selected) 1.5.dp else 1.dp,
                                        color = if (selected) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.11f),
                                        shape = RoundedCornerShape(16.dp)
                                    )
                                    .clickable {
                                        DesktopKeyboardPrefs.setTheme(context, t)
                                        val nextSound = settings.userSoundOverride ?: t.defaultSound
                                        DesktopKeyboardSoundEngine.play(nextSound)
                                    }
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                // Mini keycap palette preview strip
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(52.dp)
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(Brush.verticalGradient(listOf(t.dockBgTop, t.dockBgBottom)))
                                        .border(1.dp, t.dockBorder, RoundedCornerShape(11.dp))
                                        .padding(horizontal = 8.dp, vertical = 7.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val capShape = if (t.shape == KeyboardKeyShape.ROUND) CircleShape else RoundedCornerShape(5.dp)
                                        listOf(t.modBg to "⌘", t.keyBg to "Q", t.keyBg to "W", t.accent2Bg to "E", t.accentBg to "⏎").forEachIndexed { idx, (bg, label) ->
                                            val fg = when (idx) {
                                                0 -> t.modFg
                                                3 -> t.accent2Fg
                                                4 -> t.accentFg
                                                else -> t.keyFg
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .size(if (idx == 4) 24.dp else 22.dp)
                                                    .clip(capShape)
                                                    .background(bg)
                                                    .border(
                                                        width = if (t.style == KeyboardKeyStyle.TYPEWRITER) 1.5.dp else 0.75.dp,
                                                        color = t.keyBorder,
                                                        shape = capShape
                                                    ),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(label, color = fg, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = t.title,
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (selected) {
                                        Icon(
                                            Icons.Rounded.Check,
                                            contentDescription = null,
                                            tint = Color(0xFF38BDF8),
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "${t.group} · ${t.defaultSound.title}",
                                    color = Color.White.copy(alpha = 0.58f),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        repeat(3 - rowThemes.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }

    // 4. Smart Per-Theme Sound + User Override Picker
    item {
        VisionGroup(title = "按键音效（主题默认 + 用户自定义优先）") {
            VisionRow(
                title = if (isCustomSound) "已锁定你的自选音效：${effSound.title}" else "当前跟随主题默认：${activeTheme.defaultSound.title}",
                subtitle = if (isCustomSound) {
                    "切换其他键盘主题时将继续保持「${effSound.title}」，点击右侧可恢复自动跟随主题"
                } else {
                    "切换不同键盘主题时自动匹配专属音效；点选下方任意音效即可锁定为你偏好的音色"
                },
                icon = Icons.Rounded.MusicNote,
                iconTint = Color(0xFFC084FC),
                showDivider = true,
                trailing = {
                    if (isCustomSound) {
                        VisionGlassActionButton("恢复跟随主题", style = VisionButtonStyle.Primary) {
                            DesktopKeyboardPrefs.setSoundOverride(context, null)
                            DesktopKeyboardSoundEngine.play(activeTheme.defaultSound)
                        }
                    }
                }
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val allSoundChoices: List<Pair<DesktopKeyboardSoundProfile?, Pair<String, String>>> =
                    listOf(null to ("跟随主题默认" to "自动切换各主题专属音色（当前：${activeTheme.defaultSound.title}）")) +
                        DesktopKeyboardSoundProfile.entries.map { it to (it.title to it.desc) }

                allSoundChoices.chunked(2).forEach { pairRow ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pairRow.forEach { (profile, info) ->
                            val selected = settings.userSoundOverride == profile
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (selected) Color(0x2838BDF8) else Color.White.copy(alpha = 0.055f))
                                    .border(
                                        width = if (selected) 1.5.dp else 1.dp,
                                        color = if (selected) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.11f),
                                        shape = RoundedCornerShape(14.dp)
                                    )
                                    .clickable {
                                        DesktopKeyboardPrefs.setSoundOverride(context, profile)
                                        DesktopKeyboardSoundEngine.play(profile ?: activeTheme.defaultSound)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = info.first,
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = if (selected) "当前" else "试听",
                                        color = if (selected) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.5f),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                Text(
                                    text = info.second,
                                    color = Color.White.copy(alpha = 0.58f),
                                    fontSize = 11.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (pairRow.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniKeyboardThemePreview(
    theme: DesktopKeyboardTheme,
    trackpadPosition: TrackpadPosition,
    interactiveSound: DesktopKeyboardSoundProfile,
    modifier: Modifier = Modifier
) {
    val capShape = if (theme.shape == KeyboardKeyShape.ROUND) CircleShape else RoundedCornerShape(8.dp)
    val rows = remember {
        listOf(
            listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P"),
            listOf("A", "S", "D", "F", "G", "H", "J", "K", "L", "⏎"),
            listOf("⇧", "Z", "X", "C", "V", "B", "N", "M", "⌫")
        )
    }

    @Composable
    fun MiniPad() {
        Column(
            modifier = Modifier
                .width(106.dp)
                .height(114.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(theme.tpBg)
                .border(1.dp, theme.tpBorder, RoundedCornerShape(14.dp))
                .clickable { DesktopKeyboardSoundEngine.play(interactiveSound) }
                .padding(8.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = if (trackpadPosition == TrackpadPosition.LEFT) "左侧触摸板" else "右侧触摸板",
                color = theme.tpLabel,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                listOf("左键", "右键").forEach { lbl ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(22.dp)
                            .clip(capShape)
                            .background(theme.modBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(lbl, color = theme.modFg, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Brush.verticalGradient(listOf(theme.dockBgTop, theme.dockBgBottom)))
            .border(1.5.dp, theme.dockBorder, RoundedCornerShape(20.dp))
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (trackpadPosition == TrackpadPosition.LEFT) {
            MiniPad()
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            rows.forEachIndexed { rIdx, keys ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    keys.forEach { lbl ->
                        val isAccent = lbl == "⏎"
                        val isMod = lbl == "⇧" || lbl == "⌫"
                        val bg = when {
                            isAccent -> theme.accentBg
                            isMod -> theme.modBg
                            else -> theme.keyBg
                        }
                        val fg = when {
                            isAccent -> theme.accentFg
                            isMod -> theme.modFg
                            else -> theme.keyFg
                        }
                        val wide = (rIdx == 2 && (lbl == "⇧" || lbl == "⌫")) || isAccent
                        Box(
                            modifier = Modifier
                                .then(if (wide) Modifier.weight(1.45f) else Modifier.weight(1f))
                                .height(34.dp)
                                .clip(capShape)
                                .background(bg)
                                .border(
                                    width = if (theme.style == KeyboardKeyStyle.TYPEWRITER) 1.5.dp else 1.dp,
                                    color = theme.keyBorder,
                                    shape = capShape
                                )
                                .clickable { DesktopKeyboardSoundEngine.play(interactiveSound, isLargeKey = wide) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(lbl, color = fg, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        if (trackpadPosition == TrackpadPosition.RIGHT) {
            MiniPad()
        }
    }
}
