package com.xg.meowdaemon.xposed

import android.os.Build
import android.os.IBinder
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers

/**
 * 物理屏幕电源模式控制工具（伪息屏核心）。
 * 通过反射调用 SurfaceControl / DisplayControl 关闭或恢复面板供电，
 * 同时保持系统级 Interactive 唤醒与不锁屏状态。
 */
object DisplayPowerHelper {
    private const val TAG = "MeowDaemon.Display"
    const val POWER_MODE_OFF = 0
    const val POWER_MODE_NORMAL = 2

    @Volatile
    var isFakeScreenOff: Boolean = false
        private set

    /**
     * 切换物理屏幕电源状态。
     *
     * @param classLoader system_server 的 ClassLoader
     * @param turnOff true 表示关闭物理屏幕（伪息屏），false 表示恢复点亮
     * @return 是否成功执行到底层显示控制
     */
    fun setDisplayPower(classLoader: ClassLoader, turnOff: Boolean): Boolean {
        val mode = if (turnOff) POWER_MODE_OFF else POWER_MODE_NORMAL
        return try {
            val surfaceControlClass = Class.forName("android.view.SurfaceControl", false, classLoader)
            val tokens = resolveDisplayTokens(classLoader, surfaceControlClass)
            if (tokens.isEmpty()) {
                XposedBridge.log("$TAG: 未获取到任何内置物理屏幕 Token")
                false
            } else {
                for (token in tokens) {
                    XposedHelpers.callStaticMethod(
                        surfaceControlClass,
                        "setDisplayPowerMode",
                        token,
                        mode
                    )
                }
                isFakeScreenOff = turnOff
                XposedBridge.log("$TAG: 物理屏幕状态已切换 -> ${if (turnOff) "伪息屏(OFF)" else "亮屏(NORMAL)"}")
                true
            }
        } catch (t: Throwable) {
            XposedBridge.log("$TAG: 切换屏幕电源模式失败: ${t.message}")
            XposedBridge.log(t)
            false
        }
    }

    /**
     * 兼容 Android 8 ~ Android 15+ 的物理屏幕 Token 获取。
     */
    private fun resolveDisplayTokens(
        classLoader: ClassLoader,
        surfaceControlClass: Class<*>
    ): List<IBinder> {
        val result = mutableListOf<IBinder>()
        val sdk = Build.VERSION.SDK_INT

        if (sdk < Build.VERSION_CODES.Q) {
            val token = XposedHelpers.callStaticMethod(surfaceControlClass, "getBuiltInDisplay", 0) as? IBinder
            if (token != null) result.add(token)
            return result
        }

        // Android 14+ (API 34+) 将物理屏幕 Token 查询迁移到了 DisplayControl
        if (sdk >= 34) {
            try {
                val displayControlClass = Class.forName(
                    "com.android.server.display.DisplayControl",
                    false,
                    classLoader
                )
                val tokens = XposedHelpers.callStaticMethod(
                    displayControlClass,
                    "getPhysicalDisplayTokens"
                ) as? Array<*>
                if (tokens != null) {
                    for (item in tokens) {
                        if (item is IBinder) result.add(item)
                    }
                    if (result.isNotEmpty()) return result
                }
            } catch (_: Throwable) {
                // 回退到 SurfaceControl 方案
            }
        }

        // Android 10 ~ 13 (API 29..33) 首选 getPhysicalDisplayIds + getPhysicalDisplayToken
        try {
            val ids = XposedHelpers.callStaticMethod(surfaceControlClass, "getPhysicalDisplayIds") as? LongArray
            if (ids != null && ids.isNotEmpty()) {
                for (id in ids) {
                    val token = XposedHelpers.callStaticMethod(
                        surfaceControlClass,
                        "getPhysicalDisplayToken",
                        id
                    ) as? IBinder
                    if (token != null) result.add(token)
                }
                if (result.isNotEmpty()) return result
            }
        } catch (_: Throwable) {
            // 继续回退到 getInternalDisplayToken
        }

        val internalToken = runCatching {
            XposedHelpers.callStaticMethod(surfaceControlClass, "getInternalDisplayToken") as? IBinder
        }.getOrNull()
        if (internalToken != null) {
            result.add(internalToken)
        }
        return result
    }
}
