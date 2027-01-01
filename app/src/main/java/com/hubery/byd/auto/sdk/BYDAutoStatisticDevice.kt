package com.hubery.byd.auto.sdk

import android.content.Context
import com.hubery.byd.auto.util.FileLogger

/**
 * 行驶数据设备封装（只读）。
 * 对应 android.hardware.bydauto.statistic.BYDAutoStatisticDevice；
 * DiLink4 包名为 bydservice.android.hardware.bydauto.statistic.BYDAutoStatisticDevice，由反射工具自动回退。
 */
class BYDAutoStatisticDevice(context: Context) {

    private var mDevice: Any? = BYDReflectUtil.getDeviceInstance(context, CLASS_NAME)
    val isAvailable: Boolean get() = mDevice != null

    init {
        FileLogger.d(TAG, "BYDAutoStatisticDevice available=$isAvailable")
    }

    fun reconnect(context: Context) {
        FileLogger.i(TAG, "Reconnecting to BYDAutoStatisticDevice...")
        mDevice = BYDReflectUtil.getDeviceInstance(context, CLASS_NAME)
    }

    /** 总里程（公里），失败或无效返回 null。 */
    fun getTotalMileageValue(): Int? {
        if (!isAvailable) return null
        return BYDReflectUtil.callIntMethod(mDevice, "getTotalMileageValue").takeIf { isValidMileage(it) }
    }

    /** EV 里程（公里），失败或无效返回 null。 */
    fun getEVMileageValue(): Int? {
        if (!isAvailable) return null
        return BYDReflectUtil.callIntMethod(mDevice, "getEVMileageValue").takeIf { isValidMileage(it) }
    }

    /** 部分 DiLink3 固件可能自带 HEV 里程 getter；不存在时返回 null。 */
    fun getHEVMileageValue(): Int? {
        if (!isAvailable) return null
        return BYDReflectUtil.callOptionalIntMethod(mDevice, "getHEVMileageValue")
            ?.takeIf { isValidMileage(it) }
    }

    /**
     * 汇总里程信息。官方 SDK 只有总里程和 EV 里程，HEV 里程优先读固件方法，
     * 读不到时用“总里程 - EV 里程”推算。
     */
    fun getMileage(): Mileage {
        val total = getTotalMileageValue()
        val ev = getEVMileageValue()
        val hevFromSdk = getHEVMileageValue()
        val hev = when {
            hevFromSdk != null -> hevFromSdk
            total != null && ev != null && total >= ev -> total - ev
            else -> null
        }
        return Mileage(
            totalKm = total,
            evKm = ev,
            hevKm = hev,
            hevComputed = hevFromSdk == null && hev != null
        )
    }

    data class Mileage(
        val totalKm: Int?,
        val evKm: Int?,
        val hevKm: Int?,
        val hevComputed: Boolean
    )

    companion object {
        private const val TAG = "BYDAutoStatisticDevice"
        private const val CLASS_NAME = "bydservice.android.hardware.bydauto.statistic.BYDAutoStatisticDevice"
        // DiLink3 固件常量：STATISTIC_TOTAL_MILEAGE_MAX=9999999，MILE_TOTAL_MAX=99999999。
        const val MAX_MILEAGE = 9_999_999

        fun isValidMileage(value: Int): Boolean = value in 0..MAX_MILEAGE
    }
}
