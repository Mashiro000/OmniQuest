package com.omniquest.core.model

object SpatialAppContract {
    const val PICK = "com.omniquest.omnispace.PICK_APP"
    const val CALLBACK = "callback"
    const val KIND = "kind"
    const val PACKAGE = "package"
    const val ACTIVITY = "activity"
    const val LABEL = "label"
    const val PHONE = "phone"
    const val MIRROR = "mirror"
    const val QUEST = "quest"
    const val QUEST_STEREO = "quest_stereo"
    const val TOOL = "tool"
    const val EXTERNAL_TOOL = "external_tool"
    const val SLOT = "slot"
    const val SURFACE = "surface"
    const val DISPLAY = "display"
    const val WIDTH = "width"
    const val HEIGHT = "height"
    const val POINTER = "pointer"
    const val ACTION = "action"
    const val X = "x"
    const val Y = "y"
    const val ERROR = "error"
    const val COMMAND_NAME = "command"
    const val VALUE = "value"
    const val SCREEN_OFF = "screen_off"
    const val MUTED = "muted"
    const val AUDIO = "audio"
    const val SINGLE_APP = "single_app"
    const val FPS = "fps"
    const val CODEC = "codec"
    const val DPI = "dpi"

    /** Phone panel toolbar / quick-control commands, mirroring the 2D OmniLink window. */
    const val CMD_BACK = "back"
    const val CMD_HOME = "home"
    const val CMD_RECENTS = "recents"
    const val CMD_ROTATE = "rotate"
    const val CMD_NOTIFICATIONS = "notifications"
    const val CMD_SETTINGS = "settings"
    const val CMD_SCREEN_POWER = "screen_power"
    const val CMD_MUTE = "mute"
    const val CMD_DPI = "dpi"
    const val CMD_STEREO = "stereo"
    const val OPEN = 1
    const val CLOSE = 2
    const val TOUCH = 3
    const val FAILED = 4
    const val COMMAND = 5
    const val STATE = 6
    const val CATALOG_REQUEST = 7
    const val CATALOG_RESPONSE = 8
    const val CATALOG_ICONS = 9
    const val LAUNCH_IMMERSIVE = 10
    const val LAUNCH_TOOL = 11

    const val APPS_PACKAGE = "apps_package"
    const val APPS_ACTIVITY = "apps_activity"
    const val APPS_LABEL = "apps_label"
    const val APPS_KIND = "apps_kind"
    const val APPS_IMMERSIVE = "apps_immersive"
    const val APPS_SYSTEM = "apps_system"
    const val APPS_CORNER_PERCENT = "apps_corner_percent"
    const val ICON_KEYS = "icon_keys"

    // Synced HomeMenuSettings from 2D HomeScreen
    const val SETTING_ICON_ROUNDING = "setting_icon_rounding"
    const val SETTING_ICON_SIZE = "setting_icon_size"
    const val SETTING_LABEL_SIZE = "setting_label_size"
    const val SETTING_SYSTEM_APPS = "setting_system_apps"
    const val SETTING_RAIL_OPACITY = "setting_rail_opacity"
    const val SETTING_COLUMN_SPACING = "setting_column_spacing"
    const val SETTING_ROW_SPACING = "setting_row_spacing"
    const val SETTING_RING_STAGGER_MS = "setting_ring_stagger_ms"
    const val SETTING_SWITCH_OVERLAP_MS = "setting_switch_overlap_ms"
}
