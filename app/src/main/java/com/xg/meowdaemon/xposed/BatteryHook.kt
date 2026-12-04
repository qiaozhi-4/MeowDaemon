package com.xg.meowdaemon.xposed

import com.xg.meowdaemon.common.DaemonContract
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.io.File

/**
 * 运行在 system_server 内的电量区间控制器。
 * 通过 Hook BatteryService 实时感知电量变化，直接读写已由 magiskpolicy/ksud 放行的 sysfs 节点，
 * 从而实现无需 App 常驻后台与通知栏通知的无感控电。
 */
object BatteryHook {
    private const val TAG = "MeowDaemon.BatteryHook"
    private const val CHARGE_CONF_PATH = "/data/system/meow_daemon/charge.conf"

    @Volatile
    var chargeEnabled: Boolean = true

    @Volatile
    var minLevel: Int = DaemonContract.DEFAULT_MIN_LEVEL

    @Volatile
    var maxLevel: Int = DaemonContract.DEFAULT_MAX_LEVEL

    @Volatile
    var nodePath: String = DaemonContract.DEFAULT_NODE_PATH

    @Volatile
    var pauseValue: String = DaemonContract.DEFAULT_PAUSE_VALUE

    @Volatile
    var resumeValue: String = DaemonContract.DEFAULT_RESUME_VALUE

    @Volatile
    private var lastBatteryLevel: Int = -1

    @Volatile
    private var batteryServiceInstance: Any? = null

    fun init(classLoader: ClassLoader) {
        loadConfigFromDisk()

        try {
            val bsClass = Class.forName("com.android.server.BatteryService", false, classLoader)

            // processValuesLocked 在每次电池信息更新后执行（Android 8 ~ 15 通用）
            val hooked = XposedBridge.hookAllMethods(bsClass, "processValuesLocked", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    batteryServiceInstance = param.thisObject
                    val level = extractBatteryLevel(param.thisObject)
                    if (level in 0..100) {
                        lastBatteryLevel = level
                        evaluateAndApply(level, force = false)
                    }
                }
            })

            if (hooked.isEmpty()) {
                // 个别定制 ROM 兜底 Hook sendIntentLocked
                XposedBridge.hookAllMethods(bsClass, "sendIntentLocked", object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        batteryServiceInstance = param.thisObject
                        val level = extractBatteryLevel(param.thisObject)
                        if (level in 0..100) {
                            lastBatteryLevel = level
                            evaluateAndApply(level, force = false)
                        }
                    }
                })
            }

            XposedBridge.log("$TAG: BatteryService Hook 注册成功")
        } catch (t: Throwable) {
            XposedBridge.log("$TAG: Hook BatteryService 失败: ${t.message}")
        }
    }

    /**
     * 从本地持久化配置文件加载最新控电参数（开机后 system_server 即可独立生效）。
     */
    fun loadConfigFromDisk() {
        try {
            val file = File(CHARGE_CONF_PATH)
            if (!file.exists() || !file.canRead()) return

            val map = mutableMapOf<String, String>()
            file.readLines().forEach { line ->
                val idx = line.indexOf('=')
                if (idx > 0) {
                    map[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
                }
            }

            chargeEnabled = map["enabled"]?.toBooleanStrictOrNull() ?: chargeEnabled
            minLevel = map["min"]?.toIntOrNull()?.coerceIn(10, 95) ?: minLevel
            maxLevel = map["max"]?.toIntOrNull()?.coerceIn(minLevel + 5, 100) ?: maxLevel
            nodePath = map["node"]?.takeIf { it.isNotBlank() } ?: nodePath
            pauseValue = map["pause"]?.takeIf { it.isNotBlank() } ?: pauseValue
            resumeValue = map["resume"]?.takeIf { it.isNotBlank() } ?: resumeValue

            XposedBridge.log(
                "$TAG: 已加载磁盘配置 enabled=$chargeEnabled, range=$minLevel-$maxLevel, node=$nodePath"
            )
        } catch (t: Throwable) {
            XposedBridge.log("$TAG: 读取磁盘配置失败: ${t.message}")
        }
    }

    /**
     * 外部广播同步配置后立即重算一次当前充电策略。
     */
    fun onConfigUpdated(
        enabled: Boolean,
        min: Int,
        max: Int,
        node: String?,
        pause: String?,
        resume: String?
    ) {
        chargeEnabled = enabled
        minLevel = min.coerceIn(10, 95)
        maxLevel = max.coerceIn(minLevel + 5, 100)
        if (!node.isNullOrBlank()) nodePath = node
        if (!pause.isNullOrBlank()) pauseValue = pause
        if (!resume.isNullOrBlank()) resumeValue = resume

        val level = batteryServiceInstance?.let { extractBatteryLevel(it) }
            ?.takeIf { it in 0..100 }
            ?: lastBatteryLevel

        if (level in 0..100) {
            evaluateAndApply(level, force = true)
        } else if (!chargeEnabled) {
            writeNodeValue(resumeValue)
        }
    }

    private fun evaluateAndApply(level: Int, force: Boolean) {
        val file = File(nodePath)
        if (!file.exists()) return

        val currentVal = runCatching { file.readText().trim() }.getOrNull() ?: return
        val isPaused = (currentVal == pauseValue)

        if (!chargeEnabled) {
            if (isPaused) {
                writeNodeValue(resumeValue)
            }
            return
        }

        when {
            level >= maxLevel -> {
                if (!isPaused || force && currentVal != pauseValue) {
                    if (writeNodeValue(pauseValue)) {
                        XposedBridge.log("$TAG: 电量 $level% >= $maxLevel%，已停止充电")
                    }
                }
            }

            level <= minLevel -> {
                if (isPaused || force && currentVal != resumeValue) {
                    if (writeNodeValue(resumeValue)) {
                        XposedBridge.log("$TAG: 电量 $level% <= $minLevel%，已恢复充电")
                    }
                }
            }
        }
    }

    private fun writeNodeValue(value: String): Boolean {
        return try {
            File(nodePath).writeText(value)
            true
        } catch (t: Throwable) {
            // 若尚未执行 magiskpolicy/ksud 放行会抛出 Permission denied，交由兜底或下次放行后恢复
            XposedBridge.log("$TAG: 写入 $nodePath 失败（请确认 SELinux 放行）: ${t.message}")
            false
        }
    }

    private fun extractBatteryLevel(batteryService: Any): Int {
        return try {
            val healthInfo = XposedHelpers.getObjectField(batteryService, "mHealthInfo")
            if (healthInfo != null) {
                XposedHelpers.getIntField(healthInfo, "batteryLevel")
            } else {
                XposedHelpers.getIntField(batteryService, "mBatteryLevel")
            }
        } catch (_: Throwable) {
            runCatching { XposedHelpers.getIntField(batteryService, "mBatteryLevel") }.getOrDefault(-1)
        }
    }
}
