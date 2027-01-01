package com.hubery.byd.auto.vehicle

import android.os.IBinder
import android.os.Parcel

/**
 * 直接调用车机原生 autoservice 的 Binder 接口，绕过 Java 设备类的
 * BYDAUTO_<DEVICE>_COMMON 权限检查。
 *
 * 调用格式与 Assistant 项目从 libbydauto.so 观察到的格式一致：
 * - transaction 5 读 int：token(deviceType, featureId) -> status, value
 * - transaction 6 写 int：token(deviceType, featureId, value) -> status
 * descriptor 从服务 binder 自身获取，不写死。
 */
internal class BydNativeAutoservice private constructor(
    private val binder: IBinder,
    val descriptor: String
) {
    data class Reply(val status: Int, val value: Int)

    fun getInt(deviceType: Int, featureId: Int): Reply? = call(TX_GET_INT, deviceType, featureId, null)

    fun setInt(deviceType: Int, featureId: Int, value: Int): Reply? = call(TX_SET_INT, deviceType, featureId, value)

    private fun call(code: Int, deviceType: Int, featureId: Int, value: Int?): Reply? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(descriptor)
            data.writeInt(deviceType)
            data.writeInt(featureId)
            if (value != null) data.writeInt(value)
            if (!binder.transact(code, data, reply, 0)) return null
            val words = ArrayList<Int>(2)
            while (words.size < 2 && reply.dataAvail() >= Int.SIZE_BYTES) {
                words.add(reply.readInt())
            }
            when {
                words.size >= 2 -> Reply(words[0], words[1])
                words.size == 1 -> Reply(words[0], 0)
                else -> null
            }
        } catch (_: Throwable) {
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    companion object {
        private const val SERVICE_NAME = "autoservice"
        private const val TX_GET_INT = 5
        private const val TX_SET_INT = 6

        fun connect(): BydNativeAutoservice? = try {
            val binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java)
                .invoke(null, SERVICE_NAME) as? IBinder
            val descriptor = binder?.interfaceDescriptor
            if (binder != null && !descriptor.isNullOrEmpty()) {
                BydNativeAutoservice(binder, descriptor)
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }
}
