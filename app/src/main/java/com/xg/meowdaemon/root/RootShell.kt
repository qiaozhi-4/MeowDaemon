package com.xg.meowdaemon.root

import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * 轻量级 Root Shell 执行器。
 */
object RootShell {

    data class Result(
        val exitCode: Int,
        val stdout: String,
        val stderr: String
    ) {
        val isSuccess: Boolean get() = exitCode == 0
    }

    /**
     * 检查当前应用是否具备 Root 权限。
     */
    fun isRootAvailable(): Boolean {
        val res = exec("id")
        return res.isSuccess && res.stdout.contains("uid=0")
    }

    /**
     * 通过 su -c 执行单条或多条 Shell 指令。
     */
    fun exec(command: String, timeoutSeconds: Long = 5): Result {
        return try {
            val process = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(false)
                .start()

            val stdoutBuilder = StringBuilder()
            val stderrBuilder = StringBuilder()

            val outThread = Thread {
                BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                    reader.forEachLine { stdoutBuilder.appendLine(it) }
                }
            }
            val errThread = Thread {
                BufferedReader(InputStreamReader(process.errorStream)).use { reader ->
                    reader.forEachLine { stderrBuilder.appendLine(it) }
                }
            }
            outThread.start()
            errThread.start()

            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return Result(-1, stdoutBuilder.toString().trim(), "执行超时")
            }

            outThread.join(1000)
            errThread.join(1000)

            Result(
                exitCode = process.exitValue(),
                stdout = stdoutBuilder.toString().trim(),
                stderr = stderrBuilder.toString().trim()
            )
        } catch (t: Throwable) {
            Result(-1, "", t.message ?: "su 执行异常")
        }
    }
}
