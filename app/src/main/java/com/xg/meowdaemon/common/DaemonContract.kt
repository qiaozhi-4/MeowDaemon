package com.xg.meowdaemon.common

/**
 * 喵驻全局通信契约与配置常量。
 */
object DaemonContract {
    const val PACKAGE_NAME = "com.xg.meowdaemon"
    const val XPOSED_PREFS_NAME = "meow_xposed_prefs"
    const val APP_PREFS_NAME = "meow_daemon_prefs"

    // Xposed 配置键
    const val KEY_PREVENT_SLEEP_LOCK = "prevent_sleep_lock"
    const val KEY_POWER_KEY_FAKE_SCREEN = "power_key_fake_screen"
    const val KEY_FAKE_SCREEN_ACTIVE = "fake_screen_active"

    // 电量区间控制配置键
    const val KEY_CHARGE_LIMIT_ENABLED = "charge_limit_enabled"
    const val KEY_CHARGE_MIN_LEVEL = "charge_min_level"
    const val KEY_CHARGE_MAX_LEVEL = "charge_max_level"
    const val KEY_CHARGE_NODE_PATH = "charge_node_path"
    const val KEY_CHARGE_PAUSE_VALUE = "charge_pause_value"
    const val KEY_CHARGE_RESUME_VALUE = "charge_resume_value"

    const val DEFAULT_MIN_LEVEL = 60
    const val DEFAULT_MAX_LEVEL = 80
    const val DEFAULT_NODE_PATH = "/sys/class/power_supply/battery/input_suspend"
    const val DEFAULT_PAUSE_VALUE = "1"
    const val DEFAULT_RESUME_VALUE = "0"

    // system_server <-> App 实时同步广播
    const val ACTION_SYNC_CONFIG = "com.xg.meowdaemon.ACTION_SYNC_CONFIG"
    const val ACTION_SET_FAKE_SCREEN = "com.xg.meowdaemon.ACTION_SET_FAKE_SCREEN"
    const val ACTION_TOGGLE_FAKE_SCREEN = "com.xg.meowdaemon.ACTION_TOGGLE_FAKE_SCREEN"
    const val ACTION_FAKE_SCREEN_STATE = "com.xg.meowdaemon.ACTION_FAKE_SCREEN_STATE"

    // Root 守护服务控制广播
    const val ACTION_REFRESH_CHARGE_POLICY = "com.xg.meowdaemon.ACTION_REFRESH_CHARGE_POLICY"

    const val EXTRA_FAKE_SCREEN_OFF = "fake_screen_off"

    // 应用更新配置键
    const val KEY_AUTO_CHECK_UPDATE = "auto_check_update"
    const val KEY_USE_GITHUB_MIRROR = "use_github_mirror"
    const val KEY_IGNORED_VERSION_CODE = "ignored_version_code"

    const val UPDATE_MANIFEST_URL =
        "https://github.com/qiaozhi-4/MeowDaemon/releases/latest/download/version.json"
    const val GITHUB_RELEASES_URL =
        "https://github.com/qiaozhi-4/MeowDaemon/releases"
    const val DEFAULT_GITHUB_MIRROR_PREFIX = "https://gh-proxy.com/"
}
