package com.hubery.byd.auto.vehicle

import android.content.Context
import android.media.AudioManager
import com.hubery.byd.auto.util.FileLogger
import com.hubery.byd.auto.voice.StatusScope
import com.hubery.byd.auto.voice.VehicleOpResult
import org.json.JSONObject
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * 只读车机状态查询桥接：调用 helper 的 query.* 命令并整理成中文结果。
 * 覆盖 Assistant 的全部只读查询：胎压、车外/车内温度、PM2.5 空气质量、头枕音响、
 * 主驾在位/车门、挡位、Android 最近定位，以及内容媒体音量。
 */
object BydShellQueryBridge {
    private const val TAG = "BydShellQueryBridge"

    private class QueryException(message: String) : Exception(message)

    fun readState(context: Context, what: String): VehicleOpResult {
        val appContext = context.applicationContext
        val key = what.trim().lowercase()
        val result = when (key) {
            "", "all" -> readAll(appContext)
            "tyres", "tyre", "tyre_pressure", "tire", "tire_pressure" -> readTyres(appContext)
            "outside_temperature", "outside_temp" -> readSimple(appContext, "outside_temperature") {
                formatTemperature(it, "车外温度")
            }
            "inside_temperature", "inside_temp", "cabin_temperature" -> readSimple(appContext, "inside_temperature") {
                formatTemperature(it, "车内温度")
            }
            "air_quality", "pm25", "pm2.5" -> readAirQuality(appContext)
            "headrest_sound" -> readSimple(appContext, "headrest_sound") { formatHeadrestSound(it) }
            "driver_presence", "driver" -> readSimple(appContext, "driver_presence") { formatDriverPresence(it) }
            "gear", "gear_state" -> readSimple(appContext, "gear") { formatGear(it) }
            "location", "position" -> readSimple(appContext, "location") { formatLocation(it) }
            "media_volume", "volume" -> readMediaVolume(appContext)
            else -> VehicleOpResult(false, "未知的车机状态读取项：$what")
        }
        FileLogger.i(TAG, "readState what=$what ok=${result.ok} message=${result.message}")
        return result
    }

    fun queryTyres(context: Context): VehicleOpResult = readTyres(context.applicationContext)

    fun queryAirQuality(context: Context): VehicleOpResult = readAirQuality(context.applicationContext)

    fun queryAllForStatus(context: Context): VehicleOpResult = readAll(context.applicationContext)

    fun queryStatus(context: Context, scope: StatusScope): VehicleOpResult = when (scope) {
        StatusScope.TYRE -> queryTyres(context)
        StatusScope.PM25 -> queryAirQuality(context)
        StatusScope.ALL -> queryAllForStatus(context)
        else -> VehicleOpResult(false, "该状态项暂未接入 helper 读取")
    }

    private fun readSimple(context: Context, queryId: String, format: (JSONObject) -> VehicleOpResult): VehicleOpResult {
        return try {
            format(requestQuery(context, queryId))
        } catch (t: Throwable) {
            VehicleOpResult(false, errorMessage(t))
        }
    }

    private fun readTyres(context: Context): VehicleOpResult = readSimple(context, "tyres") { formatTyres(it) }

    private fun readAirQuality(context: Context): VehicleOpResult =
        readSimple(context, "air_quality") { formatAirQuality(it) }

    private fun requestQuery(context: Context, queryId: String): JSONObject {
        val reply = BydShellHelperClient.execute(context, "query.$queryId", null)
        if (!reply.ok) throw QueryException(reasonFromDetail(reply.detail))
        return try {
            JSONObject(reply.detail)
        } catch (_: Throwable) {
            throw QueryException("helper 返回的数据格式异常")
        }
    }

    private fun readAll(context: Context): VehicleOpResult {
        val root = try {
            requestQuery(context, "all")
        } catch (t: Throwable) {
            return VehicleOpResult(false, errorMessage(t))
        }
        val messages = ArrayList<String>()
        val failures = ArrayList<String>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val sub = root.optJSONObject(key) ?: continue
            if (!sub.optBoolean("ok")) {
                failures.add(labelFor(key) + "：" + reasonFromDetail(sub.optString("error")))
                continue
            }
            val data = sub.optJSONObject("data") ?: continue
            val formatted = try {
                when (key) {
                    "tyres" -> formatTyres(data)
                    "outside_temperature" -> formatTemperature(data, "车外温度")
                    "inside_temperature" -> formatTemperature(data, "车内温度")
                    "air_quality" -> formatAirQuality(data)
                    "headrest_sound" -> formatHeadrestSound(data)
                    "driver_presence" -> formatDriverPresence(data)
                    "gear" -> formatGear(data)
                    "location" -> formatLocation(data)
                    else -> null
                }
            } catch (t: Throwable) {
                VehicleOpResult(false, errorMessage(t))
            }
            if (formatted == null) continue
            if (formatted.ok) messages.add(formatted.message) else failures.add(formatted.message)
        }
        val all = buildString {
            if (messages.isNotEmpty()) append(messages.joinToString("；"))
            if (failures.isNotEmpty()) {
                if (isNotEmpty()) append("；")
                append("部分不可读：").append(failures.joinToString("；"))
            }
        }
        if (messages.isEmpty()) {
            return VehicleOpResult(false, buildString {
                if (failures.isNotEmpty()) append(failures.joinToString("；")) else append("车机状态暂不可读取")
            })
        }
        return VehicleOpResult(true, all)
    }

    private fun readMediaVolume(context: Context): VehicleOpResult {
        return try {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return VehicleOpResult(false, "未找到音频服务")
            val stream = AudioManager.STREAM_MUSIC
            val current = audio.getStreamVolume(stream)
            val max = audio.getStreamMaxVolume(stream)
            val percent = if (max > 0) (current * 100f / max).roundToInt() else 0
            VehicleOpResult(true, "媒体音量：$current/$max（$percent%）")
        } catch (t: Throwable) {
            VehicleOpResult(false, "读取媒体音量失败：${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun formatTyres(json: JSONObject): VehicleOpResult {
        if (!json.optBoolean("monitored", false)) {
            return VehicleOpResult(false, "本车没有胎压监测")
        }
        val wheels = json.optJSONArray("wheels")
        val order = listOf("front_left", "front_right", "rear_left", "rear_right")
        val labels = mapOf(
            "front_left" to "左前",
            "front_right" to "右前",
            "rear_left" to "左后",
            "rear_right" to "右后"
        )
        val clusterUnit = json.intOrNull("clusterPressureUnit")
        val items = ArrayList<String>()
        val warnings = ArrayList<String>()
        var anyPressure = false
        if (wheels != null) {
            val byKey = HashMap<String, JSONObject>()
            for (i in 0 until wheels.length()) {
                val w = wheels.optJSONObject(i) ?: continue
                byKey[w.optString("wheel")] = w
            }
            for (key in order) {
                val w = byKey[key] ?: continue
                val label = labels[key] ?: key
                val kpa = w.intOrNull("kpa")
                val signal = w.intOrNull("signal")
                val state = w.intOrNull("state")
                val leak = w.intOrNull("leak")
                val celsius = w.intOrNull("celsius")
                val cluster = w.intOrNull("cluster")
                val pressureText = if (signal == 1 || kpa == null) {
                    "无信号"
                } else {
                    anyPressure = true
                    val bar = kpa / 100.0
                    val psi = if (clusterUnit == 2 && cluster != null) cluster / 10.0 else floor(kpa * 0.145038 * 10 + 1e-9) / 10.0
                    "${kpa}kPa（${formatDecimal(bar)}bar/${formatDecimal(psi)}psi）"
                }
                val extra = buildList {
                    if (celsius != null) add("${celsius}℃")
                    when (state) {
                        1 -> add("偏高")
                        2 -> add("偏低")
                    }
                    when (leak) {
                        1 -> add("快速漏气")
                        2 -> add("慢漏气")
                    }
                    if (signal == 1) add("传感器无信号")
                }
                items.add("$label$pressureText" + if (extra.isEmpty()) "" else "（${extra.joinToString("，")}）")
                when (state) {
                    1 -> warnings.add("$label 胎压偏高")
                    2 -> warnings.add("$label 胎压偏低")
                }
                when (leak) {
                    1 -> warnings.add("$label 快速漏气")
                    2 -> warnings.add("$label 慢漏气")
                }
                if (signal == 1) warnings.add("$label 胎压传感器无信号")
            }
        }
        val system = json.intOrNull("system")
        val systemText = when (system) {
            1 -> "胎压系统自检中"
            2 -> "胎压系统传感器无信号"
            3 -> "胎压系统故障"
            4 -> "胎压系统已关闭"
            else -> null
        }
        if (systemText != null) warnings.add(systemText)
        if (!anyPressure) {
            val detail = if (warnings.isEmpty()) "胎压暂不可读取" else "胎压暂不可读取：" + warnings.joinToString("，")
            return VehicleOpResult(false, detail)
        }
        val message = buildString {
            append("胎压：").append(items.joinToString("，"))
            if (warnings.isNotEmpty()) append("；注意：").append(warnings.joinToString("，"))
        }
        return VehicleOpResult(true, message)
    }

    private fun formatAirQuality(json: JSONObject): VehicleOpResult {
        val online = json.intOrNull("online")
        val inside = json.intOrNull("insideUgm3")
        val outside = json.intOrNull("outsideUgm3")
        if (online == 2) return VehicleOpResult(false, "车内空气质量传感器已关闭")
        if (inside == null && outside == null) return VehicleOpResult(false, "空气质量暂不可读取")
        val parts = ArrayList<String>()
        if (inside != null) {
            val rating = levelName(json.intOrNull("insideLevel"))
            parts.add("车内 PM2.5 ${inside}µg/m³" + if (rating != null) "（$rating）" else "")
        }
        if (outside != null) {
            val rating = levelName(json.intOrNull("outsideLevel"))
            parts.add("车外 PM2.5 ${outside}µg/m³" + if (rating != null) "（$rating）" else "")
        }
        when (json.intOrNull("warning")) {
            1 -> parts.add("车内空气超过限值")
            2 -> parts.add("车外空气超过限值")
        }
        when (json.intOrNull("ionizer")) {
            1 -> parts.add("负离子开启")
            2 -> parts.add("负离子关闭")
        }
        return VehicleOpResult(true, "空气质量：${parts.joinToString("，")}")
    }

    private fun formatTemperature(json: JSONObject, label: String): VehicleOpResult {
        val celsius = json.intOrNull("celsius")
        val unit = json.intOrNull("unitCode")
        return if (celsius == null || unit != 1) {
            VehicleOpResult(false, "$label 暂不可读取")
        } else {
            VehicleOpResult(true, "$label：${celsius}℃")
        }
    }

    private fun formatHeadrestSound(json: JSONObject): VehicleOpResult {
        val mode = json.intOrNull("mode")
        val speakers = json.intOrNull("speakers")
        if (mode == null && speakers == null) return VehicleOpResult(false, "头枕音响状态暂不可读取")
        val modeText = when (mode) {
            1 -> "关闭"
            2 -> "环绕"
            3 -> "互动"
            4 -> "独享"
            else -> "未知"
        }
        return VehicleOpResult(true, "头枕音响：$modeText（头枕扬声器 ${speakers ?: "未知"} 个）")
    }

    private fun formatDriverPresence(json: JSONObject): VehicleOpResult {
        val seat = json.intOrNull("seat")
        val door = json.intOrNull("door")
        if (seat == null && door == null) return VehicleOpResult(false, "主驾状态暂不可读取")
        val seatText = when (seat) {
            1 -> "无人"
            2 -> "有人"
            else -> "未知"
        }
        val doorText = when (door) {
            0 -> "已关闭"
            1 -> "打开"
            else -> "未知"
        }
        val ready = if (seat == 2 && door == 0) "，主驾已就绪" else ""
        return VehicleOpResult(true, "主驾：座椅$seatText，车门$doorText$ready")
    }

    private fun formatGear(json: JSONObject): VehicleOpResult {
        val gear = json.intOrNull("gear")
        val text = when (gear) {
            1 -> "P 挡"
            2 -> "R 挡"
            3 -> "N 挡"
            4 -> "D 挡"
            else -> return VehicleOpResult(false, "挡位暂不可读取")
        }
        return VehicleOpResult(true, "当前挡位：$text")
    }

    private fun formatLocation(json: JSONObject): VehicleOpResult {
        val lat = json.doubleOrNull("latitude")
        val lon = json.doubleOrNull("longitude")
        val age = json.longOrNull("ageMs") ?: 0L
        val source = json.optString("source", "car link")
        if (lat == null || lon == null) return VehicleOpResult(false, "车辆定位暂不可读取")
        val ageText = when {
            age < 60_000 -> "${age / 1000} 秒前"
            age < 3_600_000 -> "${age / 60_000} 分钟前"
            else -> "${age / 3_600_000} 小时前"
        }
        return VehicleOpResult(true, "车辆位置：纬度 ${formatCoordinate(lat)}，经度 ${formatCoordinate(lon)}（$ageText，来源 $source）")
    }

    private fun formatDecimal(value: Double): String {
        val rounded = (value * 10).roundToInt() / 10.0
        return if (rounded == rounded.toLong().toDouble()) rounded.toLong().toString() else rounded.toString()
    }

    private fun formatCoordinate(value: Double): String {
        return String.format(java.util.Locale.US, "%.6f", value)
    }

    private fun levelName(level: Int?): String? = when (level) {
        1 -> "优秀"
        2 -> "良好"
        3 -> "轻度污染"
        4 -> "中度污染"
        5 -> "重度污染"
        6 -> "严重污染"
        else -> null
    }

    private fun labelFor(key: String): String = when (key) {
        "tyres" -> "胎压"
        "outside_temperature" -> "车外温度"
        "inside_temperature" -> "车内温度"
        "air_quality" -> "空气质量"
        "headrest_sound" -> "头枕音响"
        "driver_presence" -> "主驾状态"
        "gear" -> "挡位"
        "location" -> "车辆定位"
        else -> key
    }

    private fun errorMessage(t: Throwable): String =
        if (t is QueryException) t.message ?: "读取失败" else (t.message ?: t.javaClass.simpleName)

    private fun reasonFromDetail(detail: String): String = when {
        detail.contains("security_denied") || detail.contains("permission") -> "车机拒绝 helper 权限"
        detail.contains("class_not_found") || detail.contains("method_not_found") -> "当前车机不支持该读取"
        detail.contains("not_available:no_location") -> "Android 尚未记录定位"
        detail.contains("not_available") -> "当前车机没有该项数据"
        detail.contains("adb_unavailable") -> "ADB 未连接或未授权"
        detail.contains("unknown_query") -> "未知的读取命令"
        detail.contains("unknown_command") -> "未知的读取命令"
        detail.contains("helper_no_result") -> "helper 无有效返回"
        detail.isBlank() -> "未知错误"
        else -> detail.removePrefix("FAIL").removePrefix("BLOCKED").trim().take(100)
    }

    private fun JSONObject.intOrNull(key: String): Int? =
        if (has(key) && !isNull(key)) optInt(key) else null

    private fun JSONObject.doubleOrNull(key: String): Double? =
        if (has(key) && !isNull(key)) optDouble(key).takeIf { !it.isNaN() } else null

    private fun JSONObject.longOrNull(key: String): Long? =
        if (has(key) && !isNull(key)) optLong(key) else null
}
