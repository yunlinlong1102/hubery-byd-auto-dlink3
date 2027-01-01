package com.hubery.byd.auto.vehicle

import android.content.Context
import java.lang.reflect.Modifier

/**
 * 只读挡位读取，用于后备箱开启前的 P 挡安全校验。
 * 1=P，2=R，3=N，4=D；读不到时不视为 P。
 */
internal class BydGearState(
    private val context: Context,
    private val table: Map<String, Int>?
) {
    fun read(): Int? {
        val clazz = try {
            Class.forName(GEARBOX_CLASS)
        } catch (_: Throwable) {
            null
        }
        if (clazz != null) {
            try {
                val device = try {
                    clazz.getMethod("getInstance", Context::class.java).invoke(null, context)
                } catch (_: NoSuchMethodException) {
                    clazz.getMethod("getInstance").invoke(null)
                }
                val gear = clazz.getMethod(GEARBOX_GETTER).invoke(device) as? Int
                if (gear != null) return gear
            } catch (_: Throwable) {
                // 设备类可能因 BYDAUTO_GEARBOX_COMMON 拒绝 shell，继续走 native
            }
        }
        val service = BydNativeAutoservice.connect() ?: return null
        val featureId = table?.get(GEARBOX_FEATURE_NAME) ?: return null
        val deviceType = deviceTypeOf(clazz) ?: return null
        val reply = service.getInt(deviceType, featureId) ?: return null
        if (reply.status != 0) return null
        return reply.value.takeIf { it >= 0 && it != 65535 }
    }

    private fun deviceTypeOf(clazz: Class<*>?): Int? {
        var type: Class<*>? = clazz
        while (type != null) {
            for (field in type.declaredFields) {
                if (!Modifier.isStatic(field.modifiers)) continue
                val name = field.name.uppercase()
                if ((name.contains("DEVICE") && name.contains("TYPE")) || name == "DEVICE_TYPE") {
                    try {
                        field.isAccessible = true
                        return (field.get(null) as? Number)?.toInt()
                    } catch (_: Throwable) {
                    }
                }
            }
            type = type.superclass
        }
        return null
    }

    companion object {
        private const val GEARBOX_CLASS = "android.hardware.bydauto.gearbox.BYDAutoGearboxDevice"
        private const val GEARBOX_GETTER = "getGearboxAutoModeType"
        private const val GEARBOX_FEATURE_NAME = "Gearbox.GEARBOX_AUTO_MODE_TYPE"
    }
}
