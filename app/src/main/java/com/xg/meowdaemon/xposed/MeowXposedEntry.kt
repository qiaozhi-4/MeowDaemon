package com.xg.meowdaemon.xposed

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import com.xg.meowdaemon.common.DaemonContract
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XSharedPreferences
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

/**
 * 喵驻 (MeowDaemon) LSPosed 模块入口。
 *
 * 核心职责（运行在 system_server / android 作用域）：
 * 1. 禁止调试机自动休眠与锁屏（拦截超时 goToSleep 与 Keyguard 锁屏触发）；
 * 2. 支持电源键或外部广播一键切换「伪息屏」（关闭物理屏幕背光但保持系统常驻运行）。
 */
class MeowXposedEntry : IXposedHookLoadPackage {

    companion object {
        private const val TAG = "MeowDaemon.Xposed"

        // PowerManager.GO_TO_SLEEP_REASON_TIMEOUT = 2
        private const val GO_TO_SLEEP_REASON_TIMEOUT = 2
    }

    @Volatile
    private var preventSleepLock = true

    @Volatile
    private var powerKeyFakeScreen = true

    @Volatile
    private var systemContext: Context? = null

    private var xPrefs: XSharedPreferences? = null

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != "android") return

        initPreferences()
        val classLoader = lpparam.classLoader

        hookPhoneWindowManager(classLoader)
        hookPowerManagerService(classLoader)
        hookKeyguardDelegate(classLoader)
        BatteryHook.init(classLoader)

        XposedBridge.log("$TAG: system_server Hook 初始化完成")
    }

    private fun initPreferences() {
        try {
            val prefs = XSharedPreferences(DaemonContract.PACKAGE_NAME, DaemonContract.XPOSED_PREFS_NAME)
            prefs.makeWorldReadable()
            prefs.reload()
            xPrefs = prefs
            preventSleepLock = prefs.getBoolean(DaemonContract.KEY_PREVENT_SLEEP_LOCK, true)
            powerKeyFakeScreen = prefs.getBoolean(DaemonContract.KEY_POWER_KEY_FAKE_SCREEN, true)
        } catch (t: Throwable) {
            XposedBridge.log("$TAG: 读取 XSharedPreferences 失败，使用默认常驻配置: ${t.message}")
        }
    }

    private fun reloadPreferencesIfNeeded() {
        val prefs = xPrefs ?: return
        if (prefs.hasFileChanged()) {
            prefs.reload()
            preventSleepLock = prefs.getBoolean(DaemonContract.KEY_PREVENT_SLEEP_LOCK, true)
            powerKeyFakeScreen = prefs.getBoolean(DaemonContract.KEY_POWER_KEY_FAKE_SCREEN, true)
        }
    }

    /**
     * Hook PhoneWindowManager：
     * 1. 在 init 阶段获取系统 Context 并注册控制广播；
     * 2. 在 powerPress 阶段接管短按电源键，实现“伪息屏 <-> 亮屏”切换。
     */
    private fun hookPhoneWindowManager(classLoader: ClassLoader) {
        try {
            val pwmClass = Class.forName(
                "com.android.server.policy.PhoneWindowManager",
                false,
                classLoader
            )

            // 捕获系统 Context 以注册动态控制广播
            XposedBridge.hookAllMethods(pwmClass, "init", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val context = param.args.firstOrNull { it is Context } as? Context ?: return
                    registerControlReceiver(context, classLoader)
                }
            })

            // 拦截电源键短按（参考 FakeScreen / NeverSleep++ 机制）
            XposedBridge.hookAllMethods(pwmClass, "powerPress", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    reloadPreferencesIfNeeded()
                    if (!powerKeyFakeScreen) return

                    // 如果当前已处于伪息屏，短按电源键优先恢复物理屏幕亮起；否则进入伪息屏
                    val targetOff = !DisplayPowerHelper.isFakeScreenOff
                    val handled = DisplayPowerHelper.setDisplayPower(classLoader, targetOff)
                    if (handled) {
                        param.result = null
                        broadcastFakeScreenState(targetOff)
                    }
                }
            })
        } catch (t: Throwable) {
            XposedBridge.log("$TAG: Hook PhoneWindowManager 失败: ${t.message}")
        }
    }

    /**
     * Hook PowerManagerService：
     * 当开启「禁止自动休眠锁屏」时，拦截系统超时自动熄屏（goToSleepInternal）。
     */
    private fun hookPowerManagerService(classLoader: ClassLoader) {
        try {
            val pmsClass = Class.forName(
                "com.android.server.power.PowerManagerService",
                false,
                classLoader
            )

            XposedBridge.hookAllMethods(pmsClass, "goToSleepInternal", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    reloadPreferencesIfNeeded()
                    if (!preventSleepLock) return

                    // 第二个参数通常为 reason（Android 9~15），reason == 2 为屏幕超时自动熄屏
                    val reason = param.args.getOrNull(1) as? Int
                    if (reason == GO_TO_SLEEP_REASON_TIMEOUT) {
                        param.result = null
                        return
                    }

                    // 若当前正处于伪息屏，阻止电源键/常规触发真正休眠
                    if (DisplayPowerHelper.isFakeScreenOff) {
                        param.result = null
                    }
                }
            })
        } catch (t: Throwable) {
            XposedBridge.log("$TAG: Hook PowerManagerService 失败: ${t.message}")
        }
    }

    /**
     * Hook KeyguardServiceDelegate：
     * 当开启「禁止锁屏」时，阻止超时锁屏与立即锁屏指令。
     */
    private fun hookKeyguardDelegate(classLoader: ClassLoader) {
        try {
            val keyguardClass = Class.forName(
                "com.android.server.policy.keyguard.KeyguardServiceDelegate",
                false,
                classLoader
            )

            val blockIfEnabled = object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    reloadPreferencesIfNeeded()
                    if (preventSleepLock) {
                        param.result = null
                    }
                }
            }

            XposedBridge.hookAllMethods(keyguardClass, "doKeyguardTimeout", blockIfEnabled)
            XposedBridge.hookAllMethods(keyguardClass, "lockNow", blockIfEnabled)
        } catch (t: Throwable) {
            XposedBridge.log("$TAG: Hook KeyguardServiceDelegate 失败: ${t.message}")
        }
    }

    private fun registerControlReceiver(context: Context, classLoader: ClassLoader) {
        if (systemContext != null) return
        systemContext = context

        val filter = IntentFilter().apply {
            addAction(DaemonContract.ACTION_SYNC_CONFIG)
            addAction(DaemonContract.ACTION_SET_FAKE_SCREEN)
            addAction(DaemonContract.ACTION_TOGGLE_FAKE_SCREEN)
            addAction(DaemonContract.ACTION_REFRESH_CHARGE_POLICY)
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    DaemonContract.ACTION_SYNC_CONFIG -> {
                        preventSleepLock = intent.getBooleanExtra(
                            DaemonContract.KEY_PREVENT_SLEEP_LOCK,
                            preventSleepLock
                        )
                        powerKeyFakeScreen = intent.getBooleanExtra(
                            DaemonContract.KEY_POWER_KEY_FAKE_SCREEN,
                            powerKeyFakeScreen
                        )
                        if (intent.hasExtra(DaemonContract.KEY_CHARGE_LIMIT_ENABLED)) {
                            BatteryHook.onConfigUpdated(
                                enabled = intent.getBooleanExtra(
                                    DaemonContract.KEY_CHARGE_LIMIT_ENABLED,
                                    BatteryHook.chargeEnabled
                                ),
                                min = intent.getIntExtra(
                                    DaemonContract.KEY_CHARGE_MIN_LEVEL,
                                    BatteryHook.minLevel
                                ),
                                max = intent.getIntExtra(
                                    DaemonContract.KEY_CHARGE_MAX_LEVEL,
                                    BatteryHook.maxLevel
                                ),
                                node = intent.getStringExtra(DaemonContract.KEY_CHARGE_NODE_PATH),
                                pause = intent.getStringExtra(DaemonContract.KEY_CHARGE_PAUSE_VALUE),
                                resume = intent.getStringExtra(DaemonContract.KEY_CHARGE_RESUME_VALUE)
                            )
                        }
                        XposedBridge.log(
                            "$TAG: 已同步配置 preventSleepLock=$preventSleepLock, powerKeyFakeScreen=$powerKeyFakeScreen"
                        )
                    }

                    DaemonContract.ACTION_REFRESH_CHARGE_POLICY -> {
                        BatteryHook.loadConfigFromDisk()
                        BatteryHook.onConfigUpdated(
                            enabled = BatteryHook.chargeEnabled,
                            min = BatteryHook.minLevel,
                            max = BatteryHook.maxLevel,
                            node = BatteryHook.nodePath,
                            pause = BatteryHook.pauseValue,
                            resume = BatteryHook.resumeValue
                        )
                    }

                    DaemonContract.ACTION_SET_FAKE_SCREEN -> {
                        val turnOff = intent.getBooleanExtra(DaemonContract.EXTRA_FAKE_SCREEN_OFF, false)
                        if (DisplayPowerHelper.setDisplayPower(classLoader, turnOff)) {
                            broadcastFakeScreenState(turnOff)
                        }
                    }

                    DaemonContract.ACTION_TOGGLE_FAKE_SCREEN -> {
                        val targetOff = !DisplayPowerHelper.isFakeScreenOff
                        if (DisplayPowerHelper.setDisplayPower(classLoader, targetOff)) {
                            broadcastFakeScreenState(targetOff)
                        }
                    }
                }
            }
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(receiver, filter)
            }
            XposedBridge.log("$TAG: system_server 控制广播接收器注册成功")
        } catch (t: Throwable) {
            XposedBridge.log("$TAG: 注册控制广播失败: ${t.message}")
        }
    }

    private fun broadcastFakeScreenState(isOff: Boolean) {
        val ctx = systemContext ?: return
        try {
            val intent = Intent(DaemonContract.ACTION_FAKE_SCREEN_STATE).apply {
                setPackage(DaemonContract.PACKAGE_NAME)
                putExtra(DaemonContract.EXTRA_FAKE_SCREEN_OFF, isOff)
            }
            ctx.sendBroadcast(intent)
        } catch (_: Throwable) {
        }
    }
}
