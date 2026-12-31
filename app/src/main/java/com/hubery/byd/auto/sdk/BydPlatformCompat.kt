package com.hubery.byd.auto.sdk

import com.hubery.byd.auto.util.FileLogger

enum class BydPlatform(val displayName: String) {
    DLINK4("DiLink4"),
    DLINK3("DiLink3"),
    UNKNOWN("未知");

    val isDiLink3: Boolean get() = this == DLINK3
}

/**
 * 车机平台兼容层。
 *
 * 识别规则：
 * - 存在 bydservice.android.hardware.bydauto.* -> DiLink4（原工程默认版本，保持原有行为）
 * - 仅存在 android.hardware.bydauto.* -> DiLink3（启用额外兼容逻辑）
 * - 都检测不到 -> UNKNOWN，按 DiLink4 兼容路径处理，避免影响原版本
 *
 * DiLink3 专属兼容逻辑只在这里集中判断，避免散落各处改动 DiLink4 的既有行为。
 */
object BydPlatformCompat {
    private const val TAG = "BydPlatformCompat"
    private const val DLINK4_PREFIX = "bydservice.android.hardware.bydauto."
    private const val DLINK3_PREFIX = "android.hardware.bydauto."
    private const val DLINK4_AC_CLASS = DLINK4_PREFIX + "ac.BYDAutoAcDevice"
    private const val DLINK3_AC_CLASS = DLINK3_PREFIX + "ac.BYDAutoAcDevice"

    @Volatile
    private var cachedPlatform: BydPlatform? = null

    fun current(): BydPlatform {
        cachedPlatform?.let { return it }
        synchronized(this) {
            cachedPlatform?.let { return it }
            val detected = detect()
            cachedPlatform = detected
            FileLogger.i(TAG, "Detected BYD platform=${detected.displayName}")
            return detected
        }
    }

    /** 仅 DiLink3 启用额外兼容逻辑；DiLink4 与未知平台沿用原工程行为。 */
    fun isDiLink3(): Boolean = current() == BydPlatform.DLINK3

    /**
     * 按平台优先返回候选类名，并保留另一套前缀作为回退，防止识别偏差导致完全不可用。
     * DiLink4 / 未知平台保持原顺序（bydservice 优先），确保原版本路径不变。
     */
    fun candidateClassNames(className: String): List<String> {
        val alternate = alternateClassName(className) ?: return listOf(className)
        return if (current() == BydPlatform.DLINK3) {
            listOf(alternate, className)
        } else {
            listOf(className, alternate)
        }
    }

    private fun alternateClassName(className: String): String? = when {
        className.startsWith(DLINK4_PREFIX) ->
            className.replace(DLINK4_PREFIX, DLINK3_PREFIX)
        className.startsWith(DLINK3_PREFIX) ->
            className.replace(DLINK3_PREFIX, DLINK4_PREFIX)
        else -> null
    }

    private fun detect(): BydPlatform {
        val hasDiLink4 = classExists(DLINK4_AC_CLASS)
        val hasDiLink3 = classExists(DLINK3_AC_CLASS)
        return when {
            hasDiLink4 -> BydPlatform.DLINK4
            hasDiLink3 -> BydPlatform.DLINK3
            else -> BydPlatform.UNKNOWN
        }
    }

    private fun classExists(className: String): Boolean = try {
        Class.forName(className)
        true
    } catch (_: Throwable) {
        false
    }
}
