package com.example

import android.app.Application
import com.example.core.common.AppContainer

class AppBuilderApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onTerminate() {
        super.onTerminate()
        container.liteRtOfflineEngine.shutdown()
        container.hardwareMonitor.release()
    }
}
