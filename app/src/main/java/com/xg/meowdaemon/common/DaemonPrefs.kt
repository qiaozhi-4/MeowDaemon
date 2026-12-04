package com.xg.meowdaemon.common

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences

/**
 * 喵驻统一配置管理。
 * 同时维护常规 App 配置与供 LSPosed 读取的 XSharedPreferences，并支持实时广播同步。
 */
object DaemonPrefs {

    private fun appPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(DaemonContract.APP_PREFS_NAME, Context.MODE_PRIVATE)
    }

    @SuppressLint("WorldReadableFiles")
    private fun xposedPrefs(context: Context): SharedPreferences? {
        return try {
            @Suppress("DEPRECATION")
            context.getSharedPreferences(DaemonContract.XPOSED_PREFS_NAME, Context.MODE_WORLD_READABLE)
        } catch (_: SecurityException) {
            // 未激活 LSPosed 新版 XSharedPreferences 时会抛出 SecurityException，回退到广播同步
            null
        }
    }

    fun isPreventSleepLock(context: Context): Boolean {
        return appPrefs(context).getBoolean(DaemonContract.KEY_PREVENT_SLEEP_LOCK, true)
    }

    fun setPreventSleepLock(context: Context, enabled: Boolean) {
        appPrefs(context).edit().putBoolean(DaemonContract.KEY_PREVENT_SLEEP_LOCK, enabled).apply()
        xposedPrefs(context)?.edit()?.putBoolean(DaemonContract.KEY_PREVENT_SLEEP_LOCK, enabled)?.apply()
        syncConfigToSystemServer(context)
    }

    fun isPowerKeyFakeScreen(context: Context): Boolean {
        return appPrefs(context).getBoolean(DaemonContract.KEY_POWER_KEY_FAKE_SCREEN, true)
    }

    fun setPowerKeyFakeScreen(context: Context, enabled: Boolean) {
        appPrefs(context).edit().putBoolean(DaemonContract.KEY_POWER_KEY_FAKE_SCREEN, enabled).apply()
        xposedPrefs(context)?.edit()?.putBoolean(DaemonContract.KEY_POWER_KEY_FAKE_SCREEN, enabled)?.apply()
        syncConfigToSystemServer(context)
    }

    fun isChargeLimitEnabled(context: Context): Boolean {
        return appPrefs(context).getBoolean(DaemonContract.KEY_CHARGE_LIMIT_ENABLED, true)
    }

    fun setChargeLimitEnabled(context: Context, enabled: Boolean) {
        appPrefs(context).edit().putBoolean(DaemonContract.KEY_CHARGE_LIMIT_ENABLED, enabled).apply()
    }

    fun getChargeMinLevel(context: Context): Int {
        return appPrefs(context).getInt(DaemonContract.KEY_CHARGE_MIN_LEVEL, DaemonContract.DEFAULT_MIN_LEVEL)
    }

    fun getChargeMaxLevel(context: Context): Int {
        return appPrefs(context).getInt(DaemonContract.KEY_CHARGE_MAX_LEVEL, DaemonContract.DEFAULT_MAX_LEVEL)
    }

    fun setChargeRange(context: Context, minLevel: Int, maxLevel: Int) {
        val safeMin = minLevel.coerceIn(10, 95)
        val safeMax = maxLevel.coerceIn(safeMin + 5, 100)
        appPrefs(context).edit()
            .putInt(DaemonContract.KEY_CHARGE_MIN_LEVEL, safeMin)
            .putInt(DaemonContract.KEY_CHARGE_MAX_LEVEL, safeMax)
            .apply()
    }

    fun getChargeNodePath(context: Context): String {
        return appPrefs(context).getString(
            DaemonContract.KEY_CHARGE_NODE_PATH,
            DaemonContract.DEFAULT_NODE_PATH
        ) ?: DaemonContract.DEFAULT_NODE_PATH
    }

    fun getChargePauseValue(context: Context): String {
        return appPrefs(context).getString(
            DaemonContract.KEY_CHARGE_PAUSE_VALUE,
            DaemonContract.DEFAULT_PAUSE_VALUE
        ) ?: DaemonContract.DEFAULT_PAUSE_VALUE
    }

    fun getChargeResumeValue(context: Context): String {
        return appPrefs(context).getString(
            DaemonContract.KEY_CHARGE_RESUME_VALUE,
            DaemonContract.DEFAULT_RESUME_VALUE
        ) ?: DaemonContract.DEFAULT_RESUME_VALUE
    }

    fun setChargeNodeMeta(context: Context, path: String, pauseValue: String, resumeValue: String) {
        appPrefs(context).edit()
            .putString(DaemonContract.KEY_CHARGE_NODE_PATH, path)
            .putString(DaemonContract.KEY_CHARGE_PAUSE_VALUE, pauseValue)
            .putString(DaemonContract.KEY_CHARGE_RESUME_VALUE, resumeValue)
            .apply()
    }

    /**
     * 将防锁屏、伪息屏与电量区间配置实时推送至 system_server。
     */
    fun syncConfigToSystemServer(context: Context) {
        val intent = Intent(DaemonContract.ACTION_SYNC_CONFIG).apply {
            setPackage("android")
            putExtra(DaemonContract.KEY_PREVENT_SLEEP_LOCK, isPreventSleepLock(context))
            putExtra(DaemonContract.KEY_POWER_KEY_FAKE_SCREEN, isPowerKeyFakeScreen(context))
            putExtra(DaemonContract.KEY_CHARGE_LIMIT_ENABLED, isChargeLimitEnabled(context))
            putExtra(DaemonContract.KEY_CHARGE_MIN_LEVEL, getChargeMinLevel(context))
            putExtra(DaemonContract.KEY_CHARGE_MAX_LEVEL, getChargeMaxLevel(context))
            putExtra(DaemonContract.KEY_CHARGE_NODE_PATH, getChargeNodePath(context))
            putExtra(DaemonContract.KEY_CHARGE_PAUSE_VALUE, getChargePauseValue(context))
            putExtra(DaemonContract.KEY_CHARGE_RESUME_VALUE, getChargeResumeValue(context))
        }
        context.sendBroadcast(intent)
    }

    /**
     * 请求 system_server 切换或设置伪息屏状态。
     */
    fun setFakeScreenOff(context: Context, turnOff: Boolean) {
        val intent = Intent(DaemonContract.ACTION_SET_FAKE_SCREEN).apply {
            setPackage("android")
            putExtra(DaemonContract.EXTRA_FAKE_SCREEN_OFF, turnOff)
        }
        context.sendBroadcast(intent)
    }

    fun toggleFakeScreen(context: Context) {
        val intent = Intent(DaemonContract.ACTION_TOGGLE_FAKE_SCREEN).apply {
            setPackage("android")
        }
        context.sendBroadcast(intent)
    }

    fun isAutoCheckUpdate(context: Context): Boolean {
        return appPrefs(context).getBoolean(DaemonContract.KEY_AUTO_CHECK_UPDATE, true)
    }

    fun setAutoCheckUpdate(context: Context, enabled: Boolean) {
        appPrefs(context).edit().putBoolean(DaemonContract.KEY_AUTO_CHECK_UPDATE, enabled).apply()
    }

    fun isUseGitHubMirror(context: Context): Boolean {
        return appPrefs(context).getBoolean(DaemonContract.KEY_USE_GITHUB_MIRROR, false)
    }

    fun setUseGitHubMirror(context: Context, enabled: Boolean) {
        appPrefs(context).edit().putBoolean(DaemonContract.KEY_USE_GITHUB_MIRROR, enabled).apply()
    }

    fun getIgnoredVersionCode(context: Context): Int {
        return appPrefs(context).getInt(DaemonContract.KEY_IGNORED_VERSION_CODE, 0)
    }

    fun setIgnoredVersionCode(context: Context, versionCode: Int) {
        appPrefs(context).edit().putInt(DaemonContract.KEY_IGNORED_VERSION_CODE, versionCode).apply()
    }
}
