package com.hubery.byd.auto.sdk

import android.content.Context
import com.hubery.byd.auto.util.FileLogger

/**
 * 能量、模式设备封装（只读）。
 * 对应 android.hardware.bydauto.energy.BYDAutoEnergyDevice；
 * DiLink4 包名为 bydservice.android.hardware.bydauto.energy.BYDAutoEnergyDevice，由反射工具自动回退。
 */
class BYDAutoEnergyDevice(context: Context) {

    private var mDevice: Any? = BYDReflectUtil.getDeviceInstance(context, CLASS_NAME)
    val isAvailable: Boolean get() = mDevice != null

    init {
        FileLogger.d(TAG, "BYDAutoEnergyDevice available=$isAvailable")
    }

    fun reconnect(context: Context) {
        FileLogger.i(TAG, "Reconnecting to BYDAutoEnergyDevice...")
        mDevice = BYDReflectUtil.getDeviceInstance(context, CLASS_NAME)
    }

    /** 整车工作模式（EV / HEV / 燃油等），失败返回 -1。 */
    fun getEnergyMode(): Int {
        if (!isAvailable) return -1
        return BYDReflectUtil.callIntMethod(mDevice, "getEnergyMode")
    }

    /** 驾驶模式（经济 / 运动等），失败返回 -1。 */
    fun getOperationMode(): Int {
        if (!isAvailable) return -1
        return BYDReflectUtil.callIntMethod(mDevice, "getOperationMode")
    }

    companion object {
        private const val TAG = "BYDAutoEnergyDevice"
        private const val CLASS_NAME = "bydservice.android.hardware.bydauto.energy.BYDAutoEnergyDevice"

        const val ENERGY_MODE_STOP = 0
        const val ENERGY_MODE_EV = 1
        const val ENERGY_MODE_FORCE_EV = 2
        const val ENERGY_MODE_HEV = 3
        const val ENERGY_MODE_FUEL = 4
        const val ENERGY_MODE_KEEP = 5

        const val ENERGY_OPERATION_ECONOMY = 1
        const val ENERGY_OPERATION_SPORT = 2
        const val ENERGY_OPERATION_NORMAL = 3
        const val ENERGY_OPERATION_KEEP = 3
        const val ENERGY_OPERATION_SNOW = 4
        const val ENERGY_OPERATION_MUDDY = 5
        const val ENERGY_OPERATION_SAND = 6

        fun energyModeLabel(mode: Int): String = when (mode) {
            ENERGY_MODE_STOP -> "停止"
            ENERGY_MODE_EV -> "EV（纯电）"
            ENERGY_MODE_FORCE_EV -> "强制EV"
            ENERGY_MODE_HEV -> "HEV（混动）"
            ENERGY_MODE_FUEL -> "燃油"
            ENERGY_MODE_KEEP -> "保电"
            else -> "未知($mode)"
        }

        fun operationModeLabel(mode: Int): String = when (mode) {
            ENERGY_OPERATION_ECONOMY -> "经济"
            ENERGY_OPERATION_SPORT -> "运动"
            ENERGY_OPERATION_NORMAL -> "标准/保电"
            ENERGY_OPERATION_SNOW -> "雪地"
            ENERGY_OPERATION_MUDDY -> "泥地"
            ENERGY_OPERATION_SAND -> "沙地"
            else -> "未知($mode)"
        }
    }
}
