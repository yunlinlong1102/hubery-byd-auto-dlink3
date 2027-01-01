package com.hubery.byd.auto.vehicle

import android.content.Context
import android.media.AudioManager
import com.hubery.byd.auto.util.FileLogger
import com.hubery.byd.auto.voice.MassageMode
import com.hubery.byd.auto.voice.SeatFeature
import com.hubery.byd.auto.voice.SeatTarget
import com.hubery.byd.auto.voice.SunroofAction
import com.hubery.byd.auto.voice.SunroofPart
import com.hubery.byd.auto.voice.VehicleFeatureRequest
import com.hubery.byd.auto.voice.VehicleOpResult
import com.hubery.byd.auto.voice.WindowAction
import com.hubery.byd.auto.voice.WindowTarget

/**
 * DiLink3 通用车控桥接：把本工程现有语音控制入口映射到 BYD-Assistant-NG 的命令 id，
 * 全部通过 ADB shell helper 执行。
 */
object BydShellVehicleBridge {
    private const val TAG = "BydShellVehicleBridge"

    private class Collector(private val context: Context) {
        val done = mutableListOf<String>()
        val failed = mutableListOf<String>()

        fun run(commandId: String, value: Int, label: String, onSuccess: (() -> Unit)? = null): Boolean {
            val reply = BydShellHelperClient.execute(context, commandId, value)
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

        fun toResult(emptyMessage: String): VehicleOpResult {
            val summary = buildString {
                if (done.isNotEmpty()) append("已").append(done.joinToString("，"))
                if (failed.isNotEmpty()) {
                    if (isNotEmpty()) append("；")
                    append("失败：").append(failed.joinToString("，"))
                }
            }.ifEmpty { emptyMessage }
            return VehicleOpResult(ok = failed.isEmpty() && done.isNotEmpty(), message = summary)
        }
    }

    fun controlWindow(context: Context, target: WindowTarget, action: WindowAction): VehicleOpResult {
        val appContext = context.applicationContext
        val collector = Collector(appContext)
        val actionName = when (action) {
            WindowAction.OPEN_FULL -> "open"
            WindowAction.OPEN_HALF -> "half"
            WindowAction.VENTILATE -> "breath"
            WindowAction.CLOSE -> "close"
            WindowAction.STOP -> "stop"
        }
        val actionValue = when (action) {
            WindowAction.OPEN_FULL -> 1
            WindowAction.OPEN_HALF -> 4
            WindowAction.VENTILATE -> 5
            WindowAction.CLOSE -> 2
            WindowAction.STOP -> 3
        }
        val doors = when (target) {
            WindowTarget.DRIVER -> listOf("driver" to "主驾（左前）车窗")
            WindowTarget.PASSENGER -> listOf("passenger" to "副驾（右前）车窗")
            WindowTarget.REAR_LEFT -> listOf("rearLeft" to "左后车窗")
            WindowTarget.REAR_RIGHT -> listOf("rearRight" to "右后车窗")
            WindowTarget.LEFT_SIDE -> listOf("driver" to "主驾（左前）车窗", "rearLeft" to "左后车窗")
            WindowTarget.RIGHT_SIDE -> listOf("passenger" to "副驾（右前）车窗", "rearRight" to "右后车窗")
            WindowTarget.ALL -> listOf(
                "driver" to "主驾（左前）车窗",
                "passenger" to "副驾（右前）车窗",
                "rearLeft" to "左后车窗",
                "rearRight" to "右后车窗"
            )
        }
        for ((door, label) in doors) {
            collector.run("window.$door", actionValue, "${action.verb}$label")
        }
        FileLogger.i(TAG, "controlWindow target=${target.id} action=$actionName summary=${collector.done}/${collector.failed}")
        return collector.toResult("${target.displayName}${action.verb}未执行")
    }

    fun controlSunroof(context: Context, part: SunroofPart, action: SunroofAction): VehicleOpResult {
        val appContext = context.applicationContext
        if (part == SunroofPart.MOONROOF) {
            return VehicleOpResult(false, "参考方案出于安全考虑不操作天窗，仅支持遮阳帘")
        }
        val percent = when (action) {
            SunroofAction.OPEN -> 100
            SunroofAction.OPEN_HALF -> 50
            SunroofAction.VENTILATE -> 20
            SunroofAction.CLOSE -> 0
            SunroofAction.STOP -> return VehicleOpResult(false, "遮阳帘不支持停止动作，请使用百分比控制")
        }
        val collector = Collector(appContext)
        collector.run("sunshade.percent", percent, "${action.verb}遮阳帘")
        return collector.toResult("遮阳帘${action.verb}未执行")
    }

    fun controlSeat(
        context: Context,
        seat: SeatTarget,
        feature: SeatFeature,
        level: Int?,
        massageMode: MassageMode?
    ): VehicleOpResult {
        val appContext = context.applicationContext
        val collector = Collector(appContext)
        val seatKey = when (seat) {
            SeatTarget.DRIVER -> "driver"
            SeatTarget.PASSENGER -> "passenger"
            SeatTarget.REAR_LEFT -> "rearLeft"
            SeatTarget.REAR_RIGHT -> "rearRight"
        }
        when (feature) {
            SeatFeature.VENTILATION, SeatFeature.HEATING -> {
                val safe = (level ?: return VehicleOpResult(false, "缺少座椅档位 level（0~2）")).coerceIn(0, 2)
                val value = when (safe) {
                    0 -> 1 // off
                    1 -> 2 // low
                    else -> 3 // high
                }
                val command = if (feature == SeatFeature.HEATING) {
                    "seat.$seatKey.heating"
                } else {
                    "seat.$seatKey.ventilation"
                }
                val label = "${seat.displayName}${feature.displayName}${if (safe == 0) "关闭" else "设为${safe}档"}"
                collector.run(command, value, label)
            }
            SeatFeature.MASSAGE -> {
                if (seat != SeatTarget.DRIVER && seat != SeatTarget.PASSENGER) {
                    return VehicleOpResult(false, "${seat.displayName}按摩在 DiLink3 上暂未接入")
                }
                val effectiveLevel = level ?: if (massageMode != null) 1 else {
                    return VehicleOpResult(false, "缺少按摩档位 level（0~3）")
                }
                val safe = effectiveLevel.coerceIn(0, 3)
                val command = "seat.$seatKey.massage"
                val suffix = if (massageMode != null) "（参考方案仅支持强度档位，忽略模式）" else ""
                val label = "${seat.displayName}按摩${if (safe == 0) "关闭" else "设为${safe}档"}$suffix"
                collector.run(command, safe, label)
            }
        }
        FileLogger.i(TAG, "controlSeat seat=${seat.id} feature=${feature.id} level=$level mode=${massageMode?.id} summary=${collector.done}/${collector.failed}")
        return collector.toResult("${seat.displayName}${feature.displayName}未执行")
    }

    fun controlVehicleFeature(context: Context, request: VehicleFeatureRequest): VehicleOpResult {
        val appContext = context.applicationContext
        val collector = Collector(appContext)
        request.steeringWheelHeating?.let { on ->
            collector.run(
                "steeringWheel.heating",
                if (on) 2 else 1,
                if (on) "开启方向盘加热" else "关闭方向盘加热"
            )
        }
        if (request.engineSound != null || request.engineSoundSource != null) {
            collector.failed.add("引擎模拟音(参考方案未提供该命令)")
        }
        if (request.daytimeLight != null) {
            collector.failed.add("日间行车灯(参考方案未提供该命令)")
        }
        if (request.energyFeedback != null) {
            collector.failed.add("能量回馈(参考方案未提供该命令)")
        }
        return collector.toResult("未执行任何扩展车辆功能")
    }

    fun controlGeneric(context: Context, commandId: String, value: Int): VehicleOpResult {
        val appContext = context.applicationContext
        if (commandId == "audio.volume") {
            return setMediaStreamVolume(appContext, value)
        }
        val reply = BydShellHelperClient.execute(appContext, commandId, value)
        val label = labelFor(commandId)
        return if (reply.ok) {
            FileLogger.i(TAG, "$label OK cmd=$commandId value=$value detail=${reply.detail}")
            VehicleOpResult(true, "已$label")
        } else {
            FileLogger.w(TAG, "$label FAIL cmd=$commandId value=$value detail=${reply.detail}")
            VehicleOpResult(false, "${label}失败（${humanReason(reply.detail)}）")
        }
    }

    fun diagnostic(context: Context): BydShellHelperClient.Reply =
        BydShellHelperClient.diagnose(context.applicationContext)

    private fun setMediaStreamVolume(context: Context, value: Int): VehicleOpResult {
        return try {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return VehicleOpResult(false, "未找到音频服务")
            val stream = AudioManager.STREAM_MUSIC
            val max = audio.getStreamMaxVolume(stream)
            val target = value.coerceIn(0, max)
            audio.setStreamVolume(stream, target, 0)
            var now = -1
            repeat(15) {
                Thread.sleep(150)
                now = audio.getStreamVolume(stream)
                if (now == target) {
                    return VehicleOpResult(true, "媒体音量已设为 $now")
                }
            }
            VehicleOpResult(false, "媒体音量未生效：目标 $target，当前 $now")
        } catch (t: Throwable) {
            VehicleOpResult(false, "媒体音量调节失败：${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun labelFor(commandId: String): String = when (commandId) {
        "trunk" -> "操作后备箱"
        "screen.rotation" -> "旋转屏幕"
        "mirrors.autoFold" -> "设置后视镜自动折叠"
        "mirrors.tiltInReverse" -> "设置倒车后视镜下翻"
        "ambient.color" -> "设置氛围灯颜色"
        "ambient.brightness" -> "设置氛围灯亮度"
        "ambient.dynamic" -> "设置氛围灯动态效果"
        "fridge.mode" -> "设置冰箱模式"
        "fridge.cool.temperature" -> "设置冰箱制冷温度"
        "fridge.heat.temperature" -> "设置冰箱加热温度"
        "cabin.light" -> "操作车内顶灯"
        "steeringWheel.heating" -> "设置方向盘加热"
        "dashcam.record" -> "操作行车记录仪录像"
        "dashcam.photo" -> "行车记录仪拍照"
        "dashcam.lock" -> "保存行车记录仪片段"
        "dashcam.audio" -> "设置行车记录仪录音"
        "dashcam.collisionSensitivity" -> "设置行车记录仪灵敏度"
        "audio.mediaMute" -> "设置媒体静音"
        "audio.navigationVolume" -> "设置导航音量"
        "audio.soundFocus" -> "设置声场聚焦"
        "audio.spaceSound" -> "设置空间音效"
        "audio.spaceSoundMode" -> "设置空间音效强度"
        "audio.headrestSound" -> "设置头枕音响"
        "audio.soundStyle" -> "设置音效风格"
        else -> "执行 $commandId"
    }

    private fun humanReason(detail: String): String = when {
        detail.contains("precondition:park") -> "当前不在 P 挡，出于安全已拒绝"
        detail.contains("precondition") -> "前置条件不满足"
        detail.contains("security_denied") || detail.contains("permission") -> "车机拒绝 helper 权限"
        detail.contains("native_service_unavailable") -> "autoservice 不可用"
        detail.contains("not_available") || detail.contains("missing_requires") -> "当前车机未开放该控制"
        detail.contains("unknown_command") -> "未知车控命令"
        detail.contains("invalid_value") -> "参数超出允许范围"
        detail.contains("adb_unavailable") -> "ADB 未连接或未授权"
        detail.contains("audio_service_unavailable") -> "音频服务不可用"
        detail.contains("state_unreadable") -> "读取当前状态失败"
        detail.contains("not_applied") -> "车机未应用目标值"
        detail.contains("nothing_moved") -> "车机接受了指令但未执行动作"
        detail.contains("service_not_found") -> "车机没有对应服务"
        detail.contains("class_not_found") || detail.contains("method_not_found") -> "当前车机不支持该控制"
        detail.contains("helper_no_result") -> "helper 无有效返回"
        detail.isBlank() -> "未知错误"
        else -> detail.take(90)
    }
}
