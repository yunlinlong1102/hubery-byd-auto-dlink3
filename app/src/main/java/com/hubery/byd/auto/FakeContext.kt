package com.hubery.byd.auto

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.util.Log
import com.hubery.byd.auto.sdk.BydPlatformCompat

/** 只读诊断用的调用轨迹收集器，正常运行时 sink 为空，不影响原有行为。 */
object FakeContextTrace {
    @Volatile
    var sink: ((String) -> Unit)? = null

    fun record(call: String) {
        val currentSink = sink ?: return
        currentSink("${Thread.currentThread().name}: $call")
    }
}

class FakeContext(base: Context) : ContextWrapper(base) {

    override fun enforceCallingOrSelfPermission(permission: String, message: String?) {
        FakeContextTrace.record("enforceCallingOrSelfPermission($permission)")
        Log.i("FakeContext", "Bypassed enforceCallingOrSelfPermission for $permission")
    }

    override fun enforceCallingPermission(permission: String, message: String?) {
        FakeContextTrace.record("enforceCallingPermission($permission)")
        Log.i("FakeContext", "Bypassed enforceCallingPermission for $permission")
    }

    override fun enforcePermission(permission: String, pid: Int, uid: Int, message: String?) {
        FakeContextTrace.record("enforcePermission($permission, $pid, $uid)")
        Log.i("FakeContext", "Bypassed enforcePermission for $permission")
    }

    override fun checkCallingOrSelfPermission(permission: String): Int {
        FakeContextTrace.record("checkCallingOrSelfPermission($permission)")
        Log.i("FakeContext", "Bypassed checkCallingOrSelfPermission for $permission")
        return PackageManager.PERMISSION_GRANTED
    }

    override fun checkCallingPermission(permission: String): Int {
        FakeContextTrace.record("checkCallingPermission($permission)")
        Log.i("FakeContext", "Bypassed checkCallingPermission for $permission")
        return PackageManager.PERMISSION_GRANTED
    }

    override fun checkPermission(permission: String, pid: Int, uid: Int): Int {
        FakeContextTrace.record("checkPermission($permission, $pid, $uid)")
        Log.i("FakeContext", "Bypassed checkPermission for $permission")
        return PackageManager.PERMISSION_GRANTED
    }

    /**
     * DiLink3 专属兼容：ContextWrapper 的 checkSelfPermission 会直接转发给 base，
     * 这里单独拦截以绕过 DiLink3 SDK 的权限检查。
     * DiLink4 保持原行为，直接交给系统 Context 处理。
     */
    override fun checkSelfPermission(permission: String): Int {
        FakeContextTrace.record("checkSelfPermission($permission)")
        if (BydPlatformCompat.isDiLink3()) {
            Log.i("FakeContext", "DiLink3 bypassed checkSelfPermission for $permission")
            return PackageManager.PERMISSION_GRANTED
        }
        return super.checkSelfPermission(permission)
    }

    /** DiLink3 专属兼容：防止 SDK 内部调用 getApplicationContext() 后绕过本包装类。 */
    override fun getApplicationContext(): Context {
        FakeContextTrace.record("getApplicationContext")
        return if (BydPlatformCompat.isDiLink3()) this else super.getApplicationContext()
    }

    override fun getPackageManager(): PackageManager {
        FakeContextTrace.record("getPackageManager")
        return super.getPackageManager()
    }

    override fun getSystemService(name: String): Any? {
        FakeContextTrace.record("getSystemService($name)")
        return super.getSystemService(name)
    }

    override fun getBaseContext(): Context {
        FakeContextTrace.record("getBaseContext")
        return super.getBaseContext()
    }
}
