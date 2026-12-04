package com.xg.meowdaemon.root

import android.util.Log
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * 基于 Root Shell 的远程 ADB (TCP/IP) 控制器。
 * 通过设置 service.adb.tcp.port 属性并重启 adbd 守护进程，实现一键开启或关闭网络调试。
 */
object RemoteAdbController {
    private const val TAG = "MeowDaemon.RemoteAdb"
    const val DEFAULT_PORT = 5555

    data class Status(
        val enabled: Boolean,
        val port: Int,
        val ipAddress: String?,
        val adbdRunning: Boolean
    )

    data class ActionResult(
        val success: Boolean,
        val message: String,
        val status: Status
    )

    /**
     * 查询当前远程 ADB 状态、监听端口以及设备局域网 IPv4 地址。
     */
    fun queryStatus(): Status {
        val res = RootShell.exec("getprop service.adb.tcp.port; echo '---'; getprop init.svc.adbd")
        var parsedPort = -1
        var adbdRunning = false

        if (res.isSuccess) {
            val parts = res.stdout.split("---")
            val portStr = parts.getOrNull(0)?.trim().orEmpty()
            val svcStr = parts.getOrNull(1)?.trim().orEmpty()
            parsedPort = portStr.toIntOrNull() ?: -1
            adbdRunning = (svcStr == "running")
        }

        val enabled = parsedPort > 0
        val ip = getLocalIpv4Address()
        return Status(
            enabled = enabled,
            port = if (enabled) parsedPort else DEFAULT_PORT,
            ipAddress = ip,
            adbdRunning = adbdRunning
        )
    }

    /**
     * 一键开启或关闭远程 ADB 调试。
     */
    fun setRemoteAdbEnabled(enabled: Boolean, port: Int = DEFAULT_PORT): ActionResult {
        val targetPort = if (enabled) port.coerceIn(1024, 65535) else -1
        val cmd = "setprop service.adb.tcp.port $targetPort && stop adbd && start adbd"
        val res = RootShell.exec(cmd, timeoutSeconds = 8)

        val latestStatus = queryStatus()
        if (!res.isSuccess) {
            val errDetail = res.stderr.ifBlank { "exitCode=${res.exitCode}" }
            Log.e(TAG, "切换远程 ADB 失败: $errDetail")
            return ActionResult(
                success = false,
                message = "切换失败：$errDetail",
                status = latestStatus
            )
        }

        val ok = if (enabled) latestStatus.enabled else !latestStatus.enabled
        val msg = when {
            enabled && ok -> "已开启远程 ADB（端口 ${latestStatus.port}）"
            !enabled && ok -> "已关闭远程 ADB"
            enabled -> "已写入端口，但 adbd 状态未生效，请检查系统 USB 调试开关"
            else -> "已执行关闭，但端口属性仍未清除"
        }
        Log.i(TAG, msg)
        return ActionResult(success = ok, message = msg, status = latestStatus)
    }

    /**
     * 获取当前设备局域网 IPv4 地址，优先返回 wlan / eth 接口地址。
     */
    fun getLocalIpv4Address(): String? {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            val candidates = mutableListOf<Pair<Int, String>>()

            for (intf in interfaces) {
                if (!intf.isUp || intf.isLoopback || intf.isVirtual) continue
                val name = intf.name.lowercase()
                val priority = when {
                    name.startsWith("wlan") -> 0
                    name.startsWith("eth") -> 1
                    name.startsWith("ap") || name.startsWith("rndis") -> 2
                    else -> 3
                }
                for (addr in intf.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val host = addr.hostAddress ?: continue
                        candidates.add(priority to host)
                    }
                }
            }
            candidates.minByOrNull { it.first }?.second?.let { return it }
        } catch (t: Throwable) {
            Log.w(TAG, "枚举网卡 IP 失败，尝试通过 ip route 兜底", t)
        }

        // Java 层枚举失败或受限时，使用 Root Shell 兜底读取默认路由源地址
        val routeRes = RootShell.exec("ip -4 route get 1 2>/dev/null")
        if (routeRes.isSuccess) {
            val match = Regex("""\bsrc\s+(\d+\.\d+\.\d+\.\d+)""").find(routeRes.stdout)
            if (match != null) {
                return match.groupValues[1]
            }
        }
        return null
    }
}
