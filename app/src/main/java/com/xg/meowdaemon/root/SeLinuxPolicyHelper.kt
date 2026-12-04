package com.xg.meowdaemon.root

import android.util.Log

/**
 * SELinux 动态放行与开机持久化工具。
 * 兼容 Magisk (magiskpolicy)、KernelSU (ksud) 与 APatch (apd)，
 * 为 system_server 授予读写电池控制 sysfs 节点的权限，从而无需 App 常驻后台。
 */
object SeLinuxPolicyHelper {
    private const val TAG = "MeowDaemon.SELinux"
    private const val SERVICE_D_SCRIPT = "/data/adb/service.d/meow_daemon_sepolicy.sh"
    private const val CONFIG_DIR = "/data/system/meow_daemon"
    const val CHARGE_CONF_PATH = "$CONFIG_DIR/charge.conf"

    data class PolicyStatus(
        val toolName: String?,
        val nodeLabel: String?,
        val appliedLive: Boolean,
        val persistedBoot: Boolean,
        val message: String
    )

    /**
     * 检测设备上可用的策略注入工具（ksud / magiskpolicy / apd）。
     * 兼容 PATH 未包含 /data/adb/ksu/bin 的精简环境。
     */
    fun detectPolicyTool(): String? {
        val candidates = listOf(
            "ksud" to "ksud sepolicy patch",
            "/data/adb/ksud" to "/data/adb/ksud sepolicy patch",
            "magiskpolicy" to "magiskpolicy --live",
            "apd" to "apd sepolicy patch",
            "/data/adb/apd" to "/data/adb/apd sepolicy patch"
        )
        for ((bin, cmd) in candidates) {
            val checkCmd = if (bin.startsWith("/")) {
                "test -x $bin && echo OK"
            } else {
                "command -v $bin >/dev/null 2>&1 && echo OK"
            }
            val res = RootShell.exec(checkCmd)
            if (res.isSuccess && res.stdout.contains("OK")) {
                return cmd
            }
        }
        return null
    }

    /**
     * 获取指定 sysfs 节点真实路径的 SELinux 类型标签（例如 vendor_sysfs_battery_supply）。
     */
    fun resolveNodeSeLinuxType(nodePath: String): String? {
        val res = RootShell.exec("readlink -f $nodePath | xargs ls -Z 2>/dev/null")
        if (!res.isSuccess || res.stdout.isBlank()) return null
        // 输出格式示例：u:object_r:vendor_sysfs_battery_supply:s0 /sys/...
        val contextPart = res.stdout.trim().split(Regex("\\s+")).firstOrNull() ?: return null
        val segments = contextPart.split(":")
        return segments.getOrNull(2)
    }

    /**
     * 立即执行动态放行，并将规则写入 /data/adb/service.d/ 以便每次开机自动生效。
     */
    fun applyAndPersist(nodePath: String): PolicyStatus {
        val toolCmd = detectPolicyTool()
            ?: return PolicyStatus(
                toolName = null,
                nodeLabel = null,
                appliedLive = false,
                persistedBoot = false,
                message = "未找到 magiskpolicy / ksud / apd，将使用兼容模式"
            )

        val label = resolveNodeSeLinuxType(nodePath) ?: "vendor_sysfs_battery_supply"
        val rules = listOf(
            "allow system_server $label dir { search getattr open read }",
            "allow system_server $label lnk_file { read getattr }",
            "allow system_server $label file { getattr open read write }"
        )

        val liveCmd = buildPolicyCommand(toolCmd, rules)
        val liveRes = RootShell.exec(liveCmd)
        val liveOk = liveRes.isSuccess

        // 确保配置目录存在且 system_server (uid=1000) 可读
        RootShell.exec("mkdir -p $CONFIG_DIR && chown 1000:1000 $CONFIG_DIR && chmod 755 $CONFIG_DIR")

        // 写入 /data/adb/service.d/ 开机脚本（Magisk / KSU / APatch 通用）
        val scriptContent = buildString {
            appendLine("#!/system/bin/sh")
            appendLine("# 喵驻 (MeowDaemon) 开机自动放行 system_server 读写电池控制节点")
            appendLine(liveCmd)
        }
        val writeScriptCmd = "mkdir -p /data/adb/service.d && cat << 'EOF' > $SERVICE_D_SCRIPT\n$scriptContent\nEOF\nchmod 0755 $SERVICE_D_SCRIPT"
        val persistRes = RootShell.exec(writeScriptCmd)
        val persistOk = persistRes.isSuccess

        Log.i(TAG, "SELinux 放行结果: tool=$toolCmd, label=$label, live=$liveOk, persist=$persistOk")
        return PolicyStatus(
            toolName = toolCmd.substringBefore(" "),
            nodeLabel = label,
            appliedLive = liveOk,
            persistedBoot = persistOk,
            message = if (liveOk) {
                "已通过 ${toolCmd.substringBefore(" ")} 放行 $label${if (persistOk) "（已设置开机自动生效）" else ""}"
            } else {
                "SELinux 规则注入失败: ${liveRes.stderr}"
            }
        )
    }

    /**
     * 将电量区间配置写入 /data/system/meow_daemon/charge.conf 供 system_server 直接读取。
     */
    fun writeChargeConfigForSystemServer(
        enabled: Boolean,
        minLevel: Int,
        maxLevel: Int,
        nodePath: String,
        pauseValue: String,
        resumeValue: String
    ): Boolean {
        val content = buildString {
            appendLine("enabled=$enabled")
            appendLine("min=$minLevel")
            appendLine("max=$maxLevel")
            appendLine("node=$nodePath")
            appendLine("pause=$pauseValue")
            appendLine("resume=$resumeValue")
        }
        val cmd = "mkdir -p $CONFIG_DIR && cat << 'EOF' > $CHARGE_CONF_PATH\n$content\nEOF\nchown 1000:1000 $CONFIG_DIR $CHARGE_CONF_PATH && chmod 644 $CHARGE_CONF_PATH"
        return RootShell.exec(cmd).isSuccess
    }

    private fun buildPolicyCommand(toolCmd: String, rules: List<String>): String {
        // magiskpolicy --live 支持一次传多条规则；ksud/apd sepolicy patch 仅接收单条规则参数，逐条执行最稳妥
        return if (toolCmd.contains("magiskpolicy")) {
            val quotedRules = rules.joinToString(" ") { "\"$it\"" }
            "$toolCmd $quotedRules"
        } else {
            rules.joinToString(" && ") { "$toolCmd \"$it\"" }
        }
    }
}
