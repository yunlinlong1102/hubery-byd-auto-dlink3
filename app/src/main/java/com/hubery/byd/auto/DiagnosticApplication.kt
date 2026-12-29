package com.hubery.byd.auto

import android.app.Application
import com.hubery.byd.auto.sdk.BydSdkProbe
import com.hubery.byd.auto.util.AppDiagnostics
import com.hubery.byd.auto.util.FileLogger

class DiagnosticApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        FileLogger.init(this)
        AppDiagnostics.initialize(this)
        com.hubery.byd.auto.voice.DoubaoVoiceEngineManager.prepareEnvironment(this)
        if (BuildConfig.DEBUG) {
            // debug 包启动时自动跑一次只读 SDK 探针，报告写入 Download/HuberyBYDAuto/sdk-probe.txt
            BydSdkProbe.runAsync(this)
        }
    }

    override fun onTrimMemory(level: Int) {
        FileLogger.w(TAG, "onTrimMemory level=$level")
        super.onTrimMemory(level)
    }

    override fun onLowMemory() {
        FileLogger.w(TAG, "onLowMemory")
        super.onLowMemory()
    }

    companion object {
        private const val TAG = "DiagnosticApplication"
    }
}
