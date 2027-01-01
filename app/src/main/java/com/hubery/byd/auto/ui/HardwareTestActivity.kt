package com.hubery.byd.auto.ui

import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.hubery.byd.auto.sdk.BYDAutoAcDevice
import com.hubery.byd.auto.sdk.BYDAutoDoorLockDevice
import com.hubery.byd.auto.sdk.BYDAutoEnergyDevice
import com.hubery.byd.auto.sdk.BYDAutoLightDevice
import com.hubery.byd.auto.sdk.BYDAutoSettingDevice
import com.hubery.byd.auto.sdk.BYDAutoStatisticDevice
import com.hubery.byd.auto.sdk.BYDAutoTyreDevice
import com.hubery.byd.auto.sdk.BydPlatformCompat
import com.hubery.byd.auto.sdk.BydSdkProbe
import com.hubery.byd.auto.util.FileLogger
import com.hubery.byd.auto.vehicle.BydShellAcBridge
import com.hubery.byd.auto.vehicle.BydShellHelperClient
import com.hubery.byd.auto.vehicle.BydShellQueryBridge
import com.hubery.byd.auto.voice.AcControlRequest

class HardwareTestActivity : AppCompatActivity() {
    private lateinit var ac: BYDAutoAcDevice
    private lateinit var door: BYDAutoDoorLockDevice
    private lateinit var light: BYDAutoLightDevice
    private lateinit var setting: BYDAutoSettingDevice
    private lateinit var tyre: BYDAutoTyreDevice
    private lateinit var energy: BYDAutoEnergyDevice
    private lateinit var statistic: BYDAutoStatisticDevice
    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        ac = BYDAutoAcDevice(this)
        door = BYDAutoDoorLockDevice(this)
        light = BYDAutoLightDevice(this)
        setting = BYDAutoSettingDevice(this)
        tyre = BYDAutoTyreDevice(this)
        energy = BYDAutoEnergyDevice(this)
        statistic = BYDAutoStatisticDevice(this)

        val scroll = ScrollView(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }
        scroll.addView(layout)
        setContentView(scroll)

        statusText = TextView(this).apply {
            textSize = 14f
            setPadding(0, 0, 0, 32)
        }
        layout.addView(statusText)

        status("初始化完成。检测平台=${BydPlatformCompat.current().displayName}\nAPI是否可用:\nAC=${ac.isAvailable}\nDoor=${door.isAvailable}\nSetting=${setting.isAvailable}\nTyre=${tyre.isAvailable}\nLight=${light.isAvailable}\nEnergy=${energy.isAvailable}\nStatistic=${statistic.isAvailable}")

        addButton(layout, "【诊断】运行 SDK 探针（只读，不控车）") {
            runSdkProbe()
        }

        addButton(layout, "【诊断】尝试授予 BYD 权限（空调/车窗/灯/胎压/里程）") {
            runPermissionRepair()
        }

        addButton(layout, "【读取】运行模式（HEV/EV）与总/EV/HEV里程") {
            readEnergyAndMileage()
        }

        addButton(layout, "【空调】打开空调") {
            if (BydPlatformCompat.isDiLink3()) {
                runAcAsync("DiLink3 打开空调", AcControlRequest(power = true))
            } else {
                val ret = ac.start()
                status("空调打开结果: $ret")
            }
        }
        addButton(layout, "【空调】关闭空调") {
            if (BydPlatformCompat.isDiLink3()) {
                runAcAsync("DiLink3 关闭空调", AcControlRequest(power = false))
            } else {
                val ret = ac.stop()
                status("空调关闭结果: $ret")
            }
        }

        // ===== DiLink3 ADB shell helper 车控验证入口（参考 BYD-Assistant-NG） =====
        addButton(layout, "【ADB诊断】Helper 启动/车机名称表") {
            status("ADB helper 诊断中（后台线程）…")
            Thread {
                val reply = BydShellHelperClient.diagnose(applicationContext)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    status(
                        "ADB helper 诊断完成\n" +
                            "ok=${reply.ok}\n" +
                            (reply.rawLine.ifBlank { reply.detail }) + "\n" +
                            reply.rawOutput.take(800)
                    )
                }
            }.start()
        }
        addButton(layout, "【ADB空调】打开空调") {
            runAcAsync("ADB 打开空调", AcControlRequest(power = true))
        }
        addButton(layout, "【ADB空调】关闭空调") {
            runAcAsync("ADB 关闭空调", AcControlRequest(power = false))
        }
        addButton(layout, "【ADB空调】主驾温度设为24度") {
            runAcAsync("ADB 主驾24度", AcControlRequest(driverTemp = 24))
        }
        addButton(layout, "【ADB空调】主驾温度+1度") {
            runAcAsync("ADB 主驾温度+1", AcControlRequest(driverTempDelta = 1))
        }
        addButton(layout, "【ADB空调】打开前挡除霜") {
            runAcAsync("ADB 前挡除霜开", AcControlRequest(defrostFront = true))
        }
        addButton(layout, "【ADB空调】关闭前挡除霜") {
            runAcAsync("ADB 前挡除霜关", AcControlRequest(defrostFront = false))
        }
        addButton(layout, "【ADB空调】打开后挡除霜") {
            runAcAsync("ADB 后挡除霜开", AcControlRequest(defrostRear = true))
        }
        addButton(layout, "【ADB空调】内循环") {
            runAcAsync("ADB 内循环", AcControlRequest(cycleMode = "inner"))
        }
        addButton(layout, "【ADB空调】风量+1") {
            runAcAsync("ADB 风量+1", AcControlRequest(windLevelDelta = 1))
        }
        addButton(layout, "【ADB车窗】主驾全开") {
            runHelperAsync("window.driver", 1, "ADB 主驾车窗全开")
        }
        addButton(layout, "【ADB车窗】主驾全关") {
            runHelperAsync("window.driver", 2, "ADB 主驾车窗全关")
        }
        addButton(layout, "【ADB遮阳帘】打开") {
            runHelperAsync("sunshade.percent", 100, "ADB 遮阳帘打开")
        }
        addButton(layout, "【ADB遮阳帘】关闭") {
            runHelperAsync("sunshade.percent", 0, "ADB 遮阳帘关闭")
        }
        addButton(layout, "【ADB后备箱】打开(P挡)") {
            runHelperAsync("trunk", 1, "ADB 后备箱打开")
        }
        addButton(layout, "【ADB后备箱】关闭") {
            runHelperAsync("trunk", 3, "ADB 后备箱关闭")
        }
        addButton(layout, "【ADB氛围灯】蓝色") {
            runHelperAsync("ambient.color", 16, "ADB 氛围灯蓝色")
        }
        addButton(layout, "【ADB氛围灯】关闭动态") {
            runHelperAsync("ambient.dynamic", 2, "ADB 氛围灯关闭动态")
        }
        addButton(layout, "【ADB座椅】主驾通风1档") {
            runHelperAsync("seat.driver.ventilation", 2, "ADB 主驾通风1档")
        }
        addButton(layout, "【ADB座椅】关闭主驾通风") {
            runHelperAsync("seat.driver.ventilation", 1, "ADB 关闭主驾通风")
        }
        addButton(layout, "【ADB屏幕】横屏") {
            runHelperAsync("screen.rotation", 1, "ADB 中控屏横屏")
        }
        addButton(layout, "【ADB读取】胎压") {
            runQueryAsync("胎压", "tyres")
        }
        addButton(layout, "【ADB读取】车外温度") {
            runQueryAsync("车外温度", "outside_temperature")
        }
        addButton(layout, "【ADB读取】车内温度") {
            runQueryAsync("车内温度", "inside_temperature")
        }
        addButton(layout, "【ADB读取】空气质量 PM2.5") {
            runQueryAsync("空气质量", "air_quality")
        }
        addButton(layout, "【ADB读取】主驾在位/车门") {
            runQueryAsync("主驾状态", "driver_presence")
        }
        addButton(layout, "【ADB读取】挡位") {
            runQueryAsync("挡位", "gear")
        }
        addButton(layout, "【ADB读取】头枕音响") {
            runQueryAsync("头枕音响", "headrest_sound")
        }
        addButton(layout, "【ADB读取】车辆定位") {
            runQueryAsync("车辆定位", "location")
        }
        addButton(layout, "【ADB读取】媒体音量") {
            runQueryAsync("媒体音量", "media_volume")
        }
        addButton(layout, "【ADB读取】全部车机状态") {
            runQueryAsync("全部车机状态", "all")
        }

        addButton(layout, "【车门】锁车门 (整车)") {
            door.lockDoors()
            status("发送了锁门指令")
        }
        addButton(layout, "【车门】解锁门 (整车)") {
            door.unlockDoors()
            status("发送了解锁指令")
        }

        addButton(layout, "【胎压】读取左前轮(0)胎压") {
            val p = tyre.getTyrePressureValue(0)
            status("左前轮胎压: $p")
        }

        addButton(layout, "【座椅】主驾通风 (发送状态1)") {
            val ret = setting.setSeatVentilatingState(BYDAutoSettingDevice.SEAT_DRIVER, 1)
            status("主驾通风状态1: $ret")
        }
        addButton(layout, "【座椅】主驾通风 (发送状态2)") {
            val ret = setting.setSeatVentilatingState(BYDAutoSettingDevice.SEAT_DRIVER, 2)
            status("主驾通风状态2: $ret")
        }
        addButton(layout, "【座椅】主驾通风 (发送状态3)") {
            val ret = setting.setSeatVentilatingState(BYDAutoSettingDevice.SEAT_DRIVER, 3)
            status("主驾通风状态3: $ret")
        }

        addButton(layout, "【座椅】主驾加热 (发送状态1)") {
            val ret = setting.setSeatHeatingState(BYDAutoSettingDevice.SEAT_DRIVER, 1)
            status("主驾加热状态1: $ret")
        }
        addButton(layout, "【座椅】主驾加热 (发送状态2)") {
            val ret = setting.setSeatHeatingState(BYDAutoSettingDevice.SEAT_DRIVER, 2)
            status("主驾加热状态2: $ret")
        }
        addButton(layout, "【座椅】主驾加热 (发送状态3)") {
            val ret = setting.setSeatHeatingState(BYDAutoSettingDevice.SEAT_DRIVER, 3)
            status("主驾加热状态3: $ret")
        }

        addButton(layout, "【车灯】打开日行灯") {
            val ret = light.setDayTimeLightState(1)
            status("打开日行灯结果: $ret")
        }
        addButton(layout, "【车灯】关闭日行灯") {
            val ret = light.setDayTimeLightState(0)
            status("关闭日行灯结果: $ret")
        }
    }

    private fun runAcAsync(label: String, request: AcControlRequest) {
        status("$label 执行中（ADB helper 后台线程）…")
        Thread {
            val result = BydShellAcBridge.controlAc(applicationContext, request)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                status("$label\nok=${result.ok}\n${result.message}")
            }
        }.start()
    }

    private fun runHelperAsync(commandId: String, value: Int, label: String) {
        status("$label 执行中（ADB helper 后台线程）…")
        Thread {
            val reply = BydShellHelperClient.execute(applicationContext, commandId, value)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                status(
                    "$label\n" +
                        "ok=${reply.ok}\n" +
                        (reply.rawLine.ifBlank { reply.detail })
                )
            }
        }.start()
    }

    private fun runQueryAsync(label: String, what: String) {
        status("$label 读取中（ADB helper 后台线程）…")
        Thread {
            val result = BydShellQueryBridge.readState(applicationContext, what)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                status("$label\nok=${result.ok}\n${result.message}")
            }
        }.start()
    }

    private fun runSdkProbe() {
        status("SDK 探针运行中（后台线程，只读）…")
        BydSdkProbe.runAsync(applicationContext) { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val pathHint = result.savedPaths.firstOrNull()
                    ?: "仅 logcat（tag=${BydSdkProbe.TAG}）"
                statusText.text = buildString {
                    appendLine("SDK 探针完成")
                    appendLine("报告保存路径：")
                    if (result.savedPaths.isEmpty()) {
                        appendLine("  （文件均写入失败，仅 logcat tag=${BydSdkProbe.TAG}）")
                    } else {
                        result.savedPaths.forEach { appendLine("  $it") }
                    }
                    appendLine()
                    append(result.report)
                }
                Toast.makeText(this, "探针完成，已保存：$pathHint", Toast.LENGTH_LONG).show()
                FileLogger.i("HardwareTest", "[用户操作] SDK 探针完成，路径=$pathHint")
            }
        }
    }

    private fun readEnergyAndMileage() {
        val mode = energy.getEnergyMode()
        val operation = energy.getOperationMode()
        val mileage = statistic.getMileage()
        status(
            buildString {
                appendLine("能量/里程读取：")
                appendLine("Energy接口=${energy.isAvailable}，Statistic接口=${statistic.isAvailable}")
                appendLine("运行模式 raw=$mode -> ${BYDAutoEnergyDevice.energyModeLabel(mode)}")
                appendLine("驾驶模式 raw=$operation -> ${BYDAutoEnergyDevice.operationModeLabel(operation)}")
                appendLine("总里程=${mileage.totalKm ?: "暂不可读取"}")
                appendLine("EV里程=${mileage.evKm ?: "暂不可读取"}")
                appendLine(
                    "HEV里程=${mileage.hevKm ?: "暂不可读取"}" +
                        if (mileage.hevComputed) "（总里程-EV里程推算）" else ""
                )
            }
        )
    }

    private fun runPermissionRepair() {
        status("正在尝试授予空调/车窗/灯光/胎压/里程模式 BYD 权限…")
        BydSdkProbe.repairPermissionsAsync(applicationContext) { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val pathHint = result.savedPaths.firstOrNull()
                    ?: "仅 logcat（tag=${BydSdkProbe.TAG}）"
                statusText.text = buildString {
                    appendLine("BYD 权限诊断完成")
                    appendLine("报告保存路径：")
                    if (result.savedPaths.isEmpty()) {
                        appendLine("  （文件均写入失败，仅 logcat tag=${BydSdkProbe.TAG}）")
                    } else {
                        result.savedPaths.forEach { appendLine("  $it") }
                    }
                    appendLine()
                    append(result.report)
                }
                Toast.makeText(this, "权限诊断完成，已保存：$pathHint", Toast.LENGTH_LONG).show()
                FileLogger.i("HardwareTest", "[用户操作] BYD 权限诊断完成，路径=$pathHint")
            }
        }
    }

    private fun status(msg: String) {
        statusText.text = msg
        FileLogger.i("HardwareTest", "[用户操作] $msg")
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun addButton(layout: LinearLayout, text: String, action: Runnable) {
        val btn = Button(this).apply {
            this.text = text
            setOnClickListener { action.run() }
        }
        layout.addView(btn)
    }
}
