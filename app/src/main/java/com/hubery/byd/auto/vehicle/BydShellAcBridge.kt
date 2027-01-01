package com.hubery.byd.auto.vehicle

import android.content.Context
import com.hubery.byd.auto.manager.VehicleStateManager
import com.hubery.byd.auto.sdk.BYDAutoAcDevice
import com.hubery.byd.auto.util.FileLogger
import com.hubery.byd.auto.voice.AcControlRequest
import com.hubery.byd.auto.voice.VehicleOpResult

/**
 * DiLink3 语音/界面空调控制入口：把 AcControlRequest 转成 helper 白名单命令。
 *
 * 底层通过 ADB shell helper + BYD 空调设备类/autoservice native 路线执行，
 * 每次写操作由 helper 读回状态确认。
 */
object BydShellAcBridge {
    private const val TAG = "BydShellAcBridge"

    fun controlAc(context: Context, request: AcControlRequest): VehicleOpResult {
        val appContext = context.applicationContext
        val stateManager = VehicleStateManager.getInstance()
        val done = mutableListOf<String>()
        val failed = mutableListOf<String>()

        fun run(
            label: String,
            commandId: String,
            value: Int,
            onSuccess: (() -> Unit)? = null
        ): Boolean {
            val reply = BydShellHelperClient.execute(appContext, commandId, value)
            if (reply.ok) {
                onSuccess?.invoke()
                done.add(label)
                FileLogger.i(TAG, "$label OK cmd=$commandId value=$value detail=${reply.detail}")
                return true
            }
            val reason = humanReason(reply.detail)
            failed.add("$label($reason)")
            FileLogger.w(TAG, "$label FAIL cmd=$commandId value=$value detail=${reply.detail}")
            return false
        }

        request.power?.let { on ->
            run(
                if (on) "开启空调" else "关闭空调",
                "ac.power",
                if (on) 1 else 0
            ) {
                stateManager.acStartState = if (on) BYDAutoAcDevice.AC_POWER_ON else BYDAutoAcDevice.AC_POWER_OFF
            }
        }

        if (request.rearPower != null) {
            failed.add("后排空调(DiLink3暂未接入)")
        }

        request.driverTemp?.let { raw ->
            val temp = raw.coerceIn(BYDAutoAcDevice.TEMP_MIN_C, BYDAutoAcDevice.TEMP_MAX_C)
            run("主驾温度设为${temp}度", "ac.temperature", temp) {
                stateManager.acDriverTemp = temp
            }
        }

        if (request.passengerTemp != null) {
            failed.add("副驾温度(DiLink3暂未接入)")
        }

        request.driverTempDelta?.let { delta ->
            if (request.driverTemp == null && delta != 0) {
                run(
                    if (delta > 0) "调高主驾温度" else "调低主驾温度",
                    "ac.tempDelta",
                    delta
                )
            }
        }

        if (request.passengerTempDelta != null) {
            failed.add("副驾温度调节(DiLink3暂未接入)")
        }

        request.windLevel?.let { raw ->
            val level = raw.coerceIn(0, 7)
            run("风量设为${level}档", "ac.fan", level)
        }

        request.windLevelDelta?.let { delta ->
            if (request.windLevel == null && delta != 0) {
                run(
                    if (delta > 0) "调大风量" else "调小风量",
                    "ac.fanDelta",
                    delta
                )
            }
        }

        request.cycleMode?.let { mode ->
            when (mode.trim().lowercase()) {
                "inner", "in", "inloop" -> run("切换为内循环", "ac.airSource", 1)
                "outer", "out", "outloop" -> run("切换为外循环", "ac.airSource", 0)
                else -> failed.add("不支持的循环模式($mode)")
            }
        }

        request.windMode?.let { mode ->
            val normalized = mode.trim().lowercase()
            val value = when (normalized) {
                "face" -> 1
                "face_foot", "facefoot" -> 2
                "foot", "feet" -> 3
                "foot_defrost", "footdefrost" -> 4
                "defrost" -> 5
                "face_foot_defrost", "facefootdefrost" -> 6
                "face_defrost", "facedefrost" -> 7
                else -> null
            }
            if (value == null) {
                failed.add("不支持的出风模式($mode)")
            } else {
                run("出风模式设为${windModeLabel(value)}", "ac.windMode", value)
            }
        }

        request.autoMode?.let { on ->
            if (on) {
                run("设为自动空调", "ac.auto", 0)
            } else {
                failed.add("关闭自动空调(DiLink3暂未接入)")
            }
        }

        request.defrostFront?.let { on ->
            run(
                if (on) "开启前挡除霜" else "关闭前挡除霜",
                "ac.frontDefrost",
                if (on) 1 else 0
            )
        }

        request.defrostRear?.let { on ->
            run(
                if (on) "开启后挡除霜" else "关闭后挡除霜",
                "ac.rearDefrost",
                if (on) 1 else 0
            )
        }

        request.ventilation?.let { on ->
            run(
                if (on) "开启空调通风" else "关闭空调通风",
                "ac.ventilation",
                if (on) 1 else 0
            )
        }

        request.compressor?.let { on ->
            run(
                if (on) "开启压缩机制冷" else "关闭压缩机制冷",
                "ac.compressor",
                if (on) 1 else 0
            )
        }

        request.maxCooling?.let { failed.add("最大制冷(DiLink3暂未接入)") }
        request.dualZoneSync?.let { failed.add("双区温控同步(DiLink3暂未接入)") }
        request.rearWindLevel?.let { failed.add("后排风量(DiLink3暂未接入)") }
        request.rearLock?.let { failed.add("后排空调锁(DiLink3暂未接入)") }
        request.quickClean?.let { failed.add("快速净化(DiLink3暂未接入)") }
        request.autoClean?.let { failed.add("自动净化(DiLink3暂未接入)") }
        request.anion?.let { failed.add("负离子(DiLink3暂未接入)") }

        val summary = buildString {
            if (done.isNotEmpty()) append("已").append(done.joinToString("，"))
            if (failed.isNotEmpty()) {
                if (isNotEmpty()) append("；")
                append("失败：").append(failed.joinToString("，"))
            }
        }.ifEmpty { "未执行任何空调操作" }

        FileLogger.i(TAG, "DiLink3 空调控制 summary=$summary")
        return VehicleOpResult(ok = failed.isEmpty() && done.isNotEmpty(), message = summary)
    }

    private fun windModeLabel(value: Int): String = when (value) {
        1 -> "吹面"
        2 -> "吹面吹脚"
        3 -> "吹脚"
        4 -> "吹脚除霜"
        5 -> "除霜"
        6 -> "吹面吹脚除霜"
        7 -> "吹面除霜"
        else -> value.toString()
    }

    private fun humanReason(detail: String): String = when {
        detail.contains("precondition") -> "车机未处于摄氏温标或前置条件不满足"
        detail.contains("security_denied") || detail.contains("permission") -> "车机拒绝 helper 权限"
        detail.contains("native_service_unavailable") -> "autoservice 不可用，且设备类拒绝访问"
        detail.contains("not_available") || detail.contains("missing_requires") -> "当前车机未开放该控制"
        detail.contains("adb_unavailable") -> "ADB 未连接或未授权"
        detail.contains("state_unreadable") -> "读取当前状态失败"
        detail.contains("not_applied") -> "车机未应用目标值"
        detail.contains("nothing_moved") -> "车机接受了指令但未执行动作"
        detail.contains("invalid_value") -> "参数超出允许范围"
        detail.contains("unknown_command") -> "未知车控命令"
        detail.contains("helper_no_result") -> "helper 无有效返回"
        detail.isBlank() -> "未知错误"
        else -> detail.take(80)
    }
}
