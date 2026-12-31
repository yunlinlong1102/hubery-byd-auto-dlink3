package com.hubery.byd.auto

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.util.Log
import com.hubery.byd.auto.sdk.BydPlatformCompat

class FakeContext(base: Context) : ContextWrapper(base) {

    override fun enforceCallingOrSelfPermission(permission: String, message: String?) {
        Log.i("FakeContext", "Bypassed enforceCallingOrSelfPermission for $permission")
    }

    override fun enforceCallingPermission(permission: String, message: String?) {
        Log.i("FakeContext", "Bypassed enforceCallingPermission for $permission")
    }

    override fun enforcePermission(permission: String, pid: Int, uid: Int, message: String?) {
        Log.i("FakeContext", "Bypassed enforcePermission for $permission")
    }

    override fun checkCallingOrSelfPermission(permission: String): Int {
        Log.i("FakeContext", "Bypassed checkCallingOrSelfPermission for $permission")
        return PackageManager.PERMISSION_GRANTED
    }

    override fun checkCallingPermission(permission: String): Int {
        Log.i("FakeContext", "Bypassed checkCallingPermission for $permission")
        return PackageManager.PERMISSION_GRANTED
    }

    override fun checkPermission(permission: String, pid: Int, uid: Int): Int {
        Log.i("FakeContext", "Bypassed checkPermission for $permission")
        return PackageManager.PERMISSION_GRANTED
    }

    /**
     * DiLink3 专属兼容：ContextWrapper 的 checkSelfPermission 会直接转发给 base，
     * 这里单独拦截以绕过 DiLink3 SDK 的权限检查。
     * DiLink4 保持原行为，直接交给系统 Context 处理。
     */
    override fun checkSelfPermission(permission: String): Int {
        if (BydPlatformCompat.isDiLink3()) {
            Log.i("FakeContext", "DiLink3 bypassed checkSelfPermission for $permission")
            return PackageManager.PERMISSION_GRANTED
        }
        return super.checkSelfPermission(permission)
    }

    /** DiLink3 专属兼容：防止 SDK 内部调用 getApplicationContext() 后绕过本包装类。 */
    override fun getApplicationContext(): Context {
        return if (BydPlatformCompat.isDiLink3()) this else super.getApplicationContext()
    }
}
