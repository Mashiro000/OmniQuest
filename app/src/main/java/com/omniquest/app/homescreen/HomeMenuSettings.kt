package com.omniquest.app.homescreen

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

internal const val HomeUsageWindowDays = 30

internal enum class HomeIconOrder(val en: String, val zh: String) {
    MANUAL("Manual", "手动排列"),
    NAME_ASCENDING("Name (A–Z)", "名称升序"),
    NAME_DESCENDING("Name (Z–A)", "名称降序"),
    FOLDERS_FIRST("Folders first", "文件夹优先"),
    USAGE("By usage", "使用情况"),
}

internal enum class HomeMenuOption(val key: String, val default: Int, val range: IntRange) {
    ICON_ORDER("home_icon_order", 0, HomeIconOrder.entries.indices),
    SHOW_DROP_GUIDES("home_show_drop_guides", 0, 0..1),
    LOCK_LAYOUT("home_lock_layout", 0, 0..1),
    FOLDER_DRAG_MARGIN("home_folder_drag_margin_dp", 48, 24..96),
    DRAG_REBOUND("home_drag_rebound_percent", 55, 0..100),
    SYSTEM_APPS("show_system_apps", 0, 0..1),
    QUICK_TUNING("show_quick_debug", 0, 0..1),
    RAIL_OPACITY("home_rail_opacity_percent", 100, 0..100),
    ICON_SIZE("home_icon_size_percent", 87, 50..100),
    LABEL_SIZE("home_grid_label_sp", 14, 10..18),
    ICON_ROUNDING("icon_corner_percent", 50, 12..50),
    BLUR("edge_blur_percent", 100, 0..100),
    PAGE_OVERLAP("page_overlap_percent_v2", 220, 0..300),
    COLUMN_SPACING("home_column_spacing_percent", 100, 65..115),
    ROW_SPACING("home_row_spacing_percent", 100, 75..110),
    VERTICAL_PAGING("home_vertical_paging", 0, 0..1),
    RETREAT_DELAY("page_retreat_delay_percent", 5, 0..10),
    FADE_TRAVEL("page_fade_travel_percent", 20, 0..30),
    STEREO("page_stereo_enabled", 1, 0..1),
    DISPARITY("page_stereo_disparity_percent", 150, 0..300),
    SWITCH_OVERLAP_MS("home_switch_overlap_ms", 90, 0..300),
    RING_STAGGER_MS("home_ring_stagger_ms", 75, 0..150),
    INITIAL_FALLBACK_ICON("home_initial_fallback_icon", 1, 0..1);

    private val toggle get() = range.last == 1

    fun read(preferences: SharedPreferences): Int = when {
        toggle -> if (preferences.getBoolean(key, default != 0)) 1 else 0
        this == BLUR -> preferences.getFloat(key, default.toFloat()).toInt().coerceIn(range)
        this == PAGE_OVERLAP && !preferences.contains(key) -> {
            // Migrate the former maximum to the requested new default.
            val saved = preferences.getInt("page_overlap_percent", default)
            if (saved == 115) default else saved.coerceIn(range)
        }
        else -> preferences.getInt(key, default).coerceIn(range)
    }

    fun write(preferences: SharedPreferences, value: Int) {
        val editor = preferences.edit()
        when {
            toggle -> editor.putBoolean(key, value != 0)
            this == BLUR -> editor.putFloat(key, value.toFloat())
            else -> editor.putInt(key, value)
        }.apply()
    }
}

internal class HomeMenuSettings(private val preferences: SharedPreferences) {
    private val values = HomeMenuOption.entries.associateWith { mutableIntStateOf(it.read(preferences)) }
    val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        for (option in HomeMenuOption.entries) {
            if (key == null || key == option.key) set(option, option.read(preferences))
        }
    }

    operator fun get(option: HomeMenuOption): Int = values.getValue(option).intValue
    fun enabled(option: HomeMenuOption): Boolean = get(option) != 0

    operator fun set(option: HomeMenuOption, value: Int) {
        values.getValue(option).intValue = value.coerceIn(option.range)
    }

    fun save(option: HomeMenuOption) = option.write(preferences, get(option))
}

@Composable
internal fun rememberHomeMenuSettings(): HomeMenuSettings {
    val context = LocalContext.current
    val preferences = remember(context) {
        context.applicationContext.getSharedPreferences("home_screen", Context.MODE_PRIVATE)
    }
    val settings = remember(preferences) { HomeMenuSettings(preferences) }
    DisposableEffect(preferences, settings) {
        preferences.registerOnSharedPreferenceChangeListener(settings.listener)
        settings.listener.onSharedPreferenceChanged(preferences, null)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(settings.listener) }
    }
    return settings
}
