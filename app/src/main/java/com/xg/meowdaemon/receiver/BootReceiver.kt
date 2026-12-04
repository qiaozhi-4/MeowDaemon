package com.xg.meowdaemon.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.xg.meowdaemon.common.DaemonPrefs
import com.xg.meowdaemon.service.MeowDaemonService

/**
 * 开机自启接收器：仅当启用「兼容前台服务兜底」时在开机拉起服务。
 * 默认方案 A（BatteryService Hook + service.d）无需拉起 App 进程即可在系统层生效。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_LOCKED_BOOT_COMPLETED) {
            if (DaemonPrefs.isFallbackServiceEnabled(context)) {
                MeowDaemonService.start(context)
            }
        }
    }
}
