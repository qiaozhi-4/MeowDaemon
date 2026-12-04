package com.xg.meowdaemon.root

import android.util.Log

/**
 * 基于内核 sysfs 节点的硬件充电控制器。
 * 支持滞回区间控制（默认 60% - 80%），避免在阈值附近频繁启停充电。
 */
object ChargeController {
    private const val TAG = "MeowDaemon.Charge"

    /**
     * 常见 Android 设备的充电控制节点定义。
     * @property path sysfs 文件路径
     * @property pauseValue 暂停充电时写入的值
     * @property resumeValue 恢复充电时写入的值
     */
    data class ChargeNode(
        val name: String,
        val path: String,
        val pauseValue: String,
        val resumeValue: String
    )

    private val CANDIDATE_NODES = listOf(
        ChargeNode(
            name = "input_suspend",
            path = "/sys/class/power_supply/battery/input_suspend",
            pauseValue = "1",
            resumeValue = "0"
        ),
        ChargeNode(
            name = "battery_charging_enabled",
            path = "/sys/class/power_supply/battery/battery_charging_enabled",
            pauseValue = "0",
            resumeValue = "1"
        ),
        ChargeNode(
            name = "charging_enabled",
            path = "/sys/class/power_supply/battery/charging_enabled",
            pauseValue = "0",
            resumeValue = "1"
        )
    )

    @Volatile
    var detectedNode: ChargeNode? = null
        private set

    @Volatile
    var isChargingPaused: Boolean = false
        private set

    /**
     * 探测当前设备可用的充电控制节点。
     */
    fun detectNode(): ChargeNode? {
        detectedNode?.let { return it }
        for (node in CANDIDATE_NODES) {
            val res = RootShell.exec("test -e ${node.path} && cat ${node.path}")
            if (res.isSuccess && res.stdout.isNotEmpty()) {
                detectedNode = node
                isChargingPaused = (res.stdout.trim() == node.pauseValue)
                Log.i(TAG, "探测到充电控制节点: ${node.name} (${node.path}), 当前值=${res.stdout.trim()}")
                return node
            }
        }
        Log.w(TAG, "未探测到支持的充电控制 sysfs 节点")
        return null
    }

    /**
     * 设置是否暂停充电。
     */
    fun setChargingPaused(pause: Boolean): Boolean {
        val node = detectNode() ?: return false
        val targetValue = if (pause) node.pauseValue else node.resumeValue
        val res = RootShell.exec("echo $targetValue > ${node.path}")
        if (res.isSuccess) {
            isChargingPaused = pause
            Log.i(TAG, "充电状态已更新 -> ${if (pause) "已暂停充电" else "已恢复充电"} (${node.name}=$targetValue)")
            return true
        }
        Log.e(TAG, "写入 ${node.path} 失败: ${res.stderr}")
        return false
    }

    /**
     * 根据当前电量和目标区间 [minLevel, maxLevel] 执行滞回控制。
     *
     * @return 操作描述（用于界面和通知栏展示）
     */
    fun evaluateAndApply(
        enabled: Boolean,
        currentLevel: Int,
        minLevel: Int,
        maxLevel: Int
    ): String {
        if (!enabled) {
            if (isChargingPaused) {
                setChargingPaused(false)
            }
            return "电量区间保护已关闭（正常充电）"
        }

        val node = detectNode() ?: return "未检测到可用的充电控制节点或无 Root 权限"

        // 先同步读取一次节点实际值，防止外部修改导致状态不一致
        val currentVal = RootShell.exec("cat ${node.path}").stdout.trim()
        isChargingPaused = (currentVal == node.pauseValue)

        return when {
            currentLevel >= maxLevel -> {
                if (!isChargingPaused) {
                    val ok = setChargingPaused(true)
                    if (ok) "电量 $currentLevel% ≥ $maxLevel%，已停止充电"
                    else "停止充电失败（Root 写入被拒绝）"
                } else {
                    "电量 $currentLevel% ≥ $maxLevel%，维持停充保护"
                }
            }

            currentLevel <= minLevel -> {
                if (isChargingPaused) {
                    val ok = setChargingPaused(false)
                    if (ok) "电量 $currentLevel% ≤ $minLevel%，已恢复充电"
                    else "恢复充电失败（Root 写入被拒绝）"
                } else {
                    "电量 $currentLevel% ≤ $minLevel%，正在充电"
                }
            }

            else -> {
                val stateText = if (isChargingPaused) "停充滑行中" else "正常充电中"
                "电量 $currentLevel%（目标 $minLevel%-$maxLevel% · $stateText）"
            }
        }
    }
}
