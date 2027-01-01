package com.hubery.byd.auto.vehicle

import android.content.Context
import android.media.AudioManager
import android.os.Parcel
import org.json.JSONArray
import org.json.JSONObject
import java.lang.reflect.InvocationTargetException
import kotlin.math.abs

/**
 * 通用 DiLink3 车控引擎，只在 ADB shell helper 进程（uid 2000）中运行。
 *
 * 命令表来自 assets/vehicle_commands.json（从 BYD-Assistant-NG 移植），覆盖空调、车窗、
 * 遮阳帘、后备箱、后视镜、氛围灯、座椅、方向盘加热、冰箱、行车记录仪、音量/音效等全部命令。
 * 每条命令根据车机自己的 BYDAutoFeatureIds 名称表解析 feature 编号；设备类被
 * BYDAUTO_<DEVICE>_COMMON 拒绝时自动回退 native autoservice。
 */
internal class BydHalController(private val context: Context, apkPath: String) {

    private data class Result(val ok: Boolean, val detail: String, val blocked: Boolean = false) {
        fun toLine(): String = when {
            ok -> "BYDRESULT OK $detail"
            blocked -> "BYDRESULT BLOCKED $detail"
            else -> "BYDRESULT FAIL $detail"
        }
    }

    private abstract inner class Link {
        abstract val tag: String
        abstract fun read(deviceType: Int, featureId: Int): Int?
        abstract fun write(deviceType: Int, featureId: Int, value: Int): Result
    }

    private inner class KitLink(val instance: Any) : Link() {
        override val tag = "kit"

        override fun read(deviceType: Int, featureId: Int): Int? {
            val method = findMethod(
                instance.javaClass,
                "get",
                Int::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!
            )
            val result = try {
                method.invoke(instance, deviceType, featureId)
            } catch (t: Throwable) {
                throw normalize(t)
            }
            val value = result as? Int ?: return null
            if (value == STATUS_PERMISSION_DENIED) throw PermissionRefusedException()
            return if (value >= 0 && value != NO_READING) value else null
        }

        override fun write(deviceType: Int, featureId: Int, value: Int): Result {
            val method = findMethod(
                instance.javaClass,
                "set",
                Int::class.javaPrimitiveType!!,
                IntArray::class.java,
                IntArray::class.java
            )
            val result = try {
                method.invoke(instance, deviceType, intArrayOf(featureId), intArrayOf(value))
            } catch (t: Throwable) {
                throw normalize(t)
            }
            val code = result as? Int
            if (code == STATUS_PERMISSION_DENIED) throw PermissionRefusedException()
            if (code == STATUS_NOT_AVAILABLE) return Result(false, "not_available")
            if (code != null && code < 0) return Result(false, "hal_error:$code")
            return Result(true, "kit")
        }
    }

    private inner class NativeLink(val service: BydNativeAutoservice) : Link() {
        override val tag = "native"

        override fun read(deviceType: Int, featureId: Int): Int? {
            val reply = service.getInt(deviceType, featureId) ?: return null
            if (reply.status != 0) return null
            val value = reply.value
            return if (value >= 0 && value != NO_READING) value else null
        }

        /** 温度等可能为负的状态可以原样读取，只排除无读数哨兵。 */
        fun readRaw(deviceType: Int, featureId: Int): Int? {
            val reply = service.getInt(deviceType, featureId) ?: return null
            if (reply.status != 0) return null
            val value = reply.value
            return if (value != NO_READING) value else null
        }

        override fun write(deviceType: Int, featureId: Int, value: Int): Result {
            val reply = service.setInt(deviceType, featureId, value)
                ?: return Result(false, "native_no_answer")
            return when {
                reply.status == STATUS_PERMISSION_DENIED -> Result(false, "security_denied")
                reply.status == STATUS_NOT_AVAILABLE -> Result(false, "not_available")
                reply.status < 0 -> Result(false, "native_refused:${reply.status}")
                else -> Result(true, "native")
            }
        }
    }

    private val table: Map<String, Int>? = BydFeatureTable.read()
    private val loaded = BydVehicleRegistry.load(apkPath, table)
    private val commands: Map<String, BydCommand> = loaded.commands
    private val refusedClasses = mutableSetOf<String>()
    private val instanceCache = HashMap<String, Any?>()
    private val nativeServiceLazy = lazy { BydNativeAutoservice.connect() }
    private val gearState = BydGearState(context, table)

    fun diagnosticLine(): String {
        val withheld = loaded.missing.keys.joinToString("|")
        val nativeOk = if (nativeService() != null) "yes" else "no"
        val uid = try {
            android.os.Process.myUid()
        } catch (_: Throwable) {
            -1
        }
        return "BYDREADY uid=$uid table=${table?.size ?: -1} reg=${commands.size} " +
            "withheld=${withheld.ifEmpty { "none" }} native=$nativeOk " +
            (loaded.error?.let { "error=$it" } ?: "")
    }

    fun execute(commandId: String, value: Int?): String {
        if (commandId == "diag") return diagnosticLine()
        val result = try {
            if (commandId.startsWith("query.")) {
                queryResult(commandId.removePrefix("query."))
            } else {
                executeResult(commandId, value)
            }
        } catch (t: Throwable) {
            Result(false, "helper_error:${describe(t)}")
        }
        return result.toLine()
    }

    private fun executeResult(commandId: String, value: Int?): Result {
        if (commandId == "release-targets") return releaseTargets()
        if (value == null) return Result(false, "invalid_value")
        if (commandId == "ac.fanDelta") return deltaResult("ac.fan", value, 0, 7)
        if (commandId == "ac.tempDelta") return deltaResult("ac.temperature", value, 17, 33)

        val cmd = commands[commandId] ?: return Result(
            false,
            if (loaded.missing.containsKey(commandId)) {
                "not_available:${loaded.missing[commandId]?.joinToString("|")}"
            } else {
                "unknown_command:$commandId"
            }
        )
        if (!cmd.parameter.allows(value)) return Result(false, "invalid_value:$value")

        if (value in cmd.requiresParkValues) {
            val gear = gearState.read()
            if (gear != 1) {
                return Result(false, "precondition:park:gear=${gear ?: "unknown"}", blocked = true)
            }
        }

        return when (val invocation = cmd.invocation) {
            is BydInvocation.GenericFeatureSet -> executeGeneric(cmd, value)
            is BydInvocation.NamedMethod -> executeNamed(cmd, invocation, value)
            is BydInvocation.BinderCommand -> executeBinder(cmd, invocation, value)
            is BydInvocation.StreamVolume -> executeStreamVolume(cmd, invocation, value)
        }
    }

    private fun deltaResult(commandId: String, delta: Int, min: Int, max: Int): Result {
        val cmd = commands[commandId] ?: return Result(false, "not_available:$commandId")
        val current = readCurrentState(cmd) ?: return Result(false, "state_unreadable:$commandId")
        val target = (current + delta).coerceIn(min, max)
        if (target == current) return Result(true, "unchanged:$commandId=$current")
        return executeResult(commandId, target)
    }

    private fun readCurrentState(cmd: BydCommand): Int? {
        val stateId = cmd.stateFeatureId ?: return null
        val deviceType = cmd.deviceType ?: return null
        val className = classNameFor(cmd) ?: return null
        return try {
            withLink(className) { link -> link.read(deviceType, stateId) }
        } catch (_: Throwable) {
            null
        }
    }

    private fun executeGeneric(cmd: BydCommand, value: Int): Result {
        val deviceType = cmd.deviceType ?: return Result(false, "missing_device_type")
        val featureId = cmd.featureId ?: return Result(false, "missing_feature")
        val className = genericClassFor(cmd.domain)
            ?: return Result(false, "class_not_found:domain=${cmd.domain}")
        return try {
            withLink(className) { link -> runGeneric(cmd, deviceType, featureId, value, link) }
        } catch (t: Throwable) {
            mapLinkError(t)
        }
    }

    private fun executeNamed(cmd: BydCommand, invocation: BydInvocation.NamedMethod, value: Int): Result {
        val className = namedClassFor(invocation.deviceClass)
        val deviceType = cmd.deviceType
        val nativeControl = cmd.nativeFeatureId
        return try {
            if (nativeControl != null && deviceType != null) {
                withLink(className) { link ->
                    if (link is KitLink) {
                        typedCall(link, invocation, cmd, value)
                    } else {
                        runGeneric(cmd, deviceType, nativeControl, value, link)
                    }
                }
            } else {
                val instance = getOrCreateInstance(className)
                typedCall(KitLink(instance), invocation, cmd, value)
            }
        } catch (t: Throwable) {
            mapLinkError(t)
        }
    }

    private fun typedCall(link: KitLink, invocation: BydInvocation.NamedMethod, cmd: BydCommand, value: Int): Result {
        val instance = link.instance
        val deviceType = cmd.deviceType
        cmd.requires?.let { requirement ->
            val actual = deviceType?.let { link.read(it, requirement.featureId) }
            if (actual != requirement.equals) {
                return Result(false, "precondition:got=$actual:need=${requirement.equals}")
            }
        }
        val paramTypes = Array<Class<*>>(invocation.paramTypes.size) { index ->
            intClassFor(invocation.paramTypes[index])
        }
        val args = Array<Any?>(invocation.argsTemplate.size) { index ->
            invocation.argsTemplate[index] ?: cmd.signalFor(value)
        }
        val method = findMethod(instance.javaClass, invocation.methodFor(value), *paramTypes)
        val returned = try {
            method.invoke(instance, *args)
        } catch (t: Throwable) {
            throw normalize(t)
        }
        val code = returned as? Int
        if (code == STATUS_PERMISSION_DENIED) throw PermissionRefusedException()
        if (code == STATUS_NOT_AVAILABLE) return Result(false, "not_available")
        if (code != null && code < 0) return Result(false, "hal_error:$code")

        val stateId = cmd.stateFeatureId
        return if (deviceType != null && stateId != null) {
            verifyState(cmd, link, deviceType, stateId, value + cmd.stateOffset, null, false, 0) { it }
        } else {
            Result(true, "kit:${cmd.id}")
        }
    }

    private fun runGeneric(
        cmd: BydCommand,
        deviceType: Int,
        featureId: Int,
        value: Int,
        link: Link
    ): Result {
        cmd.requires?.let { requirement ->
            val actual = link.read(deviceType, requirement.featureId)
            if (actual != requirement.equals) {
                return Result(false, "precondition:got=$actual:need=${requirement.equals}")
            }
        }
        val expectedSignal = cmd.signalFor(value)
        val override = cmd.overrides.firstOrNull { it.whenValue == value }
        val controlId = override?.featureId ?: featureId
        val sent = override?.sendValue ?: expectedSignal
        val stateId = cmd.stateFeatureId
        val before = if ((cmd.gradual || cmd.requiresReadback) && stateId != null) {
            link.read(deviceType, stateId)
        } else {
            null
        }
        if (cmd.requiresReadback && stateId != null && before == null) {
            return Result(false, "not_available:state_not_reported")
        }

        val clearWith = cmd.releaseValue?.takeIf { override == null }
        var targetNote: String? = null
        val written: Result
        if (clearWith == null) {
            written = link.write(deviceType, controlId, sent)
        } else {
            var first: Result? = null
            var thrown: Throwable? = null
            var notCleared: String? = null
            try {
                first = link.write(deviceType, controlId, sent)
                try {
                    Thread.sleep(TARGET_RELEASE_MS)
                } catch (_: InterruptedException) {
                }
            } catch (t: Throwable) {
                thrown = t
            } finally {
                notCleared = clearTarget(link, deviceType, controlId, clearWith)
            }
            if (thrown != null) throw thrown
            written = first ?: Result(false, "write_no_result")
            targetNote = if (notCleared == null) "target_cleared" else "target_not_cleared:$notCleared"
        }

        val outcome = if (written.ok && stateId != null) {
            verifyState(cmd, link, deviceType, stateId, expectedSignal, before, cmd.gradual, cmd.stateTolerance) {
                cmd.valueFor(it)
            }
        } else {
            written
        }
        return if (targetNote == null) outcome else outcome.copy(detail = "${outcome.detail}:$targetNote")
    }

    private fun clearTarget(link: Link, deviceType: Int, featureId: Int, clearWith: Int): String? {
        var last = ""
        repeat(TARGET_CLEAR_ATTEMPTS) { attempt ->
            if (attempt > 0) {
                try {
                    Thread.sleep(TARGET_CLEAR_RETRY_MS)
                } catch (_: InterruptedException) {
                }
            }
            val result = try {
                link.write(deviceType, featureId, clearWith)
            } catch (t: Throwable) {
                if (t is PermissionRefusedException || isPermissionRefusal(t)) throw t
                Result(false, t.toString())
            }
            if (result.ok) return null
            last = result.detail
        }
        return last.ifEmpty { "unknown" }
    }

    private fun verifyState(
        cmd: BydCommand,
        link: Link,
        deviceType: Int,
        stateId: Int,
        expected: Int,
        before: Int?,
        gradual: Boolean,
        tolerance: Int,
        toValue: (Int) -> Int
    ): Result {
        var last: Int? = null
        repeat(STATE_VERIFY_ATTEMPTS) {
            try {
                Thread.sleep(STATE_VERIFY_INTERVAL_MS)
            } catch (_: InterruptedException) {
            }
            val now = link.read(deviceType, stateId)
            last = now
            if (now != null) {
                if (abs(now - expected) <= tolerance) {
                    return Result(true, "confirmed:${link.tag}:${cmd.id}=${toValue(now)}")
                }
                if (gradual && before != null && now != before && (now - before) * (expected - before) > 0) {
                    return Result(true, "under_way:${link.tag}:${cmd.id}=${toValue(now)}:target=${toValue(expected)}")
                }
            }
        }
        val actual = last
        return when {
            actual == null -> Result(true, "sent_unconfirmed:${link.tag}:${cmd.id}=${toValue(expected)}")
            gradual && actual == before -> Result(false, "nothing_moved:${link.tag}:${cmd.id}=${toValue(actual)}")
            else -> Result(false, "not_applied:${link.tag}:${cmd.id}:expected=${toValue(expected)}:actual=${toValue(actual)}")
        }
    }

    private fun executeBinder(cmd: BydCommand, invocation: BydInvocation.BinderCommand, value: Int): Result {
        return try {
            val binder = serviceBinder(invocation.serviceName)
                ?: return Result(false, "service_not_found:${invocation.serviceName}")
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            val code = try {
                data.writeInterfaceToken(invocation.interfaceDescriptor)
                data.writeInt(invocation.commandCode)
                data.writeInt(value)
                if (!binder.transact(invocation.transactionCode, data, reply, 0)) {
                    return Result(false, "binder_no_answer")
                }
                reply.readException()
                reply.readInt()
            } finally {
                data.recycle()
                reply.recycle()
            }
            if (code in invocation.successCodes) {
                Result(true, "binder:${invocation.serviceName}:${cmd.id}=$code")
            } else {
                val message = invocation.failureMessages[code]?.replace('\n', ' ')?.take(100) ?: ""
                Result(false, "binder_refused:${invocation.serviceName}:$code${if (message.isEmpty()) "" else ":$message"}")
            }
        } catch (t: Throwable) {
            Result(false, "binder_error:${describe(t)}")
        }
    }

    private fun executeStreamVolume(cmd: BydCommand, invocation: BydInvocation.StreamVolume, value: Int): Result {
        return try {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return Result(false, "audio_service_unavailable")
            val max = audio.getStreamMaxVolume(invocation.stream)
            val target = value.coerceIn(0, max)
            audio.setStreamVolume(invocation.stream, target, 0)
            var now = -1
            repeat(15) {
                try {
                    Thread.sleep(150)
                } catch (_: InterruptedException) {
                }
                now = audio.getStreamVolume(invocation.stream)
                if (now == target) return Result(true, "confirmed:stream=${invocation.stream}:$now/$max")
            }
            Result(false, "not_applied:stream=${invocation.stream}:expected=$target:actual=$now")
        } catch (t: Throwable) {
            Result(false, "volume_error:${describe(t)}")
        }
    }

    // ── 只读车机状态查询（移植自 BYD-Assistant-NG 的 VehicleQuery / 只读工具） ───────────────

    private fun queryResult(queryId: String): Result {
        if (queryId == "all") return queryAll()
        return try {
            queryOne(queryId)
        } catch (t: Throwable) {
            Result(false, queryFailure(t))
        }
    }

    private fun queryAll(): Result {
        val ids = listOf(
            "tyres", "outside_temperature", "inside_temperature", "air_quality",
            "headrest_sound", "driver_presence", "gear", "location"
        )
        val root = JSONObject()
        for (id in ids) {
            val sub = JSONObject()
            try {
                val result = queryOne(id)
                if (result.ok) {
                    sub.put("ok", true)
                    sub.put("data", JSONObject(result.detail))
                } else {
                    sub.put("ok", false)
                    sub.put("error", result.detail)
                }
            } catch (t: Throwable) {
                sub.put("ok", false)
                sub.put("error", queryFailure(t))
            }
            root.put(id, sub)
        }
        return Result(true, root.toString())
    }

    private fun queryOne(queryId: String): Result = when (queryId) {
        "tyres" -> queryTyres()
        "outside_temperature" -> queryOutsideTemperature()
        "inside_temperature" -> queryInsideTemperature()
        "air_quality" -> queryAirQuality()
        "headrest_sound" -> queryHeadrestSound()
        "driver_presence" -> queryDriverPresence()
        "gear" -> queryGear()
        "location" -> queryLocation()
        else -> Result(false, "unknown_query:$queryId")
    }

    /** 胎压：设备类 BYDAutoTyreDevice 四个轮位的压力/状态/漏气/信号；胎温来自仪表盘。 */
    private fun queryTyres(): Result {
        val tyre = getOrCreateInstance(TYRE_CLASS)
        val monitored = try {
            tyre.javaClass.getMethod("hasFeature", String::class.java)
                .invoke(tyre, "TyrePressureMonitor") == 1
        } catch (_: Throwable) {
            false
        }
        val root = JSONObject()
        root.put("monitored", monitored)
        if (!monitored) return Result(true, root.toString())

        val cluster = try {
            getOrCreateInstance(INSTRUMENT_CLASS)
        } catch (_: Throwable) {
            null
        }
        val celsiusUnit = cluster != null && callIntMethod(cluster, "getUnit", 1) == 1
        val wheels = JSONArray()
        val wheelDefs = listOf(
            Triple("front_left", 1, 3),
            Triple("front_right", 2, 1),
            Triple("rear_left", 3, 4),
            Triple("rear_right", 4, 2)
        )
        for ((key, tyreArea, clusterArea) in wheelDefs) {
            val w = JSONObject()
            w.put("wheel", key)
            callIntMethod(tyre, "getTyrePressureValue", tyreArea)?.takeIf { it in 0..4094 }?.let { w.put("kpa", it) }
            callIntMethod(tyre, "getTyrePressureState", tyreArea)?.takeIf { it in 0..9 }?.let { w.put("state", it) }
            callIntMethod(tyre, "getTyreAirLeakState", tyreArea)?.takeIf { it in 0..9 }?.let { w.put("leak", it) }
            callIntMethod(tyre, "getTyreSignalState", tyreArea)?.takeIf { it in 0..9 }?.let { w.put("signal", it) }
            if (celsiusUnit && cluster != null) {
                callIntMethod(cluster, "getWheelTemperature", clusterArea)
                    ?.takeIf { it in -40..250 }?.let { w.put("celsius", it) }
            }
            if (cluster != null) {
                callIntMethod(cluster, "getWheelPressure", clusterArea)
                    ?.takeIf { it in 0..1000 }?.let { w.put("cluster", it) }
            }
            wheels.put(w)
        }
        root.put("wheels", wheels)
        callIntMethod(tyre, "getTyreSystemState", null)?.takeIf { it in 0..9 }?.let { root.put("system", it) }
        if (cluster != null) {
            callIntMethod(cluster, "getUnit", 2)?.takeIf { it in 0..9 }?.let { root.put("clusterPressureUnit", it) }
        }
        return Result(true, root.toString())
    }

    /** 车外温度：优先仪表设备类 getter（支持零下），设备类被拒绝时走 native 原始状态值。 */
    private fun queryOutsideTemperature(): Result {
        return withLink(INSTRUMENT_CLASS) { link ->
            val value: Int?
            val unit: Int?
            if (link is KitLink) {
                value = callIntMethod(link.instance, "getOutCarTemperature", null)
                unit = callIntMethod(link.instance, "getUnit", 1)
            } else {
                val native = link as NativeLink
                value = readNamedRaw(native, INSTRUMENT_DEVICE_TYPE, "Instrument.INSTRUMENT_DD_OUT_TEMP", 1246769216)
                unit = readNamedRaw(native, INSTRUMENT_DEVICE_TYPE, "Instrument.INSTRUMENT_UNIT_TEMPERATURE", 1246769215)
            }
            val obj = JSONObject()
            obj.put("celsius", value?.takeIf { it in -60..150 } ?: JSONObject.NULL)
            obj.put("unitCode", unit ?: JSONObject.NULL)
            Result(true, obj.toString())
        }
    }

    /** 车内温度：空调过滤后的舱内温度状态，单位同样来自空调设备类/native。 */
    private fun queryInsideTemperature(): Result {
        return withLink(AC_DEVICE_CLASS) { link ->
            val stateName = "Ac.AC_TEMP_INSIDE_FILTERING"
            val stateFallback = 0x4EB06010
            val rawCelsius = readNamed(link, AC_DEVICE_TYPE, stateName, stateFallback)
            val unit = if (link is KitLink) {
                callIntMethod(link.instance, "getTemperatureUnit", null)
                    ?: readNamed(link, AC_DEVICE_TYPE, "Ac.AC_TEMPERATURE_UNIT", 1077936167)
            } else {
                readNamed(link, AC_DEVICE_TYPE, "Ac.AC_TEMPERATURE_UNIT", 1077936167)
            }
            val obj = JSONObject()
            obj.put("celsius", rawCelsius?.takeIf { it in 1..90 } ?: JSONObject.NULL)
            obj.put("unitCode", unit ?: JSONObject.NULL)
            Result(true, obj.toString())
        }
    }

    /** 车内/车外 PM2.5 及车辆自己的空气质量评级、负离子状态。 */
    private fun queryAirQuality(): Result {
        val device = getOrCreateInstance("android.hardware.bydauto.pm2p5.BYDAutoPM2p5Device")
        val values = callIntArrayMethod(device, "getPM2p5Value")
        val levels = callIntArrayMethod(device, "getPM2p5Level")
        val inside = values?.getOrNull(0)?.takeIf { it in 0..3000 }
        val outside = values?.getOrNull(1)?.takeIf { it in 0..3000 }
        val obj = JSONObject()
        obj.put("insideUgm3", inside ?: JSONObject.NULL)
        obj.put("outsideUgm3", outside ?: JSONObject.NULL)
        obj.put("insideLevel", levels?.getOrNull(0)?.takeIf { it in 0..6 } ?: JSONObject.NULL)
        obj.put("outsideLevel", levels?.getOrNull(1)?.takeIf { it in 0..6 } ?: JSONObject.NULL)
        obj.put("online", callIntMethod(device, "getPM2p5OnlineState", null)?.takeIf { it in 0..2 } ?: JSONObject.NULL)
        obj.put("warning", callIntMethod(device, "getPM2p5WarningInfo", null)?.takeIf { it in 0..2 } ?: JSONObject.NULL)
        obj.put("ionizer", callIntMethod(device, "getPM2p5AnionState", null)?.takeIf { it in 1..2 } ?: JSONObject.NULL)
        return Result(true, obj.toString())
    }

    /** 头枕音响模式和头枕扬声器数量。 */
    private fun queryHeadrestSound(): Result {
        return withLink(AUDIO_CLASS) { link ->
            val mode = readNamed(link, AUDIO_DEVICE_TYPE, "Audio.AUDIO_HEADREST_SOUND_EFFECT_STATUS_IVI", 1253048341)
            val speakers = readNamed(link, AUDIO_DEVICE_TYPE, "Audio.AUDIO_HEADREST_SPEAKER_CONFIG", 1253048344)
            val obj = JSONObject()
            obj.put("mode", mode ?: JSONObject.NULL)
            obj.put("speakers", speakers ?: JSONObject.NULL)
            Result(true, obj.toString())
        }
    }

    /** 主驾座椅占用和主驾车门状态。 */
    private fun queryDriverPresence(): Result {
        val seat = withLink(SAFETY_BELT_CLASS) { link ->
            readNamed(link, SEAT_DEVICE_TYPE, "Safety.SAFETY_BELT_PASSENGER_COMMAND_FRONT_ROW_SEAT_LEFT", 0x31200040)
        }
        val door = withLink(BODYWORK_CLASS) { link ->
            readNamed(link, BODYWORK_DEVICE_TYPE, "Bodywork.BODYWORK_LEFT_HAND_FRONT_DOOR", 0x29400008)
        }
        val obj = JSONObject()
        obj.put("seat", seat ?: JSONObject.NULL)
        obj.put("door", door ?: JSONObject.NULL)
        return Result(true, obj.toString())
    }

    private fun queryGear(): Result {
        val obj = JSONObject()
        obj.put("gear", gearState.read() ?: JSONObject.NULL)
        return Result(true, obj.toString())
    }

    /** Android 最近一次记录的位置（只读 dumpsys location，不主动请求定位）。 */
    private fun queryLocation(): Result {
        val process = ProcessBuilder("dumpsys", "location").redirectErrorStream(true).start()
        val report = process.inputStream.bufferedReader().use { it.readText() }
        process.waitFor()
        val now = android.os.SystemClock.elapsedRealtime()
        data class Pos(val lat: Double, val lon: Double, val ageMs: Long, val source: String)
        val newest = LOCATION_REGEX.findAll(report).mapNotNull { match ->
            val ageAt = durationMs(match.groupValues[4]) ?: return@mapNotNull null
            val lat = match.groupValues[2].toDoubleOrNull() ?: return@mapNotNull null
            val lon = match.groupValues[3].toDoubleOrNull() ?: return@mapNotNull null
            Pos(lat, lon, (now - ageAt).coerceAtLeast(0), "car link ${match.groupValues[1]}")
        }.minByOrNull { it.ageMs } ?: return Result(false, "not_available:no_location")
        val obj = JSONObject()
        obj.put("latitude", newest.lat)
        obj.put("longitude", newest.lon)
        obj.put("ageMs", newest.ageMs)
        obj.put("source", newest.source)
        return Result(true, obj.toString())
    }

    private fun durationMs(text: String): Long? {
        val parts = DURATION_REGEX.findAll(text).toList()
        if (parts.isEmpty()) return null
        return parts.sumOf { part ->
            val n = part.groupValues[1].toLong()
            when (part.groupValues[2]) {
                "d" -> n * 86_400_000
                "h" -> n * 3_600_000
                "m" -> n * 60_000
                "s" -> n * 1_000
                else -> n
            }
        }
    }

    private fun namedId(name: String, verified: Int): Int? =
        table?.get(name) ?: if (table == null) verified else null

    private fun readNamed(link: Link, deviceType: Int, name: String, verified: Int): Int? {
        val id = namedId(name, verified) ?: return null
        return link.read(deviceType, id)
    }

    private fun readNamedRaw(link: NativeLink, deviceType: Int, name: String, verified: Int): Int? {
        val id = namedId(name, verified) ?: return null
        return link.readRaw(deviceType, id)
    }

    private fun readRawKit(instance: Any, deviceType: Int, featureId: Int): Int? {
        val method = findMethod(
            instance.javaClass,
            "get",
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!
        )
        val result = try {
            method.invoke(instance, deviceType, featureId)
        } catch (t: Throwable) {
            throw normalize(t)
        }
        val value = result as? Int ?: return null
        if (value == STATUS_PERMISSION_DENIED) throw PermissionRefusedException()
        if (value == STATUS_NOT_AVAILABLE || value == NO_READING) return null
        return value
    }

    private fun callIntMethod(device: Any, name: String, arg: Int?): Int? = try {
        if (arg == null) {
            device.javaClass.getMethod(name).invoke(device) as? Int
        } else {
            device.javaClass.getMethod(name, Int::class.javaPrimitiveType).invoke(device, arg) as? Int
        }
    } catch (_: Throwable) {
        null
    }

    private fun callIntArrayMethod(device: Any, name: String): IntArray? = try {
        device.javaClass.getMethod(name).invoke(device) as? IntArray
    } catch (_: Throwable) {
        null
    }

    private fun queryFailure(t: Throwable): String = when {
        t is PermissionRefusedException || isPermissionRefusal(t) -> "security_denied"
        t is ClassNotFoundException -> "class_not_found"
        t is NoSuchMethodException -> "method_not_found"
        else -> "query_error:${describe(t)}"
    }

    private fun releaseTargets(): Result {
        val cleared = ArrayList<String>()
        val failed = ArrayList<String>()
        val targets = LinkedHashMap<String, Triple<Int, Int, Int>>() // key "dev:feature" -> deviceType, featureId, clearValue
        for (cmd in commands.values) {
            val clear = cmd.releaseValue ?: continue
            val deviceType = cmd.deviceType ?: continue
            val featureId = cmd.featureId ?: continue
            if (cmd.invocation !is BydInvocation.GenericFeatureSet) continue
            targets["${deviceType}:${featureId}"] = Triple(deviceType, featureId, clear)
        }
        // 旧版本用过的天窗目标也一并清除，避免残留目标以后再次动作
        val retiredId = table?.get("Bodywork.BODYWORK_MOON_ROOF_OPEN_PERCENT_SET")
            ?: if (table == null) 1330642976 else null
        if (retiredId != null) targets["1001:$retiredId"] = Triple(1001, retiredId, 255)

        for ((key, triple) in targets) {
            val (deviceType, featureId, clear) = triple
            val className = genericClassFor("BODYWORK") ?: continue
            val why = try {
                withLink(className) { link ->
                    var last: String? = null
                    var ok = false
                    for (attempt in 0 until TARGET_CLEAR_ATTEMPTS) {
                        if (attempt > 0) {
                            try {
                                Thread.sleep(TARGET_CLEAR_RETRY_MS)
                            } catch (_: InterruptedException) {
                            }
                        }
                        val r = link.write(deviceType, featureId, clear)
                        if (r.ok) {
                            ok = true
                            break
                        }
                        last = r.detail
                    }
                    if (ok) null else last ?: "failed"
                }
            } catch (t: Throwable) {
                describe(t)
            }
            if (why == null) cleared += key else failed += "$key($why)"
        }
        return if (failed.isEmpty()) {
            Result(true, "cleared:${cleared.joinToString("|").ifEmpty { "none" }}")
        } else {
            Result(false, "cleared:${cleared.joinToString("|").ifEmpty { "none" }}:failed=${failed.joinToString("|")}")
        }
    }

    private fun <T> withLink(className: String, block: (Link) -> T): T {
        if (className !in refusedClasses) {
            try {
                val instance = getOrCreateInstance(className)
                return block(KitLink(instance))
            } catch (t: Throwable) {
                val canFallback = t is PermissionRefusedException ||
                    t is ClassNotFoundException ||
                    t is NoSuchMethodException ||
                    isPermissionRefusal(t)
                if (!canFallback) throw t
                refusedClasses += className
                val service = nativeService()
                if (service == null) {
                    throw if (t is PermissionRefusedException) t else PermissionRefusedException(t)
                }
                return block(NativeLink(service))
            }
        }
        val service = nativeService() ?: throw PermissionRefusedException()
        return block(NativeLink(service))
    }

    private fun getOrCreateInstance(className: String): Any {
        if (instanceCache.containsKey(className)) {
            instanceCache[className]?.let { return it }
        }
        val clazz = Class.forName(className)
        val instance = try {
            try {
                clazz.getMethod("getInstance", Context::class.java).invoke(null, context)
            } catch (_: NoSuchMethodException) {
                try {
                    clazz.getMethod("getInstance").invoke(null)
                } catch (_: NoSuchMethodException) {
                    clazz.getDeclaredConstructor().newInstance()
                }
            }
        } catch (t: Throwable) {
            throw normalize(t)
        }
        if (instance == null) throw ClassNotFoundException("No usable instance for $className")
        instanceCache[className] = instance
        return instance
    }

    private fun nativeService(): BydNativeAutoservice? = nativeServiceLazy.value

    private fun genericClassFor(domain: String): String? = when (domain) {
        "BODYWORK" -> "android.hardware.bydauto.bodywork.BYDAutoBodyworkDevice"
        "LIGHT" -> "android.hardware.bydauto.light.BYDAutoLightDevice"
        "AUDIO" -> "android.hardware.bydauto.audio.BYDAutoAudioDevice"
        "SETTING" -> "android.hardware.bydauto.setting.BYDAutoSettingDevice"
        else -> null
    }

    private fun namedClassFor(deviceClass: String): String {
        val cap = deviceClass.replaceFirstChar { first -> first.uppercaseChar() }
        return "android.hardware.bydauto.$deviceClass.BYDAuto${cap}Device"
    }

    private fun classNameFor(cmd: BydCommand): String? = when (val invocation = cmd.invocation) {
        is BydInvocation.GenericFeatureSet -> genericClassFor(cmd.domain)
        is BydInvocation.NamedMethod -> namedClassFor(invocation.deviceClass)
        else -> null
    }

    private fun findMethod(type: Class<*>, name: String, vararg parameterTypes: Class<*>): java.lang.reflect.Method {
        var current: Class<*>? = type
        while (current != null) {
            try {
                return current.getDeclaredMethod(name, *parameterTypes).apply { isAccessible = true }
            } catch (_: NoSuchMethodException) {
                current = current.superclass
            }
        }
        throw NoSuchMethodException("${type.name}.$name(${parameterTypes.joinToString { it.name }})")
    }

    private fun intClassFor(typeName: String): Class<*> = when (typeName) {
        "int" -> Int::class.javaPrimitiveType!!
        else -> Class.forName(typeName)
    }

    private fun normalize(t: Throwable): Throwable {
        if (isPermissionRefusal(t)) return PermissionRefusedException(t)
        return t
    }

    private fun isPermissionRefusal(t: Throwable?): Boolean {
        var current = t
        var depth = 0
        while (current != null && depth++ < 8) {
            if (current is SecurityException) return true
            if (current.message.orEmpty().contains("android.permission.BYDAUTO_")) return true
            current = (current as? InvocationTargetException)?.targetException ?: current.cause
        }
        return false
    }

    private fun mapLinkError(t: Throwable): Result = when {
        t is PermissionRefusedException || isPermissionRefusal(t) -> Result(false, "security_denied")
        t is ClassNotFoundException -> Result(false, "class_not_found")
        t is NoSuchMethodException -> Result(false, "method_not_found")
        else -> Result(false, "kit_error:${describe(t)}")
    }

    private fun describe(t: Throwable): String {
        val cause = (t as? InvocationTargetException)?.targetException ?: t
        val message = cause.message?.replace('\n', ' ')?.replace('\r', ' ')?.take(140) ?: ""
        return "${cause.javaClass.simpleName}:$message"
    }

    private fun serviceBinder(name: String): android.os.IBinder? = try {
        Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java)
            .invoke(null, name) as? android.os.IBinder
    } catch (_: Throwable) {
        null
    }

    private class PermissionRefusedException(cause: Throwable? = null) : Exception(cause)

    companion object {
        private const val AC_DEVICE_CLASS = "android.hardware.bydauto.ac.BYDAutoAcDevice"
        private const val AC_DEVICE_TYPE = 1000
        private const val BODYWORK_CLASS = "android.hardware.bydauto.bodywork.BYDAutoBodyworkDevice"
        private const val BODYWORK_DEVICE_TYPE = 1001
        private const val AUDIO_CLASS = "android.hardware.bydauto.audio.BYDAutoAudioDevice"
        private const val AUDIO_DEVICE_TYPE = 1002
        private const val INSTRUMENT_CLASS = "android.hardware.bydauto.instrument.BYDAutoInstrumentDevice"
        private const val INSTRUMENT_DEVICE_TYPE = 1007
        private const val SAFETY_BELT_CLASS = "android.hardware.bydauto.safetybelt.BYDAutoSafetyBeltDevice"
        private const val SEAT_DEVICE_TYPE = 1042
        private const val TYRE_CLASS = "android.hardware.bydauto.tyre.BYDAutoTyreDevice"
        private const val STATUS_PERMISSION_DENIED = -2147482644
        private const val STATUS_NOT_AVAILABLE = -10011
        private const val NO_READING = 65535
        private val LOCATION_REGEX = Regex("""Location\[(\w+) (-?\d+(?:\.\d+)?),(-?\d+(?:\.\d+)?)[^\]]*?\bet=\+?((?:\d+(?:d|h|ms|m|s))+)""")
        private val DURATION_REGEX = Regex("""(\d+)(ms|d|h|m|s)""")
        private const val STATE_VERIFY_ATTEMPTS = 15
        private const val STATE_VERIFY_INTERVAL_MS = 150L
        private const val TARGET_RELEASE_MS = 300L
        private const val TARGET_CLEAR_ATTEMPTS = 3
        private const val TARGET_CLEAR_RETRY_MS = 100L
    }
}
