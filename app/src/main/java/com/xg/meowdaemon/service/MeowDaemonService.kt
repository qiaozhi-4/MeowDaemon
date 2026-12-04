package com.xg.meowdaemon.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.xg.meowdaemon.MainActivity
import com.xg.meowdaemon.common.DaemonContract
import com.xg.meowdaemon.common.DaemonPrefs
import com.xg.meowdaemon.root.ChargeController
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * 喵驻常驻守护前台服务。
 *
 * 负责：
 * 1. 监听系统电量变化并执行 60%-80%（可自定义）滞回充放电控制；
 * 2. 持有 PARTIAL_WAKE_LOCK 保障调试机后台与 ADB 连接不休眠；
 * 3. 在服务启动时向 system_server 同步一次 Xposed 配置。
 */
class MeowDaemonService : Service() {

    companion object {
        private const val CHANNEL_ID = "meow_daemon_channel"
        private const val NOTIFICATION_ID = 1001

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var latestStatusSummary: String = "守护服务未启动"
            private set

        @Volatile
        var latestBatteryLevel: Int = -1
            private set

        fun start(context: Context) {
            val intent = Intent(context, MeowDaemonService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MeowDaemonService::class.java))
        }
    }

    private val worker = Executors.newSingleThreadScheduledExecutor()
    private var periodicTask: ScheduledFuture<*>? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private val batteryAndControlReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_BATTERY_CHANGED -> {
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                    if (level >= 0 && scale > 0) {
                        val percent = (level * 100) / scale
                        latestBatteryLevel = percent
                        scheduleEvaluate(percent)
                    }
                }

                DaemonContract.ACTION_REFRESH_CHARGE_POLICY -> {
                    scheduleEvaluate(readBatteryPercentFallback())
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification("正在初始化调试机常驻守护…"))

        acquireWakeLock()
        DaemonPrefs.syncConfigToSystemServer(this)

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(DaemonContract.ACTION_REFRESH_CHARGE_POLICY)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(batteryAndControlReceiver, filter, RECEIVER_EXPORTED)
        } else {
            registerReceiver(batteryAndControlReceiver, filter)
        }

        // 每 30 秒兜底巡检一次电量（防止停充期间部分系统减少电量广播频率）
        periodicTask = worker.scheduleWithFixedDelay(
            { evaluateChargePolicy(readBatteryPercentFallback()) },
            2,
            30,
            TimeUnit.SECONDS
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        DaemonPrefs.syncConfigToSystemServer(this)
        scheduleEvaluate(readBatteryPercentFallback())
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 划掉最近任务卡片时保持守护服务存活，避免电量控制中断
        start(applicationContext)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isRunning = false
        periodicTask?.cancel(true)
        runCatching { unregisterReceiver(batteryAndControlReceiver) }
        // 服务停止时恢复正常充电，避免设备无法充电
        worker.execute { ChargeController.setChargingPaused(false) }
        worker.shutdown()
        releaseWakeLock()
        latestStatusSummary = "守护服务已停止"
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun scheduleEvaluate(level: Int) {
        if (level < 0) return
        worker.execute { evaluateChargePolicy(level) }
    }

    private fun evaluateChargePolicy(level: Int) {
        if (level < 0) return
        latestBatteryLevel = level
        val enabled = DaemonPrefs.isChargeLimitEnabled(this)
        val min = DaemonPrefs.getChargeMinLevel(this)
        val max = DaemonPrefs.getChargeMaxLevel(this)
        val summary = ChargeController.evaluateAndApply(enabled, level, min, max)
        latestStatusSummary = summary
        updateNotification(summary)
    }

    private fun readBatteryPercentFallback(): Int {
        val bm = getSystemService(BATTERY_SERVICE) as? BatteryManager
        val cap = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        return if (cap in 0..100) cap else latestBatteryLevel
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MeowDaemon::KeepAlive").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "喵驻常驻守护",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "显示调试机电量区间保护与伪息屏守护状态"
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(content: String): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_charging)
            .setContentTitle("喵驻 · 调试机常驻中")
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun updateNotification(content: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIFICATION_ID, buildNotification(content))
    }
}
