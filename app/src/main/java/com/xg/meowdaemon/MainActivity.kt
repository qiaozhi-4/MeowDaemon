package com.xg.meowdaemon

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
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
import com.xg.meowdaemon.ui.theme.MeowDaemonTheme
import com.xg.meowdaemon.update.AppUpdater
import com.xg.meowdaemon.update.UpdateCheckResult
import com.xg.meowdaemon.update.UpdateInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * 喵驻 (MeowDaemon) 主控制界面。
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            MeowDaemonTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    MeowDaemonScreen()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun MeowDaemonScreen() {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    var hasRoot by remember { mutableStateOf<Boolean?>(null) }
    var isRefreshing by remember { mutableStateOf(false) }
    var detectedNodeName by remember { mutableStateOf("探测中…") }
    var seLinuxStatus by remember { mutableStateOf("正在检测 SELinux 放行…") }
    var nodeChargePaused by remember { mutableStateOf<Boolean?>(null) }
    var xposedWorldReadable by remember { mutableStateOf(false) }

    var remoteAdbEnabled by remember { mutableStateOf<Boolean?>(null) }
    var remoteAdbPort by remember { mutableIntStateOf(RemoteAdbController.DEFAULT_PORT) }
    var deviceIp by remember { mutableStateOf<String?>(null) }
    var adbBusy by remember { mutableStateOf(false) }
    var adbFeedback by remember { mutableStateOf<String?>(null) }
    var adbCopied by remember { mutableStateOf(false) }

    var preventSleepLock by remember { mutableStateOf(DaemonPrefs.isPreventSleepLock(context)) }
    var powerKeyFakeScreen by remember { mutableStateOf(DaemonPrefs.isPowerKeyFakeScreen(context)) }
    var chargeLimitEnabled by remember { mutableStateOf(DaemonPrefs.isChargeLimitEnabled(context)) }
    var minLevel by remember { mutableIntStateOf(DaemonPrefs.getChargeMinLevel(context)) }
    var maxLevel by remember { mutableIntStateOf(DaemonPrefs.getChargeMaxLevel(context)) }

    // 应用检查更新状态
    var autoCheckUpdate by remember { mutableStateOf(DaemonPrefs.isAutoCheckUpdate(context)) }
    var useGitHubMirror by remember { mutableStateOf(DaemonPrefs.isUseGitHubMirror(context)) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var updateStatusText by remember { mutableStateOf<String?>(null) }
    var availableUpdate by remember { mutableStateOf<UpdateInfo?>(null) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var isDownloadingUpdate by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableStateOf(0f) }
    var downloadedApkFile by remember { mutableStateOf<File?>(null) }
    var isInstallingByRoot by remember { mutableStateOf(false) }

    val initialLevel = remember {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 } ?: -1
    }
    var batteryLevel by remember { mutableIntStateOf(initialLevel) }
    var isCharging by remember { mutableStateOf(false) }

    // 卡片错峰入场动画开关
    var cardsVisible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        cardsVisible = true
    }

    // 复制成功状态自动复位
    LaunchedEffect(adbCopied) {
        if (adbCopied) {
            delay(1600)
            adbCopied = false
        }
    }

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
        if (isRefreshing) return
        isRefreshing = true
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
                isRefreshing = false
            }
        }
    }

    // 检查应用更新（manual=true 时无论是否已忽略都会弹窗，并提示最新或错误状态）
    fun triggerCheckUpdate(manual: Boolean) {
        if (isCheckingUpdate) return
        isCheckingUpdate = true
        if (manual) {
            updateStatusText = "正在获取版本清单…"
        }
        scope.launch {
            when (val result = AppUpdater.checkUpdate(useGitHubMirror)) {
                is UpdateCheckResult.Available -> {
                    availableUpdate = result.info
                    updateStatusText = "发现新版本 v${result.info.versionName}"
                    val ignoredCode = DaemonPrefs.getIgnoredVersionCode(context)
                    if (manual || result.info.forceUpdate || result.info.versionCode != ignoredCode) {
                        downloadedApkFile = null
                        downloadProgress = 0f
                        showUpdateDialog = true
                    }
                }
                UpdateCheckResult.UpToDate -> {
                    availableUpdate = null
                    updateStatusText = if (manual) "当前已是最新版本" else null
                }
                is UpdateCheckResult.Error -> {
                    updateStatusText = if (manual) "检查失败：${result.message}" else null
                }
            }
            isCheckingUpdate = false
        }
    }

    LaunchedEffect(Unit) {
        refreshHardwareStatus()
        if (autoCheckUpdate) {
            triggerCheckUpdate(manual = false)
        }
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
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            MediumTopAppBar(
                title = {
                    Column {
                        Text(
                            text = "喵驻 · MeowDaemon",
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "调试机常驻守护控制台",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                colors = TopAppBarDefaults.mediumTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer
                ),
                scrollBehavior = scrollBehavior
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Spacer(Modifier.height(2.dp))

            // 1. 运行环境与状态 Hero 卡片
            StaggeredEntry(visible = cardsVisible, delayMillis = 0) {
                val heroContainerColor by animateColorAsState(
                    targetValue = when (hasRoot) {
                        true -> MaterialTheme.colorScheme.primaryContainer
                        false -> MaterialTheme.colorScheme.errorContainer
                        null -> MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    animationSpec = tween(durationMillis = 360),
                    label = "heroContainerColor"
                )
                val heroContentColor by animateColorAsState(
                    targetValue = when (hasRoot) {
                        true -> MaterialTheme.colorScheme.onPrimaryContainer
                        false -> MaterialTheme.colorScheme.onErrorContainer
                        null -> MaterialTheme.colorScheme.onSurface
                    },
                    animationSpec = tween(durationMillis = 360),
                    label = "heroContentColor"
                )
                val refreshTransition = rememberInfiniteTransition(label = "refreshSpin")
                val refreshRotation by refreshTransition.animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 900, easing = LinearEasing),
                        repeatMode = RepeatMode.Restart
                    ),
                    label = "refreshRotation"
                )

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize(
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow
                            )
                        ),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = heroContainerColor,
                        contentColor = heroContentColor
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(heroContentColor.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Shield,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = "环境状态",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            IconButton(
                                modifier = Modifier.size(36.dp),
                                onClick = { refreshHardwareStatus() }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "重新放行并刷新状态",
                                    modifier = Modifier.rotate(if (isRefreshing) refreshRotation else 0f)
                                )
                            }
                        }

                        // 状态胶囊标签组
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            StatusBadge(
                                text = when (hasRoot) {
                                    true -> "Root 已授予"
                                    false -> "Root 未授予"
                                    null -> "Root 检测中"
                                },
                                containerColor = heroContentColor.copy(alpha = 0.14f),
                                contentColor = heroContentColor
                            )
                            StatusBadge(
                                text = if (batteryLevel >= 0) {
                                    "电量 $batteryLevel%${if (isCharging) " · 供电中" else ""}"
                                } else {
                                    "电量 --"
                                },
                                containerColor = heroContentColor.copy(alpha = 0.14f),
                                contentColor = heroContentColor
                            )
                            StatusBadge(
                                text = when (nodeChargePaused) {
                                    true -> "已暂停充电"
                                    false -> "允许充电"
                                    null -> "充电态未知"
                                },
                                containerColor = heroContentColor.copy(alpha = 0.14f),
                                contentColor = heroContentColor
                            )
                        }

                        Text(
                            text = "充电节点：$detectedNodeName",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = "LSPosed 同步：${if (xposedWorldReadable) "XSharedPreferences + 广播双通" else "广播热同步（请确保在 LSPosed 勾选“系统框架”）"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = heroContentColor.copy(alpha = 0.8f)
                        )
                        Text(
                            text = "无感控电：$seLinuxStatus",
                            style = MaterialTheme.typography.bodySmall,
                            color = heroContentColor.copy(alpha = 0.9f),
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            // 2. 远程 ADB 调试卡片
            StaggeredEntry(visible = cardsVisible, delayMillis = 60) {
                val isAdbOn = remoteAdbEnabled == true
                MeowSectionCard(
                    title = "远程 ADB 调试",
                    icon = Icons.Default.Terminal,
                    badgeText = if (isAdbOn) "端口 $remoteAdbPort" else null
                ) {
                    val adbStateText = when {
                        hasRoot == false -> "需 Root 权限以切换 adbd TCP 监听"
                        isAdbOn -> "已开启 TCP 调试监听，可通过局域网直接连接"
                        remoteAdbEnabled == false -> "未开启（默认端口 ${RemoteAdbController.DEFAULT_PORT}）"
                        else -> "正在读取远程 ADB 状态…"
                    }
                    val adbStateColor by animateColorAsState(
                        targetValue = if (isAdbOn) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        animationSpec = tween(durationMillis = 250),
                        label = "adbStateColor"
                    )
                    Text(
                        text = adbStateText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = adbStateColor
                    )

                    AnimatedVisibility(
                        visible = isAdbOn,
                        enter = expandVertically(
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioLowBouncy,
                                stiffness = Spring.StiffnessMediumLow
                            )
                        ) + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        val connectCmd = if (!deviceIp.isNullOrBlank()) {
                            "adb connect $deviceIp:$remoteAdbPort"
                        } else {
                            "adb connect <设备IP>:$remoteAdbPort"
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLowest,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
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
                                        adbCopied = true
                                        Toast.makeText(context, "已复制：$connectCmd", Toast.LENGTH_SHORT).show()
                                    }
                                ) {
                                    AnimatedContent(
                                        targetState = adbCopied,
                                        transitionSpec = {
                                            (scaleIn() + fadeIn()) togetherWith (scaleOut() + fadeOut())
                                        },
                                        label = "copyIconTransition"
                                    ) { copied ->
                                        Icon(
                                            imageVector = if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
                                            contentDescription = "复制连接命令",
                                            tint = if (copied) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = !adbFeedback.isNullOrBlank(),
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        Text(
                            text = adbFeedback.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    AnimatedContent(
                        targetState = Pair(isAdbOn, adbBusy),
                        transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) },
                        label = "adbActionButton"
                    ) { (enabledState, busyState) ->
                        if (enabledState) {
                            FilledTonalButton(
                                modifier = Modifier.fillMaxWidth(),
                                enabled = hasRoot == true && !busyState,
                                shape = MaterialTheme.shapes.small,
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
                                if (busyState) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(if (busyState) "正在关闭…" else "关闭远程 ADB")
                            }
                        } else {
                            Button(
                                modifier = Modifier.fillMaxWidth(),
                                enabled = hasRoot == true && !busyState,
                                shape = MaterialTheme.shapes.small,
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
                                if (busyState) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(if (busyState) "正在开启…" else "一键开启远程 ADB")
                            }
                        }
                    }
                }
            }

            // 3. 伪息屏与防锁屏控制卡片
            StaggeredEntry(visible = cardsVisible, delayMillis = 120) {
                MeowSectionCard(
                    title = "防锁屏与伪息屏",
                    icon = Icons.Default.LockOpen
                ) {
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

                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.small,
                        onClick = { DaemonPrefs.setFakeScreenOff(context, true) }
                    ) {
                        Icon(
                            imageVector = Icons.Default.PowerSettingsNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("立即伪息屏")
                    }
                }
            }

            // 4. 电量区间保护卡片
            StaggeredEntry(visible = cardsVisible, delayMillis = 180) {
                MeowSectionCard(
                    title = "电量区间保护（滞回控制）",
                    icon = Icons.Default.BatteryChargingFull
                ) {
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

                    AnimatedVisibility(
                        visible = chargeLimitEnabled,
                        enter = expandVertically(
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioLowBouncy,
                                stiffness = Spring.StiffnessMediumLow
                            )
                        ) + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "目标区间",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "$minLevel% ~ $maxLevel%",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }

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
                        }
                    }
                }
            }

            // 5. 版本与更新卡片
            StaggeredEntry(visible = cardsVisible, delayMillis = 240) {
                MeowSectionCard(
                    title = "版本与更新",
                    icon = Icons.Default.SystemUpdate,
                    badgeText = availableUpdate?.let { "新版 v${it.versionName}" }
                ) {
                    Text(
                        text = "当前版本：v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    SettingSwitchRow(
                        title = "启动时自动检查更新",
                        subtitle = "静默拉取 Release 清单，有新版本时自动提醒",
                        checked = autoCheckUpdate,
                        onCheckedChange = {
                            autoCheckUpdate = it
                            DaemonPrefs.setAutoCheckUpdate(context, it)
                        }
                    )

                    SettingSwitchRow(
                        title = "使用 GitHub 加速镜像",
                        subtitle = "通过镜像代理拉取清单与安装包，改善国内网络连通性",
                        checked = useGitHubMirror,
                        onCheckedChange = {
                            useGitHubMirror = it
                            DaemonPrefs.setUseGitHubMirror(context, it)
                        }
                    )

                    AnimatedVisibility(
                        visible = !updateStatusText.isNullOrBlank(),
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        Text(
                            text = updateStatusText.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (availableUpdate != null) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FilledTonalButton(
                            modifier = Modifier.weight(1f),
                            enabled = !isCheckingUpdate,
                            shape = MaterialTheme.shapes.small,
                            onClick = { triggerCheckUpdate(manual = true) }
                        ) {
                            if (isCheckingUpdate) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(if (isCheckingUpdate) "检查中…" else "检查更新")
                        }

                        if (availableUpdate != null) {
                            Button(
                                modifier = Modifier.weight(1f),
                                shape = MaterialTheme.shapes.small,
                                onClick = { showUpdateDialog = true }
                            ) {
                                Text("查看新版本")
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }

    val pendingUpdate = availableUpdate
    if (showUpdateDialog && pendingUpdate != null) {
        AlertDialog(
            onDismissRequest = {
                if (!isDownloadingUpdate && !isInstallingByRoot && !pendingUpdate.forceUpdate) {
                    showUpdateDialog = false
                }
            },
            title = {
                Text("发现新版本 v${pendingUpdate.versionName}")
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "当前：v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) → 最新：v${pendingUpdate.versionName} (${pendingUpdate.versionCode})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = pendingUpdate.changelog,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(12.dp)
                        )
                    }

                    if (isDownloadingUpdate) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (downloadProgress >= 0f) {
                                LinearProgressIndicator(
                                    progress = { downloadProgress },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    text = "正在下载安装包… ${(downloadProgress * 100).roundToInt()}%",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                Text(
                                    text = "正在下载安装包…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }

                    val readyApk = downloadedApkFile
                    if (readyApk != null && !isDownloadingUpdate) {
                        Text(
                            text = "安装包已就绪，请选择安装方式：",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                enabled = !isInstallingByRoot,
                                onClick = {
                                    val launched = AppUpdater.installApkBySystem(context, readyApk)
                                    if (!launched) {
                                        Toast.makeText(
                                            context,
                                            "请先允许“安装未知应用”权限后重试",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            ) {
                                Text("系统安装")
                            }

                            if (hasRoot == true) {
                                Button(
                                    modifier = Modifier.weight(1f),
                                    enabled = !isInstallingByRoot,
                                    onClick = {
                                        isInstallingByRoot = true
                                        scope.launch {
                                            val res = AppUpdater.installApkByRoot(readyApk)
                                            isInstallingByRoot = false
                                            if (!res.isSuccess) {
                                                Toast.makeText(
                                                    context,
                                                    "Root 安装失败：${res.stderr.ifBlank { res.stdout }}",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        }
                                    }
                                ) {
                                    Text(if (isInstallingByRoot) "安装中…" else "Root 安装")
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (downloadedApkFile == null) {
                    Button(
                        enabled = !isDownloadingUpdate,
                        onClick = {
                            isDownloadingUpdate = true
                            downloadProgress = 0f
                            scope.launch {
                                val result = AppUpdater.downloadApk(
                                    context = context,
                                    apkUrl = pendingUpdate.apkUrl,
                                    useMirror = useGitHubMirror,
                                    onProgress = { progress ->
                                        downloadProgress = progress
                                    }
                                )
                                isDownloadingUpdate = false
                                result.onSuccess { file ->
                                    downloadedApkFile = file
                                }.onFailure { err ->
                                    Toast.makeText(
                                        context,
                                        "下载失败：${err.message ?: "网络异常"}",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        }
                    ) {
                        Text(if (isDownloadingUpdate) "下载中…" else "立即下载")
                    }
                } else {
                    TextButton(
                        enabled = !isInstallingByRoot,
                        onClick = { showUpdateDialog = false }
                    ) {
                        Text("关闭")
                    }
                }
            },
            dismissButton = {
                if (!isDownloadingUpdate && !isInstallingByRoot) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (!pendingUpdate.forceUpdate) {
                            TextButton(
                                onClick = {
                                    DaemonPrefs.setIgnoredVersionCode(context, pendingUpdate.versionCode)
                                    showUpdateDialog = false
                                }
                            ) {
                                Text("忽略此版本")
                            }
                        }
                        TextButton(
                            onClick = {
                                val url = AppUpdater.applyMirrorIfNeeded(
                                    pendingUpdate.apkUrl,
                                    useGitHubMirror
                                )
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            }
                        ) {
                            Text("浏览器下载")
                        }
                    }
                }
            }
        )
    }
}

/**
 * 错峰入场动画包装器，提供温和的 M3 滑入与淡入效果。
 */
@Composable
private fun StaggeredEntry(
    visible: Boolean,
    delayMillis: Int,
    content: @Composable () -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(
            animationSpec = tween(durationMillis = 280, delayMillis = delayMillis)
        ) + slideInVertically(
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioLowBouncy,
                stiffness = Spring.StiffnessMediumLow
            ),
            initialOffsetY = { it / 6 }
        )
    ) {
        content()
    }
}

/**
 * 统一的 M3 分区卡片容器，保持所有功能卡片色彩一致并支持尺寸变化动画。
 */
@Composable
private fun MeowSectionCard(
    title: String,
    icon: ImageVector,
    badgeText: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val iconBg = MaterialTheme.colorScheme.primaryContainer
    val iconTint = MaterialTheme.colorScheme.onPrimaryContainer

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            ),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(MaterialTheme.shapes.small)
                            .background(iconBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium
                    )
                }

                AnimatedVisibility(
                    visible = !badgeText.isNullOrBlank(),
                    enter = scaleIn() + fadeIn(),
                    exit = scaleOut() + fadeOut()
                ) {
                    StatusBadge(
                        text = badgeText.orEmpty(),
                        containerColor = iconBg,
                        contentColor = iconTint
                    )
                }
            }
            content()
        }
    }
}

/**
 * M3 风格状态胶囊标签。
 */
@Composable
private fun StatusBadge(
    text: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

/**
 * 整行可点击的 M3 开关配置项。
 */
@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(role = Role.Switch) { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
