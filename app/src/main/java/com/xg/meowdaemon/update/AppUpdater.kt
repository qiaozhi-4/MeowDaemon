package com.xg.meowdaemon.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.xg.meowdaemon.BuildConfig
import com.xg.meowdaemon.common.DaemonContract
import com.xg.meowdaemon.root.RootShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 远程版本清单信息，与 GitHub Release 中的 version.json 对应。
 */
data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val changelog: String,
    val apkUrl: String,
    val forceUpdate: Boolean
)

/**
 * 检查更新结果。
 */
sealed class UpdateCheckResult {
    data class Available(val info: UpdateInfo) : UpdateCheckResult()
    data object UpToDate : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

/**
 * 基于静态 version.json 的轻量级应用更新器。
 * 使用原生 HttpURLConnection 与 org.json 解析，不引入额外网络库依赖。
 */
object AppUpdater {

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val MAX_REDIRECTS = 5

    /**
     * 拉取远程 version.json 并与本地版本比对。
     */
    suspend fun checkUpdate(useMirror: Boolean): UpdateCheckResult = withContext(Dispatchers.IO) {
        try {
            val targetUrl = applyMirrorIfNeeded(DaemonContract.UPDATE_MANIFEST_URL, useMirror)
            val jsonText = fetchText(targetUrl)
            val json = JSONObject(jsonText)

            val remoteCode = json.optInt("versionCode", 0)
            val remoteName = json.optString("versionName", "").trim()
            val changelog = json.optString("changelog", "").trim()
            val apkUrl = json.optString("apkUrl", "").trim()
            val forceUpdate = json.optBoolean("forceUpdate", false)

            if (remoteCode <= 0 || remoteName.isEmpty() || apkUrl.isEmpty()) {
                return@withContext UpdateCheckResult.Error("版本清单格式无效")
            }

            val hasNewerVersion = remoteCode > BuildConfig.VERSION_CODE ||
                (remoteCode == BuildConfig.VERSION_CODE &&
                    compareVersionNames(remoteName, BuildConfig.VERSION_NAME) > 0)

            if (hasNewerVersion) {
                UpdateCheckResult.Available(
                    UpdateInfo(
                        versionCode = remoteCode,
                        versionName = remoteName,
                        changelog = changelog.ifEmpty { "暂无更新说明" },
                        apkUrl = apkUrl,
                        forceUpdate = forceUpdate
                    )
                )
            } else {
                UpdateCheckResult.UpToDate
            }
        } catch (t: Throwable) {
            UpdateCheckResult.Error(t.message ?: "检查更新失败")
        }
    }

    /**
     * 下载 APK 到应用私有缓存目录，并通过回调通知进度（0f..1f，未知大小时为 -1f）。
     */
    suspend fun downloadApk(
        context: Context,
        apkUrl: String,
        useMirror: Boolean,
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            updatesDir.listFiles()?.forEach { it.delete() }

            val targetFile = File(updatesDir, "MeowDaemon-update.apk")
            val tempFile = File(updatesDir, "MeowDaemon-update.apk.part")

            val finalUrl = applyMirrorIfNeeded(apkUrl, useMirror)
            val conn = openConnectionFollowingRedirects(finalUrl)
            try {
                val totalBytes = conn.contentLengthLong
                var downloadedBytes = 0L
                val buffer = ByteArray(16 * 1024)

                conn.inputStream.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloadedBytes += read
                            if (totalBytes > 0) {
                                onProgress((downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f))
                            } else {
                                onProgress(-1f)
                            }
                        }
                        output.flush()
                    }
                }
            } finally {
                conn.disconnect()
            }

            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                error("无法保存安装包文件")
            }
            onProgress(1f)
            targetFile
        }
    }

    /**
     * 调起系统安装器安装已下载的 APK；若未授予安装未知应用权限则跳转授权页。
     */
    fun installApkBySystem(context: Context, apkFile: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val permissionIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(permissionIntent)
            return false
        }

        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
        return true
    }

    /**
     * 通过 Root 权限流式喂给 pm install 安装 APK，规避私有目录 SELinux 访问限制。
     * 注意：覆盖安装自身成功时当前进程会被系统终止重启。
     */
    suspend fun installApkByRoot(apkFile: File): RootShell.Result = withContext(Dispatchers.IO) {
        val size = apkFile.length()
        val escapedPath = apkFile.absolutePath.replace("'", "'\\''")
        RootShell.exec("cat '$escapedPath' | pm install -r -S $size", timeoutSeconds = 60)
    }

    fun applyMirrorIfNeeded(url: String, useMirror: Boolean): String {
        if (!useMirror) return url
        if (!url.startsWith("https://github.com/")) return url
        return DaemonContract.DEFAULT_GITHUB_MIRROR_PREFIX + url
    }

    private fun fetchText(urlString: String): String {
        val conn = openConnectionFollowingRedirects(urlString)
        return try {
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun openConnectionFollowingRedirects(urlString: String): HttpURLConnection {
        var currentUrl = urlString
        repeat(MAX_REDIRECTS) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", "MeowDaemon/${BuildConfig.VERSION_NAME}")
                setRequestProperty("Accept", "application/json, */*")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    error("重定向地址为空 (HTTP $code)")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
            } else if (code in 200..299) {
                return conn
            } else {
                conn.disconnect()
                error("HTTP $code")
            }
        }
        error("重定向次数过多")
    }

    internal fun compareVersionNames(remote: String, local: String): Int {
        val remoteParts = remote.removePrefix("v").split(".", "-").map { it.toIntOrNull() ?: 0 }
        val localParts = local.removePrefix("v").split(".", "-").map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(remoteParts.size, localParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val l = localParts.getOrElse(i) { 0 }
            if (r != l) return r.compareTo(l)
        }
        return 0
    }
}
