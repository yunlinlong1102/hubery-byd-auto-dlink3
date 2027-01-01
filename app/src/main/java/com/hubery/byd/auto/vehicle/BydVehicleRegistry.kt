package com.hubery.byd.auto.vehicle

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

/**
 * 从 APK assets/vehicle_commands.json 读取 BYD-Assistant-NG 车控命令表，
 * 并按当前车机 BYDAutoFeatureIds 的名称解析真实 feature 编号。
 *
 * 只加载命令注册表里列出的白名单命令；域名黑名单命令即使出现在文件里也会被拒绝。
 */
internal object BydVehicleRegistry {
    private val BLOCKED_DOMAINS = setOf("ADAS", "MOTOR", "ENGINE", "GEARBOX", "RADAR", "SECURITY", "POWER")
    private const val ASSET_ENTRY = "assets/vehicle_commands.json"

    data class Loaded(
        val commands: Map<String, BydCommand>,
        val missing: Map<String, List<String>>,
        val tableSize: Int,
        val tableKnown: Boolean,
        val error: String?
    )

    fun load(apkPath: String, table: Map<String, Int>? = BydFeatureTable.read()): Loaded {
        val text = try {
            readAsset(apkPath)
        } catch (t: Throwable) {
            return Loaded(emptyMap(), emptyMap(), table?.size ?: -1, table != null, "asset:${t.javaClass.simpleName}:${t.message?.take(100)}")
        }
        return try {
            val array = JSONArray(text)
            val commands = LinkedHashMap<String, BydCommand>()
            val missing = LinkedHashMap<String, List<String>>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                if (id.isBlank()) continue
                if (obj.optString("domain") in BLOCKED_DOMAINS) continue
                val parsed = try {
                    parseEntry(obj, table, missing)
                } catch (t: Throwable) {
                    missing[id] = listOf("malformed:${t.javaClass.simpleName}")
                    null
                }
                if (parsed != null) commands[id] = parsed
            }
            Loaded(commands, missing, table?.size ?: -1, table != null, null)
        } catch (t: Throwable) {
            Loaded(emptyMap(), emptyMap(), table?.size ?: -1, table != null, "json:${t.javaClass.simpleName}:${t.message?.take(100)}")
        }
    }

    private fun readAsset(apkPath: String): String {
        if (apkPath.isNotBlank() && File(apkPath).isFile) {
            ZipFile(apkPath).use { zip ->
                val entry = zip.getEntry(ASSET_ENTRY)
                    ?: zip.getEntry("vehicle_commands.json")
                    ?: error("vehicle_commands.json not in apk")
                return zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }
        }
        error("apk not found: $apkPath")
    }

    private fun parseEntry(
        root: JSONObject,
        table: Map<String, Int>?,
        missingOut: MutableMap<String, List<String>>
    ): BydCommand? {
        val id = root.optString("id")
        val domain = root.optString("domain")
        val parameter = parseParameter(root.optJSONObject("parameter") ?: return null)

        var invocationJson = root.optJSONObject("invocation") ?: return null
        var stateFeatureId = root.intOrNull("stateFeatureId")
        var stateFeatureName = root.stringOrNull("stateFeatureName")
        var requiresJson = root.optJSONObject("requires")
        var nativeFeatureId = root.intOrNull("nativeFeatureId")
        var nativeFeatureName = root.stringOrNull("nativeFeatureName")

        // DiLink3 没有 byd_airconditioning 服务，固定走 withoutAcService 的设备类路线
        if (invocationJson.optString("type") == "acBinderProperty") {
            val deviceRoute = root.optJSONObject("withoutAcService")
            if (deviceRoute == null) {
                missingOut[id] = listOf("no_device_route")
                return null
            }
            invocationJson = deviceRoute.optJSONObject("invocation") ?: return null
            stateFeatureId = deviceRoute.intOrNull("stateFeatureId")
            stateFeatureName = deviceRoute.stringOrNull("stateFeatureName")
            requiresJson = deviceRoute.optJSONObject("requires")
            nativeFeatureId = deviceRoute.intOrNull("nativeFeatureId")
            nativeFeatureName = deviceRoute.stringOrNull("nativeFeatureName")
        }

        val invocation = parseInvocation(invocationJson) ?: return null
        val generic = invocation is BydInvocation.GenericFeatureSet
        val named = invocation is BydInvocation.NamedMethod
        val needsNames = generic || named

        val missing = ArrayList<String>()
        fun number(name: String?, fallback: Int): Int {
            if (name == null) return fallback
            if (table == null) return fallback
            val value = table[name]
            if (value == null) missing += name
            return value ?: fallback
        }

        var featureId = root.intOrNull("featureId")
        var featureName = root.stringOrNull("featureName")
        if (generic) {
            val fallback = featureId ?: return null
            featureId = number(featureName, fallback)
        }

        var requires: BydRequires? = null
        requiresJson?.let {
            val fallback = it.intOrNull("featureId") ?: return@let
            val name = it.stringOrNull("featureName")
            val resolved = if (needsNames) number(name, fallback) else fallback
            requires = BydRequires(
                featureId = resolved,
                equals = it.optInt("equals"),
                message = it.optString("message")
            )
        }

        var overrides: List<BydOverride> = emptyList()
        val overridesJson = root.optJSONArray("overrides")
        if (overridesJson != null && generic) {
            val list = ArrayList<BydOverride>()
            for (i in 0 until overridesJson.length()) {
                val o = overridesJson.optJSONObject(i) ?: continue
                val fallback = o.intOrNull("featureId") ?: continue
                val name = o.stringOrNull("featureName")
                list += BydOverride(
                    whenValue = o.optInt("whenValue"),
                    featureId = number(name, fallback),
                    sendValue = o.optInt("sendValue")
                )
            }
            overrides = list
        }

        var resolvedNativeId: Int? = nativeFeatureId
        if (named && nativeFeatureName != null) {
            // 缺少 native 名称只失去 native 回退路线，命令仍可走设备类
            resolvedNativeId = table?.get(nativeFeatureName)
        }

        var resolvedStateId = stateFeatureId
        val requiresReadback = root.optBoolean("requiresReadbackElsewhere", false)
        if (needsNames && stateFeatureId != null && stateFeatureName != null) {
            if (table == null) {
                resolvedStateId = stateFeatureId
            } else {
                val value = table[stateFeatureName]
                if (value != null) {
                    resolvedStateId = value
                } else if (requiresReadback) {
                    missing += stateFeatureName
                    resolvedStateId = stateFeatureId
                } else {
                    resolvedStateId = null
                    stateFeatureName = null
                }
            }
        }

        if (missing.isNotEmpty()) {
            missingOut[id] = missing.distinct()
            return null
        }

        return BydCommand(
            id = id,
            domain = domain,
            deviceType = root.intOrNull("deviceType"),
            featureId = featureId,
            invocation = invocation,
            parameter = parameter,
            stateFeatureId = resolvedStateId,
            valueOffset = root.optInt("valueOffset", 0),
            inverted = root.optBoolean("inverted", false),
            stateOffset = root.optInt("stateOffset", 0),
            stateTolerance = root.optInt("stateTolerance", 0),
            gradual = root.optBoolean("gradual", false),
            requires = requires,
            requiresParkValues = parseIntSet(root.opt("requiresParkValues")),
            overrides = overrides,
            requiresReadback = requiresReadback,
            nativeFeatureId = resolvedNativeId,
            releaseValue = root.intOrNull("releaseValue")
        )
    }

    private fun parseInvocation(obj: JSONObject): BydInvocation? {
        return when (obj.optString("type")) {
        "genericFeatureSet" -> BydInvocation.GenericFeatureSet
        "namedMethod" -> {
            val deviceClass = obj.optString("deviceClass")
            val methodName = obj.optString("methodName")
            val paramTypesArray = obj.optJSONArray("paramTypes") ?: return null
            val argsArray = obj.optJSONArray("argsTemplate") ?: return null
            val paramTypes = ArrayList<String>()
            for (i in 0 until paramTypesArray.length()) paramTypes += paramTypesArray.optString(i)
            val args = ArrayList<Int?>()
            for (i in 0 until argsArray.length()) {
                args += if (argsArray.isNull(i)) null else argsArray.optInt(i)
            }
            if (deviceClass.isBlank() || methodName.isBlank() || paramTypes.size != args.size) return null
            BydInvocation.NamedMethod(
                deviceClass = deviceClass,
                methodName = methodName,
                paramTypes = paramTypes,
                argsTemplate = args,
                offMethodName = obj.stringOrNull("offMethodName")
            )
        }
        "binderCommand" -> {
            val serviceName = obj.optString("serviceName")
            val descriptor = obj.optString("interfaceDescriptor")
            val transactionCode = obj.optInt("transactionCode", -1)
            val commandCode = obj.optInt("commandCode", -1)
            if (serviceName.isBlank() || descriptor.isBlank() || transactionCode < 0) return null
            val successCodes = HashSet<Int>()
            obj.optJSONArray("successCodes")?.let { arr ->
                for (i in 0 until arr.length()) successCodes += arr.optInt(i)
            }
            val failures = HashMap<Int, String>()
            obj.optJSONObject("failureMessages")?.let { messages ->
                val keys = messages.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val code = key.toIntOrNull() ?: continue
                    failures[code] = messages.optString(key)
                }
            }
            BydInvocation.BinderCommand(
                serviceName = serviceName,
                interfaceDescriptor = descriptor,
                transactionCode = transactionCode,
                commandCode = commandCode,
                successCodes = successCodes,
                failureMessages = failures
            )
        }
        "streamVolume" -> BydInvocation.StreamVolume(obj.optInt("stream", 3))
        else -> null
        }
    }

    private fun parseParameter(obj: JSONObject): BydParameter {
        val type = obj.optString("type")
        if (type == "fixedEnum") {
            val map = LinkedHashMap<String, Int>()
            obj.optJSONObject("options")?.let { options ->
                val keys = options.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    map[key] = options.optInt(key)
                }
            }
            return BydParameter(options = map)
        }
        return BydParameter(min = obj.intOrNull("min"), max = obj.intOrNull("max"))
    }

    private fun parseIntSet(value: Any?): Set<Int> {
        val result = HashSet<Int>()
        when (value) {
            is JSONArray -> for (i in 0 until value.length()) {
                if (!value.isNull(i)) result += value.optInt(i)
            }
            is Number -> result += value.toInt()
        }
        return result
    }

    private fun JSONObject.intOrNull(key: String): Int? =
        if (has(key) && !isNull(key)) optInt(key) else null

    private fun JSONObject.stringOrNull(key: String): String? =
        if (has(key) && !isNull(key)) optString(key).takeIf { it.isNotEmpty() } else null
}

internal data class BydParameter(
    val options: Map<String, Int>? = null,
    val min: Int? = null,
    val max: Int? = null
) {
    fun allows(value: Int): Boolean {
        options?.let { return value in it.values }
        if (min != null && value < min) return false
        if (max != null && value > max) return false
        return true
    }
}

internal data class BydRequires(val featureId: Int, val equals: Int, val message: String)

internal data class BydOverride(val whenValue: Int, val featureId: Int, val sendValue: Int)

internal sealed class BydInvocation {
    object GenericFeatureSet : BydInvocation()
    data class NamedMethod(
        val deviceClass: String,
        val methodName: String,
        val paramTypes: List<String>,
        val argsTemplate: List<Int?>,
        val offMethodName: String? = null
    ) : BydInvocation() {
        fun methodFor(value: Int): String = if (offMethodName != null && value == 0) offMethodName else methodName
    }
    data class BinderCommand(
        val serviceName: String,
        val interfaceDescriptor: String,
        val transactionCode: Int,
        val commandCode: Int,
        val successCodes: Set<Int>,
        val failureMessages: Map<Int, String>
    ) : BydInvocation()
    data class StreamVolume(val stream: Int) : BydInvocation()
}

internal data class BydCommand(
    val id: String,
    val domain: String,
    val deviceType: Int?,
    val featureId: Int?,
    val invocation: BydInvocation,
    val parameter: BydParameter,
    val stateFeatureId: Int?,
    val valueOffset: Int,
    val inverted: Boolean,
    val stateOffset: Int,
    val stateTolerance: Int,
    val gradual: Boolean,
    val requires: BydRequires?,
    val requiresParkValues: Set<Int>,
    val overrides: List<BydOverride>,
    val requiresReadback: Boolean,
    val nativeFeatureId: Int?,
    val releaseValue: Int?
) {
    fun signalFor(value: Int): Int = if (inverted) valueOffset - value else value + valueOffset
    fun valueFor(signal: Int): Int = if (inverted) valueOffset - signal else signal - valueOffset
}
