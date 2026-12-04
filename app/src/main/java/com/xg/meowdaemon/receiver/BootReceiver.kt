package com.xg.meowdaemon.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.xg.meowdaemon.service.MeowDaemonService

/**
 * 开机自启接收器：设备重启后自动拉起喵驻守护服务与电量保护。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_LOCKED_BOOT_COMPLETED) {
            MeowDaemonService.start(context)
        }
    }
}
