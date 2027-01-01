package com.hubery.byd.auto.vehicle

import android.content.Context
import com.hubery.byd.auto.adb.LocalAdbClient
import com.hubery.byd.auto.util.FileLogger

/**
 * App 侧通过本机 ADB 启动/调用 BydShellHelper。
 *
 * 复用工程已有的 LocalAdbClient（密钥与授权已保存在 App 数据目录），
 * 不需要额外安装 helper APK，也不需要外部电脑。
 */
object BydShellHelperClient {
    private const val TAG = "BydShellHelperClient"
    private const val HELPER_CLASS = "com.hubery.byd.auto.vehicle.BydShellHelper"
    private const val COMMAND_TIMEOUT_MS = 15000
    private val SAFE_ID = Regex("[A-Za-z0-9_.]+")
    private val lock = Any()

    data class Reply(
        val ok: Boolean,
        val detail: String,
        val rawLine: String,
        val rawOutput: String
    )

    fun execute(context: Context, commandId: String, value: Int? = null): Reply = synchronized(lock) {
        if (!SAFE_ID.matches(commandId)) {
            return Reply(false, "invalid_command", "", "")
        }
        val appContext = context.applicationContext
        LocalAdbClient.getInstance(appContext)
        val apk = appContext.applicationInfo.sourceDir
        val arg = if (value == null) "" else " $value"
        val shellCommand = "CLASSPATH='$apk' exec app_process /system/bin " +
            "$HELPER_CLASS '$apk' $commandId$arg 2>&1"

        val raw = try {
            LocalAdbClient.getInstance(appContext).execWithTimeout(shellCommand, COMMAND_TIMEOUT_MS) ?: ""
        } catch (t: Throwable) {
            FileLogger.e(TAG, "helper 调用异常 cmd=$commandId$arg: ${t.message}")
            ""
        }
        FileLogger.i(TAG, "cmd=$commandId$arg raw=${raw.replace('\n', ' ').take(500)}")

        val lines = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val resultLine = lines.lastOrNull { it.startsWith("BYDRESULT ") }
        if (resultLine == null) {
            if (commandId == "diag") {
                val ready = lines.lastOrNull { it.startsWith("BYDREADY ") }
                if (ready != null) {
                    return Reply(true, ready.removePrefix("BYDREADY ").trim(), ready, raw)
                }
            }
            val detail = if (raw.isBlank()) "adb_unavailable" else "helper_no_result"
            return Reply(false, detail, "", raw)
        }
        if (resultLine.startsWith("BYDRESULT OK")) {
            return Reply(true, resultLine.removePrefix("BYDRESULT OK").trim(), resultLine, raw)
        }
        return Reply(
            false,
            resultLine.removePrefix("BYDRESULT ").trim(),
            resultLine,
            raw
        )
    }

    fun diagnose(context: Context): Reply = execute(context, "diag", null)
}
