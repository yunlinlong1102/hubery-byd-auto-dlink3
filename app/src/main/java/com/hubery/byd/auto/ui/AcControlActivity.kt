package com.hubery.byd.auto.ui

import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.hubery.byd.auto.sdk.BYDAutoAcDevice
import com.hubery.byd.auto.sdk.BYDEventListener
import com.hubery.byd.auto.sdk.BydPlatformCompat
import com.hubery.byd.auto.util.FileLogger
import com.hubery.byd.auto.vehicle.BydShellAcBridge
import com.hubery.byd.auto.voice.AcControlRequest

class AcControlActivity : BaseActivity() {
    private var ac: BYDAutoAcDevice? = null
    private lateinit var mStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ac = BYDAutoAcDevice(this)

        val scroll = ScrollView(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }
        scroll.addView(layout)
        setContentView(scroll)

        mStatus = TextView(this).apply {
            textSize = 16f
        }
        layout.addView(mStatus)

        updateAcStatus("初始化完成。API是否可用: ${ac?.isAvailable}")

        // 注册监听器
        ac?.registerListener(this, object : BYDEventListener.OnBYDEventCallback {
            override fun onDataChanged(
                deviceType: Int,
                eventType: Int,
                value: Int,
                doubleValue: Double,
                bufData: ByteArray?,
                data: Any?
            ) {
                runOnUiThread {
                    updateAcStatus(
                        """
                        AC 状态更新:
                        - 开关状态: ${ac?.getAcStartState()}
                        - 压缩机模式: ${ac?.getAcCompressorMode()}
                        - 循环模式: ${ac?.getAcCycleMode()}
                        - 风向模式: ${ac?.getAcWindMode()}
                        - 风量等级: ${ac?.getAcWindLevel()}
                        """.trimIndent()
                    )
                }
            }
            override fun onError(code: Int, msg: String) {
            }
        })


        addButton(layout, "开启空调") {
            if (BydPlatformCompat.isDiLink3()) {
                runDiLink3Ac("开启空调", AcControlRequest(power = true))
            } else {
                val ret = ac?.start() ?: -999
                val msg = "AC start => $ret"
                FileLogger.d(TAG, "[AC_ACTION] $msg")
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
        addButton(layout, "关闭空调") {
            if (BydPlatformCompat.isDiLink3()) {
                runDiLink3Ac("关闭空调", AcControlRequest(power = false))
            } else {
                val ret = ac?.stop() ?: -999
                val msg = "AC stop => $ret"
                FileLogger.d(TAG, "[AC_ACTION] $msg")
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
        addButton(layout, "内循环") {
            if (BydPlatformCompat.isDiLink3()) {
                runDiLink3Ac("内循环", AcControlRequest(cycleMode = "inner"))
            } else {
                val ret = ac?.setAcCycleMode(1) ?: -999
                val msg = "AC inloop => $ret"
                FileLogger.d(TAG, "[AC_ACTION] $msg")
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
        addButton(layout, "外循环") {
            if (BydPlatformCompat.isDiLink3()) {
                runDiLink3Ac("外循环", AcControlRequest(cycleMode = "outer"))
            } else {
                val ret = ac?.setAcCycleMode(0) ?: -999
                val msg = "AC outloop => $ret"
                FileLogger.d(TAG, "[AC_ACTION] $msg")
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
        addButton(layout, "吹面") {
            if (BydPlatformCompat.isDiLink3()) {
                runDiLink3Ac("吹面", AcControlRequest(windMode = "face"))
            } else {
                val ret = ac?.setAcWindMode(1) ?: -999
                val msg = "AC face => $ret"
                FileLogger.d(TAG, "[AC_ACTION] $msg")
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
        addButton(layout, "吹脚") {
            if (BydPlatformCompat.isDiLink3()) {
                runDiLink3Ac("吹脚", AcControlRequest(windMode = "foot"))
            } else {
                val ret = ac?.setAcWindMode(3) ?: -999
                val msg = "AC foot => $ret"
                FileLogger.d(TAG, "[AC_ACTION] $msg")
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
        addButton(layout, "风量+1") {
            if (BydPlatformCompat.isDiLink3()) {
                runDiLink3Ac("风量+1", AcControlRequest(windLevelDelta = 1))
            } else {
                val level = ac?.getAcWindLevel() ?: 0
                val ret = ac?.setAcWindLevel(level + 1) ?: -999
                val msg = "AC wind level=$level set=$ret"
                FileLogger.d(TAG, "[AC_ACTION] $msg")
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
        addButton(layout, "主驾温度设为24度") {
            if (BydPlatformCompat.isDiLink3()) {
                runDiLink3Ac("主驾温度24度", AcControlRequest(driverTemp = 24))
            } else {
                Toast.makeText(this, "DiLink4 请使用原空调控制通道", Toast.LENGTH_SHORT).show()
            }
        }
        addButton(layout, "前挡除霜") {
            if (BydPlatformCompat.isDiLink3()) {
                runDiLink3Ac("打开前挡除霜", AcControlRequest(defrostFront = true))
            } else {
                Toast.makeText(this, "DiLink4 请使用原空调控制通道", Toast.LENGTH_SHORT).show()
            }
        }
        addButton(layout, "刷新状态") { refreshStatus() }
    }

    private fun runDiLink3Ac(label: String, request: AcControlRequest) {
        updateAcStatus("$label 执行中（ADB helper）…")
        Thread {
            val result = BydShellAcBridge.controlAc(applicationContext, request)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val msg = "$label：ok=${result.ok}\n${result.message}"
                updateAcStatus(msg)
                FileLogger.i(TAG, "[AC_ACTION] $msg")
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    private fun updateAcStatus(statusText: String) {
        mStatus.text = statusText
    }

    private fun refreshStatus() {
        if (BydPlatformCompat.isDiLink3()) {
            mStatus.text = "DiLink3 模式：通过本机 ADB shell helper + BYD native autoservice 控制空调，写入后会读回状态确认。"
            return
        }
        val currAc = ac
        if (currAc == null || !currAc.isAvailable) {
            mStatus.text = "BYD AC 不可用（非车机环境）"
            return
        }
        val sb = StringBuilder()
        sb.append("AC状态: ").append(if (currAc.getAcStartState() == 1) "开" else "关").append("\n")
        sb.append("压缩机: ").append(currAc.getAcCompressorMode()).append("\n")
        sb.append("循环: ").append(if (currAc.getAcCycleMode() == 1) "内" else "外").append("\n")
        sb.append("出风: ").append(currAc.getAcWindMode()).append("\n")
        sb.append("风量: ").append(currAc.getAcWindLevel()).append("\n")
        sb.append("主驾温度: ").append(currAc.getTemprature(0)).append("\n")
        sb.append("副驾温度: ").append(currAc.getTemprature(1))
        mStatus.text = sb.toString()
    }

    private fun addButton(layout: LinearLayout, text: String, action: Runnable) {
        val btn = Button(this).apply {
            this.text = text
            setOnClickListener { action.run() }
        }
        layout.addView(btn)
    }

    companion object {
        private const val TAG = "AcControlActivity"
    }
}
