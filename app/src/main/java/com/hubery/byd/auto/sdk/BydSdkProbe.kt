package com.hubery.byd.auto.sdk

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.util.Log
import com.hubery.byd.auto.BuildConfig
import com.hubery.byd.auto.FakeContext
import com.hubery.byd.auto.FakeContextTrace
import com.hubery.byd.auto.adb.LocalAdbClient
import com.hubery.byd.auto.util.VehicleSystemInfo
import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.zip.ZipFile

/**
 * 只读 SDK 探针：把当前车机上 BYD 车控 SDK 的类、方法、字段常量与权限状态 dump 成文本，
 * 供 DiLink3 适配分析使用。探针只调用 getInstance 与只读 getter，绝不调用任何 setter。
 */
object BydSdkProbe {
    const val TAG = "BydSdkProbe"
    private const val FILE_NAME = "sdk-probe.txt"
    private const val PERM_FILE_NAME = "sdk-perm.txt"
    private const val PUBLIC_DIR = "Download/HuberyBYDAuto"

    /** 当前阶段处理空调（含除霜）、车窗、日间行车灯、四轮胎压、运行模式与里程所需权限，不处理门锁。 */
    private val targetBydPermissions = listOf(
        "android.permission.BYDAUTO_AC_GET",
        "android.permission.BYDAUTO_AC_SET",
        "android.permission.BYDAUTO_BODYWORK_GET",
        "android.permission.BYDAUTO_BODYWORK_SET",
        "android.permission.BYDAUTO_LIGHT_GET",
        "android.permission.BYDAUTO_LIGHT_SET",
        "android.permission.BYDAUTO_TYRE_GET",
        "android.permission.BYDAUTO_ENERGY_GET",
        "android.permission.BYDAUTO_STATISTIC_GET"
    )

    data class Result(
        val report: String,
        val savedPaths: List<String>
    )

    private val prefixes = listOf(
        "bydservice.android.hardware.bydauto.",
        "android.hardware.bydauto."
    )

    private val deviceClasses = listOf(
        "ac.BYDAutoAcDevice",
        "bodywork.BYDAutoBodyworkDevice",
        "setting.BYDAutoSettingDevice",
        "doorlock.BYDAutoDoorLockDevice",
        "light.BYDAutoLightDevice",
        "tyre.BYDAutoTyreDevice",
        "pm2p5.BYDAutoPM2p5Device",
        "engine.BYDAutoEngineDevice",
        "energy.BYDAutoEnergyDevice",
        "statistic.BYDAutoStatisticDevice"
    )

    private val extraClasses = listOf(
        "bydservice.android.hardware.bydauto.BYDAutoDevice",
        "android.hardware.bydauto.BYDAutoDevice",
        "bydservice.android.hardware.bydauto.ac.AbsBYDAutoAcListener",
        "bydservice.android.hardware.IBYDAutoListener",
        "android.hardware.bydauto.AbsBYDAutoListener",
        "bydservice.android.hardware.bydauto.AbsBYDAutoListener"
    )

    private val bydPermissions = listOf(
        "android.permission.BYDAUTO_AC_COMMON",
        "android.permission.BYDAUTO_AC_GET",
        "android.permission.BYDAUTO_AC_SET",
        "android.permission.BYDAUTO_BODYWORK_COMMON",
        "android.permission.BYDAUTO_BODYWORK_GET",
        "android.permission.BYDAUTO_BODYWORK_SET",
        "android.permission.BYDAUTO_DOOR_LOCK_COMMON",
        "android.permission.BYDAUTO_DOOR_LOCK_GET",
        "android.permission.BYDAUTO_DOOR_LOCK_SET",
        "android.permission.BYDAUTO_SETTING_COMMON",
        "android.permission.BYDAUTO_SETTING_GET",
        "android.permission.BYDAUTO_SETTING_SET",
        "android.permission.BYDAUTO_TYRE_COMMON",
        "android.permission.BYDAUTO_TYRE_GET",
        "android.permission.BYDAUTO_TYRE_SET",
        "android.permission.BYDAUTO_LIGHT_COMMON",
        "android.permission.BYDAUTO_LIGHT_GET",
        "android.permission.BYDAUTO_LIGHT_SET",
        "android.permission.BYDAUTO_PM2P5_COMMON",
        "android.permission.BYDAUTO_ENGINE_COMMON",
        "android.permission.BYDAUTO_ENERGY_COMMON",
        "android.permission.BYDAUTO_ENERGY_GET",
        "android.permission.BYDAUTO_STATISTIC_COMMON",
        "android.permission.BYDAUTO_STATISTIC_GET"
    )

    private val relevantPackages = listOf(
        "com.byd.autovoice",
        "com.byd.airconditioning",
        "com.byd.avc",
        "com.byd.autoservice",
        "com.byd.remote",
        "com.byd.launcher"
    )

    /** 每个设备类只测这些无副作用的只读 getter，避免触碰 setter。 */
    private val readOnlyGetters: Map<String, List<Pair<String, Int>>> = mapOf(
        "BYDAutoAcDevice" to listOf(
            "getAcStartState" to 0,
            "getAcWindLevel" to 0,
            "getAcWindMode" to 0,
            "getAcCycleMode" to 0,
            "getAcCompressorMode" to 0,
            "getAcVentilationState" to 0,
            "getRearAcStartState" to 0,
            "getTemprature" to 1,
            "getAcDefrostState" to 1
        ),
        "BYDAutoBodyworkDevice" to listOf(
            "getDoorState" to 1,
            "getAlarmState" to 0,
            "getBatteryPowerValue" to 0,
            "getBatteryVoltageLevel" to 0,
            "getPowerLevel" to 0,
            "getEnergyType" to 0,
            "getAutoSystemState" to 0
        ),
        "BYDAutoSettingDevice" to listOf(
            "getSteeringWheelHeatingState" to 0,
            "getSeatHeatingState" to 1,
            "getSeatVentilatingState" to 1,
            "getEnergyFeedback" to 0,
            "getSOCTarget" to 0,
            "getChargingPort" to 0,
            "getRearAcOnlineState" to 0,
            "getDualTempAreaAcOnlineState" to 0
        ),
        "BYDAutoDoorLockDevice" to listOf(
            "getDoorLockStatus" to 1
        ),
        "BYDAutoLightDevice" to listOf(
            "getDayTimeLightState" to 0
        ),
        "BYDAutoTyreDevice" to listOf(
            "getTyrePressureValue" to 1
        ),
        "BYDAutoPM2p5Device" to listOf(
            "getPM2p5Value" to 0,
            "getPM2p5Level" to 0,
            "getPM2p5OnlineState" to 0
        ),
        "BYDAutoEngineDevice" to listOf(
            "getEngineVoiceSimulatorState" to 0
        ),
        "BYDAutoEnergyDevice" to listOf(
            "getEnergyMode" to 0,
            "getOperationMode" to 0,
            "getPowerGenerationState" to 0,
            "getPowerGenerationValue" to 0,
            "getRoadSurfaceMode" to 0
        ),
        "BYDAutoStatisticDevice" to listOf(
            "getTotalMileageValue" to 0,
            "getEVMileageValue" to 0,
            "getHEVMileageValue" to 0,
            "getElecPercentageValue" to 0,
            "getElecDrivingRangeValue" to 0,
            "getFuelDrivingRangeValue" to 0,
            "getFuelPercentageValue" to 0
        )
    )

    @JvmStatic
    fun run(context: Context): Result {
        val appContext = context.applicationContext ?: context
        val report = buildString {
            appendLine("==== Hubery BYD SDK Probe ====")
            appendLine("time=${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
            appendEnvironment(appContext, this)
            appendPackages(appContext, this)
            appendPermissions(appContext, this)
            appendClasses(appContext, this)
            appendLine()
            appendLine("==== 探针结束（只读，未发送任何控制指令）====")
        }
        val savedPaths = saveReport(appContext, report)
        logReport(report, savedPaths)
        return Result(report, savedPaths)
    }

    /** 在后台线程运行探针，回调也在后台线程触发。 */
    @JvmStatic
    fun runAsync(context: Context, onDone: ((Result) -> Unit)? = null) {
        val appContext = context.applicationContext ?: context
        Thread({
            val result = try {
                run(appContext)
            } catch (t: Throwable) {
                Log.e(TAG, "探针异常", t)
                Result("PROBE_CRASH: ${describeChain(t)}", emptyList())
            }
            onDone?.invoke(result)
        }, "BydSdkProbe").apply { isDaemon = true }.start()
    }

    /**
     * 尝试通过本地 ADB 为空调/车窗/灯光/胎压/运行模式与里程的 BYD GET/SET 权限授权，并 dump 权限分类信息。
     * 结果写入 sdk-perm.txt（公共下载目录、应用外部目录、应用内部目录）与 logcat。
     */
    @JvmStatic
    fun repairPermissions(context: Context): Result {
        val appContext = context.applicationContext ?: context
        val packageName = appContext.packageName
        val report = buildString {
            appendLine("==== Hubery BYD Permission Repair ====")
            appendLine("time=${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
            appendLine("package=$packageName")
            appendLine("byd.platform=${BydPlatformCompat.current().displayName}")
            appendLine()
            val adb = LocalAdbClient.getInstance(appContext)
            var connected = adb.isConnected
            if (!connected) {
                for (i in 0 until 5) {
                    if (adb.generateConnection()) {
                        connected = true
                        break
                    }
                    Thread.sleep(500)
                }
            }
            appendLine("localAdb.connected=$connected")
            if (!connected) {
                appendLine("无法连接本地 ADB，无法尝试授权。请确认车机 ADB 5555 已开启。")
            } else {
                appendLine()
                appendLine("-- adb 环境 --")
                appendLine("id -> ${adb.exec("id").trim()}")
                appendLine("ro.debuggable -> ${adb.exec("getprop ro.debuggable").trim()}")
                val suPath = adb.exec("which su").trim()
                appendLine("which su -> ${suPath.ifBlank { "(none)" }}")
                val hasSu = suPath.isNotBlank() && !suPath.contains("not found", ignoreCase = true)
                if (hasSu) {
                    appendLine("su -c id -> ${adb.exec("su -c id").trim()}")
                }
                appendLine()
                appendLine("-- 权限状态与 pm grant 尝试 --")
                targetBydPermissions.forEach { permission ->
                    val before = permissionStatus(appContext, permission)
                    appendLine("$permission: before=$before")
                    if (before != "GRANTED") {
                        val cmd = "pm grant $packageName $permission"
                        val output = adb.exec(cmd).trim()
                        appendLine("  $cmd -> ${output.ifBlank { "(no output)" }}")
                        var after = permissionStatus(appContext, permission)
                        appendLine("  after pm grant: $after")
                        if (after != "GRANTED" && hasSu) {
                            val suCmd = "su -c $cmd"
                            val suOutput = adb.exec(suCmd).trim()
                            appendLine("  $suCmd -> ${suOutput.ifBlank { "(no output)" }}")
                            after = permissionStatus(appContext, permission)
                            appendLine("  after su pm grant: $after")
                        }
                    }
                }
                val grantedCount = targetBydPermissions.count { permissionStatus(appContext, it) == "GRANTED" }
                appendLine()
                appendLine("-- 结果汇总 --")
                appendLine("granted=$grantedCount/${targetBydPermissions.size}")
                if (grantedCount == targetBydPermissions.size) {
                    appendLine("全部授权成功。请彻底退出并重新打开 App（让空调/车身/灯光/胎压/能量/里程设备重新连接），再测试空调、除霜、车窗、日行灯、胎压和运行模式/里程读取。")
                } else {
                    appendLine("仍有权限未授予。若 pm grant 报 not a changeable permission type，说明是签名/特权权限，需要走 root 或广播方案。")
                }
                appendLine()
                appendLine("-- dumpsys package 中 AC/BODYWORK/LIGHT/TYRE/ENERGY/STATISTIC 权限分类 --")
                val dump = adb.exec("dumpsys package $packageName") ?: ""
                val lines = dump.lineSequence().map { it.trim() }.filter {
                    it.contains("BYDAUTO_AC_") ||
                        it.contains("BYDAUTO_BODYWORK_") ||
                        it.contains("BYDAUTO_LIGHT_") ||
                        it.contains("BYDAUTO_TYRE_") ||
                        it.contains("BYDAUTO_ENERGY_") ||
                        it.contains("BYDAUTO_STATISTIC_") ||
                        it.startsWith("requested permissions:") ||
                        it.startsWith("install permissions:") ||
                        it.startsWith("runtime permissions:")
                }.toList()
                if (lines.isEmpty()) {
                    appendLine("(未获取到相关行，dumpsys 输出长度=${dump.length})")
                } else {
                    lines.forEach { appendLine(it) }
                }
                appendLine()
                appendLine("-- BYD 权限定义（protectionLevel / 定义包） --")
                var permDump = adb.exec("dumpsys package permissions") ?: ""
                if (!permDump.contains("Permission [android.permission.BYDAUTO_AC_GET]") &&
                    !permDump.contains("Permission [android.permission.BYDAUTO_ENERGY_GET]")
                ) {
                    permDump = adb.exec("dumpsys package") ?: ""
                }
                if (permDump.isBlank()) {
                    appendLine("(dumpsys package 权限定义输出为空，可能超时)")
                    val pmList = adb.exec("pm list permissions -f -g") ?: ""
                    pmList.lineSequence().map { it.trim() }
                        .filter { it.contains("BYDAUTO_") }
                        .take(80)
                        .forEach { appendLine(it) }
                } else {
                    appendPermissionDefinitions(permDump, this)
                }
                appendLine()
                appendLine("-- 系统应用导出组件（评估无 root 代理路线） --")
                appendSystemAppExports(adb, this)
            }
            appendLine()
            appendLine("==== 结束 ====")
        }
        val savedPaths = saveReport(appContext, report, PERM_FILE_NAME)
        logReport(report, savedPaths)
        return Result(report, savedPaths)
    }

    /** 在后台线程尝试授予 BYD 权限，回调也在后台线程触发。 */
    @JvmStatic
    fun repairPermissionsAsync(context: Context, onDone: ((Result) -> Unit)? = null) {
        val appContext = context.applicationContext ?: context
        Thread({
            val result = try {
                repairPermissions(appContext)
            } catch (t: Throwable) {
                Log.e(TAG, "权限修复异常", t)
                Result("PERM_REPAIR_CRASH: ${describeChain(t)}", emptyList())
            }
            onDone?.invoke(result)
        }, "BydPermRepair").apply { isDaemon = true }.start()
    }

    private fun permissionStatus(context: Context, permission: String): String {
        return if (context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
            "GRANTED"
        } else {
            "DENIED"
        }
    }

    private fun appendPermissionDefinitions(dump: String, sb: StringBuilder) {
        val lines = dump.lines()
        val perms = listOf(
            "android.permission.BYDAUTO_AC_GET",
            "android.permission.BYDAUTO_AC_SET",
            "android.permission.BYDAUTO_BODYWORK_GET",
            "android.permission.BYDAUTO_BODYWORK_SET",
            "android.permission.BYDAUTO_LIGHT_GET",
            "android.permission.BYDAUTO_LIGHT_SET",
            "android.permission.BYDAUTO_TYRE_GET",
            "android.permission.BYDAUTO_ENERGY_GET",
            "android.permission.BYDAUTO_STATISTIC_GET",
            "android.permission.BYDAUTO_AC_COMMON",
            "android.permission.BYDAUTO_ENERGY_COMMON",
            "android.permission.BYDAUTO_STATISTIC_COMMON"
        )
        perms.forEach { perm ->
            val marker = "Permission [$perm]"
            val idx = lines.indexOfFirst { it.contains(marker) }
            if (idx < 0) {
                sb.appendLine("permdef.$perm=NOT_FOUND")
            } else {
                sb.appendLine("permdef.$perm:")
                val end = minOf(lines.size, idx + 18)
                for (i in idx until end) {
                    val line = lines[i]
                    if (i > idx && line.trimStart().startsWith("Permission [")) break
                    sb.appendLine("  ${line.trim()}")
                }
            }
        }
    }

    private fun appendSystemAppExports(adb: LocalAdbClient, sb: StringBuilder) {
        val packages = listOf(
            "com.byd.airconditioning",
            "com.byd.autovoice",
            "com.byd.avc"
        )
        packages.forEach { pkg ->
            sb.appendLine("### $pkg ###")
            val dump = try {
                adb.exec("dumpsys package $pkg") ?: ""
            } catch (_: Throwable) {
                ""
            }
            sb.appendLine("dump.length=${dump.length}")
            if (dump.isBlank()) {
                sb.appendLine("(empty or timeout)")
                return@forEach
            }
            val allLines = dump.lines()
            allLines.map { it.trim() }.filter {
                it.startsWith("codePath=") ||
                    it.startsWith("versionName=") ||
                    it.startsWith("privateFlags=")
            }.take(5).forEach { sb.appendLine("  $it") }

            val relevantPerms = allLines.map { it.trim() }.filter {
                it.contains("BYDAUTO_") && (it.contains("granted=true") || it.startsWith("android.permission."))
            }
            sb.appendLine("  -- BYD 权限（最多 40 行） --")
            relevantPerms.take(40).forEach { sb.appendLine("  $it") }
            if (relevantPerms.size > 40) {
                sb.appendLine("  ...(truncated total=${relevantPerms.size})")
            }

            listOf(
                "Activity Resolver Table:",
                "Service Resolver Table:",
                "Receiver Resolver Table:",
                "Provider Resolver Table:",
                "ContentProvider Authorities:"
            ).forEach { header ->
                val section = extractIndentedSection(allLines, header)
                if (section.isNotEmpty()) {
                    sb.appendLine("  -- $header --")
                    section.forEach { sb.appendLine("  $it") }
                }
            }
        }
    }

    private fun extractIndentedSection(lines: List<String>, header: String): List<String> {
        val start = lines.indexOfFirst { it.contains(header) }
        if (start < 0) return emptyList()
        val result = mutableListOf<String>()
        var i = start + 1
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                if (result.isNotEmpty()) break
                i++
                continue
            }
            // 顶层 section 顶格输出；resolver 表条目带缩进
            if (!line.startsWith(" ") && !line.startsWith("\t")) break
            result.add(trimmed)
            if (result.size >= 160) {
                result.add("...(truncated at 160 lines)")
                break
            }
            i++
        }
        return result
    }

    private fun appendEnvironment(context: Context, sb: StringBuilder) {
        sb.appendLine()
        sb.appendLine("==== 1. 环境 ====")
        sb.appendLine("android.release=${Build.VERSION.RELEASE}")
        sb.appendLine("android.sdk=${Build.VERSION.SDK_INT}")
        sb.appendLine("build.manufacturer=${Build.MANUFACTURER}")
        sb.appendLine("build.brand=${Build.BRAND}")
        sb.appendLine("build.model=${Build.MODEL}")
        sb.appendLine("build.device=${Build.DEVICE}")
        sb.appendLine("build.board=${Build.BOARD}")
        sb.appendLine("app.package=${context.packageName}")
        sb.appendLine("app.versionName=${BuildConfig.VERSION_NAME}")
        sb.appendLine("app.versionCode=${BuildConfig.VERSION_CODE}")
        sb.appendLine("app.channel=${BuildConfig.CHANNEL}")
        sb.appendLine("byd.platform=${BydPlatformCompat.current().displayName}")
        try {
            VehicleSystemInfo.capture().toDiagnosticLines().forEach { sb.appendLine(it) }
        } catch (t: Throwable) {
            sb.appendLine("vehicle.info.error=${describeChain(t)}")
        }
    }

    private fun appendPackages(context: Context, sb: StringBuilder) {
        sb.appendLine()
        sb.appendLine("==== 2. 相关系统包 ====")
        val pm = context.packageManager
        relevantPackages.forEach { pkg ->
            val found = try {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, 0)
                true
            } catch (_: Throwable) {
                false
            }
            sb.appendLine("package.$pkg=${if (found) "FOUND" else "NOT_FOUND"}")
        }
    }

    private fun appendPermissions(context: Context, sb: StringBuilder) {
        sb.appendLine()
        sb.appendLine("==== 3. 权限状态 ====")
        bydPermissions.forEach { perm ->
            val state = try {
                if (context.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) {
                    "GRANTED"
                } else {
                    "DENIED"
                }
            } catch (t: Throwable) {
                "ERROR:${t.javaClass.simpleName}"
            }
            sb.appendLine("perm.$perm=$state")
        }
        sb.appendLine("---- 清单声明权限与授予标志 ----")
        try {
            @Suppress("DEPRECATION")
            val info = context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_PERMISSIONS
            )
            val requested = info.requestedPermissions ?: emptyArray()
            val flags = info.requestedPermissionsFlags ?: IntArray(0)
            requested.forEachIndexed { index, perm ->
                val granted = index < flags.size &&
                    (flags[index] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
                sb.appendLine("declared.$perm=${if (granted) "GRANTED" else "DENIED"}")
            }
        } catch (t: Throwable) {
            sb.appendLine("declared.error=${describeChain(t)}")
        }
    }

    private fun appendClasses(context: Context, sb: StringBuilder) {
        sb.appendLine()
        sb.appendLine("==== 4. 候选类探测 ====")
        val allClasses = buildList {
            prefixes.forEach { prefix -> deviceClasses.forEach { add(prefix + it) } }
            addAll(extraClasses)
        }
        val trace = Collections.synchronizedList(mutableListOf<String>())
        val probeThread = Thread.currentThread().name
        val dumpedSuperclasses = mutableSetOf<String>()
        FakeContextTrace.sink = { trace.add(it) }
        try {
            allClasses.forEach { className ->
                sb.appendLine()
                sb.appendLine("---- class: $className ----")
                val loaded = loadClass(className, context)
                if (loaded == null) {
                    sb.appendLine("NOT_FOUND (Class.forName 与 context.classLoader 均失败)")
                    return@forEach
                }
                val (clazz, loaderLabel) = loaded
                sb.appendLine("FOUND via $loaderLabel")
                try {
                    appendClassStructure(clazz, sb)
                    appendCodeSource(clazz, sb)
                    val superClass = clazz.superclass
                    if (superClass != null && superClass != Any::class.java) {
                        val superName = superClass.name
                        if (dumpedSuperclasses.add(superName)) {
                            sb.appendLine()
                            sb.appendLine("---- superclass: $superName ----")
                            try {
                                appendClassStructure(superClass, sb)
                                appendCodeSource(superClass, sb)
                            } catch (t: Throwable) {
                                sb.appendLine("SUPERCLASS_PROBE_ERROR: ${describeChain(t)}")
                            }
                        }
                    }
                    transitionTrace(trace)
                    val instance = tryCreateInstance(clazz, context, sb)
                    if (instance != null) {
                        appendInstanceContextDiagnostics(clazz, instance, sb)
                        appendReadOnlyGetters(clazz, instance, context, sb)
                        appendTraceSummary(trace, probeThread, sb)
                    }
                } catch (t: Throwable) {
                    sb.appendLine("CLASS_PROBE_ERROR: ${describeChain(t)}")
                }
            }
        } finally {
            FakeContextTrace.sink = null
        }
        appendManagerDiagnostics(context, sb)
        appendSdkJarCopy(context, sb)
        appendSystemAppApks(context, sb)
    }

    private fun transitionTrace(trace: MutableList<String>) {
        synchronized(trace) { trace.clear() }
    }

    private fun appendCodeSource(clazz: Class<*>, sb: StringBuilder) {
        val source = try {
            clazz.protectionDomain?.codeSource?.location?.toString() ?: "null"
        } catch (t: Throwable) {
            "ERROR:${t.javaClass.simpleName}:${t.message}"
        }
        sb.appendLine("codeSource=$source")
    }

    private fun appendInstanceContextDiagnostics(clazz: Class<*>, instance: Any, sb: StringBuilder) {
        sb.appendLine("-- 实例 Context / 权限名诊断 --")
        val getPerm = callStringGetter(clazz, instance, "getGetPermission")
        val setPerm = callStringGetter(clazz, instance, "getSetPermission")
        sb.appendLine("getGetPermission()=${getPerm ?: "(unavailable)"}")
        sb.appendLine("getSetPermission()=${setPerm ?: "(unavailable)"}")
        val field = findFieldInHierarchy(clazz, "mContext")
        if (field == null) {
            sb.appendLine("mContext=(field not found)")
            return
        }
        try {
            field.isAccessible = true
            val ctx = field.get(instance)
            sb.appendLine("mContext.class=${ctx?.javaClass?.name ?: "null"}")
            if (ctx is Context) {
                sb.appendLine("mContext.isFakeContext=${ctx.javaClass.name == FakeContext::class.java.name}")
                if (!getPerm.isNullOrBlank() && !getPerm.startsWith("(")) {
                    sb.appendLine(
                        "mContext.checkSelfPermission($getPerm)=" +
                            permissionStatus(ctx, getPerm)
                    )
                }
            }
        } catch (t: Throwable) {
            sb.appendLine("mContext.inspect.error=${describeChain(t)}")
        }
    }

    private fun callStringGetter(clazz: Class<*>, instance: Any, name: String): String? {
        val method = findReadOnlyMethod(clazz, name, 0) ?: return null
        return try {
            method.isAccessible = true
            method.invoke(instance) as? String
        } catch (t: Throwable) {
            "(ERROR ${describeChain(t)})"
        }
    }

    private fun findFieldInHierarchy(clazz: Class<*>, name: String): Field? {
        var current: Class<*>? = clazz
        while (current != null && current != Any::class.java) {
            try {
                return current.getDeclaredField(name)
            } catch (_: NoSuchFieldException) {
                // 继续向父类查找
            }
            current = current.superclass
        }
        return null
    }

    private fun appendTraceSummary(trace: MutableList<String>, probeThread: String, sb: StringBuilder) {
        val snapshot = synchronized(trace) { trace.toList() }
        val own = snapshot.filter { it.startsWith("$probeThread: ") }
        sb.appendLine("-- FakeContext 调用轨迹（探测线程） --")
        if (own.isEmpty()) {
            sb.appendLine("  (未调用 FakeContext 的任何权限/Context 覆盖方法)")
            return
        }
        val counts = own.map { it.removePrefix("$probeThread: ") }
            .groupingBy { it }
            .eachCount()
        sb.appendLine("  total=${own.size}, unique=${counts.size}")
        counts.entries.take(40).forEach { (call, count) ->
            sb.appendLine("  ${call} x${count}")
        }
    }

    private fun appendStackTrace(t: Throwable, sb: StringBuilder) {
        val root = generateSequence(t) { it.cause }.lastOrNull() ?: t
        sb.appendLine("  -- stack trace root=${root.javaClass.name} --")
        root.stackTrace.take(20).forEach { frame ->
            sb.appendLine("    at $frame")
        }
    }

    /** 只读诊断：检查 BYDAutoManager / BYDAutoDeviceManager 的权限检查路径，并尝试替换其中的 Context 后重试 getter。 */
    private fun appendManagerDiagnostics(context: Context, sb: StringBuilder) {
        sb.appendLine()
        sb.appendLine("==== 4.1 BYDAutoManager 权限检查诊断 ====")
        val managerNames = listOf(
            "android.hardware.BYDAutoManager",
            "android.hardware.bydauto.BYDAutoDeviceManager"
        )
        val managerClasses = mutableListOf<Class<*>>()
        managerNames.forEach { name ->
            sb.appendLine()
            sb.appendLine("---- class: $name ----")
            try {
                val clazz = Class.forName(name)
                appendClassStructure(clazz, sb)
                managerClasses.add(clazz)
            } catch (t: Throwable) {
                sb.appendLine("LOAD_ERROR ${describeChain(t)}")
            }
        }

        data class ContextPatch(
            val field: Field,
            val owner: Any?,
            val oldValue: Any?
        )

        val patches = mutableListOf<ContextPatch>()
        val trace = Collections.synchronizedList(mutableListOf<String>())
        val probeThread = Thread.currentThread().name
        FakeContextTrace.sink = { trace.add(it) }
        try {
            fun collectFromClass(clazz: Class<*>, owner: Any?, depth: Int) {
                if (depth > 2) return
                var current: Class<*>? = clazz
                while (current != null && current != Any::class.java) {
                    val ownerClass: Class<*> = current
                    ownerClass.declaredFields.forEach { field ->
                        val isStatic = Modifier.isStatic(field.modifiers)
                        if (!isStatic && owner == null) return@forEach
                        try {
                            field.isAccessible = true
                            val targetOwner = if (isStatic) null else owner
                            val value = field.get(targetOwner)
                            if (isStatic) {
                                val valueText = when (value) {
                                    null -> "null"
                                    is Context -> "Context(${value.javaClass.name})"
                                    is String, is Number, is Boolean -> value.toString()
                                    else -> value.javaClass.name
                                }
                                sb.appendLine("field: ${ownerClass.name}.${field.name} : ${field.type.simpleName} = $valueText")
                            }
                            if (Context::class.java.isAssignableFrom(field.type)) {
                                patches.add(ContextPatch(field, targetOwner, value))
                                sb.appendLine("  patchCandidate: ${ownerClass.name}.${field.name} old=${value?.javaClass?.name ?: "null"}")
                            } else if (!isStatic && owner != null && depth < 2 &&
                                field.type.name.startsWith("android.hardware")
                            ) {
                                // 不深入，避免误改其他对象
                            } else if (isStatic && value != null && depth < 2 &&
                                value.javaClass.name.startsWith("android.hardware")
                            ) {
                                collectFromClass(value.javaClass, value, depth + 1)
                            }
                        } catch (t: Throwable) {
                            if (isStatic) {
                                sb.appendLine("field.read.error: ${ownerClass.name}.${field.name} ${describeChain(t)}")
                            }
                        }
                    }
                    current = current.superclass
                }
            }

            managerClasses.forEach { collectFromClass(it, null, 0) }

            if (patches.isEmpty()) {
                sb.appendLine("未发现可直接替换的 Context 字段")
            } else {
                sb.appendLine("-- 尝试替换 ${patches.size} 个 Context 字段为 FakeContext 并重试 getter --")
                try {
                    patches.forEach { patch ->
                        try {
                            patch.field.set(patch.owner, FakeContext(context))
                        } catch (t: Throwable) {
                            sb.appendLine("  patch failed: ${patch.field.name} ${describeChain(t)}")
                        }
                    }
                    // 重试几个代表性只读 getter
                    val testTargets = listOf(
                        Triple("android.hardware.bydauto.ac.BYDAutoAcDevice", "getAcStartState", 0),
                        Triple("android.hardware.bydauto.energy.BYDAutoEnergyDevice", "getEnergyMode", 0),
                        Triple("android.hardware.bydauto.statistic.BYDAutoStatisticDevice", "getTotalMileageValue", 0)
                    )
                    testTargets.forEach { (className, methodName, argc) ->
                        try {
                            val clazz = Class.forName(className)
                            val instance = getOrCreateDeviceInstance(clazz, FakeContext(context))
                            if (instance == null) {
                                sb.appendLine("  retry $className.$methodName -> NO_INSTANCE")
                                return@forEach
                            }
                            val method = findReadOnlyMethod(clazz, methodName, argc)
                            if (method == null) {
                                sb.appendLine("  retry $className.$methodName -> METHOD_NOT_FOUND")
                                return@forEach
                            }
                            method.isAccessible = true
                            val args: Array<Any?> = if (argc == 0) emptyArray() else arrayOf(1)
                            val value = method.invoke(instance, *args)
                            sb.appendLine("  retry $className.$methodName -> ${formatValue(value)}")
                        } catch (t: Throwable) {
                            sb.appendLine("  retry $className.$methodName -> ERROR ${describeChain(t)}")
                            appendStackTrace(t, sb)
                        }
                    }
                } finally {
                    patches.forEach { patch ->
                        try {
                            patch.field.set(patch.owner, patch.oldValue)
                        } catch (_: Throwable) {
                            // ignore restore failure
                        }
                    }
                }
            }

            val snapshot = synchronized(trace) { trace.toList() }
            val own = snapshot.filter { it.startsWith("$probeThread: ") }
            sb.appendLine("-- 管理类诊断期间 FakeContext 调用轨迹 --")
            if (own.isEmpty()) {
                sb.appendLine("  (未调用 FakeContext 的权限/Context 覆盖方法)")
            } else {
                own.map { it.removePrefix("$probeThread: ") }
                    .groupingBy { it }
                    .eachCount()
                    .entries.take(30)
                    .forEach { (call, count) -> sb.appendLine("  $call x$count") }
            }
        } finally {
            FakeContextTrace.sink = null
        }
    }

    private fun getOrCreateDeviceInstance(clazz: Class<*>, fakeContext: FakeContext): Any? {
        val methods = clazz.declaredMethods.filter {
            it.name == "getInstance" && Modifier.isStatic(it.modifiers)
        }
        methods.forEach { method ->
            try {
                if (method.parameterTypes.size == 1 &&
                    method.parameterTypes[0].isAssignableFrom(FakeContext::class.java)
                ) {
                    method.isAccessible = true
                    val instance = method.invoke(null, fakeContext)
                    if (instance != null) return instance
                }
            } catch (_: Throwable) {
                // 尝试下一个重载
            }
        }
        return null
    }

    private fun appendSdkJarCopy(context: Context, sb: StringBuilder) {
        sb.appendLine()
        sb.appendLine("---- SDK 类所在文件尝试复制（离线反编译用） ----")
        val candidates = listOf(
            "android.hardware.bydauto.AbsBYDAutoDevice",
            "android.hardware.bydauto.energy.BYDAutoEnergyDevice",
            "android.hardware.bydauto.statistic.BYDAutoStatisticDevice"
        )
        candidates.forEach { name ->
            try {
                val clazz = Class.forName(name)
                val loc = clazz.protectionDomain?.codeSource?.location
                sb.appendLine("$name.codeSource=${loc?.toString() ?: "null"}")
            } catch (t: Throwable) {
                sb.appendLine("$name.codeSource.error=${describeChain(t)}")
            }
        }

        val destDir = if (canWritePublicStorage(context)) {
            File(Environment.getExternalStorageDirectory(), PUBLIC_DIR)
        } else {
            context.getExternalFilesDir(null)
        }
        if (destDir == null) {
            sb.appendLine("sdkJar.copy=SKIPPED (无目标目录)")
            return
        }
        if (!destDir.exists() && !destDir.mkdirs()) {
            sb.appendLine("sdkJar.copy=SKIPPED (目标目录不可创建)")
            return
        }

        // 列出 /system/framework 中与 framework/byd 相关的文件，辅助定位 BYDAutoManager 所在 jar
        try {
            val frameworkDir = File("/system/framework")
            val entries = frameworkDir.listFiles()
            if (entries == null) {
                sb.appendLine("systemFramework.list=null")
            } else {
                val matched = entries.filter {
                    val n = it.name.lowercase()
                    n.contains("framework") || n.contains("byd")
                }.sortedBy { it.name }
                matched.take(60).forEach { f ->
                    sb.appendLine("systemFramework: ${f.absolutePath} size=${f.length()}")
                }
            }
        } catch (t: Throwable) {
            sb.appendLine("systemFramework.list.error=${describeChain(t)}")
        }

        val sourcePaths = mutableListOf<String>()
        listOf(
            "/system/framework/framework.jar",
            "/system/framework/bydauto.jar",
            "/system/framework/bydservice.jar",
            "/system/framework/bydservice-framework.jar",
            "/system/framework/arm64/boot-framework.vdex",
            "/system/framework/oat/arm64/framework.odex"
        ).forEach { path ->
            if (!sourcePaths.contains(path)) sourcePaths.add(path)
        }
        // 尝试自动扫描 /system/framework 下带 byd 的 jar
        try {
            File("/system/framework").listFiles()?.filter {
                it.isFile && it.name.lowercase().contains("byd") && it.name.endsWith(".jar")
            }?.forEach { file ->
                if (!sourcePaths.contains(file.absolutePath)) sourcePaths.add(file.absolutePath)
            }
        } catch (_: Throwable) {
            // ignore
        }

        var copiedAny = false
        sourcePaths.distinct().forEach { path ->
            val src = File(path)
            val exists = src.exists()
            val readable = try { src.isFile && src.canRead() } catch (_: Throwable) { false }
            sb.appendLine("sdkJar.try path=$path exists=$exists readable=$readable size=${if (exists) src.length() else -1}")
            if (!readable) return@forEach
            val size = src.length()
            if (size <= 0 || size > 120L * 1024 * 1024) {
                sb.appendLine("  skip (size=$size)")
                return@forEach
            }
            val name = when {
                path.endsWith("/framework.jar") -> "framework.jar"
                path.endsWith(".jar") -> src.name
                else -> src.name
            }
            val dest = File(destDir, name)
            try {
                if (dest.exists() && dest.length() == size) {
                    sb.appendLine("  copy=EXISTS path=${dest.absolutePath} size=${dest.length()}")
                    copiedAny = true
                    return@forEach
                }
                src.inputStream().use { input ->
                    dest.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                sb.appendLine("  copy=OK path=${dest.absolutePath} size=${dest.length()}")
                copiedAny = true
            } catch (t: Throwable) {
                sb.appendLine("  copy=ERROR ${describeChain(t)}")
            }
        }
        if (!copiedAny) {
            sb.appendLine("sdkJar.copy=SKIPPED (未找到可读 jar)")
        }
    }

    /** 复制/提取系统应用 APK 内容，供离线反编译分析无 root 代理入口。 */
    private fun appendSystemAppApks(context: Context, sb: StringBuilder) {
        sb.appendLine()
        sb.appendLine("---- 系统应用 APK 复制/提取（评估无 root 代理） ----")
        val destBase = if (canWritePublicStorage(context)) {
            File(Environment.getExternalStorageDirectory(), PUBLIC_DIR)
        } else {
            context.getExternalFilesDir(null)
        }
        if (destBase == null) {
            sb.appendLine("systemApk.copy=SKIPPED (无目标目录)")
            return
        }
        val destDir = File(destBase, "apks")
        if (!destDir.exists() && !destDir.mkdirs()) {
            sb.appendLine("systemApk.copy=SKIPPED (apks 目录不可创建)")
            return
        }
        val pm = context.packageManager
        try {
            val bydPackages = pm.getInstalledPackages(0)
                .map { it.packageName }
                .filter { it.contains("byd", ignoreCase = true) }
                .sorted()
            sb.appendLine("bydPackages(${bydPackages.size})=${bydPackages.joinToString(",")}")
        } catch (t: Throwable) {
            sb.appendLine("bydPackages.error=${describeChain(t)}")
        }

        val fullApkTargets = listOf(
            "com.byd.autovoice" to "BydAutoVoice",
            "com.byd.airconditioning" to "AirConditioning",
            "com.byd.avc" to "AutoVideo",
            "com.byd.auto.permission" to "BydAutoPermission",
            "com.byd.providers.carstatus" to "CarStatusProvider",
            "com.byd.providers.carsettings" to "CarSettingsProvider",
            "com.byd.carsettings" to "CarSettings",
            "com.byd.carsettings.plugins" to "CarSettingsPlugins",
            "com.byd.car.server" to "CarServer",
            "com.byd.condi" to "Condi",
            "com.byd.CanDataCollect" to "CanDataCollect",
            "com.byd.candatacollectextract" to "CanDataCollectExtract",
            "com.byd.acquisitioncontrol" to "AcquisitionControl",
            "com.byd.clientstatuscollectionservice" to "ClientStatusCollection",
            "com.byd.desservice" to "DesService",
            "com.byd.appserver" to "AppServer",
            "com.byd.customserver" to "CustomServer",
            "com.byd.customkey" to "CustomKey"
        )
        val fullCopyLimit = 30L * 1024 * 1024

        fullApkTargets.forEach { (pkg, label) ->
            try {
                val info = pm.getPackageInfo(pkg, 0)
                val appInfo = info.applicationInfo ?: return@forEach
                val srcPath = appInfo.sourceDir
                sb.appendLine("$pkg sourceDir=$srcPath")
                if (srcPath.isNullOrBlank()) return@forEach
                val src = File(srcPath)
                if (!src.isFile || !src.canRead()) {
                    sb.appendLine("  $pkg SKIPPED srcNotReadable")
                    return@forEach
                }
                val size = src.length()
                sb.appendLine("  $pkg apkSize=$size")
                if (size <= 0) {
                    sb.appendLine("  $pkg SKIPPED size=$size")
                    return@forEach
                }
                if (size <= fullCopyLimit) {
                    val dest = File(destDir, "$label.apk")
                    if (dest.exists() && dest.length() == size) {
                        sb.appendLine("  $pkg fullApk=EXISTS path=${dest.absolutePath} size=$size")
                    } else {
                        src.inputStream().use { input ->
                            dest.outputStream().use { output ->
                                input.copyTo(output)
                            }
                        }
                        sb.appendLine("  $pkg fullApk=OK path=${dest.absolutePath} size=${dest.length()}")
                    }
                    return@forEach
                }

                // APK 过大（如 BydAutoVoice/AutoVideo），只提取 manifest 与 classes*.dex
                val outDir = File(destDir, "extracted/$label")
                if (!outDir.exists() && !outDir.mkdirs()) {
                    sb.appendLine("  $pkg extract=SKIPPED outDir不可创建")
                    return@forEach
                }
                try {
                    ZipFile(src).use { zip ->
                        zip.entries().asSequence().forEach { entry ->
                            if (entry.isDirectory) return@forEach
                            val name = entry.name
                            val isManifest = name == "AndroidManifest.xml"
                            val isDex = name.startsWith("classes") && name.endsWith(".dex")
                            if (!isManifest && !isDex) return@forEach
                            if (entry.size > 120L * 1024 * 1024) {
                                sb.appendLine("  $pkg skipEntry=$name size=${entry.size} 超出限制")
                                return@forEach
                            }
                            val outFile = File(outDir, name)
                            if (outFile.exists() && outFile.length() == entry.size) {
                                sb.appendLine("  $pkg extract=EXISTS path=${outFile.absolutePath} size=${outFile.length()}")
                                return@forEach
                            }
                            zip.getInputStream(entry).use { input ->
                                outFile.outputStream().use { output ->
                                    input.copyTo(output)
                                }
                            }
                            sb.appendLine("  $pkg extract=OK path=${outFile.absolutePath} size=${outFile.length()}")
                        }
                    }
                } catch (t: Throwable) {
                    sb.appendLine("  $pkg extract=ERROR ${describeChain(t)}")
                }
            } catch (t: Throwable) {
                sb.appendLine("$pkg error=${describeChain(t)}")
            }
        }
    }

    private fun loadClass(className: String, context: Context): Pair<Class<*>, String>? {
        try {
            return Class.forName(className) to "default"
        } catch (_: Throwable) {
            // 继续尝试 context.classLoader
        }
        try {
            return Class.forName(className, false, context.classLoader) to "context.classLoader"
        } catch (_: Throwable) {
            // 两种方式都找不到
        }
        return null
    }

    private fun appendClassStructure(clazz: Class<*>, sb: StringBuilder) {
        sb.appendLine("classloader=${clazz.classLoader?.javaClass?.name ?: "bootstrap"}")
        sb.appendLine("modifiers=${modifiersLabel(clazz.modifiers)}")
        sb.appendLine("superclass=${clazz.superclass?.name}")
        sb.appendLine("interfaces=${clazz.interfaces.joinToString { it.name }}")

        val constructors = clazz.declaredConstructors
        sb.appendLine("-- constructors (${constructors.size}) --")
        constructors.forEach { c ->
            sb.appendLine(
                "  ${modifiersLabel(c.modifiers)} ${clazz.simpleName}" +
                    "(${c.parameterTypes.joinToString { it.simpleName }})"
            )
        }

        val methods = clazz.declaredMethods.sortedBy { it.name }
        sb.appendLine("-- methods (${methods.size}) --")
        methods.forEach { m ->
            sb.appendLine(
                "  ${modifiersLabel(m.modifiers)} ${m.name}" +
                    "(${m.parameterTypes.joinToString { it.simpleName }}) : ${m.returnType.simpleName}"
            )
        }

        val fields = clazz.declaredFields.sortedBy { it.name }
        sb.appendLine("-- fields (${fields.size}) --")
        fields.forEach { f ->
            sb.appendLine(
                "  ${modifiersLabel(f.modifiers)} ${f.type.simpleName} ${f.name}${fieldValue(f)}"
            )
        }
    }

    private fun modifiersLabel(modifiers: Int): String {
        val parts = ArrayList<String>(4)
        if (Modifier.isPublic(modifiers)) parts.add("public")
        if (Modifier.isProtected(modifiers)) parts.add("protected")
        if (Modifier.isPrivate(modifiers)) parts.add("private")
        if (Modifier.isStatic(modifiers)) parts.add("static")
        if (Modifier.isFinal(modifiers)) parts.add("final")
        if (Modifier.isAbstract(modifiers)) parts.add("abstract")
        if (Modifier.isSynchronized(modifiers)) parts.add("synchronized")
        if (Modifier.isNative(modifiers)) parts.add("native")
        return if (parts.isEmpty()) "package" else parts.joinToString(" ")
    }

    private fun fieldValue(field: Field): String {
        if (!Modifier.isStatic(field.modifiers)) return ""
        val type = field.type
        val readable = type.isPrimitive ||
            type == String::class.java ||
            type == IntArray::class.java
        if (!readable) return ""
        return try {
            field.isAccessible = true
            when (val value = field.get(null)) {
                null -> " = null"
                is IntArray -> " = ${value.contentToString()}"
                is String -> " = \"${value.take(80)}\""
                else -> " = $value"
            }
        } catch (_: Throwable) {
            " = <unreadable>"
        }
    }

    private fun tryCreateInstance(clazz: Class<*>, context: Context, sb: StringBuilder): Any? {
        sb.appendLine("-- getInstance 尝试 --")
        val methods = clazz.declaredMethods.filter {
            it.name.contains("getInstance") && Modifier.isStatic(it.modifiers)
        }
        if (methods.isEmpty()) {
            sb.appendLine("  无静态 getInstance 方法")
            return null
        }
        val fakeContext = FakeContext(context)
        var instance: Any? = null
        methods.forEach { method ->
            val args = buildArgs(method, fakeContext)
            if (args == null) {
                sb.appendLine(
                    "  SKIP ${method.name}(${method.parameterTypes.joinToString { it.simpleName }})" +
                        " 参数类型无法构造"
                )
                return@forEach
            }
            try {
                method.isAccessible = true
                val result = method.invoke(null, *args)
                sb.appendLine(
                    "  OK ${method.name}(${method.parameterTypes.joinToString { it.simpleName }})" +
                        " -> ${result?.javaClass?.name ?: "null"}"
                )
                if (instance == null && result != null) instance = result
            } catch (t: Throwable) {
                sb.appendLine(
                    "  FAIL ${method.name}(${method.parameterTypes.joinToString { it.simpleName }})" +
                        " -> ${describeChain(t)}"
                )
            }
        }
        return instance
    }

    private fun buildArgs(method: Method, fakeContext: FakeContext): Array<Any?>? {
        val params = method.parameterTypes
        val args = arrayOfNulls<Any?>(params.size)
        for (i in params.indices) {
            val type = params[i]
            args[i] = when {
                type.isAssignableFrom(FakeContext::class.java) -> fakeContext
                type == Int::class.javaPrimitiveType || type == Integer::class.java -> 0
                type == Boolean::class.javaPrimitiveType || type == java.lang.Boolean::class.java -> false
                type == Long::class.javaPrimitiveType || type == java.lang.Long::class.java -> 0L
                type == String::class.java -> ""
                else -> return null
            }
        }
        return args
    }

    private fun appendReadOnlyGetters(
        clazz: Class<*>,
        instance: Any,
        context: Context,
        sb: StringBuilder
    ) {
        sb.appendLine("-- 只读 getter 测试 --")
        val getters = readOnlyGetters[clazz.simpleName]
        if (getters.isNullOrEmpty()) {
            sb.appendLine("  (未配置该类只读 getter)")
            return
        }
        var firstStackDumped = false
        getters.forEach { (name, argc) ->
            val method = findReadOnlyMethod(clazz, name, argc)
            if (method == null) {
                sb.appendLine("  $name(argc=$argc) -> METHOD_NOT_FOUND")
                return@forEach
            }
            val args: Array<Any?> = if (argc == 0) emptyArray() else arrayOf(1)
            try {
                method.isAccessible = true
                val value = method.invoke(instance, *args)
                sb.appendLine("  $name(${args.joinToString()}) -> ${formatValue(value)}")
            } catch (t: Throwable) {
                sb.appendLine("  $name(${args.joinToString()}) -> ERROR ${describeChain(t)}")
                if (!firstStackDumped) {
                    firstStackDumped = true
                    appendStackTrace(t, sb)
                }
            }
        }
        retryWithPatchedContext(clazz, instance, context, getters, sb)
    }

    private fun retryWithPatchedContext(
        clazz: Class<*>,
        instance: Any,
        context: Context,
        getters: List<Pair<String, Int>>,
        sb: StringBuilder
    ) {
        val field = findFieldInHierarchy(clazz, "mContext") ?: return
        val first = getters.firstOrNull() ?: return
        val method = findReadOnlyMethod(clazz, first.first, first.second) ?: return
        sb.appendLine("-- mContext 替换为 FakeContext 后重试只读 getter --")
        var original: Any? = null
        try {
            field.isAccessible = true
            original = field.get(instance)
            field.set(instance, FakeContext(context))
            val args: Array<Any?> = if (first.second == 0) emptyArray() else arrayOf(1)
            val value = method.invoke(instance, *args)
            sb.appendLine("  ${first.first}(${args.joinToString()}) -> ${formatValue(value)}")
        } catch (t: Throwable) {
            sb.appendLine("  ${first.first} -> ERROR ${describeChain(t)}")
            appendStackTrace(t, sb)
        } finally {
            try {
                if (original != null) {
                    field.set(instance, original)
                }
            } catch (_: Throwable) {
                // 恢复失败不影响探针继续
            }
        }
    }

    private fun findReadOnlyMethod(clazz: Class<*>, name: String, argc: Int): Method? {
        val all = LinkedHashMap<String, Method>()
        (clazz.methods.toList() + clazz.declaredMethods.toList()).forEach { method ->
            val key = method.name + method.parameterTypes.joinToString { it.name }
            all.putIfAbsent(key, method)
        }
        return all.values.firstOrNull { it.name == name && it.parameterTypes.size == argc }
    }

    private fun formatValue(value: Any?): String = when (value) {
        null -> "null"
        is IntArray -> "IntArray${value.contentToString()}"
        is Array<*> -> "Array${value.contentToString()}"
        is String -> "\"${value.take(120)}\""
        else -> value.toString()
    }

    private fun describeChain(throwable: Throwable): String {
        val sb = StringBuilder()
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < 5) {
            if (depth > 0) sb.append(" <- ")
            sb.append(current.javaClass.name)
            val message = current.message?.replace('\n', ' ')?.take(200)
            if (!message.isNullOrBlank()) sb.append(": ").append(message)
            current = current.cause
            depth++
        }
        return sb.toString()
    }

    private fun saveReport(context: Context, report: String, fileName: String = FILE_NAME): List<String> {
        val saved = mutableListOf<String>()
        if (canWritePublicStorage(context)) {
            try {
                val dir = File(Environment.getExternalStorageDirectory(), PUBLIC_DIR)
                if (dir.exists() || dir.mkdirs()) {
                    val file = File(dir, fileName)
                    file.writeText(report, Charsets.UTF_8)
                    saved.add(file.absolutePath)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "写入公共目录失败", t)
            }
        }
        try {
            val dir = context.getExternalFilesDir(null)
            if (dir != null) {
                if (dir.exists() || dir.mkdirs()) {
                    val file = File(dir, fileName)
                    file.writeText(report, Charsets.UTF_8)
                    saved.add(file.absolutePath)
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "写入外部私有目录失败", t)
        }
        try {
            val file = File(context.filesDir, fileName)
            file.writeText(report, Charsets.UTF_8)
            saved.add(file.absolutePath)
        } catch (t: Throwable) {
            Log.w(TAG, "写入内部目录失败", t)
        }
        return saved
    }

    private fun canWritePublicStorage(context: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Environment.isExternalStorageManager()
            } else {
                context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                    PackageManager.PERMISSION_GRANTED
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun logReport(report: String, savedPaths: List<String>) {
        try {
            Log.i(TAG, "===== SDK PROBE BEGIN =====")
            savedPaths.forEach { Log.i(TAG, "saved: $it") }
            report.lineSequence().forEach { line ->
                if (line.length <= 3000) {
                    Log.i(TAG, line)
                } else {
                    var start = 0
                    while (start < line.length) {
                        val end = minOf(start + 3000, line.length)
                        Log.i(TAG, line.substring(start, end))
                        start = end
                    }
                }
            }
            Log.i(TAG, "===== SDK PROBE END =====")
        } catch (_: Throwable) {
            // logcat 输出失败不影响文件保存
        }
    }
}
