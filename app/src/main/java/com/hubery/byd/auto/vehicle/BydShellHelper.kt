package com.hubery.byd.auto.vehicle

import android.content.Context
import android.os.Looper
import androidx.annotation.Keep

/**
 * 由 App 通过本机 ADB 启动的 shell 辅助进程入口：
 *
 * CLASSPATH='<apk路径>' exec app_process /system/bin \
 *   com.hubery.byd.auto.vehicle.BydShellHelper '<apk路径>' <commandId> [value]
 *
 * 进程身份是 ADB shell（uid 2000），因此 BYD native 服务会接受请求，
 * 不需要 root。只允许执行 vehicle_commands.json 白名单里的命令。
 */
@Keep
object BydShellHelper {
    @JvmStatic
    fun main(args: Array<String>) {
        val line = try {
            if (Looper.getMainLooper() == null) {
                Looper.prepareMainLooper()
            }
            val apkPath = args.getOrNull(0).orEmpty()
            val commandId = args.getOrNull(1) ?: "diag"
            val rawValue = args.getOrNull(2)
            val controller = BydHalController(systemContext(), apkPath)
            when {
                commandId == "diag" -> controller.diagnosticLine()
                rawValue == null && commandId != "release-targets" -> controller.execute(commandId, null)
                else -> controller.execute(commandId, rawValue?.toIntOrNull())
            }
        } catch (t: Throwable) {
            val message = (t.message ?: "")
                .replace('\n', ' ')
                .replace('\r', ' ')
                .take(160)
            "BYDRESULT FAIL helper_error:${t.javaClass.simpleName}:$message"
        }
        println(line)
        System.out.flush()
        System.exit(0)
    }

    /** app_process 没有 Application，借用系统 Context 供 BYD 设备类 getInstance 使用。 */
    private fun systemContext(): Context {
        val activityThread = Class.forName("android.app.ActivityThread")
        val thread = activityThread.getMethod("systemMain").invoke(null)
        return activityThread.getMethod("getSystemContext").invoke(thread) as Context
    }
}
