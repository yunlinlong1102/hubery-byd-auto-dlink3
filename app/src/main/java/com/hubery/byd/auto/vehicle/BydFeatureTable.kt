package com.hubery.byd.auto.vehicle

import java.lang.reflect.Modifier

/**
 * 读取当前车机自己的 BYDAutoFeatureIds 名称表。
 *
 * 不同车机/总线协议下同一个名字的数字可能不同，helper 只按名字查找，
 * 查不到时就不向车机发送，避免误写到其他功能。
 */
internal object BydFeatureTable {
    private const val IDS_CLASS = "android.hardware.bydauto.BYDAutoFeatureIds"

    fun read(): Map<String, Int>? = try {
        val ids = Class.forName(IDS_CLASS, false, BydFeatureTable::class.java.classLoader)
        val table = HashMap<String, Int>()
        collect(ids, "", table)
        for (group in ids.declaredClasses) {
            collect(group, group.simpleName + ".", table)
        }
        table
    } catch (_: Throwable) {
        null
    }

    private fun collect(type: Class<*>, prefix: String, table: MutableMap<String, Int>) {
        for (field in type.declaredFields) {
            if (!Modifier.isStatic(field.modifiers)) continue
            if (field.type != Int::class.javaPrimitiveType && field.type != Long::class.javaPrimitiveType) continue
            try {
                field.isAccessible = true
                val value = (field.get(null) as? Number)?.toLong() ?: continue
                if (value in Int.MIN_VALUE..Int.MAX_VALUE) {
                    table.putIfAbsent(prefix + field.name, value.toInt())
                }
            } catch (_: Throwable) {
            }
        }
    }
}
