package com.xg.meowdaemon.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.xg.meowdaemon.BuildConfig
import com.xg.meowdaemon.update.UpdateInfo
import java.io.File
import kotlin.math.roundToInt

/**
 * 「设置」Tab 内的版本与更新卡片。
 */
@Composable
fun UpdateSettingsCard(
    autoCheckUpdate: Boolean,
    onAutoCheckUpdateChange: (Boolean) -> Unit,
    useGitHubMirror: Boolean,
    onUseGitHubMirrorChange: (Boolean) -> Unit,
    isCheckingUpdate: Boolean,
    updateStatusText: String?,
    availableUpdate: UpdateInfo?,
    onCheckUpdate: () -> Unit,
    onViewAvailableUpdate: () -> Unit
) {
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
            onCheckedChange = onAutoCheckUpdateChange
        )

        SettingSwitchRow(
            title = "使用 GitHub 加速镜像",
            subtitle = "通过镜像代理拉取清单与安装包，改善国内网络连通性",
            checked = useGitHubMirror,
            onCheckedChange = onUseGitHubMirrorChange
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
                onClick = onCheckUpdate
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
                    onClick = onViewAvailableUpdate
                ) {
                    Text("查看新版本")
                }
            }
        }
    }
}

/**
 * 「设置」Tab 内的工作机制与关键路径说明卡片。
 */
@Composable
fun DaemonInfoCard() {
    MeowSectionCard(
        title = "守护机制与路径",
        icon = Icons.Default.Info
    ) {
        InfoPathItem(
            label = "LSPosed 作用域",
            value = "系统框架 (android)"
        )
        InfoPathItem(
            label = "SELinux 开机脚本",
            value = "/data/adb/service.d/meow_daemon_sepolicy.sh"
        )
        InfoPathItem(
            label = "控电持久化配置",
            value = "/data/system/meow_daemon/charge.conf"
        )
    }
}

@Composable
private fun InfoPathItem(
    label: String,
    value: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
            )
        }
    }
}

/**
 * 发现新版本时的下载与安装引导对话框。
 */
@Composable
fun UpdateAvailableDialog(
    updateInfo: UpdateInfo,
    hasRoot: Boolean?,
    isDownloading: Boolean,
    downloadProgress: Float,
    downloadedApkFile: File?,
    isInstallingByRoot: Boolean,
    onDismiss: () -> Unit,
    onStartDownload: () -> Unit,
    onInstallByRoot: (File) -> Unit,
    onIgnoreVersion: () -> Unit,
    onOpenInBrowser: () -> Unit
) {
    AlertDialog(
        onDismissRequest = {
            if (!isDownloading && !isInstallingByRoot && !updateInfo.forceUpdate) {
                onDismiss()
            }
        },
        title = {
            Text("发现新版本 v${updateInfo.versionName}")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "当前：v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) → 最新：v${updateInfo.versionName} (${updateInfo.versionCode})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = updateInfo.changelog,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp)
                    )
                }

                if (isDownloading) {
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

                if (isInstallingByRoot) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            text = "正在通过 Root 静默安装…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                } else if (downloadedApkFile != null && !isDownloading) {
                    if (hasRoot == false) {
                        Text(
                            text = "未检测到 Root 权限，请使用浏览器下载后手动安装",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    } else {
                        Text(
                            text = "安装包已就绪，可重新执行 Root 安装：",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Button(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onInstallByRoot(downloadedApkFile) }
                        ) {
                            Text("Root 安装")
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (downloadedApkFile == null) {
                Button(
                    enabled = !isDownloading,
                    onClick = onStartDownload
                ) {
                    Text(if (isDownloading) "下载中…" else "立即下载")
                }
            } else {
                TextButton(
                    enabled = !isInstallingByRoot,
                    onClick = onDismiss
                ) {
                    Text("关闭")
                }
            }
        },
        dismissButton = {
            if (!isDownloading && !isInstallingByRoot) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (!updateInfo.forceUpdate) {
                        TextButton(onClick = onIgnoreVersion) {
                            Text("忽略此版本")
                        }
                    }
                    TextButton(onClick = onOpenInBrowser) {
                        Text("浏览器下载")
                    }
                }
            }
        }
    )
}
