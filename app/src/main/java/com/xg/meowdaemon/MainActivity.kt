package com.xg.meowdaemon

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xg.meowdaemon.common.DaemonContract
import com.xg.meowdaemon.common.DaemonPrefs
import com.xg.meowdaemon.root.ChargeController
import com.xg.meowdaemon.root.RemoteAdbController
import com.xg.meowdaemon.root.RootShell
import com.xg.meowdaemon.root.SeLinuxPolicyHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * 喵驻 (MeowDaemon) 主控制界面。
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    MeowDaemonScreen()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MeowDaemonScreen() {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var hasRoot by remember { mutableStateOf<Boolean?>(null) }
    var detectedNodeName by remember { mutableStateOf("探测中…") }
    var seLinuxStatus by remember { mutableStateOf("正在检测 SELinux 放行…") }
    var nodeChargePaused by remember { mutableStateOf<Boolean?>(null) }
    var xposedWorldReadable by remember { mutableStateOf(false) }

    var remoteAdbEnabled by remember { mutableStateOf<Boolean?>(null) }
    var remoteAdbPort by remember { mutableIntStateOf(RemoteAdbController.DEFAULT_PORT) }
    var deviceIp by remember { mutableStateOf<String?>(null) }
    var adbBusy by remember { mutableStateOf(false) }
    var adbFeedback by remember { mutableStateOf<String?>(null) }

    var preventSleepLock by remember { mutableStateOf(DaemonPrefs.isPreventSleepLock(context)) }
    var powerKeyFakeScreen by remember { mutableStateOf(DaemonPrefs.isPowerKeyFakeScreen(context)) }
    var chargeLimitEnabled by remember { mutableStateOf(DaemonPrefs.isChargeLimitEnabled(context)) }
    var minLevel by remember { mutableIntStateOf(DaemonPrefs.getChargeMinLevel(context)) }
    var maxLevel by remember { mutableIntStateOf(DaemonPrefs.getChargeMaxLevel(context)) }

    val initialLevel = remember {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 } ?: -1
    }
    var batteryLevel by remember { mutableIntStateOf(initialLevel) }
    var isCharging by remember { mutableStateOf(false) }

    // 同步电量配置到磁盘与 system_server
    fun syncChargePolicy(enabled: Boolean, min: Int, max: Int) {
        scope.launch(Dispatchers.IO) {
            val node = ChargeController.detectNode()
            val path = node?.path ?: DaemonPrefs.getChargeNodePath(context)
            val pauseVal = node?.pauseValue ?: DaemonPrefs.getChargePauseValue(context)
            val resumeVal = node?.resumeValue ?: DaemonPrefs.getChargeResumeValue(context)
            SeLinuxPolicyHelper.writeChargeConfigForSystemServer(
                enabled = enabled,
                minLevel = min,
                maxLevel = max,
                nodePath = path,
                pauseValue = pauseVal,
                resumeValue = resumeVal
            )
            withContext(Dispatchers.Main) {
                DaemonPrefs.syncConfigToSystemServer(context)
                context.sendBroadcast(
                    Intent(DaemonContract.ACTION_REFRESH_CHARGE_POLICY).setPackage("android")
                )
            }
            // 读取一次最新节点实际状态用于界面展示
            if (node != null) {
                val valStr = RootShell.exec("cat ${node.path}").stdout.trim()
                withContext(Dispatchers.Main) {
                    nodeChargePaused = (valStr == node.pauseValue)
                }
            }
        }
    }

    // 探测 Root、充电节点并执行 SELinux 放行（Magisk / KernelSU 通用）
    fun refreshHardwareStatus() {
        scope.launch(Dispatchers.IO) {
            val rootOk = RootShell.isRootAvailable()
            val node = if (rootOk) ChargeController.detectNode() else null
            val policyResult = if (rootOk && node != null) {
                DaemonPrefs.setChargeNodeMeta(context, node.path, node.pauseValue, node.resumeValue)
                SeLinuxPolicyHelper.applyAndPersist(node.path)
            } else {
                null
            }
            if (rootOk && node != null) {
                SeLinuxPolicyHelper.writeChargeConfigForSystemServer(
                    enabled = DaemonPrefs.isChargeLimitEnabled(context),
                    minLevel = DaemonPrefs.getChargeMinLevel(context),
                    maxLevel = DaemonPrefs.getChargeMaxLevel(context),
                    nodePath = node.path,
                    pauseValue = node.pauseValue,
                    resumeValue = node.resumeValue
                )
            }
            val currentPaused = if (rootOk && node != null) {
                RootShell.exec("cat ${node.path}").stdout.trim() == node.pauseValue
            } else {
                null
            }
            val adbStatus = if (rootOk) RemoteAdbController.queryStatus() else null
            val worldReadableOk = runCatching {
                @Suppress("DEPRECATION")
                context.getSharedPreferences(DaemonContract.XPOSED_PREFS_NAME, Context.MODE_WORLD_READABLE)
                true
            }.getOrDefault(false)

            withContext(Dispatchers.Main) {
                hasRoot = rootOk
                detectedNodeName = node?.name ?: if (rootOk) "未找到兼容节点" else "需 Root 权限"
                seLinuxStatus = policyResult?.message ?: if (rootOk) "未检测到充电节点" else "需 Root 权限放行 SELinux"
                nodeChargePaused = currentPaused
                xposedWorldReadable = worldReadableOk
                if (adbStatus != null) {
                    remoteAdbEnabled = adbStatus.enabled
                    remoteAdbPort = adbStatus.port
                    deviceIp = adbStatus.ipAddress
                } else {
                    remoteAdbEnabled = null
                    deviceIp = null
                }
                DaemonPrefs.syncConfigToSystemServer(context)
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshHardwareStatus()
    }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_BATTERY_CHANGED) {
                    val lvl = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                    if (lvl >= 0 && scale > 0) {
                        batteryLevel = (lvl * 100) / scale
                    }
                    isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                        status == BatteryManager.BATTERY_STATUS_FULL
                }
            }
        }
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("喵驻 · MeowDaemon", fontWeight = FontWeight.Bold)
                        Text(
                            "调试机常驻守护控制台",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 运行环境与状态卡片
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                )
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Shield, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("环境状态", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        }
                        IconButton(
                            modifier = Modifier.size(32.dp),
                            onClick = { refreshHardwareStatus() }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "重新放行并刷新状态"
                            )
                        }
                    }
                    Text(
                        "Root 权限：${when (hasRoot) { true -> "已授予"; false -> "未授予"; null -> "检查中…" }} · 充电节点：$detectedNodeName",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        "LSPosed 配置同步：${if (xposedWorldReadable) "XSharedPreferences + 广播双通" else "广播热同步（请确保在 LSPosed 勾选“系统框架”）"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "电量：${if (batteryLevel >= 0) "$batteryLevel%" else "--"} ${if (isCharging) "(接通电源)" else ""} · 硬件状态：${
                            when (nodeChargePaused) {
                                true -> "已暂停充电"
                                false -> "允许充电"
                                null -> "未知"
                            }
                        }",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        "无感控电：$seLinuxStatus",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            // 远程 ADB 调试卡片
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Terminal, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("远程 ADB 调试", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }

                    val adbStateText = when {
                        hasRoot == false -> "需 Root 权限以切换 adbd TCP 监听"
                        remoteAdbEnabled == true -> "已开启 · 监听端口 $remoteAdbPort"
                        remoteAdbEnabled == false -> "未开启（默认端口 ${RemoteAdbController.DEFAULT_PORT}）"
                        else -> "正在读取远程 ADB 状态…"
                    }
                    Text(
                        adbStateText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (remoteAdbEnabled == true) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )

                    if (remoteAdbEnabled == true) {
                        val connectCmd = if (!deviceIp.isNullOrBlank()) {
                            "adb connect $deviceIp:$remoteAdbPort"
                        } else {
                            "adb connect <设备IP>:$remoteAdbPort"
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = connectCmd,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    modifier = Modifier.size(32.dp),
                                    onClick = {
                                        clipboardManager.setText(AnnotatedString(connectCmd))
                                        Toast.makeText(context, "已复制：$connectCmd", Toast.LENGTH_SHORT).show()
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = "复制连接命令"
                                    )
                                }
                            }
                        }
                    }

                    if (!adbFeedback.isNullOrBlank()) {
                        Text(
                            adbFeedback.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    val isCurrentlyEnabled = remoteAdbEnabled == true
                    if (isCurrentlyEnabled) {
                        FilledTonalButton(
                            modifier = Modifier.fillMaxWidth(),
                            enabled = hasRoot == true && !adbBusy,
                            onClick = {
                                adbBusy = true
                                scope.launch(Dispatchers.IO) {
                                    val result = RemoteAdbController.setRemoteAdbEnabled(false)
                                    withContext(Dispatchers.Main) {
                                        remoteAdbEnabled = result.status.enabled
                                        remoteAdbPort = result.status.port
                                        deviceIp = result.status.ipAddress
                                        adbFeedback = result.message
                                        adbBusy = false
                                    }
                                }
                            }
                        ) {
                            Text(if (adbBusy) "正在关闭…" else "关闭远程 ADB")
                        }
                    } else {
                        Button(
                            modifier = Modifier.fillMaxWidth(),
                            enabled = hasRoot == true && !adbBusy,
                            onClick = {
                                adbBusy = true
                                scope.launch(Dispatchers.IO) {
                                    val result = RemoteAdbController.setRemoteAdbEnabled(true)
                                    withContext(Dispatchers.Main) {
                                        remoteAdbEnabled = result.status.enabled
                                        remoteAdbPort = result.status.port
                                        deviceIp = result.status.ipAddress
                                        adbFeedback = result.message
                                        adbBusy = false
                                    }
                                }
                            }
                        ) {
                            Text(if (adbBusy) "正在开启…" else "一键开启远程 ADB")
                        }
                    }
                }
            }

            // 伪息屏与防锁屏控制卡片
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.LockOpen, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("防锁屏与伪息屏", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }

                    SettingSwitchRow(
                        title = "禁止自动休眠与锁屏",
                        subtitle = "拦截系统超时熄屏与 Keyguard 锁屏触发",
                        checked = preventSleepLock,
                        onCheckedChange = {
                            preventSleepLock = it
                            DaemonPrefs.setPreventSleepLock(context, it)
                        }
                    )

                    SettingSwitchRow(
                        title = "短按电源键切换伪息屏",
                        subtitle = "关闭物理屏幕供电但保持系统唤醒与 ADB 在线",
                        checked = powerKeyFakeScreen,
                        onCheckedChange = {
                            powerKeyFakeScreen = it
                            DaemonPrefs.setPowerKeyFakeScreen(context, it)
                        }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            modifier = Modifier.weight(1f),
                            onClick = { DaemonPrefs.setFakeScreenOff(context, true) }
                        ) {
                            Icon(Icons.Default.PowerSettingsNew, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("立即伪息屏")
                        }
                        FilledTonalButton(
                            modifier = Modifier.weight(1f),
                            onClick = { DaemonPrefs.setFakeScreenOff(context, false) }
                        ) {
                            Text("恢复亮屏")
                        }
                    }
                }
            }

            // 电量区间保护卡片
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.BatteryChargingFull, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("电量区间保护（滞回控制）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }

                    SettingSwitchRow(
                        title = "启用充电区间限制",
                        subtitle = "低于 $minLevel% 开始充电，高于 $maxLevel% 停止充电",
                        checked = chargeLimitEnabled,
                        onCheckedChange = {
                            chargeLimitEnabled = it
                            DaemonPrefs.setChargeLimitEnabled(context, it)
                            syncChargePolicy(it, minLevel, maxLevel)
                        }
                    )

                    Text(
                        "目标区间：$minLevel% ~ $maxLevel%",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )

                    RangeSlider(
                        value = minLevel.toFloat()..maxLevel.toFloat(),
                        onValueChange = { range ->
                            val newMin = range.start.roundToInt()
                            val newMax = range.endInclusive.roundToInt().coerceAtLeast(newMin + 5)
                            minLevel = newMin
                            maxLevel = newMax
                        },
                        onValueChangeFinished = {
                            DaemonPrefs.setChargeRange(context, minLevel, maxLevel)
                            syncChargePolicy(chargeLimitEnabled, minLevel, maxLevel)
                        },
                        valueRange = 20f..95f,
                        steps = 14
                    )

                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            scope.launch(Dispatchers.IO) {
                                val ok = ChargeController.setChargingPaused(false)
                                withContext(Dispatchers.Main) {
                                    if (ok) nodeChargePaused = false
                                }
                            }
                        }
                    ) {
                        Text("手动立即恢复充电")
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
